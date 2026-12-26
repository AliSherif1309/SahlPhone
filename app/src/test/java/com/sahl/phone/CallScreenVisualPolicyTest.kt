package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallScreenVisualPolicyTest {

    @Test
    fun incomingNormalCallUsesEmeraldPulseAndHidesTimerDot() {
        val v = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.INCOMING,
            isWarningDanger = false,
            isMuted = false,
            noteOpen = false,
            hasSavedNote = true
        )
        assertEquals(CallBackdropMood.INCOMING, v.mood)
        assertEquals(AvatarHaloMode.INCOMING_PULSE, v.haloMode)
        assertEquals(WaveformVisualMode.IDLE_MUTED, v.waveformMode)
        assertEquals(NoteTileVisualState.HAS_SAVED_NOTE, v.noteTileState)
        assertFalse(v.canHold)
        assertFalse(v.canAddCall)
        assertFalse(v.showLiveTimerDot)
    }

    @Test
    fun incomingDangerousCallerSwitchesBackdropAndHaloToWarning() {
        val v = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.INCOMING,
            isWarningDanger = true,
            isMuted = false,
            noteOpen = false,
            hasSavedNote = false
        )
        assertEquals(CallBackdropMood.INCOMING_WARNING, v.mood)
        assertEquals(AvatarHaloMode.WARNING_PULSE, v.haloMode)
        assertEquals(NoteTileVisualState.EMPTY, v.noteTileState)
    }

    @Test
    fun outgoingCallUsesSonarHaloOutgoingWaveformAndDisablesHoldAndAdd() {
        val v = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.OUTGOING,
            isWarningDanger = false,
            isMuted = false,
            noteOpen = false,
            hasSavedNote = true
        )
        assertEquals(CallBackdropMood.OUTGOING, v.mood)
        assertEquals(AvatarHaloMode.OUTGOING_SONAR, v.haloMode)
        assertEquals(WaveformVisualMode.OUTGOING_SIGNAL, v.waveformMode)
        assertEquals(NoteTileVisualState.HAS_SAVED_NOTE, v.noteTileState)
        assertFalse(v.canHold)
        assertFalse(v.canAddCall)
        assertFalse(v.showLiveTimerDot)
    }

    @Test
    fun activeCallEnablesLiveVoiceWaveformHoldAddAndTimerDot() {
        val live = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.ACTIVE,
            isWarningDanger = false,
            isMuted = false,
            noteOpen = false,
            hasSavedNote = false
        )
        assertEquals(CallBackdropMood.ACTIVE, live.mood)
        assertEquals(AvatarHaloMode.ACTIVE_BREATHE, live.haloMode)
        assertEquals(WaveformVisualMode.LIVE_VOICE, live.waveformMode)
        assertTrue(live.canHold)
        assertTrue(live.canAddCall)
        assertTrue(live.showLiveTimerDot)

        val muted = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.ACTIVE,
            isWarningDanger = false,
            isMuted = true,
            noteOpen = true,
            hasSavedNote = true
        )
        assertEquals(AvatarHaloMode.CALM, muted.haloMode)
        assertEquals(WaveformVisualMode.IDLE_MUTED, muted.waveformMode)
        assertEquals(NoteTileVisualState.OPEN_ACTIVE, muted.noteTileState)
        assertTrue(muted.canHold)
        assertTrue(muted.canAddCall)
    }

    @Test
    fun holdingAndEndedCallsKeepCalmHaloAndMutedWaveform() {
        val held = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.HOLDING,
            isWarningDanger = false,
            isMuted = false,
            noteOpen = false,
            hasSavedNote = false
        )
        assertEquals(CallBackdropMood.HOLD, held.mood)
        assertEquals(AvatarHaloMode.CALM, held.haloMode)
        assertEquals(WaveformVisualMode.IDLE_MUTED, held.waveformMode)
        assertTrue(held.canHold)
        assertTrue(held.canAddCall)
        assertFalse(held.showLiveTimerDot)

        val ended = CallScreenVisualPolicy.compute(
            phase = CallUiPhase.ENDED,
            isWarningDanger = false,
            isMuted = false,
            noteOpen = false,
            hasSavedNote = false
        )
        assertEquals(CallBackdropMood.ENDED, ended.mood)
        assertEquals(AvatarHaloMode.CALM, ended.haloMode)
        assertFalse(ended.canHold)
        assertFalse(ended.canAddCall)
        assertFalse(ended.showLiveTimerDot)
    }
}
