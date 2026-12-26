package com.sahl.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person as NPerson
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract.PhoneLookup
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.DisconnectCause
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/** Who is calling: name from Sahl Contacts (Sahl Union) or Android contacts. */
data class Caller(val name: String?, val photo: String?, val saved: Boolean = true)

object Lookup {
    private val cache = ConcurrentHashMap<String, Caller>()
    private var clearedAt = System.currentTimeMillis()
    @Volatile private var fetchedCache: org.json.JSONObject? = null
    private val fetchedLock = Any()

    fun caller(c: Context, number: String): Caller {
        if (number.isBlank()) return Caller(null, null, false)
        if (System.currentTimeMillis() - clearedAt > 10 * 60_000L) { cache.clear(); clearedAt = System.currentTimeMillis() }
        cache[number]?.let { return it }
        var r = Caller(null, null, false)
        // 1) Sahl Union — Sahl Contacts answers for the family
        try {
            c.contentResolver.query(Uri.parse("content://com.sahl.contacts.union/lookup/" + Uri.encode(number)),
                null, null, null, null)?.use { if (it.moveToFirst()) r = Caller(it.getString(0), it.getString(2), true) }
        } catch (e: Exception) { }
        // 2) Fallback: Android contacts directly
        if (r.name == null) try {
            c.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)?.use {
                if (it.moveToFirst()) r = Caller(it.getString(0), it.getString(1), true)
            }
        } catch (e: Exception) { }
        // 3) Fallback: previously fetched carrier/network display name (not saved in contacts)
        if (r.name == null) {
            val fetched = fetchedName(c, number)
            if (fetched != null) r = Caller(fetched, null, false)
        }
        cache[number] = r
        return r
    }

    private fun fetchedObject(c: Context): org.json.JSONObject {
        fetchedCache?.let { return it }
        synchronized(fetchedLock) {
            fetchedCache?.let { return it }
            val parsed = try {
                org.json.JSONObject(Sahl.prefs(c).getString("fetched_names", "{}") ?: "{}")
            } catch (_: Exception) {
                org.json.JSONObject()
            }
            fetchedCache = parsed
            return parsed
        }
    }

    private fun fetchedName(c: Context, number: String): String? = try {
        val k = Norm.phoneKey(number)
        if (k.isEmpty()) null
        else synchronized(fetchedLock) { fetchedObject(c).optString(k).ifEmpty { null } }
    } catch (_: Exception) { null }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun remember(c: Context, number: String, name: String?) {
        if (number.isBlank() || name.isNullOrBlank()) return
        val cur = cache[number]
        if (cur != null && cur.name == null) cache[number] = Caller(name, cur.photo, false)
        val k = Norm.phoneKey(number)
        if (k.isNotEmpty()) {
            val app = c.applicationContext
            io.execute {
                try {
                    synchronized(fetchedLock) {
                        val obj = fetchedObject(app)
                        if (obj.optString(k) != name) {
                            obj.put(k, name)
                            Sahl.prefs(app).edit().putString("fetched_names", obj.toString()).apply()
                        }
                    }
                } catch (_: Exception) { }
            }
        }
    }

    fun cachedCaller(number: String): Caller? {
        if (number.isBlank()) return Caller(null, null, false)
        return cache[number]
    }

    fun batchEnrich(c: Context, items: List<Recent>): Boolean {
        val numbers = items.map { it.number }.filter { it.isNotBlank() }.distinct()
        if (numbers.isEmpty()) return false
        val before = numbers.associateWith { cache[it] }
        clearUnsaved()
        for (n in numbers) caller(c, n)
        for (x in items) {
            if (x.number.isNotBlank() && !x.name.isNullOrBlank() && caller(c, x.number).name == null) {
                remember(c, x.number, x.name)
            }
        }
        return numbers.any { n -> before[n] != cache[n] }
    }

    fun clearUnsaved() {
        cache.entries.removeIf { !it.value.saved }
    }

    fun clear() {
        cache.clear()
        synchronized(fetchedLock) { fetchedCache = null }
    }
}

fun Call.number(): String = details?.handle?.schemeSpecificPart ?: ""

fun Call.displayName(): String? =
    details?.callerDisplayName?.takeIf { it.isNotBlank() }
        ?: if (Build.VERSION.SDK_INT >= 30) details?.contactDisplayName?.takeIf { it.isNotBlank() } else null

@Suppress("DEPRECATION")
fun Call.st(): Int = if (Build.VERSION.SDK_INT >= 31) details.state else state

/** Holds the live calls and tells the screens when anything changes. */
object CallManager {
    val calls = mutableListOf<Call>()
    val listeners = mutableSetOf<() -> Unit>()
    var service: SahlInCallService? = null
    @Suppress("DEPRECATION")
    var audio: CallAudioState? = null
    var endpoint: CallEndpoint? = null
    var availableEndpoints: List<CallEndpoint> = emptyList()
    var muted: Boolean = false
    var lastDisconnectCause: Int? = null
    var btRecoveryState: BtCallRecoveryState = BtCallRecoveryPolicy.onNewCall()
    var btReconnecting: Boolean = false
    internal var btRecoveryCall: Call? = null
    internal val optimisticRecorded: MutableSet<Call> =
        Collections.newSetFromMap(IdentityHashMap<Call, Boolean>())

    internal fun recordOptimisticDisconnect(call: Call) {
        synchronized(optimisticRecorded) {
            if (!optimisticRecorded.add(call)) return
        }
        val details = call.details
        val number = call.number()
        val conn = details?.connectTimeMillis ?: 0L
        val wasOutgoing = if (Build.VERSION.SDK_INT >= 29) {
            details?.callDirection == Call.Details.DIRECTION_OUTGOING
        } else {
            call !in rang
        }
        val disconnectCode = details?.disconnectCause?.code
        val type = when {
            wasOutgoing -> CallLog.Calls.OUTGOING_TYPE
            conn > 0L -> CallLog.Calls.INCOMING_TYPE
            disconnectCode == DisconnectCause.REJECTED -> CallLog.Calls.REJECTED_TYPE
            else -> CallLog.Calls.MISSED_TYPE
        }
        val now = System.currentTimeMillis()
        val durationSec = if (conn > 0L) ((now - conn) / 1000L).coerceAtLeast(0L) else 0L
        val creation = details?.creationTimeMillis ?: 0L
        val dateMs = if (creation in (now - 86_400_000L)..(now + 5_000L)) creation else now
        val cached = Lookup.cachedCaller(number)
        val name = cached?.name ?: call.displayName()
        val photo = cached?.photo
        val accountId = details?.accountHandle?.id
        RecentsStore.prependOptimistic(
            Recent(
                ids = emptyList(),
                number = number,
                name = name,
                type = type,
                date = dateMs,
                duration = durationSec,
                count = 1,
                accountId = accountId,
                photoUri = photo,
                optimistic = true
            ),
            nowMs = now
        )
    }

    private var pendingBtRecovery: Runnable? = null
    private var pendingBtVerify: Runnable? = null
    private var pendingRouteVerify: Runnable? = null
    private var activeRouteTarget: AudioRouteTarget? = null
    private var activeRouteRequestToken: Int = 0
    private var usedAudioManagerFallback: Boolean = false

    private const val ROUTE_VERIFY_DELAY_MS = 550L

    private fun kindFromEndpointType(type: Int): AudioOutputKind? = when (type) {
        CallEndpoint.TYPE_SPEAKER -> AudioOutputKind.SPEAKER
        CallEndpoint.TYPE_BLUETOOTH -> AudioOutputKind.BLUETOOTH
        CallEndpoint.TYPE_WIRED_HEADSET -> AudioOutputKind.WIRED_HEADSET
        CallEndpoint.TYPE_EARPIECE -> AudioOutputKind.EARPIECE
        else -> null
    }

    @Suppress("DEPRECATION")
    fun confirmedOutputKind(): AudioOutputKind {
        if (Build.VERSION.SDK_INT >= 34) {
            endpoint?.let { ep -> kindFromEndpointType(ep.endpointType)?.let { return it } }
        }
        return CallAudioRoutingPolicy.kindFromLegacyRoute(audio?.route ?: CallAudioState.ROUTE_EARPIECE)
    }

    @Suppress("DEPRECATION")
    fun confirmedActiveBtAddress(): String? {
        if (Build.VERSION.SDK_INT >= 28 && audio?.route == CallAudioState.ROUTE_BLUETOOTH) {
            return try { audio?.activeBluetoothDevice?.address } catch (_: SecurityException) { null }
        }
        return null
    }

    @Suppress("DEPRECATION")
    fun confirmedActiveEndpointId(): String? =
        if (Build.VERSION.SDK_INT >= 34) endpoint?.identifier?.toString() else null

    @Suppress("DEPRECATION")
    fun confirmedBluetoothDevicesCount(): Int {
        if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            return availableEndpoints.count { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }
        }
        val a = audio ?: return 0
        if (Build.VERSION.SDK_INT >= 28) {
            val devices = try { a.supportedBluetoothDevices.toList() } catch (_: SecurityException) { emptyList() }
            if (devices.isNotEmpty()) return devices.size
        }
        return if ((a.supportedRouteMask and CallAudioState.ROUTE_BLUETOOTH) != 0) 1 else 0
    }

    @Suppress("DEPRECATION")
    fun isMuted(): Boolean = if (Build.VERSION.SDK_INT >= 34 && endpoint != null) muted else audio?.isMuted == true || muted

    fun isSpeaker(): Boolean = confirmedOutputKind() == AudioOutputKind.SPEAKER

    fun isBluetooth(): Boolean = confirmedOutputKind() == AudioOutputKind.BLUETOOTH

    fun isWiredHeadset(): Boolean = confirmedOutputKind() == AudioOutputKind.WIRED_HEADSET

    fun isEarpiece(): Boolean = confirmedOutputKind() == AudioOutputKind.EARPIECE

    fun hasBluetooth(): Boolean = confirmedBluetoothDevicesCount() > 0

    private fun readBtDeviceName(ctx: Context, device: android.bluetooth.BluetoothDevice?): String? {
        if (device == null) return null
        if (Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return null
        return try { device.name?.takeIf { it.isNotBlank() } } catch (_: SecurityException) { null }
    }

    private fun readBtDeviceAddress(device: android.bluetooth.BluetoothDevice?): String? {
        if (device == null) return null
        return try { device.address?.takeIf { it.isNotBlank() } } catch (_: SecurityException) { null }
    }

    @Suppress("DEPRECATION")
    fun activeOutputName(ctx: Context): String? {
        if (Build.VERSION.SDK_INT >= 34) {
            endpoint?.let { ep ->
                return ep.endpointName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
        val a = audio ?: return null
        if (a.route == CallAudioState.ROUTE_BLUETOOTH && Build.VERSION.SDK_INT >= 28) {
            val dev = try { a.activeBluetoothDevice } catch (_: SecurityException) { null }
            return readBtDeviceName(ctx, dev)
        }
        return null
    }

    @Suppress("DEPRECATION")
    fun firstAvailableBluetoothName(ctx: Context): String? {
        if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            return availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }
                ?.endpointName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }
        val a = audio ?: return null
        if (Build.VERSION.SDK_INT >= 28) {
            val active = try { a.activeBluetoothDevice } catch (_: SecurityException) { null }
            readBtDeviceName(ctx, active)?.let { return it }
            val devices = try { a.supportedBluetoothDevices.toList() } catch (_: SecurityException) { emptyList() }
            return devices.firstNotNullOfOrNull { readBtDeviceName(ctx, it) }
        }
        return null
    }

    @Suppress("DEPRECATION")
    fun buildAudioOptions(ctx: Context): List<AudioOutputOption> {
        val earpieceLbl = ctx.getString(R.string.earpiece)
        val wiredLbl = ctx.getString(R.string.wired_headset)
        val speakerLbl = ctx.getString(R.string.speaker)
        val btLbl = ctx.getString(R.string.bluetooth)
        if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            val snapshots = availableEndpoints.mapNotNull { ep ->
                val kind = kindFromEndpointType(ep.endpointType) ?: return@mapNotNull null
                AudioEndpointSnapshot(
                    id = ep.identifier.toString(),
                    kind = kind,
                    name = ep.endpointName?.toString().orEmpty()
                )
            }
            if (snapshots.isNotEmpty()) {
                return CallAudioRoutingPolicy.resolveApi34Options(
                    endpoints = snapshots,
                    activeEndpointId = endpoint?.identifier?.toString(),
                    earpieceLabel = earpieceLbl,
                    wiredLabel = wiredLbl,
                    speakerLabel = speakerLbl,
                    bluetoothFallbackLabel = btLbl
                )
            }
        }
        val a = audio ?: return emptyList()
        val btDevices = if (Build.VERSION.SDK_INT >= 28) {
            val list = try { a.supportedBluetoothDevices.toList() } catch (_: SecurityException) { emptyList() }
            list.mapNotNull { dev ->
                val addr = readBtDeviceAddress(dev) ?: return@mapNotNull null
                LegacyBtDevice(address = addr, name = readBtDeviceName(ctx, dev).orEmpty())
            }
        } else emptyList()
        return CallAudioRoutingPolicy.resolveLegacyOptions(
            snapshot = LegacyAudioSnapshot(
                routeMask = a.route,
                supportedRouteMask = a.supportedRouteMask,
                bluetoothDevices = btDevices,
                activeBtAddress = confirmedActiveBtAddress()
            ),
            earpieceLabel = earpieceLbl,
            wiredLabel = wiredLbl,
            speakerLabel = speakerLbl,
            bluetoothFallbackLabel = btLbl
        )
    }

    @Suppress("DEPRECATION")
    fun hasWiredHeadset(): Boolean {
        if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            return availableEndpoints.any { it.kindOrNull() == AudioOutputKind.WIRED_HEADSET }
        }
        val a = audio ?: return false
        return (a.supportedRouteMask and CallAudioState.ROUTE_WIRED_HEADSET) != 0
    }

    @android.annotation.SuppressLint("NewApi")
    private fun CallEndpoint.kindOrNull(): AudioOutputKind? = kindFromEndpointType(endpointType)

    private fun cancelPendingRouteVerify() {
        pendingRouteVerify?.let { main.removeCallbacks(it) }
        pendingRouteVerify = null
    }

    internal fun resetAudioRoutingFallback(svc: Context?) {
        activeRouteRequestToken++
        cancelPendingRouteVerify()
        activeRouteTarget = null
        if (usedAudioManagerFallback && svc != null) {
            usedAudioManagerFallback = false
            try {
                val am = svc.getSystemService(AudioManager::class.java) ?: return
                if (Build.VERSION.SDK_INT >= 31) {
                    am.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = false
                }
            } catch (_: Exception) { }
        } else {
            usedAudioManagerFallback = false
        }
    }

    internal fun onConfirmedRouteUpdated(svc: SahlInCallService) {
        val target = activeRouteTarget ?: return
        if (CallAudioRoutingPolicy.matchesTarget(
                target = target,
                confirmedKind = confirmedOutputKind(),
                confirmedEndpointId = confirmedActiveEndpointId(),
                confirmedBtAddress = confirmedActiveBtAddress()
            )
        ) {
            cancelPendingRouteVerify()
            activeRouteTarget = null
        }
    }

    fun cancelBtRecovery(clearBanner: Boolean = true) {
        pendingBtRecovery?.let { main.removeCallbacks(it) }
        pendingBtRecovery = null
        pendingBtVerify?.let { main.removeCallbacks(it) }
        pendingBtVerify = null
        if (clearBanner) btReconnecting = false
    }

    fun resetBtRecoveryForNewCall(call: Call?) {
        cancelBtRecovery()
        cancelPendingRouteVerify()
        activeRouteTarget = null
        btRecoveryCall = call
        btRecoveryState = BtCallRecoveryPolicy.onNewCall()
    }

    fun onUserSelectedAudioRoute(route: CallAudioRoute, bluetoothDeviceId: String? = null) {
        cancelBtRecovery()
        btRecoveryState = BtCallRecoveryPolicy.onManualRouteSelected(btRecoveryState, route, bluetoothDeviceId)
        changed()
    }

    fun reconnectBluetoothNow() {
        val svc = service ?: return
        if (!hasBluetooth()) return
        val targetId = btRecoveryState.lastBluetoothDeviceId
        val target = if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            val ep = availableEndpoints.firstOrNull {
                it.endpointType == CallEndpoint.TYPE_BLUETOOTH &&
                    targetId != null &&
                    it.identifier.toString() == targetId
            } ?: availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }
            AudioRouteTarget(
                kind = AudioOutputKind.BLUETOOTH,
                endpointId = ep?.identifier?.toString(),
                legacyRoute = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
                bluetoothAddress = targetId
            )
        } else {
            AudioRouteTarget(
                kind = AudioOutputKind.BLUETOOTH,
                endpointId = null,
                legacyRoute = CallAudioRoutingPolicy.ROUTE_BLUETOOTH,
                bluetoothAddress = targetId
            )
        }
        routeTo(target)
    }

    fun routeToOption(option: AudioOutputOption) {
        val legacyRoute = when (option.kind) {
            AudioOutputKind.SPEAKER -> CallAudioRoutingPolicy.ROUTE_SPEAKER
            AudioOutputKind.BLUETOOTH -> CallAudioRoutingPolicy.ROUTE_BLUETOOTH
            AudioOutputKind.WIRED_HEADSET,
            AudioOutputKind.EARPIECE -> CallAudioRoutingPolicy.ROUTE_WIRED_OR_EARPIECE
        }
        val endpointId = if (Build.VERSION.SDK_INT >= 34 && !option.id.startsWith("legacy:") && !option.id.startsWith("bt:")) {
            option.id
        } else null
        routeTo(
            AudioRouteTarget(
                kind = option.kind,
                endpointId = endpointId,
                legacyRoute = legacyRoute,
                bluetoothAddress = option.bluetoothAddress
            )
        )
    }

    fun routeToKind(kind: AudioOutputKind) {
        val legacyRoute = when (kind) {
            AudioOutputKind.SPEAKER -> CallAudioRoutingPolicy.ROUTE_SPEAKER
            AudioOutputKind.BLUETOOTH -> CallAudioRoutingPolicy.ROUTE_BLUETOOTH
            AudioOutputKind.WIRED_HEADSET,
            AudioOutputKind.EARPIECE -> CallAudioRoutingPolicy.ROUTE_WIRED_OR_EARPIECE
        }
        val endpointId = if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            when (kind) {
                AudioOutputKind.WIRED_HEADSET,
                AudioOutputKind.EARPIECE -> {
                    availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_WIRED_HEADSET }?.identifier?.toString()
                        ?: availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_EARPIECE }?.identifier?.toString()
                }
                AudioOutputKind.SPEAKER ->
                    availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_SPEAKER }?.identifier?.toString()
                AudioOutputKind.BLUETOOTH ->
                    availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }?.identifier?.toString()
            }
        } else null
        routeTo(
            AudioRouteTarget(
                kind = kind,
                endpointId = endpointId,
                legacyRoute = legacyRoute,
                bluetoothAddress = if (kind == AudioOutputKind.BLUETOOTH) btRecoveryState.lastBluetoothDeviceId else null
            )
        )
    }

    @Suppress("DEPRECATION")
    fun toggleSpeaker() {
        val target = if (Build.VERSION.SDK_INT >= 34 && availableEndpoints.isNotEmpty()) {
            val snapshots = availableEndpoints.mapNotNull { ep ->
                val kind = kindFromEndpointType(ep.endpointType) ?: return@mapNotNull null
                AudioEndpointSnapshot(ep.identifier.toString(), kind, ep.endpointName?.toString().orEmpty())
            }
            CallAudioRoutingPolicy.resolveDirectToggleTargetApi34(snapshots, confirmedOutputKind())
        } else {
            val a = audio
            CallAudioRoutingPolicy.resolveDirectToggleTargetLegacy(
                LegacyAudioSnapshot(
                    routeMask = a?.route ?: CallAudioState.ROUTE_EARPIECE,
                    supportedRouteMask = a?.supportedRouteMask ?: CallAudioState.ROUTE_WIRED_OR_EARPIECE
                )
            )
        }
        routeTo(target)
    }

    @Suppress("DEPRECATION")
    fun toggleBluetooth() {
        if (isBluetooth()) {
            routeToKind(if (audio != null && (audio!!.supportedRouteMask and CallAudioState.ROUTE_WIRED_HEADSET) != 0) AudioOutputKind.WIRED_HEADSET else AudioOutputKind.EARPIECE)
        } else {
            reconnectBluetoothNow()
        }
    }

    fun routeTo(target: AudioRouteTarget) {
        val svc = service ?: return
        val btId = if (target.kind == AudioOutputKind.BLUETOOTH) (target.endpointId ?: target.bluetoothAddress) else null
        onUserSelectedAudioRoute(CallAudioRoutingPolicy.toBtPolicyRoute(target.kind), btId)

        val token = ++activeRouteRequestToken
        cancelPendingRouteVerify()
        activeRouteTarget = target
        val step = CallAudioRoutingPolicy.initialStep(
            sdkInt = Build.VERSION.SDK_INT,
            hasEndpoint = Build.VERSION.SDK_INT >= 34 && target.endpointId != null &&
                availableEndpoints.any { it.identifier.toString() == target.endpointId }
        )
        executeRouteStep(svc, target, step, token)
    }

    private fun scheduleRouteVerify(
        svc: SahlInCallService,
        target: AudioRouteTarget,
        currentStep: AudioFallbackStep,
        token: Int
    ) {
        cancelPendingRouteVerify()
        val verify = Runnable {
            pendingRouteVerify = null
            if (service !== svc || token != activeRouteRequestToken || primary() == null) return@Runnable
            val matched = CallAudioRoutingPolicy.matchesTarget(
                target = target,
                confirmedKind = confirmedOutputKind(),
                confirmedEndpointId = confirmedActiveEndpointId(),
                confirmedBtAddress = confirmedActiveBtAddress()
            )
            if (matched) {
                activeRouteTarget = null
                return@Runnable
            }
            val next = CallAudioRoutingPolicy.resolveFallbackStep(
                sdkInt = Build.VERSION.SDK_INT,
                currentStep = currentStep,
                confirmedMatchesTarget = false
            )
            if (next != AudioFallbackStep.NONE) {
                executeRouteStep(svc, target, next, token)
            } else {
                activeRouteTarget = null
            }
        }
        pendingRouteVerify = verify
        main.postDelayed(verify, ROUTE_VERIFY_DELAY_MS)
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("NewApi")
    private fun executeRouteStep(
        svc: SahlInCallService,
        target: AudioRouteTarget,
        step: AudioFallbackStep,
        token: Int
    ) {
        if (service !== svc || token != activeRouteRequestToken) return
        when (step) {
            AudioFallbackStep.REQUEST_ENDPOINT -> {
                if (Build.VERSION.SDK_INT < 34) {
                    executeRouteStep(svc, target, AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE, token)
                    return
                }
                val ep = availableEndpoints.firstOrNull { it.identifier.toString() == target.endpointId }
                if (ep == null) {
                    val next = CallAudioRoutingPolicy.resolveFallbackStep(Build.VERSION.SDK_INT, step, false)
                    executeRouteStep(svc, target, next, token)
                    return
                }
                try {
                    svc.requestCallEndpointChange(
                        ep,
                        svc.mainExecutor,
                        object : android.os.OutcomeReceiver<Void, android.telecom.CallEndpointException> {
                            override fun onResult(result: Void?) {
                                main.post {
                                    if (service === svc && token == activeRouteRequestToken && activeRouteTarget != null) {
                                        scheduleRouteVerify(svc, target, step, token)
                                    }
                                }
                            }
                            override fun onError(error: android.telecom.CallEndpointException) {
                                main.post {
                                    if (service === svc && token == activeRouteRequestToken) {
                                        val next = CallAudioRoutingPolicy.resolveFallbackStep(Build.VERSION.SDK_INT, step, false)
                                        executeRouteStep(svc, target, next, token)
                                    }
                                }
                            }
                        }
                    )
                    scheduleRouteVerify(svc, target, step, token)
                } catch (_: Exception) {
                    val next = CallAudioRoutingPolicy.resolveFallbackStep(Build.VERSION.SDK_INT, step, false)
                    executeRouteStep(svc, target, next, token)
                }
            }
            AudioFallbackStep.LEGACY_SET_AUDIO_ROUTE -> {
                var dispatched = false
                if (target.kind == AudioOutputKind.BLUETOOTH && Build.VERSION.SDK_INT >= 28) {
                    val a = audio
                    if (a != null) {
                        val devices = try { a.supportedBluetoothDevices.toList() } catch (_: SecurityException) { emptyList() }
                        val dev = devices.firstOrNull {
                            target.bluetoothAddress != null && readBtDeviceAddress(it) == target.bluetoothAddress
                        } ?: devices.firstOrNull()
                        if (dev != null) {
                            try {
                                svc.requestBluetoothAudio(dev)
                                dispatched = true
                            } catch (_: Exception) { }
                        }
                    }
                }
                if (!dispatched) {
                    try {
                        svc.setAudioRoute(target.legacyRoute)
                        dispatched = true
                    } catch (_: Exception) { }
                }
                if (dispatched) {
                    scheduleRouteVerify(svc, target, step, token)
                } else {
                    val next = CallAudioRoutingPolicy.resolveFallbackStep(Build.VERSION.SDK_INT, step, false)
                    executeRouteStep(svc, target, next, token)
                }
            }
            AudioFallbackStep.AUDIO_MANAGER_COMM_DEVICE -> {
                if (Build.VERSION.SDK_INT >= 31) {
                    try {
                        val am = svc.getSystemService(AudioManager::class.java)
                        if (am != null) {
                            val devices = am.availableCommunicationDevices
                            val chosen: AudioDeviceInfo? = when (target.kind) {
                                AudioOutputKind.SPEAKER ->
                                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                                AudioOutputKind.WIRED_HEADSET ->
                                    devices.firstOrNull {
                                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                                    } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                                AudioOutputKind.EARPIECE ->
                                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                                AudioOutputKind.BLUETOOTH -> {
                                    val btCandidates = devices.filter {
                                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                                    }
                                    btCandidates.firstOrNull {
                                        target.bluetoothAddress != null && it.address == target.bluetoothAddress
                                    } ?: btCandidates.firstOrNull()
                                }
                            }
                            if (chosen != null) {
                                if (am.setCommunicationDevice(chosen)) {
                                    usedAudioManagerFallback = true
                                }
                            } else if (target.kind == AudioOutputKind.EARPIECE) {
                                am.clearCommunicationDevice()
                                usedAudioManagerFallback = false
                            }
                        }
                    } catch (_: Exception) { }
                }
                activeRouteTarget = null
            }
            AudioFallbackStep.AUDIO_MANAGER_SPEAKERPHONE -> {
                try {
                    val am = svc.getSystemService(AudioManager::class.java)
                    if (am != null) {
                        when (target.kind) {
                            AudioOutputKind.SPEAKER -> {
                                if (am.isBluetoothScoOn) am.stopBluetoothSco()
                                am.isSpeakerphoneOn = true
                                usedAudioManagerFallback = true
                            }
                            AudioOutputKind.BLUETOOTH -> {
                                am.isSpeakerphoneOn = false
                                try {
                                    am.startBluetoothSco()
                                    am.isBluetoothScoOn = true
                                    usedAudioManagerFallback = true
                                } catch (_: Exception) { }
                            }
                            AudioOutputKind.WIRED_HEADSET,
                            AudioOutputKind.EARPIECE -> {
                                if (am.isBluetoothScoOn) {
                                    try { am.stopBluetoothSco(); am.isBluetoothScoOn = false } catch (_: Exception) { }
                                }
                                am.isSpeakerphoneOn = false
                                usedAudioManagerFallback = false
                            }
                        }
                    }
                } catch (_: Exception) { }
                activeRouteTarget = null
            }
            AudioFallbackStep.NONE -> {
                activeRouteTarget = null
            }
        }
    }

    @Suppress("DEPRECATION")
    internal fun evaluateBtRecovery(svc: SahlInCallService) {
        val call = primary()
        if (call == null) {
            resetBtRecoveryForNewCall(null)
            return
        }
        val st = call.st()
        val callActiveOrDialing = st == Call.STATE_ACTIVE || st == Call.STATE_DIALING || st == Call.STATE_CONNECTING

        val currentRoute: CallAudioRoute
        val activeBtId: String?
        if (Build.VERSION.SDK_INT >= 34) {
            currentRoute = when (endpoint?.endpointType) {
                CallEndpoint.TYPE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
                CallEndpoint.TYPE_SPEAKER -> CallAudioRoute.SPEAKER
                CallEndpoint.TYPE_EARPIECE -> CallAudioRoute.EARPIECE
                CallEndpoint.TYPE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
                else -> CallAudioRoute.OTHER
            }
            activeBtId = if (endpoint?.endpointType == CallEndpoint.TYPE_BLUETOOTH) {
                endpoint?.identifier?.toString()
            } else null
        } else {
            val a = audio
            currentRoute = when (a?.route) {
                CallAudioState.ROUTE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
                CallAudioState.ROUTE_SPEAKER -> CallAudioRoute.SPEAKER
                CallAudioState.ROUTE_EARPIECE -> CallAudioRoute.EARPIECE
                CallAudioState.ROUTE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
                else -> CallAudioRoute.OTHER
            }
            activeBtId = if (a?.route == CallAudioState.ROUTE_BLUETOOTH && Build.VERSION.SDK_INT >= 28) {
                try { a.activeBluetoothDevice?.address } catch (_: SecurityException) { null }
            } else null
        }

        val enabled = Sahl.prefs(svc).getBoolean(BtCallRecoveryPolicy.PREF_KEY, true)
        val decision = BtCallRecoveryPolicy.onRouteChanged(
            state = btRecoveryState,
            route = currentRoute,
            activeBluetoothDeviceId = activeBtId,
            bluetoothAvailable = hasBluetooth(),
            callActiveOrDialing = callActiveOrDialing,
            enabled = enabled,
            nowMs = System.currentTimeMillis()
        )
        btRecoveryState = decision.state

        if (currentRoute == CallAudioRoute.BLUETOOTH || !enabled || !callActiveOrDialing ||
            btRecoveryState.userManualRouteOverride || !hasBluetooth()
        ) {
            cancelBtRecovery()
            return
        }

        when (val action = decision.action) {
            is BtRecoveryAction.ScheduleRetry -> {
                cancelBtRecovery(clearBanner = false)
                btReconnecting = true
                val task = Runnable {
                    pendingBtRecovery = null
                    if (service !== svc || primary() == null || btRecoveryState.userManualRouteOverride ||
                        isBluetooth() || !hasBluetooth()
                    ) {
                        cancelBtRecovery()
                        changed()
                        return@Runnable
                    }
                    requestBluetoothAudioRoute(svc, action.targetDeviceId)
                    val verify = Runnable {
                        pendingBtVerify = null
                        if (service === svc && !isBluetooth()) {
                            evaluateBtRecovery(svc)
                            if (pendingBtRecovery == null) btReconnecting = false
                            changed()
                        }
                    }
                    pendingBtVerify = verify
                    main.postDelayed(verify, 450L)
                }
                pendingBtRecovery = task
                main.postDelayed(task, action.delayMs)
            }
            BtRecoveryAction.None -> {
                if (pendingBtRecovery == null && pendingBtVerify == null) {
                    btReconnecting = false
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestBluetoothAudioRoute(svc: SahlInCallService, targetDeviceId: String?) {
        if (Build.VERSION.SDK_INT >= 34) {
            val btEndpoint = availableEndpoints.firstOrNull {
                it.endpointType == CallEndpoint.TYPE_BLUETOOTH &&
                    targetDeviceId != null &&
                    it.identifier.toString() == targetDeviceId
            } ?: availableEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }
            if (btEndpoint != null) {
                svc.requestCallEndpointChange(
                    btEndpoint,
                    svc.mainExecutor,
                    object : android.os.OutcomeReceiver<Void, android.telecom.CallEndpointException> {
                        override fun onResult(result: Void?) {
                            // Confirmed via onCallEndpointChanged.
                        }
                        override fun onError(error: android.telecom.CallEndpointException) {
                            main.post {
                                if (service === svc) {
                                    evaluateBtRecovery(svc)
                                    changed()
                                }
                            }
                        }
                    }
                )
            }
            return
        }
        val a = audio
        if (Build.VERSION.SDK_INT >= 28 && a != null) {
            val devices = try { a.supportedBluetoothDevices.toList() } catch (_: SecurityException) { emptyList() }
            val dev = devices.firstOrNull { targetDeviceId != null && it.address == targetDeviceId }
                ?: devices.firstOrNull()
            if (dev != null) {
                try {
                    svc.requestBluetoothAudio(dev)
                    return
                } catch (_: Exception) { }
            }
        }
        try {
            svc.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
        } catch (_: Exception) { }
    }

    private val main = Handler(Looper.getMainLooper())

    fun changed() = main.post { listeners.toList().forEach { it() }; service?.let { Notifs.update(it) } }

    /** Calls that rang on this phone (incoming), to spot missed ones. */
    val rang = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Call, Boolean>())
    private val lastState = java.util.WeakHashMap<Call, Int>()

    private fun pulse(c: Context?, ms: Long) {
        if (c == null || !Sahl.prefs(c).getBoolean("vibrate_connect", true)) return
        try {
            val v = c.getSystemService(android.os.Vibrator::class.java) ?: return
            v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) { }
    }

    val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            val prev = lastState.put(call, state)
            if (state != Call.STATE_RINGING) CallerAnnouncer.stop()
            if (state == Call.STATE_ACTIVE && (prev == Call.STATE_DIALING || prev == Call.STATE_CONNECTING)) pulse(service, 45L)
            if (state == Call.STATE_DISCONNECTED && prev == Call.STATE_ACTIVE) pulse(service, 30L)
            service?.let { Lookup.remember(it, call.number(), call.displayName()) }
            if (state == Call.STATE_DISCONNECTED) {
                lastDisconnectCause = call.details?.disconnectCause?.code
                recordOptimisticDisconnect(call)
            }
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                if (primary() == null) resetBtRecoveryForNewCall(null)
            } else if (state == Call.STATE_ACTIVE || state == Call.STATE_DIALING) {
                service?.let { evaluateBtRecovery(it) }
            }
            if (calls.none { it.st() == Call.STATE_RINGING }) FlipSilence.stop()
            changed()
        }
        override fun onDetailsChanged(call: Call, details: Call.Details) {
            service?.let { Lookup.remember(it, call.number(), call.displayName()) }
            if (call.st() == Call.STATE_DISCONNECTED) lastDisconnectCause = details.disconnectCause?.code
            changed()
        }
    }

    /** The call the screen should show (ignoring calls already disconnecting/disconnected). */
    fun primary(): Call? {
        val live = calls.filter { it.st() != Call.STATE_DISCONNECTED && it.st() != Call.STATE_DISCONNECTING }
        return live.firstOrNull { it.st() == Call.STATE_RINGING }
            ?: live.firstOrNull { it.st() in listOf(Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_HOLDING) }
            ?: live.firstOrNull()
    }
}

class SahlInCallService : InCallService() {
    override fun onCreate() {
        super.onCreate()
        PrayerSilence.refreshAsync(this)
        SahlPrayerStateClient.refreshAsync(this)
    }

    override fun onCallAdded(call: Call) {
        if (call.st() == Call.STATE_DISCONNECTED || call.st() == Call.STATE_DISCONNECTING) return
        CallManager.lastDisconnectCause = null
        Lookup.remember(this, call.number(), call.displayName())
        val wasEmpty = CallManager.calls.none { it.st() != Call.STATE_DISCONNECTED && it.st() != Call.STATE_DISCONNECTING }
        CallManager.service = this
        CallManager.calls.add(call)
        if (wasEmpty || CallManager.btRecoveryCall == null) {
            CallManager.resetBtRecoveryForNewCall(call)
        }
        call.registerCallback(CallManager.callback)
        if (call.st() == Call.STATE_RINGING) {
            CallManager.rang.add(call)
            SahlPrayerStateClient.refreshAsync(this)
            val silenced = PrayerSilence.onRinging(this, call)
            FlipSilence.start(this)
            if (!silenced) {
                val n = call.number()
                val who = Lookup.caller(this, n).name ?: call.displayName() ?: n
                CallerAnnouncer.announce(this, who)
            }
        }
        CallManager.evaluateBtRecovery(this)
        Notifs.update(this)
        // Always bring up the Sahl call screen — Android lets the default phone app do this,
        // so incoming calls appear on their own (screen off or on), not only as a notification.
        openScreen(this)
        CallManager.changed()
    }

    override fun onCallRemoved(call: Call) {
        if (PrayerSilence.silenced === call) PrayerSilence.silenced = null
        CallManager.recordOptimisticDisconnect(call)
        CallerAnnouncer.stop()
        // Answered call ended → offer a note; missed calls → refresh the widget
        try {
            val app = applicationContext
            val conn = call.details.connectTimeMillis
            val num = call.number()
            val callTs = call.details.creationTimeMillis.takeIf { it > 0L } ?: conn.takeIf { it > 0L } ?: System.currentTimeMillis()
            if (conn > 0) {
                val dur = ((System.currentTimeMillis() - conn) / 1000L).coerceAtLeast(0L)
                val pm = getSystemService(android.os.PowerManager::class.java)
                val km = getSystemService(android.app.KeyguardManager::class.java)
                val showPost = Sahl.prefs(this).getBoolean("post_call_card", true) && num.isNotBlank() &&
                    pm?.isInteractive == true && km?.isKeyguardLocked != true
                val postIntent = Intent(this, PostCallActivity::class.java)
                    .putExtra("number", num)
                    .putExtra("dur", dur)
                    .putExtra("callTimestamp", callTs)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val launched = if (showPost && InCallActivity.isForeground) {
                    try { startActivity(postIntent); true } catch (e: Exception) { false }
                } else false
                Thread {
                    try {
                        CallNotes.offer(app, num, callTs)
                        if (showPost && !launched) {
                            val c = Sahl.wrap(app)
                            val nm = app.getSystemService(NotificationManager::class.java) ?: return@Thread
                            nm.createNotificationChannel(NotificationChannel("post_call", c.getString(R.string.post_call_setting), NotificationManager.IMPORTANCE_HIGH))
                            val who = Lookup.caller(app, num).name ?: num
                            val pi = PendingIntent.getActivity(app, 902, postIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                            val durStr = if (dur >= 3600) "%d:%02d:%02d".format(dur / 3600, dur / 60 % 60, dur % 60) else "%d:%02d".format(dur / 60, dur % 60)
                            val subtitle = c.getString(R.string.call_ended_dur, durStr)
                            val badge = c.getString(R.string.notif_badge_time, c.getString(R.string.ended), CallNotificationTimestamp.format(app, callTs))
                            val b = SahlNotif.apply(app, Notification.Builder(app, "post_call"))
                                .setContentTitle(who)
                                .setContentText(subtitle)
                                .setContentIntent(pi).setAutoCancel(true).setTimeoutAfter(5 * 60_000L)
                            CallNotificationTimestamp.applyWhen(b, callTs)
                            SahlNotifCard.apply(
                                ctx = app,
                                builder = b,
                                tone = SahlNotifCard.Tone.POST_CALL,
                                badge = badge,
                                headline = who,
                                subtitle = subtitle,
                                meta = num.takeIf { it != who },
                                whenMs = callTs,
                            )
                            nm.notify(902, b.build())
                        }
                    } catch (_: Exception) { }
                }.start()
            } else if (call in CallManager.rang) {
                Thread {
                    try { PrayerMissed.onMissed(app, num, callTs) } catch (_: Exception) { }
                }.start()
            } else if (Build.VERSION.SDK_INT >= 29 && call.details.callDirection == Call.Details.DIRECTION_OUTGOING) {
                Thread {
                    try { Followup.onUnanswered(app, call) } catch (_: Exception) { }
                }.start()
            }
        } catch (e: Exception) { }
        CallManager.rang.remove(call)
        if (CallManager.calls.none { it !== call && it.st() == Call.STATE_RINGING }) FlipSilence.stop()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ MissedWidget.refresh(this) }, 1500)
        call.unregisterCallback(CallManager.callback)
        CallManager.calls.remove(call)
        synchronized(CallManager.optimisticRecorded) { CallManager.optimisticRecorded.remove(call) }
        if (CallManager.primary() == null) {
            CallManager.resetBtRecoveryForNewCall(null)
            CallManager.resetAudioRoutingFallback(this)
        }
        Notifs.update(this)
        CallManager.changed()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    @Deprecated("Deprecated in API 34")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        CallManager.audio = audioState
        CallManager.onConfirmedRouteUpdated(this)
        if (Build.VERSION.SDK_INT < 34 || CallManager.endpoint == null) {
            CallManager.evaluateBtRecovery(this)
        }
        CallManager.changed()
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        CallManager.endpoint = callEndpoint
        CallManager.onConfirmedRouteUpdated(this)
        CallManager.evaluateBtRecovery(this)
        CallManager.changed()
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        CallManager.availableEndpoints = availableEndpoints
        CallManager.evaluateBtRecovery(this)
        CallManager.changed()
    }

    override fun onMuteStateChanged(isMuted: Boolean) {
        CallManager.muted = isMuted
        CallManager.changed()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        cleanup()
    }

    private fun cleanup() {
        CallerAnnouncer.shutdown()
        PrayerSilence.silenced = null
        if (CallManager.service === this) {
            CallManager.resetBtRecoveryForNewCall(null)
            CallManager.resetAudioRoutingFallback(this)
            CallManager.service = null
            CallManager.audio = null
            CallManager.endpoint = null
            CallManager.availableEndpoints = emptyList()
            CallManager.muted = false
            CallManager.calls.clear()
            Notifs.cancel(this)
            CallManager.changed()
        }
    }

    companion object {
        fun openScreen(c: Context) {
            try {
                c.startActivity(Intent(c, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
        }
    }
}

/** Incoming / ongoing call notifications (full-screen on the lock screen). */
object Notifs {
    private const val ID_IN = 77
    private const val ID_ON = 78
    private const val CH_IN = "calls_ring"   // new channel id so the high-priority settings apply
    private const val CH_ON = "calls_ongoing"

    const val EXTRA_CALL_KEY = "call_key"

    fun callKey(call: Call): String = "${call.details?.creationTimeMillis ?: 0L}:${call.number()}"

    private fun pi(c: Context, code: Int, action: String, callKey: String) = PendingIntent.getBroadcast(c, code,
        Intent(c, CallActionReceiver::class.java).setAction(action).putExtra(EXTRA_CALL_KEY, callKey),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun cancel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.let {
            it.cancel(ID_IN)
            it.cancel(ID_ON)
        }
    }

    fun update(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val call = CallManager.primary()
        if (call == null) { nm.cancel(ID_IN); nm.cancel(ID_ON); return }
        val c = Sahl.wrap(ctx)
        nm.createNotificationChannel(NotificationChannel(CH_IN, c.getString(R.string.incoming), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null as AudioAttributes?)   // Android plays the ringtone itself
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(false)
        })
        try { nm.deleteNotificationChannel("incoming") } catch (e: Exception) { }
        nm.createNotificationChannel(NotificationChannel(CH_ON, c.getString(R.string.ongoing), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null as AudioAttributes?)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        try { nm.deleteNotificationChannel("ongoing") } catch (e: Exception) { }
        val num = call.number()
        val who = Lookup.caller(ctx, num).name ?: call.displayName() ?: num.ifBlank { c.getString(R.string.private_number) }
        val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ringing = call.st() == Call.STATE_RINGING
        val connectedAt = call.details.connectTimeMillis
        val ck = callKey(call)
        val decline = pi(ctx, 2, "decline", ck); val answer = pi(ctx, 3, "answer", ck); val hang = pi(ctx, 4, "end", ck)

        fun baseBuilder(channel: String): Notification.Builder {
            val b = SahlNotif.apply(ctx, Notification.Builder(ctx, channel))
                .setOngoing(true).setContentIntent(open)
                .setCategory(Notification.CATEGORY_CALL).setContentTitle(who)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentText(c.getString(if (ringing) R.string.incoming else R.string.ongoing))
            if (!ringing && call.st() == Call.STATE_ACTIVE && connectedAt > 0) {
                b.setWhen(connectedAt).setShowWhen(true).setUsesChronometer(true)
            } else {
                val createdAt = call.details.creationTimeMillis
                if (createdAt > 0L) CallNotificationTimestamp.applyWhen(b, createdAt)
            }
            return b
        }

        if (ringing) {
            nm.cancel(ID_ON)
            val b = baseBuilder(CH_IN).setFullScreenIntent(open, true)
            if (Build.VERSION.SDK_INT >= 31) {
                val person = NPerson.Builder().setName(who).setImportant(true).build()
                b.setStyle(Notification.CallStyle.forIncomingCall(person, decline, answer))
            } else {
                b.addAction(Notification.Action.Builder(null, c.getString(R.string.decline), decline).build())
                b.addAction(Notification.Action.Builder(null, c.getString(R.string.answer), answer).build())
            }
            try { nm.notify(ID_IN, b.build()) } catch (e: Exception) { }
        } else {
            nm.cancel(ID_IN)
            val posted = if (Build.VERSION.SDK_INT >= 31) {
                try {
                    val person = NPerson.Builder().setName(who).setImportant(true).build()
                    val b = baseBuilder(CH_ON).setStyle(Notification.CallStyle.forOngoingCall(person, hang))
                    nm.notify(ID_ON, b.build())
                    true
                } catch (e: Exception) { false }
            } else false
            if (!posted) {
                val b = baseBuilder(CH_ON)
                    .addAction(Notification.Action.Builder(null, c.getString(R.string.end), hang).build())
                try { nm.notify(ID_ON, b.build()) } catch (e: Exception) { }
            }
        }
    }
}

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val targetKey = intent.getStringExtra(Notifs.EXTRA_CALL_KEY)
        val call = if (!targetKey.isNullOrEmpty()) {
            CallManager.calls.firstOrNull {
                it.st() != Call.STATE_DISCONNECTED &&
                    it.st() != Call.STATE_DISCONNECTING &&
                    Notifs.callKey(it) == targetKey
            } ?: CallManager.primary()
        } else {
            CallManager.primary()
        }
        if (call == null) { Notifs.cancel(ctx); return }
        when (intent.action) {
            "answer" -> { call.answer(VideoProfile.STATE_AUDIO_ONLY); SahlInCallService.openScreen(ctx) }
            "decline" -> {
                if (call.st() == Call.STATE_RINGING) call.reject(false, null) else call.disconnect()
                Notifs.cancel(ctx)
            }
            "end" -> { call.disconnect(); Notifs.cancel(ctx) }
        }
    }
}

/** Placing calls, with a SIM choice when the phone has two. */
@SuppressLint("MissingPermission")
object Dialer {
    /** Places a call; [onPlaced] runs only if the call is placed, [done] runs after placement or cancellation. */
    fun call(a: Activity, number: String, forceAskSim: Boolean = false, done: () -> Unit = {}, onPlaced: () -> Unit = {}) {
        val n = number.trim()
        if (n.isEmpty()) { done(); return }
        val tm = a.getSystemService(TelecomManager::class.java)
        val accounts: List<PhoneAccountHandle> = try { tm.callCapablePhoneAccounts } catch (e: SecurityException) { emptyList() }
        val defaultAcc = try { tm.getDefaultOutgoingPhoneAccount("tel") } catch (e: Exception) { null }
        if (accounts.size > 1 && defaultAcc == null) {
            if (!forceAskSim) {
                val pref = SimMemory.preferred(a, n, accounts)
                if (pref != null) { place(a, n, pref); onPlaced(); done(); return }
            }
            val labels = accounts.map { h -> try { tm.getPhoneAccount(h)?.label?.toString() } catch (e: Exception) { null } ?: h.id }
            if (a is SahlActivity) {
                val items = accounts.mapIndexed { i, h ->
                    Triple(R.drawable.ic_call, labels[i]) {
                        SimMemory.remember(a, n, h.id)
                        place(a, n, h); onPlaced(); done()
                    }
                }
                a.sheet(a.getString(R.string.choose_sim), items, onCancel = done)
            } else {
                var picked = false
                AlertDialog.Builder(a).setTitle(R.string.choose_sim)
                    .setItems(labels.toTypedArray()) { _, i ->
                        picked = true
                        SimMemory.remember(a, n, accounts[i].id)
                        place(a, n, accounts[i]); onPlaced(); done()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .setOnDismissListener { if (!picked) done() }
                    .show()
            }
        } else { place(a, n, null); onPlaced(); done() }
    }

    private fun place(a: Activity, n: String, acc: PhoneAccountHandle?) {
        val uri = Uri.fromParts("tel", n, null)
        try {
            val extras = Bundle()
            if (acc != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, acc)
            a.getSystemService(TelecomManager::class.java).placeCall(uri, extras)
        } catch (e: SecurityException) {
            a.startActivity(Intent(Intent.ACTION_DIAL, uri))
        }
    }

    fun isDefault(c: Context): Boolean {
        val tm = c.getSystemService(TelecomManager::class.java)
        if (tm?.defaultDialerPackage == c.packageName) return true
        return Build.VERSION.SDK_INT >= 29 &&
            c.getSystemService(android.app.role.RoleManager::class.java)
                ?.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER) == true
    }
}
