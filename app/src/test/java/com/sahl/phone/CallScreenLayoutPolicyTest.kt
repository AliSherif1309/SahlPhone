package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallScreenLayoutPolicyTest {

    @Test
    fun normalHeightShowsAllIncomingCardsAndTwoLineNameConstraint() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 260f,
            fontScale = 1.0f,
            isRinging = true,
            padOrNoteOpen = false,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.NORMAL, plan.density)
        assertEquals(2, plan.callerNameMaxLines)
        assertTrue(plan.callerNameMinSp < plan.callerNameMaxSp)
        assertTrue(plan.showAvatar)
        assertEquals(88, plan.avatarSizeDp)
        assertTrue(plan.showIncomingStats)
        assertTrue(plan.showIncomingQuickReplies)
        assertTrue(plan.showIncomingQuickReminders)
        assertFalse(plan.showWaveform)
        assertFalse(plan.showAudioRouteBar)
    }

    @Test
    fun normalHeightShowsAllActiveCards() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 250f,
            fontScale = 1.0f,
            isRinging = false,
            padOrNoteOpen = false,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.NORMAL, plan.density)
        assertTrue(plan.showWaveform)
        assertTrue(plan.showAudioRouteBar)
        assertTrue(plan.showLastInteractionSummary)
        assertTrue(plan.showLastInteractionNote)
        assertFalse(plan.showIncomingStats)
    }

    @Test
    fun compactHeightReducesPaddingsAndAvatarWhileKeepingRows() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 170f,
            fontScale = 1.0f,
            isRinging = true,
            padOrNoteOpen = false,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.COMPACT, plan.density)
        assertEquals(72, plan.avatarSizeDp)
        assertTrue(plan.showIncomingStats)
        assertTrue(plan.showIncomingQuickReplies)
        assertTrue(plan.showIncomingQuickReminders)
        assertTrue(plan.ringActionBottomMarginDp < 16)
    }

    @Test
    fun tightHeightOrLargeFontScaleCollapsesSecondaryRowsOnIncoming() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 165f,
            fontScale = 1.45f,
            isRinging = true,
            padOrNoteOpen = false,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.TIGHT, plan.density)
        assertTrue(plan.showIncomingStats)
        assertTrue(plan.showIncomingQuickReplies)
        assertFalse(plan.showIncomingQuickReminders)
    }

    @Test
    fun tightHeightCollapsesSecondaryInteractionRowAndWaveformOnActive() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 120f,
            fontScale = 1.0f,
            isRinging = false,
            padOrNoteOpen = false,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.TIGHT, plan.density)
        assertFalse(plan.showWaveform)
        assertTrue(plan.showAudioRouteBar)
        assertTrue(plan.showLastInteractionSummary)
        assertFalse(plan.showLastInteractionNote)
    }

    @Test
    fun minimalHeightHidesMiddleCardsToProtectPinnedBottomControls() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 64f,
            fontScale = 1.4f,
            isRinging = true,
            padOrNoteOpen = false,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.MINIMAL, plan.density)
        assertFalse(plan.showAvatar)
        assertFalse(plan.showIncomingStats)
        assertFalse(plan.showIncomingQuickReplies)
        assertFalse(plan.showIncomingQuickReminders)
    }

    @Test
    fun keypadOrNoteOpenAlwaysCollapsesMiddleCardsAndAvatar() {
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = 300f,
            fontScale = 1.0f,
            isRinging = false,
            padOrNoteOpen = true,
            imeVisible = false
        )
        assertEquals(CallMiddleDensity.MINIMAL, plan.density)
        assertFalse(plan.showAvatar)
        assertFalse(plan.showWaveform)
        assertFalse(plan.showAudioRouteBar)
        assertFalse(plan.showLastInteractionSummary)
    }

    @Test
    fun audioRouteStateSyncsWithActiveRouteAndBluetoothPresence() {
        val btState = CallScreenLayoutPolicy.computeAudioRouteState(
            isSpeaker = false,
            isBluetooth = true,
            hasBluetooth = true,
            btDeviceName = "AirPods Pro"
        )
        assertEquals(CallAudioRouteTab.BLUETOOTH, btState.activeTab)
        assertTrue(btState.showBluetooth)
        assertEquals("AirPods Pro", btState.bluetoothLabel)

        val speakerState = CallScreenLayoutPolicy.computeAudioRouteState(
            isSpeaker = true,
            isBluetooth = false,
            hasBluetooth = false,
            btDeviceName = null
        )
        assertEquals(CallAudioRouteTab.SPEAKER, speakerState.activeTab)
        assertFalse(speakerState.showBluetooth)
        assertNull(speakerState.bluetoothLabel)

        val phoneState = CallScreenLayoutPolicy.computeAudioRouteState(
            isSpeaker = false,
            isBluetooth = false,
            hasBluetooth = true,
            btDeviceName = "  "
        )
        assertEquals(CallAudioRouteTab.PHONE, phoneState.activeTab)
        assertTrue(phoneState.showBluetooth)
        assertNull(phoneState.bluetoothLabel)
    }

    @Test
    fun compactDurationFormatsSecondsMinutesHoursInEnAndAr() {
        assertEquals("45s", CallScreenLayoutPolicy.formatCompactDuration(45, rtl = false))
        assertEquals("45ث", CallScreenLayoutPolicy.formatCompactDuration(45, rtl = true))
        assertEquals("2m", CallScreenLayoutPolicy.formatCompactDuration(135, rtl = false))
        assertEquals("2د", CallScreenLayoutPolicy.formatCompactDuration(135, rtl = true))
        assertEquals("1h 5m", CallScreenLayoutPolicy.formatCompactDuration(3900, rtl = false))
        assertEquals("1س 5د", CallScreenLayoutPolicy.formatCompactDuration(3900, rtl = true))
    }
}
