package com.sahl.phone

/** Platform-independent classification of in-call audio outputs. */
enum class AudioOutputKind {
    EARPIECE,
    WIRED_HEADSET,
    SPEAKER,
    BLUETOOTH
}

/** Snapshot of an Android 14+ (API 34+) CallEndpoint for pure routing logic. */
data class AudioEndpointSnapshot(
    val id: String,
    val kind: AudioOutputKind,
    val name: String
)

/** Snapshot of a connected BluetoothDevice on Android 13 and below (API <= 33). */
data class LegacyBtDevice(
    val address: String,
    val name: String
)

/** Snapshot of CallAudioState on Android 13 and below (API <= 33). */
data class LegacyAudioSnapshot(
    val routeMask: Int,
    val supportedRouteMask: Int,
    val bluetoothDevices: List<LegacyBtDevice> = emptyList(),
    val activeBtAddress: String? = null
)

/** UI option rendered in the Sahl-styled audio output picker sheet. */
data class AudioOutputOption(
    val id: String,
    val kind: AudioOutputKind,
    val label: String,
    val isSelected: Boolean,
    val bluetoothAddress: String? = null
)

/** Target requested by the user or direct toggle. */
data class AudioRouteTarget(
    val kind: AudioOutputKind,
    val endpointId: String? = null,
    val legacyRoute: Int,
    val bluetoothAddress: String? = null
)

/** Ordered OEM-safe routing and fallback steps. */
enum class AudioFallbackStep {
    REQUEST_ENDPOINT,
    LEGACY_SET_AUDIO_ROUTE,
    AUDIO_MANAGER_COMM_DEVICE,
    AUDIO_MANAGER_SPEAKERPHONE,
    NONE
}

/** Confirmed audio button state strictly derived from system callbacks. */
data class ConfirmedAudioState(
    val kind: AudioOutputKind,
    val activeLabel: String,
    val isActiveHighlight: Boolean
)

/**
 * Pure, deterministic in-call audio routing policy shared by API 34+ CallEndpoint,
 * legacy API <= 33 CallAudioState, and AudioManager OEM fallbacks.
 */
object CallAudioRoutingPolicy {
    // Mirrors android.telecom.CallAudioState route bitmask constants for pure JVM tests.
    const val ROUTE_EARPIECE = 0x00000001
    const val ROUTE_BLUETOOTH = 0x00000002
    const val ROUTE_WIRED_HEADSET = 0x00000004
    const val ROUTE_SPEAKER = 0x00000008
    const val ROUTE_WIRED_OR_EARPIECE = ROUTE_EARPIECE or ROUTE_WIRED_HEADSET

    /** Legacy route id keys used when constructing AudioOutputOption on API <= 33. */
    const val LEGACY_ID_EARPIECE = "legacy:earpiece"
    const val LEGACY_ID_WIRED = "legacy:wired"
    const val LEGACY_ID_SPEAKER = "legacy:speaker"
    const val LEGACY_ID_BLUETOOTH_GENERIC = "legacy:bluetooth"

    /**
     * When zero Bluetooth devices are connected, directly toggle Speaker <-> Earpiece/Wired.
     * When one or more Bluetooth devices are connected, open the output picker bottom sheet.
     */
    fun shouldOpenPicker(bluetoothCount: Int): Boolean = bluetoothCount > 0

    /** Converts [AudioOutputKind] to the BT recovery policy route enum. */
    fun toBtPolicyRoute(kind: AudioOutputKind): CallAudioRoute = when (kind) {
        AudioOutputKind.BLUETOOTH -> CallAudioRoute.BLUETOOTH
        AudioOutputKind.SPEAKER -> CallAudioRoute.SPEAKER
        AudioOutputKind.WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
        AudioOutputKind.EARPIECE -> CallAudioRoute.EARPIECE
    }

    /** Maps a legacy CallAudioState route mask to [AudioOutputKind]. */
    fun kindFromLegacyRoute(routeMask: Int): AudioOutputKind = when (routeMask) {
        ROUTE_SPEAKER -> AudioOutputKind.SPEAKER
        ROUTE_BLUETOOTH -> AudioOutputKind.BLUETOOTH
        ROUTE_WIRED_HEADSET -> AudioOutputKind.WIRED_HEADSET
        else -> AudioOutputKind.EARPIECE
    }

    /** First routing step for the given Android API level and endpoint availability. */
    fun initialStep(sdkInt: Int, hasEndpoint: Boolean): AudioFallbackStep =
        if (sdkInt >= 34 && hasEndpoint) {
            AudioFallbackStep.REQUEST_ENDPOINT
        } else {
            AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE
        }

    /**
     * Computes the next OEM-safe fallback step if the previous step failed immediately
     * or failed to confirm via InCallService callback within the verification window.
     */
    fun resolveFallbackStep(
        sdkInt: Int,
        currentStep: AudioFallbackStep,
        confirmedMatchesTarget: Boolean
    ): AudioFallbackStep {
        if (confirmedMatchesTarget) return AudioFallbackStep.NONE
        return when (currentStep) {
            AudioFallbackStep.REQUEST_ENDPOINT -> AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE
            AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE -> when {
                sdkInt >= 31 -> AudioFallbackStep.AUDIO_MANAGER_COMM_DEVICE
                else -> AudioFallbackStep.AUDIO_MANAGER_SPEAKERPHONE
            }
            AudioFallbackStep.AUDIO_MANAGER_COMM_DEVICE,
            AudioFallbackStep.AUDIO_MANAGER_SPEAKERPHONE,
            AudioFallbackStep.NONE -> AudioFallbackStep.NONE
        }
    }

    /** Checks whether the confirmed system route matches the requested [target]. */
    fun matchesTarget(
        target: AudioRouteTarget,
        confirmedKind: AudioOutputKind,
        confirmedEndpointId: String? = null,
        confirmedBtAddress: String? = null
    ): Boolean {
        if (target.kind != confirmedKind) return false
        if (target.endpointId != null && confirmedEndpointId != null) {
            return target.endpointId == confirmedEndpointId
        }
        if (target.kind == AudioOutputKind.BLUETOOTH &&
            target.bluetoothAddress != null &&
            confirmedBtAddress != null
        ) {
            return target.bluetoothAddress == confirmedBtAddress
        }
        return true
    }

    /**
     * Resolves the direct Speaker toggle target on API 34+ with legacy route fallback
     * even when the OEM returns an empty CallEndpoint list.
     */
    fun resolveDirectToggleTargetApi34(
        endpoints: List<AudioEndpointSnapshot>,
        currentKind: AudioOutputKind
    ): AudioRouteTarget {
        return if (currentKind == AudioOutputKind.SPEAKER) {
            val wired = endpoints.firstOrNull { it.kind == AudioOutputKind.WIRED_HEADSET }
            val earpiece = endpoints.firstOrNull { it.kind == AudioOutputKind.EARPIECE }
            val chosen = wired ?: earpiece
            val kind = chosen?.kind ?: AudioOutputKind.EARPIECE
            AudioRouteTarget(
                kind = kind,
                endpointId = chosen?.id,
                legacyRoute = ROUTE_WIRED_OR_EARPIECE
            )
        } else {
            val speaker = endpoints.firstOrNull { it.kind == AudioOutputKind.SPEAKER }
            AudioRouteTarget(
                kind = AudioOutputKind.SPEAKER,
                endpointId = speaker?.id,
                legacyRoute = ROUTE_SPEAKER
            )
        }
    }

    /** Resolves the direct Speaker toggle target on API <= 33. */
    fun resolveDirectToggleTargetLegacy(snapshot: LegacyAudioSnapshot): AudioRouteTarget {
        return if (snapshot.routeMask == ROUTE_SPEAKER) {
            val hasWired = (snapshot.supportedRouteMask and ROUTE_WIRED_HEADSET) != 0
            AudioRouteTarget(
                kind = if (hasWired) AudioOutputKind.WIRED_HEADSET else AudioOutputKind.EARPIECE,
                endpointId = null,
                legacyRoute = ROUTE_WIRED_OR_EARPIECE
            )
        } else {
            AudioRouteTarget(
                kind = AudioOutputKind.SPEAKER,
                endpointId = null,
                legacyRoute = ROUTE_SPEAKER
            )
        }
    }

    /**
     * Builds ordered picker options from API 34+ CallEndpoints.
     * Selection is strictly tied to the confirmed [activeEndpointId].
     */
    fun resolveApi34Options(
        endpoints: List<AudioEndpointSnapshot>,
        activeEndpointId: String?,
        earpieceLabel: String,
        wiredLabel: String,
        speakerLabel: String,
        bluetoothFallbackLabel: String
    ): List<AudioOutputOption> {
        val unique = LinkedHashMap<String, AudioEndpointSnapshot>()
        for (ep in endpoints) {
            if (ep.id.isNotBlank() && !unique.containsKey(ep.id)) {
                unique[ep.id] = ep
            }
        }
        val order = mapOf(
            AudioOutputKind.WIRED_HEADSET to 0,
            AudioOutputKind.EARPIECE to 1,
            AudioOutputKind.SPEAKER to 2,
            AudioOutputKind.BLUETOOTH to 3
        )
        return unique.values
            .sortedBy { order[it.kind] ?: 4 }
            .map { ep ->
                val cleanName = ep.name.trim()
                val label = when (ep.kind) {
                    AudioOutputKind.SPEAKER -> speakerLabel
                    AudioOutputKind.EARPIECE -> earpieceLabel
                    AudioOutputKind.WIRED_HEADSET -> cleanName.takeIf { it.isNotEmpty() } ?: wiredLabel
                    AudioOutputKind.BLUETOOTH -> cleanName.takeIf { it.isNotEmpty() } ?: bluetoothFallbackLabel
                }
                AudioOutputOption(
                    id = ep.id,
                    kind = ep.kind,
                    label = label,
                    isSelected = activeEndpointId != null && ep.id == activeEndpointId,
                    bluetoothAddress = null
                )
            }
    }

    /**
     * Builds ordered picker options from legacy CallAudioState (API <= 33).
     * Selection is strictly tied to the confirmed [LegacyAudioSnapshot.routeMask]
     * and [LegacyAudioSnapshot.activeBtAddress].
     */
    fun resolveLegacyOptions(
        snapshot: LegacyAudioSnapshot,
        earpieceLabel: String,
        wiredLabel: String,
        speakerLabel: String,
        bluetoothFallbackLabel: String
    ): List<AudioOutputOption> {
        val options = ArrayList<AudioOutputOption>()
        val hasWired = (snapshot.supportedRouteMask and ROUTE_WIRED_HEADSET) != 0
        if (hasWired) {
            options.add(
                AudioOutputOption(
                    id = LEGACY_ID_WIRED,
                    kind = AudioOutputKind.WIRED_HEADSET,
                    label = wiredLabel,
                    isSelected = snapshot.routeMask == ROUTE_WIRED_HEADSET
                )
            )
        } else {
            options.add(
                AudioOutputOption(
                    id = LEGACY_ID_EARPIECE,
                    kind = AudioOutputKind.EARPIECE,
                    label = earpieceLabel,
                    isSelected = snapshot.routeMask == ROUTE_EARPIECE || snapshot.routeMask == 0
                )
            )
        }

        options.add(
            AudioOutputOption(
                id = LEGACY_ID_SPEAKER,
                kind = AudioOutputKind.SPEAKER,
                label = speakerLabel,
                isSelected = snapshot.routeMask == ROUTE_SPEAKER
            )
        )

        val uniqueBt = LinkedHashMap<String, LegacyBtDevice>()
        for (dev in snapshot.bluetoothDevices) {
            if (dev.address.isNotBlank() && !uniqueBt.containsKey(dev.address)) {
                uniqueBt[dev.address] = dev
            }
        }
        if (uniqueBt.isNotEmpty()) {
            val singleBt = uniqueBt.size == 1
            for (dev in uniqueBt.values) {
                val selected = snapshot.routeMask == ROUTE_BLUETOOTH && (
                    (snapshot.activeBtAddress != null && snapshot.activeBtAddress == dev.address) ||
                        (snapshot.activeBtAddress == null && singleBt)
                    )
                options.add(
                    AudioOutputOption(
                        id = "bt:${dev.address}",
                        kind = AudioOutputKind.BLUETOOTH,
                        label = dev.name.trim().takeIf { it.isNotEmpty() } ?: bluetoothFallbackLabel,
                        isSelected = selected,
                        bluetoothAddress = dev.address
                    )
                )
            }
        } else if ((snapshot.supportedRouteMask and ROUTE_BLUETOOTH) != 0) {
            options.add(
                AudioOutputOption(
                    id = LEGACY_ID_BLUETOOTH_GENERIC,
                    kind = AudioOutputKind.BLUETOOTH,
                    label = bluetoothFallbackLabel,
                    isSelected = snapshot.routeMask == ROUTE_BLUETOOTH
                )
            )
        }
        return options
    }

    /** Maps a confirmed system output into the Audio button's label and highlight flag. */
    fun resolveConfirmedState(
        kind: AudioOutputKind,
        activeName: String?,
        earpieceLabel: String,
        wiredLabel: String,
        speakerLabel: String,
        bluetoothFallbackLabel: String
    ): ConfirmedAudioState {
        val cleanName = activeName?.trim()?.takeIf { it.isNotEmpty() }
        return when (kind) {
            AudioOutputKind.SPEAKER -> ConfirmedAudioState(
                kind = kind,
                activeLabel = speakerLabel,
                isActiveHighlight = true
            )
            AudioOutputKind.BLUETOOTH -> ConfirmedAudioState(
                kind = kind,
                activeLabel = cleanName ?: bluetoothFallbackLabel,
                isActiveHighlight = true
            )
            AudioOutputKind.WIRED_HEADSET -> ConfirmedAudioState(
                kind = kind,
                activeLabel = cleanName ?: wiredLabel,
                isActiveHighlight = false
            )
            AudioOutputKind.EARPIECE -> ConfirmedAudioState(
                kind = kind,
                activeLabel = earpieceLabel,
                isActiveHighlight = false
            )
        }
    }
}
