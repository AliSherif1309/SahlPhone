package com.sahl.phone

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Bilingual Arabic/English offline caller-name announcement via TextToSpeech. */
object CallerAnnouncer {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingText: String? = null

    fun mode(c: Context): String = Sahl.prefs(c).getString("announce_caller", "off") ?: "off"

    private fun hasHeadset(c: Context): Boolean {
        val am = c.getSystemService(AudioManager::class.java) ?: return false
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { d ->
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    fun announce(c: Context, text: String) {
        if (text.isBlank()) return
        val m = mode(c)
        if (m == "off") return
        val am = c.getSystemService(AudioManager::class.java) ?: return
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        if (PrayerSilence.inPrayer(c)) return
        if (m == "headset" && !hasHeadset(c)) return

        pendingText = text
        if (tts == null) {
            tts = TextToSpeech(c.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) pendingText?.let { speak(it) }
            }
        } else if (ready) {
            speak(text)
        }
    }

    private fun speak(text: String) {
        val t = tts ?: return
        val isArabic = text.any { it in '\u0600'..'\u06FF' }
        val loc = if (isArabic) Locale("ar") else Locale.US
        try {
            t.language = loc
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sahl_caller")
        } catch (e: Exception) { }
    }

    fun stop() {
        pendingText = null
        try { tts?.stop() } catch (e: Exception) { }
    }

    fun shutdown() {
        pendingText = null
        ready = false
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) { }
        tts = null
    }
}
