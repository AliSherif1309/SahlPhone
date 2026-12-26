package com.sahl.phone

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CallLog
import android.widget.Toast
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject

/** A family or kin contact tracked for gentle Silat al-Rahim reminders. */
data class KinContact(
    val contactId: Long,
    val name: String,
    val number: String,
    val numbers: List<String> = listOf(number),
    val lastRemindedAtMs: Long = 0L,
    val snoozedUntilMs: Long = 0L,
    val addedAtMs: Long = 0L,
) {
    fun allNumbers(): List<String> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<String>(numbers.size + 1)
        fun addIfNew(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return
            val key = Norm.phoneKey(trimmed).ifEmpty { trimmed }
            if (seen.add(key)) out.add(trimmed)
        }
        addIfNew(number)
        for (n in numbers) addIfNew(n)
        return out
    }

    fun matchesIdentity(otherContactId: Long, otherNumber: String): Boolean {
        if (contactId > 0L && otherContactId > 0L) return contactId == otherContactId
        val a = Norm.phoneKey(number)
        val b = Norm.phoneKey(otherNumber)
        return a.isNotEmpty() && a == b
    }
}

/** Lightweight call-log entry used by pure-JVM Silat al-Rahim evaluation and tests. */
data class AnsweredCallRecord(
    val number: String,
    val type: Int,
    val dateMs: Long,
    val durationSec: Long,
)

/** Evaluation result for a single tracked kin contact. */
data class KinEvaluation(
    val kin: KinContact,
    val lastAnsweredCallMs: Long?,
    val daysSinceLastCall: Int?,
    val isOverdue: Boolean,
    val suppressedByCooldown: Boolean,
    val snoozedPending: Boolean,
    val eligibleForReminder: Boolean,
)

/** Pure JSON codec for [KinContact] lists. */
object SilatAlRahimCodec {
    fun encode(list: List<KinContact>): String {
        val arr = JSONArray()
        for (kin in list) {
            val numsArr = JSONArray()
            for (n in kin.allNumbers()) numsArr.put(n)
            arr.put(
                JSONObject().apply {
                    put("id", kin.contactId)
                    put("name", kin.name)
                    put("number", kin.number)
                    put("numbers", numsArr)
                    put("lastRemindedAtMs", kin.lastRemindedAtMs)
                    put("snoozedUntilMs", kin.snoozedUntilMs)
                    put("addedAtMs", kin.addedAtMs)
                }
            )
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<KinContact> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<KinContact>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val number = o.optString("number").trim()
                if (number.isEmpty()) continue
                val name = o.optString("name").trim().ifEmpty { number }
                val id = o.optLong("id", 0L)
                val nums = ArrayList<String>()
                val numsArr = o.optJSONArray("numbers")
                if (numsArr != null) {
                    for (j in 0 until numsArr.length()) {
                        val n = numsArr.optString(j).trim()
                        if (n.isNotEmpty()) nums.add(n)
                    }
                }
                if (nums.isEmpty()) nums.add(number)
                out.add(
                    KinContact(
                        contactId = id,
                        name = name,
                        number = number,
                        numbers = nums,
                        lastRemindedAtMs = o.optLong("lastRemindedAtMs", 0L).coerceAtLeast(0L),
                        snoozedUntilMs = o.optLong("snoozedUntilMs", 0L).coerceAtLeast(0L),
                        addedAtMs = o.optLong("addedAtMs", 0L).coerceAtLeast(0L),
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * Pure-JVM Silat al-Rahim policy engine:
 * - Overdue calculation from most recent answered incoming/outgoing call (DURATION > 0)
 * - Answered-call reset
 * - 3-day anti-nag cooldown + explicit "Remind tomorrow" snooze
 * - Calm daily 17:00 local-time scheduling math
 * - EN/AR notification and settings copy formatting
 */
object SilatAlRahimPolicy {
    const val DAY_MS = 86_400_000L
    const val COOLDOWN_DAYS = 3
    const val COOLDOWN_MS = COOLDOWN_DAYS * DAY_MS
    const val DEFAULT_CADENCE_DAYS = 7
    val CADENCE_OPTIONS = intArrayOf(3, 7, 14, 30)

    const val TYPE_INCOMING = 1 // CallLog.Calls.INCOMING_TYPE
    const val TYPE_OUTGOING = 2 // CallLog.Calls.OUTGOING_TYPE

    const val DAILY_CHECK_HOUR = 17
    const val DAILY_CHECK_MINUTE = 0

    fun sanitizeCadenceDays(days: Int): Int =
        if (days in CADENCE_OPTIONS) days else DEFAULT_CADENCE_DAYS

    /** Only answered incoming or outgoing calls (DURATION > 0) count as reaching kin. */
    fun isAnsweredCall(type: Int, durationSec: Long): Boolean =
        durationSec > 0L && (type == TYPE_INCOMING || type == TYPE_OUTGOING)

    /** Indexes the latest answered call timestamp (epoch ms) by normalized phone key. */
    fun indexLatestAnsweredCalls(records: Iterable<AnsweredCallRecord>): Map<String, Long> {
        val latest = HashMap<String, Long>()
        for (rec in records) {
            if (!isAnsweredCall(rec.type, rec.durationSec) || rec.dateMs <= 0L) continue
            val key = Norm.phoneKey(rec.number)
            if (key.isEmpty()) continue
            val prev = latest[key]
            if (prev == null || rec.dateMs > prev) {
                latest[key] = rec.dateMs
            }
        }
        return latest
    }

    /** Finds the most recent answered call timestamp across all numbers of [kin]. */
    fun latestAnsweredCallForKin(kin: KinContact, latestAnsweredByKey: Map<String, Long>): Long? {
        if (latestAnsweredByKey.isEmpty()) return null
        var best: Long? = null
        for (raw in kin.allNumbers()) {
            val key = Norm.phoneKey(raw)
            if (key.isEmpty()) continue
            val ts = latestAnsweredByKey[key] ?: continue
            if (ts > 0L && (best == null || ts > best)) {
                best = ts
            }
        }
        return best
    }

    fun daysSince(timestampMs: Long, nowMs: Long): Int =
        ((nowMs - timestampMs).coerceAtLeast(0L) / DAY_MS).toInt()

    fun evaluateKin(
        kin: KinContact,
        latestAnsweredByKey: Map<String, Long>,
        cadenceDays: Int,
        nowMs: Long,
    ): KinEvaluation {
        val cadence = sanitizeCadenceDays(cadenceDays)
        val lastCallMs = latestAnsweredCallForKin(kin, latestAnsweredByKey)
        val daysSinceCall = lastCallMs?.let { daysSince(it, nowMs) }
        val isOverdue = when {
            daysSinceCall != null -> daysSinceCall >= cadence
            kin.addedAtMs > 0L -> daysSince(kin.addedAtMs, nowMs) >= cadence
            else -> false
        }

        if (!isOverdue) {
            return KinEvaluation(
                kin = kin,
                lastAnsweredCallMs = lastCallMs,
                daysSinceLastCall = daysSinceCall,
                isOverdue = false,
                suppressedByCooldown = false,
                snoozedPending = false,
                eligibleForReminder = false,
            )
        }

        if (kin.snoozedUntilMs > 0L) {
            return if (nowMs < kin.snoozedUntilMs) {
                KinEvaluation(
                    kin = kin,
                    lastAnsweredCallMs = lastCallMs,
                    daysSinceLastCall = daysSinceCall,
                    isOverdue = true,
                    suppressedByCooldown = false,
                    snoozedPending = true,
                    eligibleForReminder = false,
                )
            } else {
                KinEvaluation(
                    kin = kin,
                    lastAnsweredCallMs = lastCallMs,
                    daysSinceLastCall = daysSinceCall,
                    isOverdue = true,
                    suppressedByCooldown = false,
                    snoozedPending = false,
                    eligibleForReminder = true,
                )
            }
        }

        val inCooldown = kin.lastRemindedAtMs > 0L && (nowMs - kin.lastRemindedAtMs) < COOLDOWN_MS
        return KinEvaluation(
            kin = kin,
            lastAnsweredCallMs = lastCallMs,
            daysSinceLastCall = daysSinceCall,
            isOverdue = true,
            suppressedByCooldown = inCooldown,
            snoozedPending = false,
            eligibleForReminder = !inCooldown,
        )
    }

    /**
     * Picks at most ONE calm reminder candidate (most overdue eligible kin).
     * Returns null when disabled, empty, or all overdue kin are in 3-day cooldown / snoozed.
     */
    fun pickSingleReminderCandidate(
        kinList: List<KinContact>,
        latestAnsweredByKey: Map<String, Long>,
        cadenceDays: Int,
        nowMs: Long,
        gentleRemembranceEnabled: Boolean,
    ): KinEvaluation? {
        if (!gentleRemembranceEnabled || kinList.isEmpty()) return null
        val eligible = kinList
            .map { evaluateKin(it, latestAnsweredByKey, cadenceDays, nowMs) }
            .filter { it.eligibleForReminder }
        if (eligible.isEmpty()) return null
        return eligible.maxWith(
            compareBy<KinEvaluation>(
                { it.daysSinceLastCall != null },
                { it.daysSinceLastCall ?: daysSince(it.kin.addedAtMs, nowMs) },
                { -it.kin.lastRemindedAtMs }
            )
        )
    }

    fun applyReminded(kinList: List<KinContact>, target: KinContact, nowMs: Long): List<KinContact> =
        kinList.map { item ->
            if (item.matchesIdentity(target.contactId, target.number)) {
                item.copy(lastRemindedAtMs = nowMs, snoozedUntilMs = 0L)
            } else {
                item
            }
        }

    fun applySnoozeForTomorrow(
        kinList: List<KinContact>,
        contactId: Long,
        number: String,
        snoozedUntilMs: Long,
    ): List<KinContact> = kinList.map { item ->
        if (item.matchesIdentity(contactId, number)) {
            item.copy(snoozedUntilMs = snoozedUntilMs)
        } else {
            item
        }
    }

    /** Clears stale snoozes once an answered call resets a kin contact out of overdue state. */
    fun clearResolvedSnoozes(
        kinList: List<KinContact>,
        latestAnsweredByKey: Map<String, Long>,
        cadenceDays: Int,
        nowMs: Long,
    ): Pair<List<KinContact>, Boolean> {
        var changed = false
        val updated = kinList.map { item ->
            if (item.snoozedUntilMs > 0L) {
                val eval = evaluateKin(item, latestAnsweredByKey, cadenceDays, nowMs)
                if (!eval.isOverdue) {
                    changed = true
                    item.copy(snoozedUntilMs = 0L)
                } else {
                    item
                }
            } else {
                item
            }
        }
        return updated to changed
    }

    /** Next 17:00 local time strictly after [now]. */
    fun nextAfternoonTriggerMillis(now: ZonedDateTime): Long {
        val todayAtCheck = now
            .withHour(DAILY_CHECK_HOUR)
            .withMinute(DAILY_CHECK_MINUTE)
            .withSecond(0)
            .withNano(0)
        val target = if (todayAtCheck.isAfter(now)) todayAtCheck else todayAtCheck.plusDays(1)
        return target.toInstant().toEpochMilli()
    }

    /** Tomorrow at 17:00 local time (for explicit "Remind tomorrow" action). */
    fun tomorrowAfternoonTriggerMillis(now: ZonedDateTime): Long =
        now.plusDays(1)
            .withHour(DAILY_CHECK_HOUR)
            .withMinute(DAILY_CHECK_MINUTE)
            .withSecond(0)
            .withNano(0)
            .toInstant()
            .toEpochMilli()

    /**
     * Formats the calm notification message in AR or EN:
     * - AR: `صلة الرحم · مرّ X أيام على آخر مكالمة مع <الاسم>`
     * - EN: `Silat al-Rahim · X days since your last call with <Name>`
     */
    fun formatNotificationLine(kinName: String, daysSinceLastCall: Int?, arabic: Boolean): String {
        val cleanName = kinName.trim()
        if (daysSinceLastCall == null) {
            return if (arabic) {
                "صلة الرحم · حان وقت التواصل مع $cleanName"
            } else {
                "Silat al-Rahim · Time to check in with $cleanName"
            }
        }
        val days = daysSinceLastCall.coerceAtLeast(1)
        return if (arabic) {
            when {
                days == 1 -> "صلة الرحم · مرّ يوم واحد على آخر مكالمة مع $cleanName"
                days == 2 -> "صلة الرحم · مرّ يومان على آخر مكالمة مع $cleanName"
                days in 3..10 -> "صلة الرحم · مرّ $days أيام على آخر مكالمة مع $cleanName"
                else -> "صلة الرحم · مرّ $days يومًا على آخر مكالمة مع $cleanName"
            }
        } else {
            if (days == 1) {
                "Silat al-Rahim · 1 day since your last call with $cleanName"
            } else {
                "Silat al-Rahim · $days days since your last call with $cleanName"
            }
        }
    }

    /** Formats the compact Settings list subtitle ("Last called X days ago"). */
    fun formatLastCalledLabel(daysSinceLastCall: Int?, arabic: Boolean): String {
        if (daysSinceLastCall == null) {
            return if (arabic) "لا توجد مكالمات مُجابة بعد" else "No answered calls yet"
        }
        val days = daysSinceLastCall.coerceAtLeast(0)
        return if (arabic) {
            when {
                days == 0 -> "آخر مكالمة اليوم"
                days == 1 -> "آخر مكالمة منذ يوم واحد"
                days == 2 -> "آخر مكالمة منذ يومين"
                days in 3..10 -> "آخر مكالمة منذ $days أيام"
                else -> "آخر مكالمة منذ $days يومًا"
            }
        } else {
            when (days) {
                0 -> "Last called today"
                1 -> "Last called 1 day ago"
                else -> "Last called $days days ago"
            }
        }
    }
}

/** SharedPreferences-backed store for Gentle Remembrance & Silat al-Rahim settings. */
object SilatAlRahimStore {
    const val PREF_GENTLE_REMEMBRANCE = "gentle_remembrance_enabled"
    const val PREF_CADENCE_DAYS = "silat_al_rahim_cadence_days"
    const val PREF_KIN_JSON = "silat_al_rahim_kin_json"

    fun isGentleRemembranceEnabled(ctx: Context): Boolean =
        Sahl.prefs(ctx).getBoolean(PREF_GENTLE_REMEMBRANCE, true)

    fun setGentleRemembranceEnabled(ctx: Context, enabled: Boolean) {
        Sahl.prefs(ctx).edit().putBoolean(PREF_GENTLE_REMEMBRANCE, enabled).apply()
        SilatAlRahimScheduler.syncSchedule(ctx)
    }

    fun cadenceDays(ctx: Context): Int =
        SilatAlRahimPolicy.sanitizeCadenceDays(
            Sahl.prefs(ctx).getInt(PREF_CADENCE_DAYS, SilatAlRahimPolicy.DEFAULT_CADENCE_DAYS)
        )

    fun setCadenceDays(ctx: Context, days: Int) {
        val safe = SilatAlRahimPolicy.sanitizeCadenceDays(days)
        Sahl.prefs(ctx).edit().putInt(PREF_CADENCE_DAYS, safe).apply()
        SilatAlRahimScheduler.syncSchedule(ctx)
    }

    fun loadKin(ctx: Context): List<KinContact> =
        SilatAlRahimCodec.decode(Sahl.prefs(ctx).getString(PREF_KIN_JSON, null))

    fun saveKin(ctx: Context, list: List<KinContact>) {
        Sahl.prefs(ctx).edit().putString(PREF_KIN_JSON, SilatAlRahimCodec.encode(list)).apply()
        SilatAlRahimScheduler.syncSchedule(ctx)
    }

    fun markReminded(ctx: Context, target: KinContact, nowMs: Long = System.currentTimeMillis()) {
        val updated = SilatAlRahimPolicy.applyReminded(loadKin(ctx), target, nowMs)
        Sahl.prefs(ctx).edit().putString(PREF_KIN_JSON, SilatAlRahimCodec.encode(updated)).apply()
    }

    fun snoozeForTomorrow(ctx: Context, contactId: Long, number: String, snoozedUntilMs: Long) {
        val updated = SilatAlRahimPolicy.applySnoozeForTomorrow(loadKin(ctx), contactId, number, snoozedUntilMs)
        Sahl.prefs(ctx).edit().putString(PREF_KIN_JSON, SilatAlRahimCodec.encode(updated)).apply()
        SilatAlRahimScheduler.syncSchedule(ctx)
    }
}

/** Reads CallLog.Calls for answered incoming/outgoing calls (DURATION > 0). */
object SilatAlRahimCallLog {
    fun loadLatestAnsweredByPhoneKey(ctx: Context): Map<String, Long> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return emptyMap()
        }
        val latest = HashMap<String, Long>()
        try {
            val selection = "${CallLog.Calls.DURATION} > 0 AND (${CallLog.Calls.TYPE} = ${CallLog.Calls.INCOMING_TYPE} OR ${CallLog.Calls.TYPE} = ${CallLog.Calls.OUTGOING_TYPE})"
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                selection,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cur ->
                val numIdx = cur.getColumnIndex(CallLog.Calls.NUMBER)
                val typeIdx = cur.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cur.getColumnIndex(CallLog.Calls.DATE)
                val durIdx = cur.getColumnIndex(CallLog.Calls.DURATION)
                if (numIdx >= 0 && typeIdx >= 0 && dateIdx >= 0 && durIdx >= 0) {
                    while (cur.moveToNext()) {
                        val number = cur.getString(numIdx) ?: continue
                        val type = cur.getInt(typeIdx)
                        val date = cur.getLong(dateIdx)
                        val dur = cur.getLong(durIdx)
                        if (!SilatAlRahimPolicy.isAnsweredCall(type, dur) || date <= 0L) continue
                        val key = Norm.phoneKey(number)
                        if (key.isEmpty()) continue
                        val prev = latest[key]
                        if (prev == null || date > prev) {
                            latest[key] = date
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            return emptyMap()
        } catch (_: Exception) {
        }
        return latest
    }
}

/** Pure platform AlarmManager scheduler for the calm daily 17:00 local-time check. */
object SilatAlRahimScheduler {
    const val ACTION_DAILY_CHECK = "com.sahl.phone.action.SILAT_DAILY_CHECK"
    const val ACTION_REMIND_TOMORROW = "com.sahl.phone.action.SILAT_REMIND_TOMORROW"
    const val EXTRA_CONTACT_ID = "contact_id"
    const val EXTRA_NUMBER = "number"
    const val REQ_DAILY_CHECK = 870
    const val NOTIF_ID = 871
    const val CHANNEL_ID = "silat_al_rahim"

    private fun dailyCheckIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, SilatAlRahimReceiver::class.java).setAction(ACTION_DAILY_CHECK)
        return PendingIntent.getBroadcast(
            ctx,
            REQ_DAILY_CHECK,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** Arms or cancels the calm daily 17:00 check based on current settings and selected kin. */
    fun syncSchedule(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = dailyCheckIntent(ctx)
        val active = SilatAlRahimStore.isGentleRemembranceEnabled(ctx) &&
            SilatAlRahimStore.loadKin(ctx).isNotEmpty()
        if (!active) {
            try {
                am.cancel(pi)
            } catch (_: Exception) {
            }
            return
        }
        val triggerMs = SilatAlRahimPolicy.nextAfternoonTriggerMillis(now)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        } catch (_: SecurityException) {
            try {
                am.set(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            } catch (_: Exception) {
            }
        } catch (_: Exception) {
        }
    }
}

/** Runs the daily Silat al-Rahim check and posts at most ONE calm SahlNotif-styled notification. */
object SilatAlRahimNotifier {
    fun runDailyCheck(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        SilatAlRahimScheduler.syncSchedule(ctx)
        if (!SilatAlRahimStore.isGentleRemembranceEnabled(ctx)) return
        val kinList = SilatAlRahimStore.loadKin(ctx)
        if (kinList.isEmpty()) return

        val cadenceDays = SilatAlRahimStore.cadenceDays(ctx)
        val latestAnswered = SilatAlRahimCallLog.loadLatestAnsweredByPhoneKey(ctx)

        val (cleanedList, snoozesCleared) = SilatAlRahimPolicy.clearResolvedSnoozes(
            kinList = kinList,
            latestAnsweredByKey = latestAnswered,
            cadenceDays = cadenceDays,
            nowMs = nowMs,
        )
        if (snoozesCleared) {
            Sahl.prefs(ctx).edit()
                .putString(SilatAlRahimStore.PREF_KIN_JSON, SilatAlRahimCodec.encode(cleanedList))
                .apply()
        }

        val candidate = SilatAlRahimPolicy.pickSingleReminderCandidate(
            kinList = cleanedList,
            latestAnsweredByKey = latestAnswered,
            cadenceDays = cadenceDays,
            nowMs = nowMs,
            gentleRemembranceEnabled = true,
        ) ?: return

        if (postNotification(ctx, candidate, nowMs)) {
            SilatAlRahimStore.markReminded(ctx, candidate.kin, nowMs)
        }
    }

    private fun postNotification(ctx: Context, candidate: KinEvaluation, nowMs: Long): Boolean {
        val c = Sahl.wrap(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        nm.createNotificationChannel(
            Sahl.chimeChannel(
                ctx,
                SilatAlRahimScheduler.CHANNEL_ID,
                c.getString(R.string.silat_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        val ar = c.resources.configuration.locales[0].language == "ar"
        val kin = candidate.kin
        val badge = c.getString(R.string.silat_al_rahim)
        val line = SilatAlRahimPolicy.formatNotificationLine(kin.name, candidate.daysSinceLastCall, ar)

        val openDetailPi = PendingIntent.getActivity(
            ctx,
            SilatAlRahimScheduler.NOTIF_ID,
            Intent(ctx, CallDetailActivity::class.java)
                .putExtra("number", kin.number)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val callNowPi = PendingIntent.getActivity(
            ctx,
            SilatAlRahimScheduler.NOTIF_ID + 1,
            Intent(ctx, CallActivity::class.java)
                .putExtra("number", kin.number)
                .putExtra("cancel_notif_id", SilatAlRahimScheduler.NOTIF_ID)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val remindTomorrowPi = PendingIntent.getBroadcast(
            ctx,
            SilatAlRahimScheduler.NOTIF_ID + 2,
            Intent(ctx, SilatAlRahimReceiver::class.java)
                .setAction(SilatAlRahimScheduler.ACTION_REMIND_TOMORROW)
                .putExtra(SilatAlRahimScheduler.EXTRA_CONTACT_ID, kin.contactId)
                .putExtra(SilatAlRahimScheduler.EXTRA_NUMBER, kin.number),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun buildNotif(decorated: Boolean): Notification {
            val b = SahlNotif.apply(ctx, Notification.Builder(ctx, SilatAlRahimScheduler.CHANNEL_ID))
                .setContentTitle(kin.name)
                .setContentText(line)
                .setContentIntent(openDetailPi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .addAction(Notification.Action.Builder(null, c.getString(R.string.silat_call_now), callNowPi).build())
                .addAction(
                    Notification.Action.Builder(null, c.getString(R.string.silat_remind_tomorrow), remindTomorrowPi).build()
                )
            if (decorated) {
                SahlNotifCard.apply(
                    ctx = ctx,
                    builder = b,
                    tone = SahlNotifCard.Tone.REMINDER,
                    badge = badge,
                    headline = kin.name,
                    subtitle = line,
                    meta = kin.number.takeIf { it != kin.name },
                    whenMs = nowMs,
                )
            } else {
                CallNotificationTimestamp.applyWhen(b, nowMs)
            }
            return b.build()
        }

        val posted = runCatching { nm.notify(SilatAlRahimScheduler.NOTIF_ID, buildNotif(true)) }
        if (posted.isSuccess) return true
        return runCatching { nm.notify(SilatAlRahimScheduler.NOTIF_ID, buildNotif(false)) }.isSuccess
    }
}

/** Handles the daily 17:00 Silat al-Rahim check and the "Remind tomorrow" action pill. */
class SilatAlRahimReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            SilatAlRahimScheduler.ACTION_REMIND_TOMORROW -> {
                ctx.getSystemService(NotificationManager::class.java)?.cancel(SilatAlRahimScheduler.NOTIF_ID)
                val contactId = intent.getLongExtra(SilatAlRahimScheduler.EXTRA_CONTACT_ID, 0L)
                val number = intent.getStringExtra(SilatAlRahimScheduler.EXTRA_NUMBER).orEmpty()
                if (contactId > 0L || number.isNotBlank()) {
                    val tomorrowTrigger = SilatAlRahimPolicy.tomorrowAfternoonTriggerMillis(ZonedDateTime.now())
                    // 5-minute margin so tomorrow's 17:00 alarm evaluates this snooze as due.
                    SilatAlRahimStore.snoozeForTomorrow(ctx, contactId, number, tomorrowTrigger - 5 * 60_000L)
                }
                Toast.makeText(
                    ctx,
                    Sahl.wrap(ctx).getString(R.string.silat_remind_tomorrow_toast),
                    Toast.LENGTH_SHORT
                ).show()
            }
            else -> {
                val pending = goAsync()
                Thread {
                    try {
                        SilatAlRahimNotifier.runDailyCheck(ctx.applicationContext)
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
        }
    }
}

/** Reschedules the calm daily 17:00 Silat al-Rahim check after device reboot, update, or clock change. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            val app = ctx.applicationContext
            SilatAlRahimScheduler.syncSchedule(app)
            WeeklySummary.schedule(app)
            Reminders.reschedulePending(app)
            PrayerMissed.rescheduleIfPending(app)
        }
    }
}
