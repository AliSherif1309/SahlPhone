package com.sahl.phone

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.view.View
import android.widget.RemoteViews
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs
import org.json.JSONObject

/** Call Guard lives in Sahl Tools; Sahl Phone talks to it through Sahl Union. */
object Guard {
    const val ALLOW = 0; const val SILENCE = 1; const val BLOCK = 2
    data class Verdict(val action: Int, val reason: String, val label: String)
    data class Stopped(val number: String, val action: Int, val label: String, val time: Long)

    private val base = Uri.parse("content://com.sahl.tools.union/guard")

    fun installed(c: Context) = try { c.packageManager.getPackageInfo("com.sahl.tools", 0); true } catch (e: Exception) { false }

    fun active(c: Context): Boolean = try {
        c.contentResolver.query(Uri.withAppendedPath(base, "status"), null, null, null, null)?.use { it.moveToFirst() && it.getInt(0) == 1 } ?: false
    } catch (e: Exception) { false }

    fun check(c: Context, number: String): Verdict? = try {
        c.contentResolver.query(Uri.withAppendedPath(base, "check/" + Uri.encode(number)), null, null, null, null)?.use {
            if (it.moveToFirst()) Verdict(it.getInt(0), it.getString(1) ?: "", it.getString(2) ?: "") else null
        }
    } catch (e: Exception) { null }

    fun log(c: Context, limit: Int = 100): List<Stopped> {
        val out = ArrayList<Stopped>()
        try {
            c.contentResolver.query(Uri.parse("$base/log?limit=$limit"), null, null, null, null)?.use {
                while (it.moveToNext()) out.add(Stopped(it.getString(0) ?: "", it.getInt(1), it.getString(2) ?: "", it.getLong(3)))
            }
        } catch (e: Exception) { }
        return out
    }

    /** One shared block list: Call Guard's if Sahl Tools is there, otherwise Android's. */
    fun block(c: Context, number: String): Boolean {
        try {
            if (c.contentResolver.insert(Uri.withAppendedPath(base, "block"), ContentValues().apply { put("number", number) }) != null) {
                Data.block(c, number); return true
            }
        } catch (e: Exception) { }
        return Data.block(c, number)
    }

    fun allow(c: Context, number: String) = try {
        c.contentResolver.insert(Uri.withAppendedPath(base, "allow"), ContentValues().apply { put("number", number) }) != null
    } catch (e: Exception) { false }

    fun openSettings(a: Activity) {
        try { a.startActivity(Intent("com.sahl.tools.action.CALL_GUARD").setPackage("com.sahl.tools")) } catch (e: Exception) { }
    }
}

/** Warning shown on the ringing screen for numbers that aren't in your contacts. */
object Warning {
    /** Returns (text, isDanger) or null when the caller is known. */
    fun of(c: Context, number: String, knownName: String?, facts: CallerFacts): Pair<String, Boolean>? {
        if (knownName != null) return null
        val w = Sahl.wrap(c)
        if (number.isBlank()) return w.getString(R.string.warn_hidden) to true
        val parts = ArrayList<String>()
        var danger = false
        val v = Guard.check(c, number)
        if (v != null && v.action != Guard.ALLOW) { parts.add(v.label); danger = true }
        else if (v != null && v.reason == "cg_r_repeat") parts.add(v.label)
        Countries.of(number, Sahl.countryCode(c), w.resources.configuration.locales[0].language == "ar")?.let {
            parts.add(w.getString(R.string.warn_international, it)); danger = true
        }
        parts.add(if (facts.count == 0) w.getString(R.string.warn_new) else w.getString(R.string.warn_seen, facts.count))
        return parts.joinToString("  ·  ") to danger
    }
}

/**
 * Notes on individual calls (stored in Sahl Phone).
 * Keyed by optional CallLog ID + canonical phone number + call timestamp (±120 s fallback
 * with automatic callLogId backfill once CallLog commits the row).
 */
object CallNotes {
    private const val PREF_V2 = "call_notes_v2"
    private const val PREF_LEGACY = "call_notes"

    val listeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    var version: Long = 0L
        private set

    private var loaded = false
    private val engine = CallNotesEngine()

    @Synchronized
    private fun ensureLoaded(c: Context) {
        if (loaded) return
        val prefs = Sahl.prefs(c)
        val v2Entries = CallNotesCodec.decodeEntries(prefs.getString(PREF_V2, null))
        val legacyRaw = prefs.getString(PREF_LEGACY, null)
        val legacyEntries = CallNotesCodec.decodeLegacyV1(legacyRaw)
        val (merged, migrated) = CallNotesCodec.mergeLegacy(v2Entries, legacyEntries)
        engine.replaceAll(merged)
        if (migrated || !legacyRaw.isNullOrBlank()) {
            prefs.edit()
                .putString(PREF_V2, CallNotesCodec.encodeEntries(merged))
                .remove(PREF_LEGACY)
                .apply()
        }
        loaded = true
    }

    @Synchronized
    fun invalidateCache() {
        loaded = false
        engine.replaceAll(emptyList())
        version++
        for (l in listeners) l()
    }

    private fun persist(c: Context) {
        Sahl.prefs(c).edit()
            .putString(PREF_V2, CallNotesCodec.encodeEntries(engine.snapshot()))
            .apply()
        version++
        for (l in listeners) l()
    }

    /** Exact callLogId match first, then ±120 s normalized-number fallback (with optional backfill). */
    fun get(
        c: Context,
        number: String,
        date: Long,
        callLogId: Long? = null,
        backfill: Boolean = true
    ): String? {
        ensureLoaded(c)
        val (entry, mutated) = engine.findForCall(
            number = number,
            callTimestamp = date,
            callLogId = callLogId,
            backfill = backfill
        )
        if (mutated) persist(c)
        return entry?.text?.takeIf { it.isNotBlank() }
    }

    /** Resolves notes for a batch of targets using 1-to-1 closest-timestamp assignment. */
    fun resolveForTargets(
        c: Context,
        targets: List<CallNoteTarget>,
        backfill: Boolean = false
    ): Map<Int, CallNoteEntry> {
        ensureLoaded(c)
        val (resolved, mutated) = engine.resolveForTargets(targets, backfill = backfill)
        if (mutated) persist(c)
        return resolved
    }

    /** Resolves notes for a Recents list (never bleeds a note across unrelated historical calls). */
    fun resolveForRecents(c: Context, recents: List<Recent>, backfillSingle: Boolean = false): Map<Int, CallNoteEntry> {
        if (recents.isEmpty()) return emptyMap()
        val targets = recents.map { r ->
            CallNoteTarget(
                callLogIds = r.ids,
                number = r.number,
                callTimestamp = r.date,
                allowBackfill = r.ids.size == 1 && !r.optimistic
            )
        }
        return resolveForTargets(c, targets, backfill = backfillSingle)
    }

    fun latestForNumber(c: Context, number: String): String? {
        ensureLoaded(c)
        return engine.latestForNumber(number)
    }

    /** Phone keys of calls whose note contains the text (for searching history). */
    fun numbersMatching(c: Context, q: String): Set<String> {
        ensureLoaded(c)
        return engine.numbersMatching(q)
    }

    fun allKeys(c: Context): Set<String> {
        ensureLoaded(c)
        return engine.allKeys()
    }

    fun set(
        c: Context,
        number: String,
        date: Long,
        text: String,
        callLogId: Long? = null
    ) {
        ensureLoaded(c)
        val changed = engine.upsert(
            number = number,
            callTimestamp = date,
            text = text,
            callLogId = callLogId
        )
        if (changed) persist(c)
    }

    /** Attempts to link an unlinked post-call note to the freshly committed CallLog row on a background thread. */
    fun linkCallLogIdAsync(ctx: Context, number: String, callTimestamp: Long) {
        val app = ctx.applicationContext
        val norm = Norm.phoneKey(number)
        if (norm.isEmpty() || callTimestamp <= 0L) return
        Thread {
            try {
                var bestId: Long? = null
                var bestDelta = Long.MAX_VALUE
                app.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                    null,
                    null,
                    CallLog.Calls.DATE + " DESC"
                )?.use { cur ->
                    var checked = 0
                    while (cur.moveToNext() && checked++ < 25) {
                        val rowNum = cur.getString(1) ?: continue
                        if (Norm.phoneKey(rowNum) != norm) continue
                        val rowDate = cur.getLong(2)
                        val delta = abs(rowDate - callTimestamp)
                        if (delta <= CallNotesCodec.MATCH_WINDOW_MS && delta < bestDelta) {
                            bestDelta = delta
                            bestId = cur.getLong(0)
                        }
                    }
                }
                val id = bestId ?: return@Thread
                ensureLoaded(app)
                if (engine.backfillCallLogId(number, callTimestamp, id)) {
                    persist(app)
                }
            } catch (_: Exception) { }
        }.start()
    }

    /** After an answered call ends: offer to add a note. */
    fun offer(ctx: Context, number: String, callTimestamp: Long = System.currentTimeMillis()) {
        if (number.isBlank() || !Sahl.prefs(ctx).getBoolean("note_prompt", true)) return
        val c = Sahl.wrap(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("notes", c.getString(R.string.call_notes), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(ctx, 900, Intent(ctx, CallDetailActivity::class.java)
            .putExtra("number", number)
            .putExtra("addNote", true)
            .putExtra("callTimestamp", callTimestamp)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val who = Lookup.caller(ctx, number).name ?: number
        val b = SahlNotif.apply(ctx, Notification.Builder(ctx, "notes"))
            .setContentTitle(c.getString(R.string.note_prompt_title, who))
            .setContentText(c.getString(R.string.note_prompt_text))
            .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(15 * 60_000L)
        CallNotificationTimestamp.applyWhen(b, callTimestamp)
        nm.notify(901, b.build())
    }
}

/** Home-screen widget: today's missed calls, tap one to call back. */
class MissedWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) { refresh(ctx) }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, appWidgetId: Int, newOptions: android.os.Bundle?) {
        refresh(ctx)
    }

    companion object {
        private val rows = intArrayOf(R.id.m0, R.id.m1, R.id.m2)
        private val names = intArrayOf(R.id.mn0, R.id.mn1, R.id.mn2)
        private val times = intArrayOf(R.id.mt0, R.id.mt1, R.id.mt2)
        private val calls = intArrayOf(R.id.mc0, R.id.mc1, R.id.mc2)
        private val callLabels = intArrayOf(R.id.mcb0, R.id.mcb1, R.id.mcb2)

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, MissedWidget::class.java))
            if (ids.isEmpty()) return
            Thread {
                val c = Sahl.wrap(ctx)
                val since = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                val missed = try { Data.recents(ctx, 200).filter { it.type == CallLog.Calls.MISSED_TYPE && it.date >= since } } catch (e: Exception) { emptyList() }
                val rv = RemoteViews(ctx.packageName, R.layout.widget_missed)
                val total = missed.sumOf { it.count }
                val piFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                val openRecents = PendingIntent.getActivity(
                    ctx,
                    700,
                    Intent(ctx, MainActivity::class.java)
                        .putExtra("tab", 1)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    piFlags
                )
                rv.setTextViewText(R.id.mtitle, if (total == 0) c.getString(R.string.missed_calls) else c.getString(R.string.missed_today, total))
                rv.setOnClickPendingIntent(R.id.mheader, openRecents)
                rv.setOnClickPendingIntent(R.id.mtitle, openRecents)
                rv.setOnClickPendingIntent(R.id.widget_root, openRecents)

                if (missed.isEmpty()) {
                    rv.setTextViewText(R.id.mempty, c.getString(R.string.no_missed))
                    rv.setViewVisibility(R.id.mempty, View.VISIBLE)
                } else {
                    rv.setViewVisibility(R.id.mempty, View.GONE)
                }

                val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                val callText = c.getString(R.string.call)
                for (i in 0 until 3) {
                    val r = missed.getOrNull(i)
                    if (r == null) {
                        rv.setViewVisibility(rows[i], View.GONE)
                        continue
                    }
                    rv.setViewVisibility(rows[i], View.VISIBLE)
                    rv.setTextViewText(
                        names[i],
                        (Lookup.caller(ctx, r.number).name ?: r.number.ifBlank { c.getString(R.string.private_number) }) +
                            if (r.count > 1) " (${r.count})" else ""
                    )
                    rv.setTextViewText(times[i], java.time.Instant.ofEpochMilli(r.date).atZone(java.time.ZoneId.systemDefault()).format(fmt))
                    rv.setTextViewText(callLabels[i], callText)

                    if (r.number.isNotBlank()) {
                        rv.setViewVisibility(calls[i], View.VISIBLE)
                        val callPi = PendingIntent.getActivity(
                            ctx,
                            710 + i,
                            Intent(ctx, CallActivity::class.java)
                                .putExtra("number", r.number)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            piFlags
                        )
                        val detailPi = PendingIntent.getActivity(
                            ctx,
                            720 + i,
                            Intent(ctx, CallDetailActivity::class.java)
                                .putExtra("number", r.number)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            piFlags
                        )
                        rv.setOnClickPendingIntent(calls[i], callPi)
                        rv.setOnClickPendingIntent(rows[i], detailPi)
                    } else {
                        rv.setViewVisibility(calls[i], View.GONE)
                        rv.setOnClickPendingIntent(rows[i], openRecents)
                    }
                }
                mgr.updateAppWidget(ids, rv)
            }.start()
        }
    }
}
