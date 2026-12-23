package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioRoutingPolicyTest {
    private val ear = "Phone Earpiece"
    private val wired = "Wired headset"
    private val spk = "Speaker"
    private val btFallback = "Bluetooth"

    // --- Direct toggle vs Bluetooth picker sheet logic ---

    @Test
    fun shouldOpenPicker_onlyWhenBluetoothDevicesAreConnected() {
        assertFalse(CallAudioRoutingPolicy.shouldOpenPicker(0))
        assertTrue(CallAudioRoutingPolicy.shouldOpenPicker(1))
        assertTrue(CallAudioRoutingPolicy.shouldOpenPicker(2))
    }

    // --- API 34+ CallEndpoint selection & picker options ---

    @Test
    fun resolveApi34Options_ordersOutputsPreservesRealNamesAndMarksConfirmedEndpoint() {
        val endpoints = listOf(
            AudioEndpointSnapshot("bt-2", AudioOutputKind.BLUETOOTH, "Car Audio"),
            AudioEndpointSnapshot("spk-1", AudioOutputKind.SPEAKER, "Speaker"),
            AudioEndpointSnapshot("ear-1", AudioOutputKind.EARPIECE, "Earpiece"),
            AudioEndpointSnapshot("bt-1", AudioOutputKind.BLUETOOTH, "Galaxy Buds"),
            AudioEndpointSnapshot("bt-3", AudioOutputKind.BLUETOOTH, "   "),
            AudioEndpointSnapshot("bt-2", AudioOutputKind.BLUETOOTH, "Duplicate Car Audio")
        )

        val options = CallAudioRoutingPolicy.resolveApi34Options(
            endpoints = endpoints,
            activeEndpointId = "bt-2",
            earpieceLabel = ear,
            wiredLabel = wired,
            speakerLabel = spk,
            bluetoothFallbackLabel = btFallback
        )

        assertEquals(5, options.size)
        assertEquals(listOf("ear-1", "spk-1", "bt-2", "bt-1", "bt-3"), options.map { it.id })
        assertEquals(ear, options[0].label)
        assertEquals(spk, options[1].label)
        assertEquals("Car Audio", options[2].label)
        assertEquals("Galaxy Buds", options[3].label)
        assertEquals(btFallback, options[4].label)

        // Strictly only the confirmed active endpoint is selected
        assertEquals(listOf(false, false, true, false, false), options.map { it.isSelected })
    }

    @Test
    fun resolveDirectToggleTargetApi34_prefersWiredOverEarpieceAndHandlesEmptyList() {
        val endpointsWithWired = listOf(
            AudioEndpointSnapshot("ear-1", AudioOutputKind.EARPIECE, "Earpiece"),
            AudioEndpointSnapshot("wired-1", AudioOutputKind.WIRED_HEADSET, "USB-C Headset"),
            AudioEndpointSnapshot("spk-1", AudioOutputKind.SPEAKER, "Speaker")
        )

        // From speaker -> prefers wired headset
        val offSpeakerWired = CallAudioRoutingPolicy.resolveDirectToggleTargetApi34(
            endpoints = endpointsWithWired,
            currentKind = AudioOutputKind.SPEAKER
        )
        assertEquals(AudioOutputKind.WIRED_HEADSET, offSpeakerWired.kind)
        assertEquals("wired-1", offSpeakerWired.endpointId)
        assertEquals(CallAudioRoutingPolicy.ROUTE_WIRED_OR_EARPIECE, offSpeakerWired.legacyRoute)

        // From wired -> switches to speaker
        val toSpeaker = CallAudioRoutingPolicy.resolveDirectToggleTargetApi34(
            endpoints = endpointsWithWired,
            currentKind = AudioOutputKind.WIRED_HEADSET
        )
        assertEquals(AudioOutputKind.SPEAKER, toSpeaker.kind)
        assertEquals("spk-1", toSpeaker.endpointId)
        assertEquals(CallAudioRoutingPolicy.ROUTE_SPEAKER, toSpeaker.legacyRoute)

        // Empty endpoint list (OEM quirk) still yields valid legacy fallback target
        val fallbackToSpeaker = CallAudioRoutingPolicy.resolveDirectToggleTargetApi34(
            endpoints = emptyList(),
            currentKind = AudioOutputKind.EARPIECE
        )
        assertEquals(AudioOutputKind.SPEAKER, fallbackToSpeaker.kind)
        assertNull(fallbackToSpeaker.endpointId)
        assertEquals(CallAudioRoutingPolicy.ROUTE_SPEAKER, fallbackToSpeaker.legacyRoute)

        val fallbackOffSpeaker = CallAudioRoutingPolicy.resolveDirectToggleTargetApi34(
            endpoints = emptyList(),
            currentKind = AudioOutputKind.SPEAKER
        )
        assertEquals(AudioOutputKind.EARPIECE, fallbackOffSpeaker.kind)
        assertNull(fallbackOffSpeaker.endpointId)
        assertEquals(CallAudioRoutingPolicy.ROUTE_WIRED_OR_EARPIECE, fallbackOffSpeaker.legacyRoute)
    }

    // --- Legacy CallAudioState (API <= 33) options & direct toggle ---

    @Test
    fun resolveLegacyOptions_handlesMultipleBtDevicesAndWiredHeadset() {
        val snapshot = LegacyAudioSnapshot(
            routeMask = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            supportedRouteMask = CallAudioRoutingPolicy.ROUTE_WIRED_HEADSET or
                CallAudioRoutingPolicy.ROUTE_SPEAKER or
                CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            bluetoothDevices = listOf(
                LegacyBtDevice("AA:BB:CC:00:00:01", "Honor Earbuds"),
                LegacyBtDevice("AA:BB:CC:00:00:02", "Car Handsfree"),
                LegacyBtDevice("AA:BB:CC:00:00:01", "Duplicate")
            ),
            activeBtAddress = "AA:BB:CC:00:00:02"
        )

        val options = CallAudioRoutingPolicy.resolveLegacyOptions(
            snapshot = snapshot,
            earpieceLabel = ear,
            wiredLabel = wired,
            speakerLabel = spk,
            bluetoothFallbackLabel = btFallback
        )

        assertEquals(4, options.size)
        assertEquals(AudioOutputKind.WIRED_HEADSET, options[0].kind)
        assertEquals(wired, options[0].label)
        assertFalse(options[0].isSelected)

        assertEquals(AudioOutputKind.SPEAKER, options[1].kind)
        assertFalse(options[1].isSelected)

        assertEquals("Honor Earbuds", options[2].label)
        assertEquals("AA:BB:CC:00:00:01", options[2].bluetoothAddress)
        assertFalse(options[2].isSelected)

        assertEquals("Car Handsfree", options[3].label)
        assertEquals("AA:BB:CC:00:00:02", options[3].bluetoothAddress)
        assertTrue(options[3].isSelected)
    }

    @Test
    fun resolveLegacyOptions_singleBtWithNullActiveAddressAndGenericFallback() {
        val singleBt = LegacyAudioSnapshot(
            routeMask = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            supportedRouteMask = CallAudioRoutingPolicy.ROUTE_EARPIECE or
                CallAudioRoutingPolicy.ROUTE_SPEAKER or
                CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            bluetoothDevices = listOf(LegacyBtDevice("11:22:33:44:55:66", "AirPods Pro")),
            activeBtAddress = null
        )
        val singleOptions = CallAudioRoutingPolicy.resolveLegacyOptions(singleBt, ear, wired, spk, btFallback)
        assertEquals(3, singleOptions.size)
        assertTrue(singleOptions[2].isSelected)
        assertEquals("AirPods Pro", singleOptions[2].label)

        val genericBt = LegacyAudioSnapshot(
            routeMask = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            supportedRouteMask = CallAudioRoutingPolicy.ROUTE_EARPIECE or
                CallAudioRoutingPolicy.ROUTE_SPEAKER or
                CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            bluetoothDevices = emptyList(),
            activeBtAddress = null
        )
        val genericOptions = CallAudioRoutingPolicy.resolveLegacyOptions(genericBt, ear, wired, spk, btFallback)
        assertEquals(3, genericOptions.size)
        assertEquals(CallAudioRoutingPolicy.LEGACY_ID_BLUETOOTH_GENERIC, genericOptions[2].id)
        assertEquals(btFallback, genericOptions[2].label)
        assertTrue(genericOptions[2].isSelected)
    }

    @Test
    fun resolveDirectToggleTargetLegacy_togglesSpeakerAndWiredOrEarpiece() {
        val earpiece = LegacyAudioSnapshot(
            routeMask = CallAudioRoutingPolicy.ROUTE_EARPIECE,
            supportedRouteMask = CallAudioRoutingPolicy.ROUTE_EARPIECE or CallAudioRoutingPolicy.ROUTE_SPEAKER
        )
        val toSpeaker = CallAudioRoutingPolicy.resolveDirectToggleTargetLegacy(earpiece)
        assertEquals(AudioOutputKind.SPEAKER, toSpeaker.kind)
        assertEquals(CallAudioRoutingPolicy.ROUTE_SPEAKER, toSpeaker.legacyRoute)

        val speakerWithWired = LegacyAudioSnapshot(
            routeMask = CallAudioRoutingPolicy.ROUTE_SPEAKER,
            supportedRouteMask = CallAudioRoutingPolicy.ROUTE_WIRED_HEADSET or CallAudioRoutingPolicy.ROUTE_SPEAKER
        )
        val backToWired = CallAudioRoutingPolicy.resolveDirectToggleTargetLegacy(speakerWithWired)
        assertEquals(AudioOutputKind.WIRED_HEADSET, backToWired.kind)
        assertEquals(CallAudioRoutingPolicy.ROUTE_WIRED_OR_EARPIECE, backToWired.legacyRoute)
    }

    // --- OEM-safe fallback chain across Android versions ---

    @Test
    fun fallbackChain_progressesCorrectlyAcrossApiLevels() {
        // API 34+ with endpoint
        assertEquals(AudioFallbackStep.REQUEST_ENDPOINT, CallAudioRoutingPolicy.initialStep(34, hasEndpoint = true))
        assertEquals(
            AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE,
            CallAudioRoutingPolicy.resolveFallbackStep(34, AudioFallbackStep.REQUEST_ENDPOINT, confirmedMatchesTarget = false)
        )
        assertEquals(
            AudioFallbackStep.AUDIO_MANAGER_COMM_DEVICE,
            CallAudioRoutingPolicy.resolveFallbackStep(34, AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, confirmedMatchesTarget = false)
        )
        assertEquals(
            AudioFallbackStep.NONE,
            CallAudioRoutingPolicy.resolveFallbackStep(34, AudioFallbackStep.AUDIO_MANAGER_COMM_DEVICE, confirmedMatchesTarget = false)
        )

        // API 34+ without endpoint starts directly at legacy setAudioRoute
        assertEquals(AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, CallAudioRoutingPolicy.initialStep(34, hasEndpoint = false))

        // API 31-33 uses AudioManager.setCommunicationDevice fallback
        assertEquals(AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, CallAudioRoutingPolicy.initialStep(33, hasEndpoint = true))
        assertEquals(
            AudioFallbackStep.AUDIO_MANAGER_COMM_DEVICE,
            CallAudioRoutingPolicy.resolveFallbackStep(31, AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, confirmedMatchesTarget = false)
        )

        // API <= 30 uses AudioManager.isSpeakerphoneOn fallback
        assertEquals(AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, CallAudioRoutingPolicy.initialStep(30, hasEndpoint = false))
        assertEquals(
            AudioFallbackStep.AUDIO_MANAGER_SPEAKERPHONE,
            CallAudioRoutingPolicy.resolveFallbackStep(30, AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, confirmedMatchesTarget = false)
        )
        assertEquals(
            AudioFallbackStep.NONE,
            CallAudioRoutingPolicy.resolveFallbackStep(26, AudioFallbackStep.AUDIO_MANAGER_SPEAKERPHONE, confirmedMatchesTarget = false)
        )

        // Confirmed match immediately terminates fallback chain
        assertEquals(
            AudioFallbackStep.NONE,
            CallAudioRoutingPolicy.resolveFallbackStep(34, AudioFallbackStep.REQUEST_ENDPOINT, confirmedMatchesTarget = true)
        )
    }

    @Test
    fun matchesTarget_enforcesExactEndpointAndBluetoothAddressWhenPresent() {
        val btTarget = AudioRouteTarget(
            kind = AudioOutputKind.BLUETOOTH,
            endpointId = "ep-bt-2",
            legacyRoute = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            bluetoothAddress = "AA:BB:02"
        )
        assertTrue(CallAudioRoutingPolicy.matchesTarget(btTarget, AudioOutputKind.BLUETOOTH, confirmedEndpointId = "ep-bt-2"))
        assertFalse(CallAudioRoutingPolicy.matchesTarget(btTarget, AudioOutputKind.BLUETOOTH, confirmedEndpointId = "ep-bt-1"))
        assertFalse(CallAudioRoutingPolicy.matchesTarget(btTarget, AudioOutputKind.SPEAKER, confirmedEndpointId = "ep-spk"))

        val legacyBtTarget = AudioRouteTarget(
            kind = AudioOutputKind.BLUETOOTH,
            endpointId = null,
            legacyRoute = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
            bluetoothAddress = "AA:BB:02"
        )
        assertTrue(CallAudioRoutingPolicy.matchesTarget(legacyBtTarget, AudioOutputKind.BLUETOOTH, confirmedBtAddress = "AA:BB:02"))
        assertFalse(CallAudioRoutingPolicy.matchesTarget(legacyBtTarget, AudioOutputKind.BLUETOOTH, confirmedBtAddress = "AA:BB:01"))
    }

    @Test
    fun resolveConfirmedState_reflectsStrictHardwareRouteLabelsAndHighlight() {
        val speaker = CallAudioRoutingPolicy.resolveConfirmedState(AudioOutputKind.SPEAKER, null, ear, wired, spk, btFallback)
        assertEquals(spk, speaker.activeLabel)
        assertTrue(speaker.isActiveHighlight)

        val bt = CallAudioRoutingPolicy.resolveConfirmedState(AudioOutputKind.BLUETOOTH, "Car BT", ear, wired, spk, btFallback)
        assertEquals("Car BT", bt.activeLabel)
        assertTrue(bt.isActiveHighlight)

        val btBlank = CallAudioRoutingPolicy.resolveConfirmedState(AudioOutputKind.BLUETOOTH, " ", ear, wired, spk, btFallback)
        assertEquals(btFallback, btBlank.activeLabel)
        assertTrue(btBlank.isActiveHighlight)

        val wiredState = CallAudioRoutingPolicy.resolveConfirmedState(AudioOutputKind.WIRED_HEADSET, null, ear, wired, spk, btFallback)
        assertEquals(wired, wiredState.activeLabel)
        assertFalse(wiredState.isActiveHighlight)

        val earState = CallAudioRoutingPolicy.resolveConfirmedState(AudioOutputKind.EARPIECE, null, ear, wired, spk, btFallback)
        assertEquals(ear, earState.activeLabel)
        assertFalse(earState.isActiveHighlight)
    }
}
