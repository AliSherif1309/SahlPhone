package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SahlPrayerStateClientTest {

    @Test
    fun parsesFullPrayerStateRow() {
        val state = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to 1,
                SahlPrayerStateClient.COL_CURRENT_PRAYER_NAME to "Asr",
                SahlPrayerStateClient.COL_NEXT_PRAYER_NAME to "Maghrib",
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to 1,
                SahlPrayerStateClient.COL_IS_FRIDAY to 1,
            )
        )
        assertTrue(state.available)
        assertTrue(state.inPrayerWindow)
        assertEquals("Asr", state.currentPrayerName)
        assertEquals("Maghrib", state.nextPrayerName)
        assertTrue(state.gentleRemembranceEnabled)
        assertTrue(state.isFriday)
    }

    @Test
    fun parsesStringAndZeroValuesAndTrimsBlankNames() {
        val state = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to "0",
                SahlPrayerStateClient.COL_CURRENT_PRAYER_NAME to "   ",
                SahlPrayerStateClient.COL_NEXT_PRAYER_NAME to " Isha ",
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to "false",
                SahlPrayerStateClient.COL_IS_FRIDAY to 0,
            )
        )
        assertTrue(state.available)
        assertFalse(state.inPrayerWindow)
        assertNull(state.currentPrayerName)
        assertEquals("Isha", state.nextPrayerName)
        assertFalse(state.gentleRemembranceEnabled)
        assertFalse(state.isFriday)
    }

    @Test
    fun gracefulFallbackWhenSahlAdhanAbsentOrNullOrThrowing() {
        val startNs = System.nanoTime()
        val fromNull = SahlPrayerStateClient.querySafe { null }
        val fromSecurity = SahlPrayerStateClient.querySafe { throw SecurityException("Missing UNION_READ") }
        val fromRuntime = SahlPrayerStateClient.querySafe { throw IllegalStateException("Provider crashed") }
        val fromNullCursor = SahlPrayerStateClient.parseCursor(null)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        assertEquals(SahlPrayerState.UNAVAILABLE, fromNull)
        assertEquals(SahlPrayerState.UNAVAILABLE, fromSecurity)
        assertEquals(SahlPrayerState.UNAVAILABLE, fromRuntime)
        assertEquals(SahlPrayerState.UNAVAILABLE, fromNullCursor)
        assertFalse(fromNull.available)
        assertFalse(fromNull.inPrayerWindow)
        assertTrue("Expected fast silent fallback, took ${elapsedMs}ms", elapsedMs < 50.0)
    }

    @Test
    fun promotesPrayerChipOnlyWhenInPrayerWindowAndBothRemembranceFlagsOn() {
        val baseAr = listOf("أنا في الطريق", "سأتصل بك قريبًا", "أنا في اجتماع")
        val arChip = "في الصلاة الآن"
        val arSms = "أنا في الصلاة الآن، سأعاود الاتصال بك قريباً بإذن الله"

        val activeState = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to 1,
                SahlPrayerStateClient.COL_CURRENT_PRAYER_NAME to "المغرب",
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to 1,
            )
        )
        val promotedAr = IncomingQuickReplyPolicy.buildChips(
            baseReplies = baseAr,
            state = activeState,
            localGentleRemembranceEnabled = true,
            prayerChipLabel = arChip,
            prayerSmsBody = arSms,
        )
        assertEquals(4, promotedAr.size)
        assertTrue(promotedAr[0].isPrayerPromoted)
        assertEquals(arChip, promotedAr[0].label)
        assertEquals(arSms, promotedAr[0].smsBody)
        assertEquals("أنا في الطريق", promotedAr[1].label)
        assertFalse(promotedAr[1].isPrayerPromoted)

        val baseEn = listOf("On my way", "Call you shortly", "In a meeting")
        val enChip = "In prayer now"
        val enSms = "I'm in prayer right now, I'll call you back shortly."
        val promotedEn = IncomingQuickReplyPolicy.buildChips(
            baseReplies = baseEn,
            state = activeState,
            localGentleRemembranceEnabled = true,
            prayerChipLabel = enChip,
            prayerSmsBody = enSms,
        )
        assertEquals(4, promotedEn.size)
        assertTrue(promotedEn[0].isPrayerPromoted)
        assertEquals(enChip, promotedEn[0].label)
        assertEquals(enSms, promotedEn[0].smsBody)
    }

    @Test
    fun doesNotPromotePrayerChipOutsidePrayerWindowOrWhenDisabledOrAbsent() {
        val base = listOf("On my way", "Call you shortly", "In a meeting")

        // Outside prayer window (in_prayer_window == 0)
        val outsideWindow = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to 0,
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to 1,
            )
        )
        assertFalse(IncomingQuickReplyPolicy.shouldPromotePrayerChip(outsideWindow, localGentleRemembranceEnabled = true))

        // Disabled in Sahl Union
        val disabledInUnion = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to 1,
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to 0,
            )
        )
        assertFalse(IncomingQuickReplyPolicy.shouldPromotePrayerChip(disabledInUnion, localGentleRemembranceEnabled = true))

        // Disabled locally in SahlPhone
        val inWindow = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to 1,
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to 1,
            )
        )
        assertFalse(IncomingQuickReplyPolicy.shouldPromotePrayerChip(inWindow, localGentleRemembranceEnabled = false))

        // SahlAdhan absent / unavailable
        assertFalse(
            IncomingQuickReplyPolicy.shouldPromotePrayerChip(
                SahlPrayerState.UNAVAILABLE,
                localGentleRemembranceEnabled = true
            )
        )

        val chips = IncomingQuickReplyPolicy.buildChips(
            baseReplies = base,
            state = outsideWindow,
            localGentleRemembranceEnabled = true,
            prayerChipLabel = "In prayer now",
            prayerSmsBody = "I'm in prayer right now, I'll call you back shortly.",
        )
        assertEquals(3, chips.size)
        assertTrue(chips.none { it.isPrayerPromoted })
        assertEquals("On my way", chips[0].label)
    }
}
