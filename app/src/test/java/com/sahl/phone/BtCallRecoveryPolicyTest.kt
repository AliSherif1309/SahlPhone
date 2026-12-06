package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BtCallRecoveryPolicyTest {

    @Test
    fun unexpectedBtDrop_triggersRetry1At600msAndRetry2At1800ms() {
        var state = BtCallRecoveryPolicy.onNewCall()

        // Call starts on Bluetooth
        var decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.BLUETOOTH,
            activeBluetoothDeviceId = "AA:BB:CC:DD:EE:01",
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 1_000L
        )
        state = decision.state
        assertTrue(state.wasOnBluetooth)
        assertEquals("AA:BB:CC:DD:EE:01", state.lastBluetoothDeviceId)
        assertEquals(0, state.retryCount)
        assertEquals(BtRecoveryAction.None, decision.action)

        // Unexpected drop to Earpiece -> Retry #1 (600ms)
        decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            activeBluetoothDeviceId = null,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 2_000L
        )
        state = decision.state
        assertEquals(
            BtRecoveryAction.ScheduleRetry(attemptNumber = 1, delayMs = 600L, targetDeviceId = "AA:BB:CC:DD:EE:01"),
            decision.action
        )
        assertEquals(1, state.retryCount)
        assertEquals(2_000L, state.lastRetryAtMs)

        // Duplicate callback before 600ms backoff elapses is suppressed
        val dup = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            activeBluetoothDeviceId = null,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 2_300L
        )
        assertEquals(BtRecoveryAction.None, dup.action)
        assertEquals(1, dup.state.retryCount)

        // Still not on BT after 600ms -> Retry #2 (1800ms)
        decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.SPEAKER,
            activeBluetoothDeviceId = null,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 2_600L
        )
        state = decision.state
        assertEquals(
            BtRecoveryAction.ScheduleRetry(attemptNumber = 2, delayMs = 1800L, targetDeviceId = "AA:BB:CC:DD:EE:01"),
            decision.action
        )
        assertEquals(2, state.retryCount)
        assertEquals(2_600L, state.lastRetryAtMs)
    }

    @Test
    fun retryCap_stopsAfterTwoAttempts() {
        var state = BtCallRecoveryState(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = "bt-endpoint-1",
            userManualRouteOverride = false,
            retryCount = 0,
            lastRetryAtMs = 0L
        )

        // Attempt 1
        var decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 10_000L
        )
        state = decision.state
        assertTrue(decision.action is BtRecoveryAction.ScheduleRetry)

        // Attempt 2
        decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 10_700L
        )
        state = decision.state
        assertTrue(decision.action is BtRecoveryAction.ScheduleRetry)
        assertEquals(BtCallRecoveryPolicy.MAX_RETRIES, state.retryCount)

        // Attempt 3 (and later) must be suppressed permanently for this drop
        val capped1 = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 13_000L
        )
        assertEquals(BtRecoveryAction.None, capped1.action)
        assertEquals(BtCallRecoveryPolicy.MAX_RETRIES, capped1.state.retryCount)

        val capped2 = BtCallRecoveryPolicy.onRouteChanged(
            state = capped1.state,
            route = CallAudioRoute.SPEAKER,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 60_000L
        )
        assertEquals(BtRecoveryAction.None, capped2.action)
    }

    @Test
    fun manualSwitchToSpeakerEarpieceOrWired_suppressesAutoRecoveryCompletely() {
        val base = BtCallRecoveryState(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = "bt-1"
        )

        for (manualRoute in listOf(CallAudioRoute.SPEAKER, CallAudioRoute.EARPIECE, CallAudioRoute.WIRED_HEADSET)) {
            val overridden = BtCallRecoveryPolicy.onManualRouteSelected(base, manualRoute)
            assertTrue("Expected override for $manualRoute", overridden.userManualRouteOverride)

            val decision = BtCallRecoveryPolicy.onRouteChanged(
                state = overridden,
                route = if (manualRoute == CallAudioRoute.WIRED_HEADSET) CallAudioRoute.EARPIECE else manualRoute,
                bluetoothAvailable = true,
                callActiveOrDialing = true,
                nowMs = 5_000L
            )
            assertEquals(BtRecoveryAction.None, decision.action)
            assertEquals(0, decision.state.retryCount)
        }
    }

    @Test
    fun tappingBluetoothAgain_reArmsRecovery() {
        val base = BtCallRecoveryState(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = "bt-1",
            retryCount = 2,
            lastRetryAtMs = 4_000L
        )

        // User switches to Speaker -> suppressed
        val speakerState = BtCallRecoveryPolicy.onManualRouteSelected(base, CallAudioRoute.SPEAKER)
        assertTrue(speakerState.userManualRouteOverride)

        // User taps Bluetooth again -> re-armed and counters/cooldown cleared
        val reArmed = BtCallRecoveryPolicy.onManualRouteSelected(speakerState, CallAudioRoute.BLUETOOTH, "bt-2")
        assertFalse(reArmed.userManualRouteOverride)
        assertTrue(reArmed.wasOnBluetooth)
        assertEquals("bt-2", reArmed.lastBluetoothDeviceId)
        assertEquals(0, reArmed.retryCount)
        assertEquals(0L, reArmed.lastRetryAtMs)

        // Subsequent unexpected drop triggers retry #1 targeting bt-2
        val decision = BtCallRecoveryPolicy.onRouteChanged(
            state = reArmed,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 4_500L
        )
        assertEquals(
            BtRecoveryAction.ScheduleRetry(attemptNumber = 1, delayMs = 600L, targetDeviceId = "bt-2"),
            decision.action
        )
    }

    @Test
    fun bluetoothReconnection_resetsRetryCountAndRespectsCooldown() {
        var state = BtCallRecoveryState(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = "bt-1",
            retryCount = 0
        )

        // Drop triggers retry #1
        var decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 10_000L
        )
        state = decision.state
        assertEquals(1, state.retryCount)

        // Bluetooth reconnects -> retryCount resets to 0 immediately
        decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.BLUETOOTH,
            activeBluetoothDeviceId = "bt-1",
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 10_700L
        )
        state = decision.state
        assertEquals(0, state.retryCount)
        assertEquals(BtRecoveryAction.None, decision.action)

        // Immediate flap within cooldown window is suppressed
        val flapDecision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 11_000L
        )
        assertEquals(BtRecoveryAction.None, flapDecision.action)

        // Drop after cooldown window triggers retry #1 cleanly again
        val afterCooldown = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            nowMs = 13_500L
        )
        assertEquals(
            BtRecoveryAction.ScheduleRetry(attemptNumber = 1, delayMs = 600L, targetDeviceId = "bt-1"),
            afterCooldown.action
        )
    }

    @Test
    fun newCall_resetsAllState() {
        val fresh = BtCallRecoveryPolicy.onNewCall()
        assertFalse(fresh.wasOnBluetooth)
        assertNull(fresh.lastBluetoothDeviceId)
        assertFalse(fresh.userManualRouteOverride)
        assertEquals(0, fresh.retryCount)
        assertEquals(0L, fresh.lastRetryAtMs)
    }

    @Test
    fun unavailableBluetoothDevice_doesNotTriggerRecovery() {
        val state = BtCallRecoveryState(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = "bt-1"
        )

        val decision = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = false,
            callActiveOrDialing = true,
            nowMs = 5_000L
        )
        assertEquals(BtRecoveryAction.None, decision.action)
        assertEquals(0, decision.state.retryCount)
    }

    @Test
    fun disabledSettingOrInactiveCallOrWiredDrop_doesNotTriggerRecovery() {
        val state = BtCallRecoveryState(
            wasOnBluetooth = true,
            lastBluetoothDeviceId = "bt-1"
        )

        val disabled = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            enabled = false,
            nowMs = 5_000L
        )
        assertEquals(BtRecoveryAction.None, disabled.action)

        val inactive = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.EARPIECE,
            bluetoothAvailable = true,
            callActiveOrDialing = false,
            enabled = true,
            nowMs = 5_000L
        )
        assertEquals(BtRecoveryAction.None, inactive.action)

        val wired = BtCallRecoveryPolicy.onRouteChanged(
            state = state,
            route = CallAudioRoute.WIRED_HEADSET,
            bluetoothAvailable = true,
            callActiveOrDialing = true,
            enabled = true,
            nowMs = 5_000L
        )
        assertEquals(BtRecoveryAction.None, wired.action)
    }

    @Test
    fun backupEngine_includesBtAutoReconnectPrefKey() {
        assertTrue(PhoneBackup.shouldIncludeKey(BtCallRecoveryPolicy.PREF_KEY))
        val json = PhoneBackup.exportJson(mapOf(BtCallRecoveryPolicy.PREF_KEY to false), exportedAtMs = 1_733_416_000_000L)
        val parsed = PhoneBackup.parseBackup(json)
        assertTrue(parsed is PhoneBackup.ParseResult.Ok)
        assertEquals(false, (parsed as PhoneBackup.ParseResult.Ok).entries[BtCallRecoveryPolicy.PREF_KEY])
    }
}
