package com.sahl.phone

/** Platform-independent audio route representation for Bluetooth call recovery. */
enum class CallAudioRoute {
    BLUETOOTH,
    EARPIECE,
    SPEAKER,
    WIRED_HEADSET,
    OTHER
}

/** Per-call Bluetooth recovery state. */
data class BtCallRecoveryState(
    val wasOnBluetooth: Boolean = false,
    val lastBluetoothDeviceId: String? = null,
    val userManualRouteOverride: Boolean = false,
    val retryCount: Int = 0,
    val lastRetryAtMs: Long = 0L
)

/** Action produced by [BtCallRecoveryPolicy]. */
sealed class BtRecoveryAction {
    data object None : BtRecoveryAction()
    data class ScheduleRetry(
        val attemptNumber: Int,
        val delayMs: Long,
        val targetDeviceId: String?
    ) : BtRecoveryAction()
}

/** Pure output of a recovery evaluation step. */
data class BtRecoveryDecision(
    val state: BtCallRecoveryState,
    val action: BtRecoveryAction
)

/**
 * Pure, deterministic state machine for recovering from unexpected Bluetooth audio drops
 * during active or dialing cellular calls.
 */
object BtCallRecoveryPolicy {
    const val PREF_KEY = "bt_auto_reconnect"
    const val MAX_RETRIES = 2
    val RETRY_BACKOFF_MS = longArrayOf(600L, 1800L)
    const val DEFAULT_COOLDOWN_MS = 3_000L

    /** Resets all per-call state when a new call begins or the service unbinds. */
    fun onNewCall(): BtCallRecoveryState = BtCallRecoveryState()

    /**
     * Records an explicit user route choice from the in-call UI.
     * Selecting Speaker, Earpiece, or Wired headset suppresses auto-recovery for this call.
     * Selecting Bluetooth re-arms auto-recovery and clears retry counters/cooldown.
     */
    fun onManualRouteSelected(
        state: BtCallRecoveryState,
        route: CallAudioRoute,
        bluetoothDeviceId: String? = null
    ): BtCallRecoveryState = when (route) {
        CallAudioRoute.BLUETOOTH -> state.copy(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = bluetoothDeviceId ?: state.lastBluetoothDeviceId,
            userManualRouteOverride = false,
            retryCount = 0,
            lastRetryAtMs = 0L
        )
        CallAudioRoute.SPEAKER,
        CallAudioRoute.EARPIECE,
        CallAudioRoute.WIRED_HEADSET -> state.copy(
            userManualRouteOverride = true,
            retryCount = 0
        )
        CallAudioRoute.OTHER -> state
    }

    /**
     * Evaluates an observed call audio route or endpoint availability update.
     *
     * Recovery triggers only when:
     * - [enabled] is true and [callActiveOrDialing] is true,
     * - the call was previously on Bluetooth ([BtCallRecoveryState.wasOnBluetooth]),
     * - the user has not manually switched away ([BtCallRecoveryState.userManualRouteOverride] == false),
     * - the route dropped to [CallAudioRoute.EARPIECE] or [CallAudioRoute.SPEAKER],
     * - a Bluetooth device/endpoint is still available ([bluetoothAvailable] == true),
     * - retry count is below [MAX_RETRIES] and outside the active backoff/cooldown window.
     */
    fun onRouteChanged(
        state: BtCallRecoveryState,
        route: CallAudioRoute,
        activeBluetoothDeviceId: String? = null,
        bluetoothAvailable: Boolean,
        callActiveOrDialing: Boolean,
        enabled: Boolean = true,
        nowMs: Long,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS
    ): BtRecoveryDecision {
        // Bluetooth is active: mark Bluetooth usage and immediately reset retry count.
        if (route == CallAudioRoute.BLUETOOTH) {
            val next = state.copy(
                wasOnBluetooth = true,
                lastBluetoothDeviceId = activeBluetoothDeviceId ?: state.lastBluetoothDeviceId,
                retryCount = 0
            )
            return BtRecoveryDecision(next, BtRecoveryAction.None)
        }

        // Only recover unexpected drops to Earpiece or Speaker during active/dialing calls.
        if (!enabled || !callActiveOrDialing) {
            return BtRecoveryDecision(state, BtRecoveryAction.None)
        }
        val isDropTarget = route == CallAudioRoute.EARPIECE || route == CallAudioRoute.SPEAKER
        if (!isDropTarget || !state.wasOnBluetooth || state.userManualRouteOverride || !bluetoothAvailable) {
            return BtRecoveryDecision(state, BtRecoveryAction.None)
        }

        // Hard retry cap.
        if (state.retryCount >= MAX_RETRIES) {
            return BtRecoveryDecision(state, BtRecoveryAction.None)
        }

        // Prevent rapid duplicate scheduling and flapping loops via backoff/cooldown windows.
        val minWaitMs = if (state.retryCount == 0) {
            if (state.lastRetryAtMs > 0L) cooldownMs else 0L
        } else {
            RETRY_BACKOFF_MS[state.retryCount - 1]
        }
        if (minWaitMs > 0L && (nowMs - state.lastRetryAtMs) < minWaitMs) {
            return BtRecoveryDecision(state, BtRecoveryAction.None)
        }

        val delayMs = RETRY_BACKOFF_MS[state.retryCount]
        val nextAttempt = state.retryCount + 1
        val nextState = state.copy(
            retryCount = nextAttempt,
            lastRetryAtMs = nowMs
        )
        return BtRecoveryDecision(
            state = nextState,
            action = BtRecoveryAction.ScheduleRetry(
                attemptNumber = nextAttempt,
                delayMs = delayMs,
                targetDeviceId = state.lastBluetoothDeviceId
            )
        )
    }
}
