package com.sahl.phone

enum class CallMiddleDensity {
    NORMAL,
    COMPACT,
    TIGHT,
    MINIMAL
}

enum class CallAudioRouteTab {
    PHONE,
    SPEAKER,
    BLUETOOTH
}

data class AudioRouteUiState(
    val activeTab: CallAudioRouteTab,
    val showBluetooth: Boolean,
    val bluetoothLabel: String?
)

data class CallScreenLayoutPlan(
    val density: CallMiddleDensity,
    val avatarSizeDp: Int,
    val showAvatar: Boolean,
    val cardPaddingHorizontalDp: Int,
    val cardPaddingVerticalDp: Int,
    val cardGapDp: Int,
    val showIncomingStats: Boolean,
    val showIncomingQuickReplies: Boolean,
    val showIncomingQuickReminders: Boolean,
    val showWaveform: Boolean,
    val showAudioRouteBar: Boolean,
    val showLastInteractionSummary: Boolean,
    val showLastInteractionNote: Boolean,
    val ringActionBottomMarginDp: Int,
    val callerNameMaxLines: Int = 2,
    val callerNameMinSp: Int = 15,
    val callerNameMaxSp: Int = 24
)

object CallScreenLayoutPolicy {
    fun compute(
        middleHeightDp: Float,
        fontScale: Float,
        isRinging: Boolean,
        padOrNoteOpen: Boolean,
        imeVisible: Boolean
    ): CallScreenLayoutPlan {
        if (padOrNoteOpen || imeVisible) {
            return CallScreenLayoutPlan(
                density = CallMiddleDensity.MINIMAL,
                avatarSizeDp = 0,
                showAvatar = false,
                cardPaddingHorizontalDp = 12,
                cardPaddingVerticalDp = 6,
                cardGapDp = 6,
                showIncomingStats = false,
                showIncomingQuickReplies = false,
                showIncomingQuickReminders = false,
                showWaveform = false,
                showAudioRouteBar = false,
                showLastInteractionSummary = false,
                showLastInteractionNote = false,
                ringActionBottomMarginDp = 8
            )
        }

        val safeFontScale = fontScale.coerceAtLeast(1f)
        val effectiveHeightDp = middleHeightDp / (1f + (safeFontScale - 1f) * 0.65f)

        val density = when {
            effectiveHeightDp >= 210f -> CallMiddleDensity.NORMAL
            effectiveHeightDp >= 145f -> CallMiddleDensity.COMPACT
            effectiveHeightDp >= 92f -> CallMiddleDensity.TIGHT
            else -> CallMiddleDensity.MINIMAL
        }

        return when (density) {
            CallMiddleDensity.NORMAL -> CallScreenLayoutPlan(
                density = density,
                avatarSizeDp = 88,
                showAvatar = true,
                cardPaddingHorizontalDp = 14,
                cardPaddingVerticalDp = 10,
                cardGapDp = 8,
                showIncomingStats = isRinging,
                showIncomingQuickReplies = isRinging,
                showIncomingQuickReminders = isRinging,
                showWaveform = !isRinging,
                showAudioRouteBar = !isRinging,
                showLastInteractionSummary = !isRinging,
                showLastInteractionNote = !isRinging,
                ringActionBottomMarginDp = 16
            )
            CallMiddleDensity.COMPACT -> CallScreenLayoutPlan(
                density = density,
                avatarSizeDp = 72,
                showAvatar = true,
                cardPaddingHorizontalDp = 12,
                cardPaddingVerticalDp = 7,
                cardGapDp = 6,
                showIncomingStats = isRinging,
                showIncomingQuickReplies = isRinging,
                showIncomingQuickReminders = isRinging,
                showWaveform = !isRinging,
                showAudioRouteBar = !isRinging,
                showLastInteractionSummary = !isRinging,
                showLastInteractionNote = !isRinging,
                ringActionBottomMarginDp = 10
            )
            CallMiddleDensity.TIGHT -> CallScreenLayoutPlan(
                density = density,
                avatarSizeDp = 56,
                showAvatar = true,
                cardPaddingHorizontalDp = 10,
                cardPaddingVerticalDp = 6,
                cardGapDp = 4,
                showIncomingStats = isRinging,
                showIncomingQuickReplies = isRinging,
                showIncomingQuickReminders = false,
                showWaveform = false,
                showAudioRouteBar = !isRinging,
                showLastInteractionSummary = !isRinging,
                showLastInteractionNote = false,
                ringActionBottomMarginDp = 6
            )
            CallMiddleDensity.MINIMAL -> CallScreenLayoutPlan(
                density = density,
                avatarSizeDp = 0,
                showAvatar = false,
                cardPaddingHorizontalDp = 10,
                cardPaddingVerticalDp = 4,
                cardGapDp = 4,
                showIncomingStats = false,
                showIncomingQuickReplies = false,
                showIncomingQuickReminders = false,
                showWaveform = false,
                showAudioRouteBar = !isRinging && middleHeightDp >= 56f,
                showLastInteractionSummary = false,
                showLastInteractionNote = false,
                ringActionBottomMarginDp = 6
            )
        }
    }

    fun computeAudioRouteState(
        isSpeaker: Boolean,
        isBluetooth: Boolean,
        hasBluetooth: Boolean,
        btDeviceName: String?
    ): AudioRouteUiState {
        val active = when {
            isBluetooth && hasBluetooth -> CallAudioRouteTab.BLUETOOTH
            isSpeaker -> CallAudioRouteTab.SPEAKER
            else -> CallAudioRouteTab.PHONE
        }
        return AudioRouteUiState(
            activeTab = active,
            showBluetooth = hasBluetooth,
            bluetoothLabel = btDeviceName?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    fun formatCompactDuration(durationSec: Long, rtl: Boolean): String {
        val sec = durationSec.coerceAtLeast(0L)
        if (sec < 60L) return if (rtl) "${sec}ث" else "${sec}s"
        val mins = sec / 60L
        if (mins < 60L) return if (rtl) "${mins}د" else "${mins}m"
        val hrs = mins / 60L
        val remMins = mins % 60L
        return if (remMins == 0L) {
            if (rtl) "${hrs}س" else "${hrs}h"
        } else {
            if (rtl) "${hrs}س ${remMins}د" else "${hrs}h ${remMins}m"
        }
    }
}
