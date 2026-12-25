package com.sahl.phone

import android.app.Notification
import android.content.Context
import android.provider.CallLog
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MissedCallLogRecord(
    val number: String,
    val dateMs: Long,
    val isUnread: Boolean,
)

data class CallNotifSpec(
    val badge: String,
    val whenMs: Long,
)

/**
 * Resolves and formats real call timestamps for all Sahl Phone notifications
 * (Missed Call, No Answer / Busy, Call Back Reminders, Prayer Missed, Post-Call).
 *
 * Ensures reboot/restart re-posts and delayed reminders always display the actual
 * call timestamp rather than the notification post time.
 */
object CallNotificationTimestamp {
    internal const val PREF_LAST_MISSED_TS = "last_missed_call_ts"
    private const val PREF_REMINDER_TS_PREFIX = "reminder_call_ts_"

    private val EN_MONTHS = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    private val AR_MONTHS = arrayOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )

    private val TIME_24H = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val TIME_12H_EN = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val TIME_12H_NUM = DateTimeFormatter.ofPattern("h:mm", Locale.US)

    fun isArabic(ctx: Context): Boolean {
        val locale = Sahl.wrap(ctx).resources.configuration.locales[0]
        return locale?.language == "ar"
    }

    fun format(
        ctx: Context,
        callTimestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val c = Sahl.wrap(ctx)
        val arabic = isArabic(ctx)
        val is24Hour = try {
            DateFormat.is24HourFormat(ctx)
        } catch (_: Exception) {
            true
        }
        return format(
            callTimestampMs = callTimestampMs,
            nowMs = nowMs,
            is24Hour = is24Hour,
            arabic = arabic,
            yesterdayLabel = c.getString(R.string.yesterday),
            zone = zone,
        )
    }

    /**
     * Pure JVM-testable timestamp formatter:
     * - Same day (today): time only (e.g. `21:15`, `9:15 PM`, `9:15 م`)
     * - Yesterday: `Yesterday 21:15` / `أمس 21:15`
     * - Older than yesterday: `Dec 23, 21:15` / `23 ديسمبر 21:15`
     */
    fun format(
        callTimestampMs: Long,
        nowMs: Long,
        is24Hour: Boolean,
        arabic: Boolean,
        yesterdayLabel: String = if (arabic) "أمس" else "Yesterday",
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val callZdt = Instant.ofEpochMilli(callTimestampMs).atZone(zone)
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val callDate: LocalDate = callZdt.toLocalDate()
        val today: LocalDate = nowZdt.toLocalDate()

        val timeStr = formatTimeOnly(callZdt, is24Hour, arabic)
        return when {
            callDate == today -> timeStr
            callDate == today.minusDays(1) -> "$yesterdayLabel $timeStr"
            arabic -> {
                val month = AR_MONTHS[callDate.monthValue - 1]
                if (callDate.year == today.year) {
                    "${callDate.dayOfMonth} $month $timeStr"
                } else {
                    "${callDate.dayOfMonth} $month ${callDate.year} $timeStr"
                }
            }
            else -> {
                val month = EN_MONTHS[callDate.monthValue - 1]
                if (callDate.year == today.year) {
                    "$month ${callDate.dayOfMonth}, $timeStr"
                } else {
                    "$month ${callDate.dayOfMonth}, ${callDate.year}, $timeStr"
                }
            }
        }
    }

    private fun formatTimeOnly(
        zdt: java.time.ZonedDateTime,
        is24Hour: Boolean,
        arabic: Boolean,
    ): String {
        if (is24Hour) return zdt.format(TIME_24H)
        if (!arabic) return zdt.format(TIME_12H_EN)
        val meridiem = if (zdt.hour < 12) "ص" else "م"
        return "${zdt.format(TIME_12H_NUM)} $meridiem"
    }

    /**
     * Resolves the real missed-call timestamp from CallLog records, prioritizing:
     * 1. Most recent unread missed call matching [targetNumber]
     * 2. Most recent missed call matching [targetNumber]
     * 3. Most recent unread missed call overall (e.g. grouped multi-caller)
     * 4. Most recent missed call overall
     * 5. Persisted missed-call timestamp (survives early boot / locked CallLog)
     * 6. [fallbackNowMs] only when no real timestamp exists anywhere
     */
    fun resolveMissedTimestamp(
        records: List<MissedCallLogRecord>,
        targetNumber: String?,
        persistedTimestampMs: Long = 0L,
        fallbackNowMs: Long,
    ): Long {
        val valid = records.filter { it.dateMs > 0L }
        val targetKey = targetNumber?.takeIf { it.isNotBlank() }?.let { Norm.phoneKey(it) }.orEmpty()

        if (targetKey.isNotEmpty()) {
            val unreadMatch = valid
                .filter { it.isUnread && Norm.phoneKey(it.number) == targetKey }
                .maxOfOrNull { it.dateMs }
            if (unreadMatch != null) return unreadMatch

            val anyMatch = valid
                .filter { Norm.phoneKey(it.number) == targetKey }
                .maxOfOrNull { it.dateMs }
            if (anyMatch != null) return anyMatch
        }

        val unreadAny = valid.filter { it.isUnread }.maxOfOrNull { it.dateMs }
        if (unreadAny != null) return unreadAny

        val latestAny = valid.maxOfOrNull { it.dateMs }
        if (latestAny != null) return latestAny

        if (persistedTimestampMs > 0L) return persistedTimestampMs
        return fallbackNowMs
    }

    /**
     * Queries the device CallLog for the real timestamp of the latest missed call,
     * with SharedPreferences persistence fallback for boot/restart restoration.
     */
    fun queryMissedCallTimestamp(
        ctx: Context,
        number: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val records = ArrayList<MissedCallLogRecord>()
        try {
            val projection = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.DATE,
                CallLog.Calls.NEW,
                CallLog.Calls.IS_READ,
            )
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                "${CallLog.Calls.TYPE} = ?",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
                "${CallLog.Calls.DATE} DESC",
            )?.use { cur ->
                var scanned = 0
                while (cur.moveToNext() && scanned++ < 50) {
                    val recNum = cur.getString(0) ?: ""
                    val dateMs = cur.getLong(1)
                    val isNew = if (cur.isNull(2)) 0 else cur.getInt(2)
                    val isRead = if (cur.isNull(3)) 0 else cur.getInt(3)
                    if (dateMs > 0L) {
                        records.add(
                            MissedCallLogRecord(
                                number = recNum,
                                dateMs = dateMs,
                                isUnread = (isNew == 1 || isRead == 0),
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to persisted timestamp if CallLog is unavailable or locked during boot.
        }

        val prefs = try { Sahl.prefs(ctx) } catch (_: Exception) { null }
        val persisted = prefs?.getLong(PREF_LAST_MISSED_TS, 0L) ?: 0L
        val resolved = resolveMissedTimestamp(
            records = records,
            targetNumber = number,
            persistedTimestampMs = persisted,
            fallbackNowMs = nowMs,
        )
        if (resolved > 0L && (records.isNotEmpty() || persisted <= 0L)) {
            prefs?.edit()?.putLong(PREF_LAST_MISSED_TS, resolved)?.apply()
        }
        return resolved
    }

    fun clearPersistedMissedTimestamp(ctx: Context) {
        try {
            Sahl.prefs(ctx).edit().remove(PREF_LAST_MISSED_TS).apply()
        } catch (_: Exception) { }
    }

    fun saveReminderCallTimestamp(ctx: Context, number: String, callTimestampMs: Long) {
        if (callTimestampMs <= 0L) return
        val key = Norm.phoneKey(number).ifEmpty { number.trim() }
        if (key.isEmpty()) return
        try {
            Sahl.prefs(ctx).edit().putLong(PREF_REMINDER_TS_PREFIX + key, callTimestampMs).apply()
        } catch (_: Exception) { }
    }

    fun consumeReminderCallTimestamp(ctx: Context, number: String, intentTimestampMs: Long): Long {
        val key = Norm.phoneKey(number).ifEmpty { number.trim() }
        val prefs = try { Sahl.prefs(ctx) } catch (_: Exception) { null }
        val persisted = if (key.isNotEmpty()) prefs?.getLong(PREF_REMINDER_TS_PREFIX + key, 0L) ?: 0L else 0L
        if (key.isNotEmpty()) {
            prefs?.edit()?.remove(PREF_REMINDER_TS_PREFIX + key)?.apply()
        }
        return when {
            intentTimestampMs > 0L -> intentTimestampMs
            persisted > 0L -> persisted
            else -> 0L
        }
    }

    fun applyWhen(builder: Notification.Builder, callTimestampMs: Long): Notification.Builder {
        if (callTimestampMs > 0L) {
            builder.setWhen(callTimestampMs).setShowWhen(true)
        }
        return builder
    }

    fun buildBadgeWithTime(label: String, formattedTime: String): String =
        "$label · $formattedTime"

    fun buildMissedCallSpec(
        count: Int,
        callTimestampMs: Long,
        nowMs: Long,
        is24Hour: Boolean,
        arabic: Boolean,
        yesterdayLabel: String = if (arabic) "أمس" else "Yesterday",
        singleTemplate: String = if (arabic) "مكالمة فائتة · %1\$s" else "Missed Call · %1\$s",
        multiTemplate: String = if (arabic) "مكالمات فائتة (%1\$d) · %2\$s" else "%1\$d Missed Calls · %2\$s",
        zone: ZoneId = ZoneId.systemDefault(),
    ): CallNotifSpec {
        val timeText = format(callTimestampMs, nowMs, is24Hour, arabic, yesterdayLabel, zone)
        val badge = if (count > 1) {
            String.format(Locale.US, multiTemplate, count, timeText)
        } else {
            String.format(Locale.US, singleTemplate, timeText)
        }
        return CallNotifSpec(badge = badge, whenMs = callTimestampMs)
    }

    fun buildTimedBadgeSpec(
        label: String,
        callTimestampMs: Long,
        nowMs: Long,
        is24Hour: Boolean,
        arabic: Boolean,
        yesterdayLabel: String = if (arabic) "أمس" else "Yesterday",
        zone: ZoneId = ZoneId.systemDefault(),
    ): CallNotifSpec {
        val timeText = format(callTimestampMs, nowMs, is24Hour, arabic, yesterdayLabel, zone)
        return CallNotifSpec(
            badge = buildBadgeWithTime(label, timeText),
            whenMs = callTimestampMs,
        )
    }
}
