package com.sahl.phone

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Single preset reply option for the prayer window. */
data class PrayerReplyPreset(
    val id: String,
    val labelAr: String,
    val labelEn: String,
    val messageAr: String,
    val messageEn: String,
) {
    fun label(isArabic: Boolean): String = if (isArabic) labelAr else labelEn
    fun message(isArabic: Boolean): String = if (isArabic) messageAr else messageEn
}

/** Resolved UI prompt state for prayer-window banner and 1-tap polite reply. */
data class PrayerReplyPrompt(
    val shouldShow: Boolean,
    val bannerLabel: String,
    val replyMessage: String,
    val isJumuah: Boolean,
    val presets: List<QuickReplyChipItem>,
) {
    companion object {
        val HIDDEN = PrayerReplyPrompt(
            shouldShow = false,
            bannerLabel = "",
            replyMessage = "",
            isJumuah = false,
            presets = emptyList(),
        )
    }
}

/**
 * Pure Kotlin policy resolving whether and how SahlPhone surfaces the
 * serene prayer-window banner and 1-tap polite quick reply.
 */
object PrayerReplyPolicy {
    const val PREF_ENABLED = "prayer_quick_reply_enabled"
    const val PREF_CUSTOM_AR = "prayer_quick_reply_custom_ar"
    const val PREF_CUSTOM_EN = "prayer_quick_reply_custom_en"

    const val DEFAULT_MESSAGE_AR = "في الصلاة الآن، سأتصل بك فور الانتهاء بإذن الله"
    const val DEFAULT_MESSAGE_EN = "Currently in prayer, I will call you back shortly insha'Allah."

    val PRESET_IN_PRAYER = PrayerReplyPreset(
        id = "in_prayer",
        labelAr = "في الصلاة",
        labelEn = "In Prayer",
        messageAr = DEFAULT_MESSAGE_AR,
        messageEn = DEFAULT_MESSAGE_EN,
    )

    val PRESET_JUMUAH = PrayerReplyPreset(
        id = "jumuah",
        labelAr = "في صلاة الجمعة",
        labelEn = "At Jumu'ah",
        messageAr = "أنا في صلاة الجمعة الآن، سأتصل بك بعد الصلاة بإذن الله",
        messageEn = "Currently at Jumu'ah prayer, I will call you back after prayer insha'Allah.",
    )

    val PRESET_AFTER_PRAYER = PrayerReplyPreset(
        id = "after_prayer",
        labelAr = "سأتصل بعد الصلاة",
        labelEn = "Will call after prayer",
        messageAr = "سأتصل بك بعد الانتهاء من الصلاة بإذن الله",
        messageEn = "I will call you back right after prayer insha'Allah.",
    )

    fun defaultMessage(isArabic: Boolean): String =
        if (isArabic) DEFAULT_MESSAGE_AR else DEFAULT_MESSAGE_EN

    fun isJumuahWindow(state: SahlPrayerState): Boolean {
        if (!state.isFriday) return false
        val name = state.currentPrayerName?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return false
        return name.contains("dhuhr") ||
            name.contains("zuhr") ||
            name.contains("jum") ||
            name.contains("friday") ||
            name.contains("ظهر") ||
            name.contains("جمع")
    }

    fun localizePrayerName(rawName: String?, isArabic: Boolean): String? {
        val cleaned = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = cleaned.lowercase()
        return when {
            lower.contains("fajr") || lower.contains("فجر") -> if (isArabic) "الفجر" else "Fajr"
            lower.contains("jum") || lower.contains("جمع") -> if (isArabic) "الجمعة" else "Jumu'ah"
            lower.contains("dhuhr") || lower.contains("zuhr") || lower.contains("ظهر") -> if (isArabic) "الظهر" else "Dhuhr"
            lower.contains("asr") || lower.contains("عصر") -> if (isArabic) "العصر" else "Asr"
            lower.contains("maghrib") || lower.contains("مغرب") -> if (isArabic) "المغرب" else "Maghrib"
            lower.contains("isha") || lower.contains("عشاء") -> if (isArabic) "العشاء" else "Isha"
            else -> cleaned
        }
    }

    fun resolveBannerLabel(state: SahlPrayerState, isArabic: Boolean, isJumuah: Boolean): String {
        if (isJumuah) {
            return if (isArabic) "وقت صلاة الجمعة · الصلاة قائمة" else "Jumu'ah Prayer · Prayer Window Active"
        }
        val prayer = localizePrayerName(state.currentPrayerName, isArabic)
        return if (prayer != null) {
            if (isArabic) "وقت صلاة $prayer · الصلاة قائمة" else "$prayer Prayer · Prayer Window Active"
        } else {
            if (isArabic) "الصلاة قائمة" else "Prayer Window Active"
        }
    }

    fun buildPresets(isFriday: Boolean, isArabic: Boolean): List<QuickReplyChipItem> {
        val ordered = if (isFriday) {
            listOf(PRESET_JUMUAH, PRESET_IN_PRAYER, PRESET_AFTER_PRAYER)
        } else {
            listOf(PRESET_IN_PRAYER, PRESET_AFTER_PRAYER)
        }
        return ordered.map { preset ->
            QuickReplyChipItem(
                label = preset.label(isArabic),
                smsBody = preset.message(isArabic),
                isPrayerPromoted = true,
            )
        }
    }

    /**
     * Resolves the prayer banner & recommended polite reply text.
     * Custom user message takes precedence over both Jumu'ah and default messages.
     */
    fun resolveReplyPrompt(
        prayerState: SahlPrayerState,
        isArabic: Boolean,
        customMessage: String? = null,
        enabled: Boolean = true,
    ): PrayerReplyPrompt {
        if (!enabled || !prayerState.available || !prayerState.inPrayerWindow) {
            return PrayerReplyPrompt.HIDDEN
        }
        val isJumuah = isJumuahWindow(prayerState)
        val banner = resolveBannerLabel(prayerState, isArabic, isJumuah)
        val custom = customMessage?.trim()?.takeIf { it.isNotEmpty() }
        val message = when {
            custom != null -> custom
            isJumuah -> PRESET_JUMUAH.message(isArabic)
            else -> defaultMessage(isArabic)
        }
        return PrayerReplyPrompt(
            shouldShow = true,
            bannerLabel = banner,
            replyMessage = message,
            isJumuah = isJumuah,
            presets = buildPresets(prayerState.isFriday, isArabic),
        )
    }
}

/** SharedPreferences persistence + safe `smsto:` intent helper for Prayer-Time Quick Reply. */
object PrayerReplyStore {
    fun isEnabled(context: Context): Boolean =
        Sahl.prefs(context).getBoolean(PrayerReplyPolicy.PREF_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        Sahl.prefs(context).edit().putBoolean(PrayerReplyPolicy.PREF_ENABLED, enabled).apply()
    }

    fun customMessage(context: Context, isArabic: Boolean): String {
        val key = if (isArabic) PrayerReplyPolicy.PREF_CUSTOM_AR else PrayerReplyPolicy.PREF_CUSTOM_EN
        return Sahl.prefs(context).getString(key, "").orEmpty().trim()
    }

    fun setCustomMessage(context: Context, isArabic: Boolean, message: String) {
        val key = if (isArabic) PrayerReplyPolicy.PREF_CUSTOM_AR else PrayerReplyPolicy.PREF_CUSTOM_EN
        val cleaned = message.trim()
        Sahl.prefs(context).edit().putString(key, cleaned).apply()
    }

    fun effectiveMessage(context: Context, isArabic: Boolean): String {
        val custom = customMessage(context, isArabic)
        return custom.ifBlank { PrayerReplyPolicy.defaultMessage(isArabic) }
    }

    fun resolvePrompt(context: Context, state: SahlPrayerState, isArabic: Boolean): PrayerReplyPrompt =
        PrayerReplyPolicy.resolveReplyPrompt(
            prayerState = state,
            isArabic = isArabic,
            customMessage = customMessage(context, isArabic),
            enabled = isEnabled(context),
        )

    /** Builds a permission-free pre-filled SMS composer intent (`smsto:`). */
    fun buildSafeSmsIntent(number: String, message: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
            .putExtra("sms_body", message)
}
