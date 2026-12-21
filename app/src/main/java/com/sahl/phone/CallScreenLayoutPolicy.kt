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
    val callerNameMinSp: Int = 18,
    val callerNameMaxSp: Int = 26
)

object CallScreenLayoutPolicy {
    // Hysteresis deadbands (dp) exceed the avatar height delta between adjacent tiers
    // so resizing the avatar never bounces middleScroll back across a threshold.
    private const val NORMAL_ENTER_DP = 234f
    private const val NORMAL_EXIT_DP = 210f
    private const val COMPACT_ENTER_DP = 169f
    private const val COMPACT_EXIT_DP = 145f
    private const val TIGHT_ENTER_DP = 156f
    private const val TIGHT_EXIT_DP = 92f

    fun compute(
        middleHeightDp: Float,
        fontScale: Float,
        isRinging: Boolean,
        padOrNoteOpen: Boolean,
        imeVisible: Boolean,
        previousDensity: CallMiddleDensity? = null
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

        val density = if (previousDensity == null) {
            when {
                effectiveHeightDp >= NORMAL_EXIT_DP -> CallMiddleDensity.NORMAL
                effectiveHeightDp >= COMPACT_EXIT_DP -> CallMiddleDensity.COMPACT
                effectiveHeightDp >= TIGHT_EXIT_DP -> CallMiddleDensity.TIGHT
                else -> CallMiddleDensity.MINIMAL
            }
        } else {
            when (previousDensity) {
                CallMiddleDensity.NORMAL -> when {
                    effectiveHeightDp >= NORMAL_EXIT_DP -> CallMiddleDensity.NORMAL
                    effectiveHeightDp >= COMPACT_EXIT_DP -> CallMiddleDensity.COMPACT
                    effectiveHeightDp >= TIGHT_EXIT_DP -> CallMiddleDensity.TIGHT
                    else -> CallMiddleDensity.MINIMAL
                }
                CallMiddleDensity.COMPACT -> when {
                    effectiveHeightDp >= NORMAL_ENTER_DP -> CallMiddleDensity.NORMAL
                    effectiveHeightDp >= COMPACT_EXIT_DP -> CallMiddleDensity.COMPACT
                    effectiveHeightDp >= TIGHT_EXIT_DP -> CallMiddleDensity.TIGHT
                    else -> CallMiddleDensity.MINIMAL
                }
                CallMiddleDensity.TIGHT -> when {
                    effectiveHeightDp >= NORMAL_ENTER_DP -> CallMiddleDensity.NORMAL
                    effectiveHeightDp >= COMPACT_ENTER_DP -> CallMiddleDensity.COMPACT
                    effectiveHeightDp >= TIGHT_EXIT_DP -> CallMiddleDensity.TIGHT
                    else -> CallMiddleDensity.MINIMAL
                }
                CallMiddleDensity.MINIMAL -> when {
                    effectiveHeightDp >= NORMAL_ENTER_DP -> CallMiddleDensity.NORMAL
                    effectiveHeightDp >= COMPACT_ENTER_DP -> CallMiddleDensity.COMPACT
                    effectiveHeightDp >= TIGHT_ENTER_DP -> CallMiddleDensity.TIGHT
                    else -> CallMiddleDensity.MINIMAL
                }
            }
        }

        return when (density) {
            CallMiddleDensity.NORMAL -> CallScreenLayoutPlan(
                density = density,
                avatarSizeDp = 88,
                showAvatar = true,
                cardPaddingHorizontalDp = 14,
                cardPaddingVerticalDp = 9,
                cardGapDp = 6,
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
                cardPaddingVerticalDp = 6,
                cardGapDp = 5,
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
                cardPaddingVerticalDp = 5,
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

    /**
     * Computes a stable caller name font size (in sp) once per contact name change.
     * Avoids dynamic TextView auto-size re-measurement loops on timer/visualizer ticks.
     */
    fun computeStableCallerNameSp(
        name: String?,
        minSp: Int = 18,
        maxSp: Int = 26
    ): Float {
        val cleaned = name?.trim().orEmpty()
        if (cleaned.isEmpty()) return maxSp.toFloat()
        val len = cleaned.length
        val rawSp = when {
            len <= 14 -> maxSp
            len <= 20 -> maxSp - 2
            len <= 26 -> maxSp - 4
            len <= 34 -> maxSp - 6
            else -> minSp
        }
        return rawSp.coerceIn(minSp, maxSp).toFloat()
    }

    fun hasMixedBidi(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        var hasRtl = false
        var hasLtr = false
        for (ch in name) {
            val dir = Character.getDirectionality(ch)
            if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
            ) {
                hasRtl = true
            } else if (dir == Character.DIRECTIONALITY_LEFT_TO_RIGHT) {
                hasLtr = true
            }
            if (hasRtl && hasLtr) return true
        }
        return false
    }

    /**
     * Normalizes measured middleScroll height back to a fixed reference avatar height (88dp)
     * so changing avatarSizeDp never feeds back into the density calculation.
     */
    fun normalizeMiddleHeightDp(
        measuredMiddleHeightDp: Float,
        currentAvatarVisible: Boolean,
        currentAvatarSizeDp: Int,
        referenceAvatarSizeDp: Int = 88
    ): Float {
        val currentContribution = if (currentAvatarVisible) currentAvatarSizeDp else 0
        return (measuredMiddleHeightDp + currentContribution - referenceAvatarSizeDp).coerceAtLeast(0f)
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
