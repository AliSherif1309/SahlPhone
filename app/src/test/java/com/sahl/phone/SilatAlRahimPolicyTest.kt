package com.sahl.phone

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SilatAlRahimPolicyTest {

    private val dayMs = SilatAlRahimPolicy.DAY_MS
    private val baseNow = 1_800_000_000_000L

    private fun mom(
        lastRemindedAtMs: Long = 0L,
        snoozedUntilMs: Long = 0L,
        addedAtMs: Long = baseNow - 30 * dayMs,
    ) = KinContact(
        contactId = 101L,
        name = "أمي",
        number = "+974 5512 3456",
        numbers = listOf("+974 5512 3456", "33112233"),
        lastRemindedAtMs = lastRemindedAtMs,
        snoozedUntilMs = snoozedUntilMs,
        addedAtMs = addedAtMs,
    )

    @Test
    fun overdueCalculationCountsOnlyAnsweredIncomingAndOutgoingCalls() {
        val records = listOf(
            // Answered outgoing call 7 days ago -> counts
            AnsweredCallRecord("55123456", SilatAlRahimPolicy.TYPE_OUTGOING, baseNow - 7 * dayMs, durationSec = 45),
            // Missed call yesterday -> MUST NOT reset overdue
            AnsweredCallRecord("+974 5512 3456", type = 3, dateMs = baseNow - 1 * dayMs, durationSec = 0),
            // Outgoing unanswered (duration 0) today -> MUST NOT reset overdue
            AnsweredCallRecord("+974 5512 3456", SilatAlRahimPolicy.TYPE_OUTGOING, baseNow - 10_000L, durationSec = 0),
            // Rejected call today -> MUST NOT reset overdue
            AnsweredCallRecord("55123456", type = 5, dateMs = baseNow - 5_000L, durationSec = 10),
        )
        val index = SilatAlRahimPolicy.indexLatestAnsweredCalls(records)
        val eval7 = SilatAlRahimPolicy.evaluateKin(mom(), index, cadenceDays = 7, nowMs = baseNow)
        assertEquals(7, eval7.daysSinceLastCall)
        assertTrue(eval7.isOverdue)
        assertTrue(eval7.eligibleForReminder)

        // With 14-day cadence, 7 days is not yet overdue
        val eval14 = SilatAlRahimPolicy.evaluateKin(mom(), index, cadenceDays = 14, nowMs = baseNow)
        assertEquals(7, eval14.daysSinceLastCall)
        assertFalse(eval14.isOverdue)
        assertFalse(eval14.eligibleForReminder)

        // At 6 days with 7-day cadence, not yet overdue
        val eval6 = SilatAlRahimPolicy.evaluateKin(mom(), index, cadenceDays = 7, nowMs = baseNow - dayMs)
        assertEquals(6, eval6.daysSinceLastCall)
        assertFalse(eval6.isOverdue)
        assertFalse(eval6.eligibleForReminder)
    }

    @Test
    fun answeredCallOnAnyKinNumberResetsOverdueAndClearsSnooze() {
        val kin = mom(snoozedUntilMs = baseNow - 1_000L)
        val beforeRecords = listOf(
            AnsweredCallRecord("+974 5512 3456", SilatAlRahimPolicy.TYPE_OUTGOING, baseNow - 10 * dayMs, durationSec = 120)
        )
        val beforeIndex = SilatAlRahimPolicy.indexLatestAnsweredCalls(beforeRecords)
        val beforeEval = SilatAlRahimPolicy.evaluateKin(kin, beforeIndex, cadenceDays = 7, nowMs = baseNow)
        assertTrue(beforeEval.isOverdue)
        assertTrue(beforeEval.eligibleForReminder)

        // Answered incoming call on the contact's secondary number resets everything
        val afterRecords = beforeRecords + AnsweredCallRecord(
            number = "+974 3311 2233",
            type = SilatAlRahimPolicy.TYPE_INCOMING,
            dateMs = baseNow - 3_600_000L,
            durationSec = 180,
        )
        val afterIndex = SilatAlRahimPolicy.indexLatestAnsweredCalls(afterRecords)
        val afterEval = SilatAlRahimPolicy.evaluateKin(kin, afterIndex, cadenceDays = 7, nowMs = baseNow)
        assertEquals(0, afterEval.daysSinceLastCall)
        assertFalse(afterEval.isOverdue)
        assertFalse(afterEval.eligibleForReminder)

        val (cleaned, changed) = SilatAlRahimPolicy.clearResolvedSnoozes(
            kinList = listOf(kin),
            latestAnsweredByKey = afterIndex,
            cadenceDays = 7,
            nowMs = baseNow,
        )
        assertTrue(changed)
        assertEquals(0L, cleaned.first().snoozedUntilMs)
    }

    @Test
    fun threeDayAntiNagCooldownSuppressesRepeatedReminders() {
        val index = SilatAlRahimPolicy.indexLatestAnsweredCalls(
            listOf(AnsweredCallRecord("55123456", SilatAlRahimPolicy.TYPE_OUTGOING, baseNow - 10 * dayMs, 60))
        )

        // Reminded 1 day ago -> suppressed
        val after1d = SilatAlRahimPolicy.evaluateKin(
            mom(lastRemindedAtMs = baseNow - 1 * dayMs),
            index,
            cadenceDays = 7,
            nowMs = baseNow,
        )
        assertTrue(after1d.isOverdue)
        assertTrue(after1d.suppressedByCooldown)
        assertFalse(after1d.eligibleForReminder)

        // Reminded 2 days 23h 59m ago -> still suppressed
        val justUnder3d = SilatAlRahimPolicy.evaluateKin(
            mom(lastRemindedAtMs = baseNow - (3 * dayMs - 60_000L)),
            index,
            cadenceDays = 7,
            nowMs = baseNow,
        )
        assertTrue(justUnder3d.suppressedByCooldown)
        assertFalse(justUnder3d.eligibleForReminder)

        // Reminded exactly 3 days ago -> eligible again
        val at3d = SilatAlRahimPolicy.evaluateKin(
            mom(lastRemindedAtMs = baseNow - 3 * dayMs),
            index,
            cadenceDays = 7,
            nowMs = baseNow,
        )
        assertFalse(at3d.suppressedByCooldown)
        assertTrue(at3d.eligibleForReminder)
    }

    @Test
    fun remindTomorrowSnoozeHonorsExplicitNextDayCheckAndReArmsCooldown() {
        val index = SilatAlRahimPolicy.indexLatestAnsweredCalls(
            listOf(AnsweredCallRecord("55123456", SilatAlRahimPolicy.TYPE_INCOMING, baseNow - 9 * dayMs, 90))
        )
        // Notified at baseNow, then user tapped "Remind tomorrow" for baseNow + 1 day
        val reminded = SilatAlRahimPolicy.applyReminded(listOf(mom()), mom(), baseNow)
        val snoozed = SilatAlRahimPolicy.applySnoozeForTomorrow(
            reminded,
            contactId = 101L,
            number = "+974 5512 3456",
            snoozedUntilMs = baseNow + dayMs,
        )

        // Before tomorrow 17:00 -> pending snooze, no reminder
        val beforeDue = SilatAlRahimPolicy.evaluateKin(snoozed.first(), index, 7, baseNow + dayMs - 60_000L)
        assertTrue(beforeDue.snoozedPending)
        assertFalse(beforeDue.eligibleForReminder)

        // At tomorrow 17:00 -> eligible even though within 3-day cooldown
        val atDue = SilatAlRahimPolicy.evaluateKin(snoozed.first(), index, 7, baseNow + dayMs)
        assertFalse(atDue.snoozedPending)
        assertTrue(atDue.eligibleForReminder)

        // Once reminded tomorrow, snooze clears and 3-day anti-nag resumes
        val afterTomorrow = SilatAlRahimPolicy.applyReminded(snoozed, snoozed.first(), baseNow + dayMs)
        assertEquals(0L, afterTomorrow.first().snoozedUntilMs)
        val dayAfterTomorrow = SilatAlRahimPolicy.evaluateKin(afterTomorrow.first(), index, 7, baseNow + 2 * dayMs)
        assertTrue(dayAfterTomorrow.suppressedByCooldown)
        assertFalse(dayAfterTomorrow.eligibleForReminder)
    }

    @Test
    fun picksAtMostOneMostOverdueCandidateAndRespectsMasterToggle() {
        val dad = KinContact(102L, "أبي", "+974 5599 8877", addedAtMs = baseNow - 30 * dayMs)
        val list = listOf(mom(), dad)
        val index = SilatAlRahimPolicy.indexLatestAnsweredCalls(
            listOf(
                AnsweredCallRecord("+974 5512 3456", SilatAlRahimPolicy.TYPE_OUTGOING, baseNow - 8 * dayMs, 40),
                AnsweredCallRecord("+974 5599 8877", SilatAlRahimPolicy.TYPE_OUTGOING, baseNow - 15 * dayMs, 40),
            )
        )

        assertNull(
            SilatAlRahimPolicy.pickSingleReminderCandidate(
                kinList = list,
                latestAnsweredByKey = index,
                cadenceDays = 7,
                nowMs = baseNow,
                gentleRemembranceEnabled = false,
            )
        )

        val picked = SilatAlRahimPolicy.pickSingleReminderCandidate(
            kinList = list,
            latestAnsweredByKey = index,
            cadenceDays = 7,
            nowMs = baseNow,
            gentleRemembranceEnabled = true,
        )
        assertNotNull(picked)
        assertEquals(102L, picked!!.kin.contactId)
        assertEquals(15, picked.daysSinceLastCall)
    }

    @Test
    fun dailySchedulerTargets1700LocalTime() {
        val zone = ZoneId.of("Asia/Qatar")
        val morning = ZonedDateTime.of(2026, 12, 25, 9, 30, 0, 0, zone)
        val expectedToday = ZonedDateTime.of(2026, 12, 25, 17, 0, 0, 0, zone)
        assertEquals(expectedToday.toInstant().toEpochMilli(), SilatAlRahimPolicy.nextAfternoonTriggerMillis(morning))

        val evening = ZonedDateTime.of(2026, 12, 25, 17, 0, 0, 0, zone)
        val expectedTomorrow = ZonedDateTime.of(2026, 12, 26, 17, 0, 0, 0, zone)
        assertEquals(expectedTomorrow.toInstant().toEpochMilli(), SilatAlRahimPolicy.nextAfternoonTriggerMillis(evening))
        assertEquals(expectedTomorrow.toInstant().toEpochMilli(), SilatAlRahimPolicy.tomorrowAfternoonTriggerMillis(morning))
    }

    @Test
    fun formatsEnAndArNotificationAndSettingsStringsAndCodecRoundTrips() {
        assertEquals(
            "صلة الرحم · مرّ 7 أيام على آخر مكالمة مع أمي",
            SilatAlRahimPolicy.formatNotificationLine("أمي", 7, arabic = true),
        )
        assertEquals(
            "Silat al-Rahim · 7 days since your last call with Mom",
            SilatAlRahimPolicy.formatNotificationLine("Mom", 7, arabic = false),
        )
        assertEquals("Last called 7 days ago", SilatAlRahimPolicy.formatLastCalledLabel(7, arabic = false))
        assertEquals("آخر مكالمة منذ 7 أيام", SilatAlRahimPolicy.formatLastCalledLabel(7, arabic = true))
        assertEquals("Last called today", SilatAlRahimPolicy.formatLastCalledLabel(0, arabic = false))
        assertEquals("آخر مكالمة اليوم", SilatAlRahimPolicy.formatLastCalledLabel(0, arabic = true))

        val encoded = SilatAlRahimCodec.encode(listOf(mom(lastRemindedAtMs = 1234L, snoozedUntilMs = 5678L)))
        val decoded = SilatAlRahimCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(101L, decoded[0].contactId)
        assertEquals("أمي", decoded[0].name)
        assertEquals(2, decoded[0].allNumbers().size)
        assertEquals(1234L, decoded[0].lastRemindedAtMs)
        assertEquals(5678L, decoded[0].snoozedUntilMs)
        assertTrue(SilatAlRahimCodec.decode("not json").isEmpty())
    }
}
