package com.sahl.phone

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CallNotificationTimestampTest {

    private val zone: ZoneId = ZoneId.of("Asia/Qatar")

    private fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun rebootRepostPreservesOriginalMissedCallTimestampNeverNow() {
        val actualCallMs = epochMs(2026, 12, 24, 21, 15)
        val rebootNowMs = epochMs(2026, 12, 25, 5, 32)

        val resolved = CallNotificationTimestamp.resolveMissedTimestamp(
            records = listOf(
                MissedCallLogRecord(number = "+97455551234", dateMs = actualCallMs, isUnread = true),
            ),
            targetNumber = "+974 5555 1234",
            persistedTimestampMs = 0L,
            fallbackNowMs = rebootNowMs,
        )
        assertEquals(actualCallMs, resolved)
        assertNotEquals(rebootNowMs, resolved)

        val enSpec = CallNotificationTimestamp.buildMissedCallSpec(
            count = 1,
            callTimestampMs = resolved,
            nowMs = rebootNowMs,
            is24Hour = true,
            arabic = false,
            zone = zone,
        )
        assertEquals("Missed Call · Yesterday 21:15", enSpec.badge)
        assertEquals(actualCallMs, enSpec.whenMs)
        assertFalse(enSpec.badge.contains("05:32"))

        val arSpec = CallNotificationTimestamp.buildMissedCallSpec(
            count = 1,
            callTimestampMs = resolved,
            nowMs = rebootNowMs,
            is24Hour = true,
            arabic = true,
            zone = zone,
        )
        assertEquals("مكالمة فائتة · أمس 21:15", arSpec.badge)
        assertEquals(actualCallMs, arSpec.whenMs)
        assertFalse(arSpec.badge.contains("05:32"))
    }

    @Test
    fun rebootRepostWithUnavailableCallLogFallsBackToPersistedTimestamp() {
        val actualCallMs = epochMs(2026, 12, 24, 21, 15)
        val rebootNowMs = epochMs(2026, 12, 25, 5, 32)

        val resolved = CallNotificationTimestamp.resolveMissedTimestamp(
            records = emptyList(),
            targetNumber = "+97455551234",
            persistedTimestampMs = actualCallMs,
            fallbackNowMs = rebootNowMs,
        )
        assertEquals(actualCallMs, resolved)
        assertNotEquals(rebootNowMs, resolved)
    }

    @Test
    fun groupedMultipleMissedCallsUseMostRecentActualCallTimestamp() {
        val firstCallMs = epochMs(2026, 12, 25, 1, 10)
        val latestCallMs = epochMs(2026, 12, 25, 3, 45)
        val otherContactMs = epochMs(2026, 12, 25, 4, 20)
        val rebootNowMs = epochMs(2026, 12, 25, 5, 32)

        val resolved = CallNotificationTimestamp.resolveMissedTimestamp(
            records = listOf(
                MissedCallLogRecord(number = "+97455551234", dateMs = firstCallMs, isUnread = true),
                MissedCallLogRecord(number = "+97455559999", dateMs = otherContactMs, isUnread = true),
                MissedCallLogRecord(number = "+97455551234", dateMs = latestCallMs, isUnread = true),
            ),
            targetNumber = "+97455551234",
            persistedTimestampMs = firstCallMs,
            fallbackNowMs = rebootNowMs,
        )
        assertEquals(latestCallMs, resolved)

        val spec = CallNotificationTimestamp.buildMissedCallSpec(
            count = 2,
            callTimestampMs = resolved,
            nowMs = rebootNowMs,
            is24Hour = true,
            arabic = false,
            zone = zone,
        )
        assertEquals("2 Missed Calls · 03:45", spec.badge)
        assertEquals(latestCallMs, spec.whenMs)
    }

    @Test
    fun formatTodayYesterdayOlderInEnglish24hAnd12h() {
        val nowMs = epochMs(2026, 12, 25, 22, 0)
        val todayCallMs = epochMs(2026, 12, 25, 21, 15)
        val yesterdayCallMs = epochMs(2026, 12, 24, 21, 15)
        val olderCallMs = epochMs(2026, 12, 23, 21, 15)

        // 24h English
        assertEquals("21:15", CallNotificationTimestamp.format(todayCallMs, nowMs, is24Hour = true, arabic = false, zone = zone))
        assertEquals("Yesterday 21:15", CallNotificationTimestamp.format(yesterdayCallMs, nowMs, is24Hour = true, arabic = false, zone = zone))
        assertEquals("Dec 23, 21:15", CallNotificationTimestamp.format(olderCallMs, nowMs, is24Hour = true, arabic = false, zone = zone))

        // 12h English
        assertEquals("9:15 PM", CallNotificationTimestamp.format(todayCallMs, nowMs, is24Hour = false, arabic = false, zone = zone))
        assertEquals("Yesterday 9:15 PM", CallNotificationTimestamp.format(yesterdayCallMs, nowMs, is24Hour = false, arabic = false, zone = zone))
        assertEquals("Dec 23, 9:15 PM", CallNotificationTimestamp.format(olderCallMs, nowMs, is24Hour = false, arabic = false, zone = zone))
    }

    @Test
    fun formatTodayYesterdayOlderInArabic24hAnd12h() {
        val nowMs = epochMs(2026, 12, 25, 22, 0)
        val todayCallMs = epochMs(2026, 12, 25, 21, 15)
        val morningCallMs = epochMs(2026, 12, 25, 8, 5)
        val yesterdayCallMs = epochMs(2026, 12, 24, 21, 15)
        val olderCallMs = epochMs(2026, 12, 23, 21, 15)

        // 24h Arabic
        assertEquals("21:15", CallNotificationTimestamp.format(todayCallMs, nowMs, is24Hour = true, arabic = true, zone = zone))
        assertEquals("أمس 21:15", CallNotificationTimestamp.format(yesterdayCallMs, nowMs, is24Hour = true, arabic = true, zone = zone))
        assertEquals("23 ديسمبر 21:15", CallNotificationTimestamp.format(olderCallMs, nowMs, is24Hour = true, arabic = true, zone = zone))

        // 12h Arabic
        assertEquals("9:15 م", CallNotificationTimestamp.format(todayCallMs, nowMs, is24Hour = false, arabic = true, zone = zone))
        assertEquals("8:05 ص", CallNotificationTimestamp.format(morningCallMs, nowMs, is24Hour = false, arabic = true, zone = zone))
        assertEquals("أمس 9:15 م", CallNotificationTimestamp.format(yesterdayCallMs, nowMs, is24Hour = false, arabic = true, zone = zone))
        assertEquals("23 ديسمبر 9:15 م", CallNotificationTimestamp.format(olderCallMs, nowMs, is24Hour = false, arabic = true, zone = zone))
    }

    @Test
    fun noAnswerAndRemindIn1hPreserveOriginalCallTime() {
        val callMs = epochMs(2026, 12, 25, 14, 5)
        val postedAtMs = epochMs(2026, 12, 25, 14, 6)
        val reminderFiresAtMs = epochMs(2026, 12, 25, 15, 6)

        val noAnswerEn = CallNotificationTimestamp.buildTimedBadgeSpec(
            label = "No Answer",
            callTimestampMs = callMs,
            nowMs = postedAtMs,
            is24Hour = true,
            arabic = false,
            zone = zone,
        )
        assertEquals("No Answer · 14:05", noAnswerEn.badge)
        assertEquals(callMs, noAnswerEn.whenMs)

        val noAnswerAr = CallNotificationTimestamp.buildTimedBadgeSpec(
            label = "لم يتم الرد",
            callTimestampMs = callMs,
            nowMs = postedAtMs,
            is24Hour = true,
            arabic = true,
            zone = zone,
        )
        assertEquals("لم يتم الرد · 14:05", noAnswerAr.badge)
        assertEquals(callMs, noAnswerAr.whenMs)

        // When "Remind in 1h" fires an hour later at 15:06, it still shows original call time 14:05 and whenMs = callMs.
        val remind1hEn = CallNotificationTimestamp.buildTimedBadgeSpec(
            label = "Call Back",
            callTimestampMs = callMs,
            nowMs = reminderFiresAtMs,
            is24Hour = true,
            arabic = false,
            zone = zone,
        )
        assertEquals("Call Back · 14:05", remind1hEn.badge)
        assertEquals(callMs, remind1hEn.whenMs)
        assertFalse(remind1hEn.badge.contains("15:06"))

        // If "Remind in 1h" crosses midnight (call at 23:30, reminder fires at 00:30 next day), it shows Yesterday 23:30.
        val lateCallMs = epochMs(2026, 12, 24, 23, 30)
        val nextDayReminderMs = epochMs(2026, 12, 25, 0, 30)
        val remindCrossMidnightAr = CallNotificationTimestamp.buildTimedBadgeSpec(
            label = "عاود الاتصال",
            callTimestampMs = lateCallMs,
            nowMs = nextDayReminderMs,
            is24Hour = true,
            arabic = true,
            zone = zone,
        )
        assertEquals("عاود الاتصال · أمس 23:30", remindCrossMidnightAr.badge)
        assertEquals(lateCallMs, remindCrossMidnightAr.whenMs)
    }
}
