package com.sahl.phone

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.TelecomManager

/** Decline-with-a-text messages (editable in Settings). */
object QuickReplies {
    fun list(c: Context): List<String> {
        val saved = Sahl.prefs(c).getString("replies", null)
        if (!saved.isNullOrBlank()) return saved.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val w = Sahl.wrap(c)
        return listOf(w.getString(R.string.reply_1), w.getString(R.string.reply_2), w.getString(R.string.reply_3), w.getString(R.string.reply_4))
    }
    fun save(c: Context, items: List<String>) = Sahl.prefs(c).edit().putString("replies", items.joinToString("\n")).apply()
}

/** "Remind me to call back" notifications. */
object Reminders {
    private const val PREF_PENDING = "pending_reminders"

    fun schedule(c: Context, number: String, name: String?, minutes: Int, callTimestampMs: Long = 0L) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val triggerMs = System.currentTimeMillis() + minutes * 60_000L
        if (callTimestampMs > 0L) {
            CallNotificationTimestamp.saveReminderCallTimestamp(c, number, callTimestampMs)
        }
        savePending(c, number, name, triggerMs, callTimestampMs)
        arm(c, am, number, name, triggerMs, callTimestampMs)
    }

    private fun arm(c: Context, am: AlarmManager, number: String, name: String?, triggerMs: Long, callTimestampMs: Long) {
        val i = Intent(c, ReminderReceiver::class.java)
            .putExtra("number", number)
            .putExtra("name", name)
            .putExtra("callTimestamp", callTimestampMs)
        val pi = PendingIntent.getBroadcast(c, number.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
    }

    private fun savePending(c: Context, number: String, name: String?, triggerMs: Long, callTimestampMs: Long) {
        try {
            val prefs = Sahl.prefs(c)
            val arr = try { org.json.JSONArray(prefs.getString(PREF_PENDING, "[]")) } catch (_: Exception) { org.json.JSONArray() }
            val out = org.json.JSONArray()
            val key = Norm.phoneKey(number)
            for (idx in 0 until arr.length()) {
                val o = arr.optJSONObject(idx) ?: continue
                if (Norm.phoneKey(o.optString("n")) != key) out.put(o)
            }
            out.put(org.json.JSONObject().put("n", number).put("nm", name ?: "").put("at", triggerMs).put("ct", callTimestampMs))
            prefs.edit().putString(PREF_PENDING, out.toString()).apply()
        } catch (_: Exception) { }
    }

    internal fun clearPending(c: Context, number: String) {
        try {
            val prefs = Sahl.prefs(c)
            val arr = try { org.json.JSONArray(prefs.getString(PREF_PENDING, "[]")) } catch (_: Exception) { return }
            val out = org.json.JSONArray()
            val key = Norm.phoneKey(number)
            for (idx in 0 until arr.length()) {
                val o = arr.optJSONObject(idx) ?: continue
                if (Norm.phoneKey(o.optString("n")) != key) out.put(o)
            }
            prefs.edit().putString(PREF_PENDING, out.toString()).apply()
        } catch (_: Exception) { }
    }

    fun reschedulePending(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val prefs = Sahl.prefs(c)
        val arr = try { org.json.JSONArray(prefs.getString(PREF_PENDING, "[]")) } catch (_: Exception) { return }
        if (arr.length() == 0) return
        val now = System.currentTimeMillis()
        val kept = org.json.JSONArray()
        for (idx in 0 until arr.length()) {
            val o = arr.optJSONObject(idx) ?: continue
            val number = o.optString("n")
            if (number.isBlank()) continue
            val name = o.optString("nm").ifBlank { null }
            val at = o.optLong("at", 0L)
            val ct = o.optLong("ct", 0L)
            val targetAt = if (at > now) at else now + 30_000L
            kept.put(o.put("at", targetAt))
            arm(c, am, number, name, targetAt, ct)
        }
        prefs.edit().putString(PREF_PENDING, kept.toString()).apply()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val number = intent.getStringExtra("number") ?: return
        Reminders.clearPending(ctx, number)
        val name = intent.getStringExtra("name")
        val callTimestampMs = CallNotificationTimestamp.consumeReminderCallTimestamp(
            ctx,
            number,
            intent.getLongExtra("callTimestamp", 0L),
        )
        val c = Sahl.wrap(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(Sahl.chimeChannel(ctx, "reminders_chime", c.getString(R.string.reminders)))
        val call = PendingIntent.getActivity(ctx, number.hashCode(),
            Intent(ctx, CallActivity::class.java).putExtra("number", number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val who = name?.takeIf { it.isNotBlank() } ?: number
        val title = c.getString(R.string.call_back_title, who)
        val subtitle = c.getString(R.string.call_back_text)
        val badge = if (callTimestampMs > 0L) {
            c.getString(R.string.notif_badge_time, c.getString(R.string.call_back), CallNotificationTimestamp.format(ctx, callTimestampMs))
        } else {
            c.getString(R.string.call_back)
        }
        val b = SahlNotif.apply(ctx, Notification.Builder(ctx, "reminders_chime"))
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(call).setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, c.getString(R.string.call), call).build())
        CallNotificationTimestamp.applyWhen(b, callTimestampMs)
        SahlNotifCard.apply(
            ctx = ctx,
            builder = b,
            tone = SahlNotifCard.Tone.REMINDER,
            badge = badge,
            headline = who,
            subtitle = subtitle,
            meta = number.takeIf { it != who },
            whenMs = callTimestampMs,
        )
        nm.notify(20_000 + (number.hashCode() and 0xffff), b.build())
    }
}

/** Silence ringing during prayer time, using prayer times from Sahl Adhan (Sahl Union). */
object PrayerSilence {
    /** The call that was silenced for prayer (shown on the call screen). */
    var silenced: android.telecom.Call? = null
    @Volatile private var cachedTimes: List<Long> = emptyList()
    @Volatile private var cachedAt = 0L
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun enabled(c: Context) = Sahl.prefs(c).getBoolean("prayer_silence", false)
    fun minutes(c: Context) = Sahl.prefs(c).getInt("prayer_minutes", 20)
    fun allowFavorites(c: Context) = Sahl.prefs(c).getBoolean("prayer_allow_fav", true)
    fun autoReply(c: Context) = Sahl.prefs(c).getBoolean("prayer_auto_reply", false)

    fun refreshAsync(c: Context) {
        val app = c.applicationContext
        io.execute {
            val times = prayerTimes(app)
            if (times.isNotEmpty()) {
                cachedTimes = times
                cachedAt = System.currentTimeMillis()
            }
        }
    }

    /** True if Sahl Adhan is installed and answering. */
    fun available(c: Context) = prayerTimes(c).isNotEmpty()

    /** Prayer times (epoch ms) for today and tomorrow from Sahl Adhan. */
    fun prayerTimes(c: Context): List<Long> {
        val out = ArrayList<Long>()
        try {
            c.contentResolver.query(Uri.parse(Sahl.ADHAN_UNION + "/prayers"), null, null, null, null)?.use {
                val col = it.getColumnIndex("time")
                while (it.moveToNext()) if (col >= 0) out.add(it.getLong(col))
            }
        } catch (e: Exception) { }
        return out
    }

    /** Is "now" inside a prayer window (adhan time .. + minutes)? Uses cached prayer times without blocking the main thread. */
    fun inPrayer(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled(c)) return false
        if (now - cachedAt > 30 * 60_000L) refreshAsync(c)
        val win = minutes(c) * 60_000L
        return cachedTimes.any { now >= it && now < it + win }
    }

    /** Called when a call starts ringing. Returns true if it was silenced. */
    @android.annotation.SuppressLint("MissingPermission")
    fun onRinging(c: Context, call: android.telecom.Call): Boolean {
        if (!inPrayer(c)) return false
        val app = c.applicationContext
        val num = call.number()
        if (allowFavorites(app) && num.isNotBlank()) {
            // Check starred status off the main thread so Telecom callbacks never block.
            io.execute {
                val isFav = try { Facts.of(app, num).starred } catch (_: Exception) { false }
                if (!isFav && call.st() == android.telecom.Call.STATE_RINGING) {
                    applySilence(app, call, num)
                }
            }
            return true
        }
        applySilence(app, call, num)
        return true
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun applySilence(c: Context, call: android.telecom.Call, num: String) {
        val tm = c.getSystemService(TelecomManager::class.java)
        try { tm?.silenceRinger() } catch (_: SecurityException) { }
        // Ringing can start a moment later — silence once more
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try { tm?.silenceRinger() } catch (_: SecurityException) { }
        }, 700)
        silenced = call
        if (autoReply(c) && num.isNotBlank()) {
            val callTs = call.details?.creationTimeMillis?.takeIf { it > 0L } ?: System.currentTimeMillis()
            val replyText = Sahl.wrap(c).getString(R.string.praying_reply)
            val delayMin = minutes(c) + 5
            try { call.reject(true, replyText) } catch (_: Exception) { }
            io.execute {
                val name = Lookup.caller(c, num).name
                Reminders.schedule(c, num, name, delayMin, callTs)
            }
        }
    }
}
