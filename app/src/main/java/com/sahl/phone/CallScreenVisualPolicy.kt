package com.sahl.phone

enum class CallBackdropMood {
    INCOMING,
    INCOMING_WARNING,
    OUTGOING,
    ACTIVE,
    HOLD,
    ENDED
}

enum class AvatarHaloMode {
    INCOMING_PULSE,
    WARNING_PULSE,
    OUTGOING_SONAR,
    ACTIVE_BREATHE,
    CALM
}

enum class WaveformVisualMode {
    LIVE_VOICE,
    OUTGOING_SIGNAL,
    IDLE_MUTED
}

enum class NoteTileVisualState {
    OPEN_ACTIVE,
    HAS_SAVED_NOTE,
    EMPTY
}

enum class CallUiPhase {
    INCOMING,
    OUTGOING,
    ACTIVE,
    HOLDING,
    ENDED
}

data class CallVisualPresentation(
    val mood: CallBackdropMood,
    val haloMode: AvatarHaloMode,
    val waveformMode: WaveformVisualMode,
    val noteTileState: NoteTileVisualState,
    val canHold: Boolean,
    val canAddCall: Boolean,
    val showLiveTimerDot: Boolean
)

/**
 * Pure deterministic visual presentation policy for Sahl Phone's incoming,
 * outgoing, active, and held call screens.
 */
object CallScreenVisualPolicy {

    fun compute(
        phase: CallUiPhase,
        isWarningDanger: Boolean,
        isMuted: Boolean,
        noteOpen: Boolean,
        hasSavedNote: Boolean
    ): CallVisualPresentation {
        val mood = when (phase) {
            CallUiPhase.INCOMING -> if (isWarningDanger) CallBackdropMood.INCOMING_WARNING else CallBackdropMood.INCOMING
            CallUiPhase.OUTGOING -> CallBackdropMood.OUTGOING
            CallUiPhase.ACTIVE -> CallBackdropMood.ACTIVE
            CallUiPhase.HOLDING -> CallBackdropMood.HOLD
            CallUiPhase.ENDED -> CallBackdropMood.ENDED
        }

        val haloMode = when (phase) {
            CallUiPhase.INCOMING -> if (isWarningDanger) AvatarHaloMode.WARNING_PULSE else AvatarHaloMode.INCOMING_PULSE
            CallUiPhase.OUTGOING -> AvatarHaloMode.OUTGOING_SONAR
            CallUiPhase.ACTIVE -> if (isMuted) AvatarHaloMode.CALM else AvatarHaloMode.ACTIVE_BREATHE
            CallUiPhase.HOLDING,
            CallUiPhase.ENDED -> AvatarHaloMode.CALM
        }

        val waveformMode = when (phase) {
            CallUiPhase.OUTGOING -> WaveformVisualMode.OUTGOING_SIGNAL
            CallUiPhase.ACTIVE -> if (isMuted) WaveformVisualMode.IDLE_MUTED else WaveformVisualMode.LIVE_VOICE
            CallUiPhase.INCOMING,
            CallUiPhase.HOLDING,
            CallUiPhase.ENDED -> WaveformVisualMode.IDLE_MUTED
        }

        val noteTileState = when {
            noteOpen -> NoteTileVisualState.OPEN_ACTIVE
            hasSavedNote -> NoteTileVisualState.HAS_SAVED_NOTE
            else -> NoteTileVisualState.EMPTY
        }

        val callConnected = phase == CallUiPhase.ACTIVE || phase == CallUiPhase.HOLDING

        return CallVisualPresentation(
            mood = mood,
            haloMode = haloMode,
            waveformMode = waveformMode,
            noteTileState = noteTileState,
            canHold = callConnected,
            canAddCall = callConnected,
            showLiveTimerDot = phase == CallUiPhase.ACTIVE
        )
    }
}
