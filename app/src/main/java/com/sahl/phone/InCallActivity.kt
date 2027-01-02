package com.sahl.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.Call
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class InCallActivity : SahlActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val white = 0xFFFFFFFF.toInt()
    private val soft = 0xC8FFFFFF.toInt()
    private val muted = 0x8CFFFFFF.toInt()
    private val gold = 0xFFF5C84C.toInt()
    private val mint = 0xFF4AD295.toInt()
    private val glassFill = 0x22FFFFFF
    private val glassStroke = 0x30FFFFFF
    private val cardFill = 0x30061B16
    private val cardStroke = 0x2AFFFFFF
    private val deckFill = 0x38051813
    private val trackFill = 0x4504120E

    private data class GridTile(
        val container: LinearLayout,
        val circle: FrameLayout,
        val iconView: ImageView,
        val labelView: TextView,
        val badgeDot: View
    )

    private enum class PreviewStage {
        INCOMING_SLIDE,
        INCOMING_TAP,
        OUTGOING_RINGING,
        ACTIVE_CALL
    }

    private lateinit var rootFrame: FrameLayout
    private lateinit var backdropView: CallBackdropView
    private lateinit var contentRoot: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var topStatusRow: LinearLayout
    private lateinit var phasePill: LinearLayout
    private lateinit var phaseDot: View
    private lateinit var phaseTv: TextView
    private lateinit var simBadgeTv: TextView
    private lateinit var bannerRow: LinearLayout
    private lateinit var prayerTv: TextView
    private lateinit var prayerWindowBanner: LinearLayout
    private lateinit var prayerWindowBannerTv: TextView
    private lateinit var prayerQuickReplyPill: LinearLayout
    private lateinit var heldTv: TextView
    private lateinit var btRecoveryTv: TextView

    private lateinit var avatarStage: FrameLayout
    private lateinit var avatarHaloView: AvatarHaloView
    private lateinit var avatarFrame: FrameLayout
    private lateinit var avatarBox: FrameLayout
    private lateinit var avatarImg: ImageView
    private lateinit var avatarLetter: TextView
    private lateinit var nameTv: TextView
    private lateinit var numberTv: TextView
    private lateinit var statusRow: LinearLayout
    private lateinit var statusLiveDot: View
    private lateinit var statusTv: TextView

    private lateinit var middleScroll: ScrollView
    private lateinit var middleContent: LinearLayout
    private lateinit var warnCard: LinearLayout
    private lateinit var warnIcon: ImageView
    private lateinit var warnTv: TextView

    // Incoming middle cards
    private lateinit var incomingMiddleBox: LinearLayout
    private lateinit var incomingStatsCard: LinearLayout
    private lateinit var statTotalValTv: TextView
    private lateinit var statLastValTv: TextView
    private lateinit var statMissedValTv: TextView
    private lateinit var incomingContextDivider: View
    private lateinit var incomingNotePreviewRow: LinearLayout
    private lateinit var incomingNotePreviewTv: TextView
    private lateinit var incomingSmsPreviewRow: LinearLayout
    private lateinit var incomingSmsPreviewTv: TextView
    private lateinit var incomingQuickCard: LinearLayout
    private lateinit var quickReplyScroll: HorizontalScrollView
    private lateinit var quickReplyRow: LinearLayout
    private lateinit var quickRemindRow: LinearLayout

    // Active & Outgoing middle cards
    private lateinit var activeMiddleBox: LinearLayout
    private lateinit var activeAudioCard: LinearLayout
    private lateinit var waveformView: CallWaveformView
    private lateinit var audioRouteTrack: LinearLayout
    private lateinit var audioRouteRow: LinearLayout
    private lateinit var routePhonePill: LinearLayout
    private lateinit var routeSpeakerPill: LinearLayout
    private lateinit var routeBtPill: LinearLayout
    private lateinit var routeBtLabelTv: TextView
    private lateinit var lastInteractionCard: LinearLayout
    private lateinit var lastInteractionSummaryTv: TextView
    private lateinit var lastInteractionNoteRow: LinearLayout
    private lateinit var lastInteractionNoteTv: TextView
    private lateinit var lastInteractionSmsRow: LinearLayout
    private lateinit var lastInteractionSmsTv: TextView

    // Bottom controls
    private lateinit var ringBox: LinearLayout
    private lateinit var ringExtraRow: LinearLayout
    private lateinit var tapRingBox: LinearLayout
    private lateinit var answerPulseRing: AnswerPulseView
    private lateinit var slideRingView: SlideToAnswerView
    private lateinit var activeBox: LinearLayout
    private lateinit var extraRow: LinearLayout
    private lateinit var padBox: LinearLayout
    private lateinit var dtmfTv: TextView
    private lateinit var notePanel: LinearLayout
    private lateinit var noteEdit: EditText

    private val tiles = HashMap<String, GridTile>()
    private val secondaryPills = HashMap<String, View>()

    private var shownNumber: String? = null
    private var shownName: String? = null
    private var shownAccountId: String? = null
    private var askedSim: Call? = null
    private var prox: PowerManager.WakeLock? = null
    private var dialingSince = 0L
    private var dialingCall: Call? = null
    private var visible = false
    private var noteOpen = false
    private var imeVisible = false
    private var currentWarnDanger = false
    private var latestCallerFacts: CallerFacts? = null
    private var latestCallerNote: String? = null
    private var latestCallerSms: String? = null
    private var lastAppliedPlan: CallScreenLayoutPlan? = null
    private var renderedPrayerChipPromoted: Boolean? = null
    private var renderedPrayerFriday: Boolean? = null
    private var currentPrayerPrompt: PrayerReplyPrompt = PrayerReplyPrompt.HIDDEN
    private var prayerStateCheckedCall: Call? = null
    private var audioSheetDialog: android.app.Dialog? = null

    private var previewMode = false
    private var previewStage = PreviewStage.OUTGOING_RINGING
    private var previewMuted = false
    private var previewHeld = false
    private var previewAudioRoute = 0 // 0 = Earpiece, 1 = Speaker, 2 = Bluetooth Demo
    private var previewStartMs = 0L
    private var previewNoteText = ""
    private var previewToggleTv: TextView? = null

    private val listener: () -> Unit = { render() }
    private val tick = object : Runnable {
        override fun run() {
            renderStatus()
            main.postDelayed(this, 1000)
        }
    }
    private val finishTask = Runnable {
        if (CallManager.primary() == null) finishAndRemoveTask()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previewMode = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!previewMode) {
            CallManager.listeners.add(listener)
            if (CallManager.primary() == null) {
                finishAndRemoveTask()
                return
            }
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                )
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            previewStartMs = System.currentTimeMillis() - 42_000L
            previewNoteText = if (rtl) "متابعة موعد الاجتماع الساعة ٤ مساءً" else "Follow up on 4 PM meeting agenda"
        }

        if (Build.VERSION.SDK_INT in 30..34) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
        }
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        systemBars(0x00000000, false)

        // Full-bleed atmospheric backdrop behind safe-area padded foreground content
        rootFrame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        backdropView = CallBackdropView(this)
        rootFrame.addView(backdropView, FrameLayout.LayoutParams(-1, -1))

        contentRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(px(18), px(8), px(18), px(14))
        }

        if (previewMode) {
            contentRoot.addView(buildPreviewBar(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(6) })
        }

        // ---------- Pinned Top Header ----------
        topHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, 0, 0, px(2))
        }

        // Unified compact top status capsule row: [Phase pill] · [SIM pill]
        topStatusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(2), 0, px(4))
        }

        phaseDot = View(this).apply {
            background = oval(mint)
        }
        phaseTv = text("", 11.5f, white, true).apply {
            maxLines = 1
            maxWidth = px(150)
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(px(6), 0, 0, 0)
        }
        phasePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0x28051914, 14f, 0x38FFFFFF)
            setPadding(px(11), px(4), px(12), px(4))
            addView(phaseDot, LinearLayout.LayoutParams(px(7), px(7)))
            addView(phaseTv)
        }

        simBadgeTv = text("", 11.5f, gold, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0x26D4AF37)
                cornerRadius = 14f * dp
                setStroke(px(1), 0x88F5C84C.toInt())
            }
            setPadding(px(11), px(4), px(11), px(4))
            maxLines = 1
            maxWidth = px(165)
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }

        topStatusRow.addView(phasePill, LinearLayout.LayoutParams(-2, -2))
        topStatusRow.addView(simBadgeTv, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(8) })
        topHeader.addView(topStatusRow, LinearLayout.LayoutParams(-1, -2))

        // Conditional alert banners (Prayer silence / Held call / BT reconnecting)
        bannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        prayerWindowBannerTv = text(getString(R.string.prayer_window_badge), 11.5f, gold, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(px(6), 0, 0, 0)
        }
        prayerWindowBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(0xD90B3D2E.toInt())
                cornerRadius = 16f * dp
                setStroke(px(1), 0xCCF5C84C.toInt())
            }
            setPadding(px(12), px(5), px(12), px(5))
            visibility = View.GONE
            addView(icon(R.drawable.ic_moon, gold, 14), LinearLayout.LayoutParams(px(14), px(14)))
            addView(prayerWindowBannerTv)
        }
        bannerRow.addView(prayerWindowBanner, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })

        prayerTv = glassPill(getString(R.string.silenced_prayer), 0x33D4AF37, gold, gold).apply {
            visibility = View.GONE
        }
        bannerRow.addView(prayerTv, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })

        heldTv = glassPill("", 0x30FFFFFF, 0x55F5C84C, white).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (previewMode) return@setOnClickListener
                val active = CallManager.calls.firstOrNull { it.st() == Call.STATE_ACTIVE }
                val held = CallManager.calls.firstOrNull { it.st() == Call.STATE_HOLDING }
                if (held != null) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    active?.hold()
                    held.unhold()
                }
            }
        }
        bannerRow.addView(heldTv, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })

        btRecoveryTv = glassPill(getString(R.string.bt_reconnecting), 0x33D4AF37, gold, gold).apply {
            visibility = View.GONE
        }
        bannerRow.addView(btRecoveryTv, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })
        topHeader.addView(bannerRow, LinearLayout.LayoutParams(-1, -2))

        // Hero Avatar Stage with animated concentric sonar halo (overflows softly without stealing layout height)
        avatarStage = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        avatarHaloView = AvatarHaloView(this)
        avatarStage.addView(avatarHaloView, FrameLayout.LayoutParams(px(156), px(156), Gravity.CENTER))

        val (innerAvatarBox, iv, letter) = avatar(82)
        avatarBox = innerAvatarBox
        avatarImg = iv
        avatarLetter = letter

        avatarFrame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF0A2720.toInt())
                setStroke(px(2), 0xCCF5C84C.toInt())
            }
            elevation = 8f * dp
            setPadding(px(3), px(3), px(3), px(3))
            addView(avatarBox, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        avatarStage.addView(avatarFrame, FrameLayout.LayoutParams(px(88), px(88), Gravity.CENTER))
        topHeader.addView(
            avatarStage,
            LinearLayout.LayoutParams(px(88), px(88)).apply {
                topMargin = px(10)
                bottomMargin = px(8)
            }
        )

        nameTv = text("", 26f, white, true).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            includeFontPadding = false
            setPadding(px(8), px(2), px(8), 0)
            setLineSpacing(0f, 0.98f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        numberTv = text("", 14f, soft).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding(px(8), px(2), px(8), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(4), 0, px(2))
        }
        statusLiveDot = View(this).apply {
            background = oval(mint)
            visibility = View.GONE
        }
        statusTv = text("", 16f, gold, true).apply {
            gravity = Gravity.CENTER
            minWidth = px(72)
            fontFeatureSettings = "tnum"
            maxLines = 1
        }
        statusRow.addView(statusLiveDot, LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(6) })
        statusRow.addView(statusTv)

        topHeader.addView(nameTv, LinearLayout.LayoutParams(-1, -2))
        topHeader.addView(numberTv)
        topHeader.addView(statusRow, LinearLayout.LayoutParams(-2, -2))
        contentRoot.addView(topHeader, LinearLayout.LayoutParams(-1, -2))

        // ---------- Scrollable Middle Intelligence & Live Stage ----------
        // isFillViewport = true + Gravity.CENTER keeps cards beautifully balanced with zero dead void.
        middleContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, px(4), 0, px(6))
        }

        warnCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = round(cardFill, 16f, cardStroke)
            setPadding(px(12), px(7), px(12), px(7))
            visibility = View.GONE
        }
        warnIcon = icon(R.drawable.ic_block, gold, 16)
        warnTv = text("", 12.5f, white, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(px(8), 0, 0, 0)
            visibility = View.GONE
        }
        warnCard.addView(warnIcon, LinearLayout.LayoutParams(px(16), px(16)))
        warnCard.addView(warnTv, LinearLayout.LayoutParams(-2, -2))
        middleContent.addView(warnCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(6) })

        incomingMiddleBox = buildIncomingMiddleBox()
        middleContent.addView(incomingMiddleBox, LinearLayout.LayoutParams(-1, -2))

        activeMiddleBox = buildActiveMiddleBox()
        middleContent.addView(activeMiddleBox, LinearLayout.LayoutParams(-1, -2))

        notePanel = buildNotePanel()
        middleContent.addView(notePanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })

        padBox = buildKeypadSurface()
        middleContent.addView(padBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })

        middleScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(middleContent, FrameLayout.LayoutParams(-1, -2))
            addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if ((bottom - top) != (oldBottom - oldTop)) {
                    post { syncResponsiveLayout() }
                }
            }
        }
        contentRoot.addView(middleScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---------- Bottom Controls: Active & Outgoing Deck ----------
        activeBox = buildActiveControls()
        contentRoot.addView(activeBox, LinearLayout.LayoutParams(-1, -2))

        // ---------- Bottom Controls: Incoming Ringing ----------
        ringBox = buildRingingControls()
        contentRoot.addView(ringBox, LinearLayout.LayoutParams(-1, -2))

        rootFrame.addView(contentRoot, FrameLayout.LayoutParams(-1, -1))
        setContentView(rootFrame)
        installEdgeToEdgeInsets()

        if (!previewMode) {
            val pm = getSystemService(PowerManager::class.java)
            if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                prox = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "sahl:prox").apply {
                    setReferenceCounted(false)
                }
            }
        }
    }

    private fun installEdgeToEdgeInsets() {
        val baseL = px(18)
        val baseT = px(8)
        val baseR = px(18)
        val baseB = px(14)
        // Override SahlActivity's root listener so CallBackdropView stays full-bleed
        // while contentRoot receives strict safe-area + IME padding.
        rootFrame.setOnApplyWindowInsetsListener { _, insets ->
            val (il, it, ir, ib, imeBottom) = if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(
                    WindowInsets.Type.statusBars() or
                        WindowInsets.Type.navigationBars() or
                        WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                intArrayOf(sys.left, sys.top, sys.right, maxOf(sys.bottom, ime.bottom), ime.bottom)
            } else {
                @Suppress("DEPRECATION")
                intArrayOf(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                    0
                )
            }
            contentRoot.setPadding(baseL + il, baseT + it, baseR + ir, baseB + ib)
            val nowIme = imeBottom > 0
            if (nowIme != imeVisible) {
                imeVisible = nowIme
                syncCompactMode()
            }
            insets
        }
        rootFrame.requestApplyInsets()
    }

    private fun buildActiveControls(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, px(4), 0, 0)
        }

        val gridCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(deckFill)
                cornerRadius = 26f * dp
                setStroke(px(1), 0x2CFFFFFF)
            }
            setPadding(px(10), px(10), px(10), px(8))
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(makeGridTile("mute", R.drawable.ic_mic, getString(R.string.mute)) {
            if (previewMode) {
                previewMuted = !previewMuted
                renderPreview()
            } else {
                CallManager.service?.setMuted(!CallManager.isMuted())
            }
        }.container, LinearLayout.LayoutParams(0, -2, 1f))

        row1.addView(makeGridTile("audio", R.drawable.ic_volume, if (previewMode) previewAudioLabel() else currentAudioLabel()) {
            if (previewMode) openPreviewAudioPicker() else onAudioPressed()
        }.container, LinearLayout.LayoutParams(0, -2, 1f))

        row1.addView(makeGridTile("pad", R.drawable.ic_dialpad, getString(R.string.keypad)) {
            showPad(padBox.visibility != View.VISIBLE)
        }.container, LinearLayout.LayoutParams(0, -2, 1f))

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(6), 0, 0)
        }
        row2.addView(makeGridTile("hold", R.drawable.ic_pause, getString(R.string.hold)) {
            if (previewMode) {
                if (previewStage == PreviewStage.ACTIVE_CALL) {
                    previewHeld = !previewHeld
                    renderPreview()
                }
            } else {
                val c = CallManager.primary()
                if (c != null && (c.st() == Call.STATE_ACTIVE || c.st() == Call.STATE_HOLDING)) {
                    if (c.st() == Call.STATE_HOLDING) c.unhold() else c.hold()
                }
            }
        }.container, LinearLayout.LayoutParams(0, -2, 1f))

        row2.addView(makeGridTile("note", R.drawable.ic_note, getString(R.string.note)) {
            toggleNotePanel(!noteOpen)
        }.container, LinearLayout.LayoutParams(0, -2, 1f))

        row2.addView(makeGridTile("replies", R.drawable.ic_chat, getString(R.string.reply)) {
            if (previewMode) openPreviewQuickReplies() else openActiveQuickReplies()
        }.container, LinearLayout.LayoutParams(0, -2, 1f))

        gridCard.addView(row1, LinearLayout.LayoutParams(-1, -2))
        gridCard.addView(row2, LinearLayout.LayoutParams(-1, -2))
        box.addView(gridCard, LinearLayout.LayoutParams(-1, -2))

        // Secondary contextual pill row: Reconnect BT · Add call · Swap · Merge
        extraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, 0)
        }
        val btReconnectPill = secondaryPill("bt_reconnect", R.drawable.ic_bluetooth, R.string.bt_reconnect) {
            if (previewMode) {
                previewAudioRoute = 2
                renderPreview()
            } else {
                CallManager.reconnectBluetoothNow()
            }
        }.apply {
            val bg = round(0x30D4AF37, 20f, gold)
            val mask = round(0xFF000000.toInt(), 20f)
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            visibility = View.GONE
        }
        val addPill = secondaryPill("add", R.drawable.ic_add, R.string.add_call) {
            if (previewMode) {
                android.widget.Toast.makeText(
                    this,
                    if (rtl) "وضع المعاينة · لا يتم إجراء مكالمات" else "Preview Mode · Offline simulation",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                startActivity(
                    Intent(this, MainActivity::class.java).putExtra("tab", 0)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        val swapPill = secondaryPill("swap", R.drawable.ic_history, R.string.swap) {
            if (previewMode) return@secondaryPill
            val active = CallManager.calls.firstOrNull { it.st() == Call.STATE_ACTIVE }
            val held = CallManager.calls.firstOrNull { it.st() == Call.STATE_HOLDING }
            if (held != null) {
                active?.hold()
                held.unhold()
            }
        }
        val mergePill = secondaryPill("merge", R.drawable.ic_people, R.string.merge) {
            if (previewMode) return@secondaryPill
            val c = CallManager.calls.firstOrNull { it.st() == Call.STATE_ACTIVE } ?: CallManager.primary()
            val other = c?.conferenceableCalls?.firstOrNull()
            if (c != null && other != null) c.conference(other) else c?.mergeConference()
        }
        extraRow.addView(btReconnectPill)
        extraRow.addView(addPill)
        extraRow.addView(swapPill)
        extraRow.addView(mergePill)
        box.addView(extraRow, LinearLayout.LayoutParams(-1, -2))

        box.addView(
            endCallPill(),
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(10) }
        )
        return box
    }

    private fun buildRingingControls(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, px(4), 0, 0)
        }
        prayerQuickReplyPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val bg = GradientDrawable().apply {
                setColor(0xE60E4D3B.toInt())
                cornerRadius = 24f * dp
                setStroke(px(1), 0xDDF5C84C.toInt())
            }
            val mask = round(0xFF000000.toInt(), 24f)
            background = RippleDrawable(ColorStateList.valueOf(0x44F5C84C), bg, mask)
            setPadding(px(18), px(10), px(18), px(10))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            addView(icon(R.drawable.ic_moon, gold, 17), LinearLayout.LayoutParams(px(17), px(17)).apply { marginEnd = px(8) })
            addView(text(getString(R.string.prayer_quick_reply_action), 13.5f, white, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val msg = currentPrayerPrompt.replyMessage.ifBlank {
                    PrayerReplyStore.effectiveMessage(this@InCallActivity, rtl)
                }
                sendQuickReplyAndDecline(msg)
            }
        }
        box.addView(prayerQuickReplyPill, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(10) })

        ringExtraRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        ringExtraRow.addView(smallAction(R.drawable.ic_chat, R.string.reply) {
            if (previewMode) openPreviewQuickReplies() else replyAndDecline()
        })
        ringExtraRow.addView(smallAction(R.drawable.ic_bell, R.string.remind_me) {
            if (previewMode) {
                android.widget.Toast.makeText(
                    this,
                    if (rtl) "معاينة التذكير · لم يتم جدولة تذكير فعلي" else "Preview Mode · Reminder simulated",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                remindAndDecline()
            }
        })
        box.addView(ringExtraRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14) })

        tapRingBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        tapRingBox.addView(
            bigCallActionButton(
                ic = R.drawable.ic_call_end,
                startColor = 0xFFE34E4E.toInt(),
                endColor = 0xFFC53333.toInt(),
                haloColor = 0x44E34E4E,
                labelRes = R.string.decline,
                withPulse = false
            ) {
                if (previewMode) finish() else CallManager.primary()?.reject(false, null)
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        tapRingBox.addView(
            bigCallActionButton(
                ic = R.drawable.ic_call,
                startColor = 0xFF24B570.toInt(),
                endColor = 0xFF178A53.toInt(),
                haloColor = 0x5524B570,
                labelRes = R.string.answer,
                withPulse = true
            ) {
                if (previewMode) {
                    previewStage = PreviewStage.ACTIVE_CALL
                    previewStartMs = System.currentTimeMillis()
                    renderPreview()
                } else {
                    CallManager.primary()?.answer(VideoProfile.STATE_AUDIO_ONLY)
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        box.addView(tapRingBox, LinearLayout.LayoutParams(-1, -2))

        slideRingView = SlideToAnswerView(
            this,
            onAnswer = {
                if (previewMode) {
                    previewStage = PreviewStage.ACTIVE_CALL
                    previewStartMs = System.currentTimeMillis()
                    renderPreview()
                } else {
                    CallManager.primary()?.answer(VideoProfile.STATE_AUDIO_ONLY)
                }
            },
            onDecline = {
                if (previewMode) finish() else CallManager.primary()?.reject(false, null)
            }
        )
        box.addView(slideRingView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })
        return box
    }

    private fun buildNotePanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xE807211A.toInt())
                cornerRadius = 22f * dp
                setStroke(px(1), 0x88F5C84C.toInt())
            }
            setPadding(px(14), px(12), px(14), px(12))
            visibility = View.GONE
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(8))
        }
        head.addView(icon(R.drawable.ic_note, gold, 18))
        head.addView(
            text(getString(R.string.call_note), 14f, gold, true).apply {
                setPaddingRelative(px(8), 0, px(8), 0)
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        head.addView(circularRippleButton(R.drawable.ic_close, 0x22FFFFFF, 0, white, 32, 16) {
            toggleNotePanel(false)
        })
        panel.addView(head, LinearLayout.LayoutParams(-1, -2))

        noteEdit = EditText(this).apply {
            hint = getString(R.string.note_hint)
            typeface = font
            textSize = 14.5f
            setTextColor(white)
            setHintTextColor(0x88FFFFFF.toInt())
            background = round(0x1EFFFFFF, 14f, glassStroke)
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(px(12), px(10), px(12), px(10))
        }
        panel.addView(noteEdit, LinearLayout.LayoutParams(-1, -2))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(10), 0, 0)
        }
        actions.addView(
            darkPillButton(getString(R.string.copy), primary = false) { saveInCallNote(copy = true) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(6) }
        )
        actions.addView(
            darkPillButton(getString(R.string.save_to_contact), primary = false) { saveInCallNote(toContact = true) },
            LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginEnd = px(6) }
        )
        actions.addView(
            darkPillButton(getString(R.string.save), primary = true) { saveInCallNote(closeAfter = true) },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        panel.addView(actions, LinearLayout.LayoutParams(-1, -2))
        return panel
    }

    private fun buildKeypadSurface(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                setColor(0xE807211A.toInt())
                cornerRadius = 24f * dp
                setStroke(px(1), 0x33FFFFFF)
            }
            setPadding(px(14), px(12), px(14), px(10))
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(6), 0, px(6), px(8))
        }
        dtmfTv = text("", 22f, white, true).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            fontFeatureSettings = "tnum"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
        }
        headerRow.addView(dtmfTv, LinearLayout.LayoutParams(0, -2, 1f))
        headerRow.addView(
            darkPillButton(getString(R.string.hide_keypad), primary = false) { showPad(false) }.apply {
                setPadding(px(12), px(6), px(12), px(6))
                textSize = 12.5f
            }
        )
        box.addView(headerRow, LinearLayout.LayoutParams(-1, -2))

        val keys = listOf(
            listOf("1" to "", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )
        for (row in keys) {
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER }
            for ((digit, sub) in row) {
                val ch = digit[0]
                val keyBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x22FFFFFF)
                    setStroke(px(1), 0x2CFFFFFF)
                }
                val keyMask = oval(0xFF000000.toInt())
                val keyView = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), keyBg, keyMask)
                    isClickable = true
                    isFocusable = true
                    addView(text(digit, 23f, white, true).apply { gravity = Gravity.CENTER })
                    if (sub.isNotEmpty()) {
                        addView(text(sub, 9f, soft).apply { gravity = Gravity.CENTER })
                    }
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (!previewMode) {
                            CallManager.primary()?.let { c ->
                                c.playDtmfTone(ch)
                                main.postDelayed({ c.stopDtmfTone() }, 150)
                            }
                        }
                        dtmfTv.append(digit)
                    }
                }
                attachPressScale(keyView)
                r.addView(
                    keyView,
                    LinearLayout.LayoutParams(px(60), px(60)).apply { setMargins(px(10), px(4), px(10), px(4)) }
                )
            }
            box.addView(r)
        }
        return box
    }

    private fun attachPressScale(target: View) {
        target.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
    }

    private fun makeGridTile(key: String, ic: Int, labelText: String, onClick: () -> Unit): GridTile {
        val iv = ImageView(this).apply {
            setImageResource(ic)
            imageTintList = ColorStateList.valueOf(white)
        }
        val circle = FrameLayout(this).apply {
            background = makeCircleRipple(glassFill, glassStroke, 0x44FFFFFF)
            addView(iv, FrameLayout.LayoutParams(px(23), px(23), Gravity.CENTER))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
        }
        attachPressScale(circle)

        val badgeDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(gold)
                setStroke((1.5f * dp).toInt().coerceAtLeast(1), 0xFF07211A.toInt())
            }
            visibility = View.GONE
        }
        val circleWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            addView(circle, FrameLayout.LayoutParams(px(56), px(56), Gravity.CENTER))
            addView(
                badgeDot,
                FrameLayout.LayoutParams(px(10), px(10), Gravity.TOP or Gravity.END).apply {
                    topMargin = px(2)
                    marginEnd = px(2)
                }
            )
        }

        val lbl = text(labelText, 11.5f, soft).apply {
            gravity = Gravity.CENTER
            setPadding(px(4), px(5), px(4), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(4), px(2), px(4), px(2))
            addView(circleWrap, LinearLayout.LayoutParams(px(56), px(56)))
            addView(lbl, LinearLayout.LayoutParams(-1, -2))
        }
        val tile = GridTile(box, circle, iv, lbl, badgeDot)
        tiles[key] = tile
        return tile
    }

    private fun setTileState(
        key: String,
        active: Boolean,
        iconRes: Int? = null,
        labelText: String? = null,
        showBadgeDot: Boolean = false,
        enabled: Boolean = true
    ) {
        val t = tiles[key] ?: return
        if (iconRes != null) t.iconView.setImageResource(iconRes)
        if (labelText != null) t.labelView.text = labelText
        setVisIfChanged(t.badgeDot, if (showBadgeDot && !active) View.VISIBLE else View.GONE)
        t.circle.isEnabled = enabled
        t.container.alpha = if (enabled) 1f else 0.42f
        if (active) {
            t.circle.background = makeCircleRipple(white, gold, 0x330B5D4B, strokeDp = 2)
            t.iconView.imageTintList = ColorStateList.valueOf(0xFF08241D.toInt())
            t.labelView.setTextColor(gold)
            t.labelView.typeface = Typeface.create(font, Typeface.BOLD)
        } else {
            val stroke = if (showBadgeDot) 0x66F5C84C else glassStroke
            t.circle.background = makeCircleRipple(glassFill, stroke, 0x44FFFFFF, strokeDp = 1)
            t.iconView.imageTintList = ColorStateList.valueOf(white)
            t.labelView.setTextColor(if (showBadgeDot) white else soft)
            t.labelView.typeface = Typeface.create(font, Typeface.NORMAL)
        }
    }

    private fun makeCircleRipple(fill: Int, stroke: Int, ripple: Int, strokeDp: Int = 1): RippleDrawable {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (stroke != 0) setStroke(px(strokeDp), stroke)
        }
        return RippleDrawable(ColorStateList.valueOf(ripple), bg, oval(0xFF000000.toInt()))
    }

    private fun circularRippleButton(
        ic: Int, fill: Int, stroke: Int, tint: Int, sizeDp: Int, iconDp: Int, onClick: () -> Unit
    ): FrameLayout = FrameLayout(this).apply {
        background = makeCircleRipple(fill, stroke, 0x44FFFFFF)
        addView(ImageView(this@InCallActivity).apply {
            setImageResource(ic)
            imageTintList = ColorStateList.valueOf(tint)
        }, FrameLayout.LayoutParams(px(iconDp), px(iconDp), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun secondaryPill(key: String, ic: Int, labelRes: Int, onClick: () -> Unit): LinearLayout {
        val bg = round(0x20FFFFFF, 20f, 0x2CFFFFFF)
        val mask = round(0xFF000000.toInt(), 20f)
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(14), px(7), px(16), px(7))
            addView(icon(ic, white, 15))
            addView(text(getString(labelRes), 12.5f, white, true).apply {
                setPaddingRelative(px(6), 0, 0, 0)
            })
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(4), 0, px(4), 0) }
        }
        attachPressScale(v)
        secondaryPills[key] = v
        return v
    }

    private fun endCallPill(): LinearLayout {
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFFE54D4D.toInt(), 0xFFC53333.toInt())
        ).apply {
            cornerRadius = 32f * dp
            setStroke(px(1), 0x40FFFFFF)
        }
        val mask = round(0xFF000000.toInt(), 32f)
        val label = if (previewMode) {
            if (rtl) "إنهاء المعاينة" else "End Preview"
        } else {
            getString(R.string.end)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumWidth = px(188)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask)
            elevation = 6f * dp
            setPadding(px(34), px(13), px(36), px(13))
            addView(icon(R.drawable.ic_call_end, white, 24))
            addView(text(label, 15.5f, white, true).apply {
                setPaddingRelative(px(10), 0, 0, 0)
            })
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (previewMode) finish() else CallManager.primary()?.disconnect()
            }
            attachPressScale(this)
        }
    }

    private fun darkPillButton(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val bg = round(
            if (primary) col(R.color.emerald) else 0x24FFFFFF,
            18f,
            if (primary) gold else glassStroke
        )
        val mask = round(0xFF000000.toInt(), 18f)
        return text(label, 13f, white, true).apply {
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(12), px(9), px(12), px(9))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun glassPill(s: String, fill: Int, stroke: Int, textColor: Int) = text(s, 12.5f, textColor, true).apply {
        background = round(fill, 16f, stroke)
        setPadding(px(13), px(5), px(13), px(5))
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun bigCallActionButton(
        ic: Int,
        startColor: Int,
        endColor: Int,
        haloColor: Int,
        labelRes: Int,
        withPulse: Boolean,
        go: () -> Unit
    ): LinearLayout {
        val stage = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        if (withPulse) {
            answerPulseRing = AnswerPulseView(this, haloColor)
            stage.addView(answerPulseRing, FrameLayout.LayoutParams(px(116), px(116), Gravity.CENTER))
        } else {
            val staticHalo = View(this).apply { background = oval(0x28E34E4E) }
            stage.addView(staticHalo, FrameLayout.LayoutParams(px(88), px(88), Gravity.CENTER))
        }

        val btnBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(startColor, endColor)
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(px(1), 0x44FFFFFF)
        }
        val btn = FrameLayout(this).apply {
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), btnBg, oval(0xFF000000.toInt()))
            elevation = 8f * dp
            addView(icon(ic, white, 30), FrameLayout.LayoutParams(px(30), px(30), Gravity.CENTER))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                go()
            }
        }
        attachPressScale(btn)
        stage.addView(btn, FrameLayout.LayoutParams(px(76), px(76), Gravity.CENTER))

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            addView(stage, LinearLayout.LayoutParams(px(90), px(90)))
            addView(text(getString(labelRes), 13.5f, white, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, px(6), 0, 0)
            })
        }
    }

    private fun smallAction(ic: Int, label: Int, go: () -> Unit): LinearLayout {
        val bg = round(0x24FFFFFF, 22f, 0x33FFFFFF)
        val mask = round(0xFF000000.toInt(), 22f)
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(16), px(9), px(18), px(9))
            addView(icon(ic, white, 17))
            addView(text(getString(label), 13.5f, white, true).apply { setPaddingRelative(px(8), 0, 0, 0) })
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                go()
            }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(6), 0, px(6), 0) }
            attachPressScale(this)
        }
    }

    // ---------- Responsive Layout & Visual Presentation ----------

    private fun isCurrentlyRinging(): Boolean = if (previewMode) {
        previewStage == PreviewStage.INCOMING_SLIDE || previewStage == PreviewStage.INCOMING_TAP
    } else {
        CallManager.primary()?.st() == Call.STATE_RINGING
    }

    private fun currentCallPhase(): CallUiPhase {
        if (previewMode) {
            return when (previewStage) {
                PreviewStage.INCOMING_SLIDE, PreviewStage.INCOMING_TAP -> CallUiPhase.INCOMING
                PreviewStage.OUTGOING_RINGING -> CallUiPhase.OUTGOING
                PreviewStage.ACTIVE_CALL -> if (previewHeld) CallUiPhase.HOLDING else CallUiPhase.ACTIVE
            }
        }
        val call = CallManager.primary() ?: return CallUiPhase.ENDED
        return when (call.st()) {
            Call.STATE_RINGING -> CallUiPhase.INCOMING
            Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_SELECT_PHONE_ACCOUNT -> CallUiPhase.OUTGOING
            Call.STATE_HOLDING -> CallUiPhase.HOLDING
            Call.STATE_ACTIVE -> CallUiPhase.ACTIVE
            else -> CallUiPhase.ENDED
        }
    }

    private fun syncCompactMode() {
        syncResponsiveLayout(force = true)
        val isRinging = isCurrentlyRinging()
        activeBox.visibility = when {
            isRinging -> View.GONE
            imeVisible && noteOpen -> View.GONE
            else -> View.VISIBLE
        }
    }

    private fun refreshWarnVisibility() {
        val hidden = padBox.visibility == View.VISIBLE || noteOpen
        warnCard.visibility = if (warnTv.visibility == View.VISIBLE && !hidden) View.VISIBLE else View.GONE
    }

    private fun setCallerNameStable(rawName: String) {
        if (rawName == shownName && nameTv.text.toString() == rawName) return
        shownName = rawName
        nameTv.text = rawName
        val stableSp = CallScreenLayoutPolicy.computeStableCallerNameSp(rawName)
        if (nameTv.textSize != TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, stableSp, resources.displayMetrics)) {
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, stableSp)
        }
    }

    private fun setPaddingIfChanged(v: View, l: Int, t: Int, r: Int, b: Int) {
        if (v.paddingLeft != l || v.paddingTop != t || v.paddingRight != r || v.paddingBottom != b) {
            v.setPadding(l, t, r, b)
        }
    }

    private fun setBottomMarginIfChanged(v: View, bottom: Int) {
        val lp = v.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.bottomMargin != bottom) {
            lp.bottomMargin = bottom
            v.layoutParams = lp
        }
    }

    private fun setVisIfChanged(v: View, vis: Int) {
        if (v.visibility != vis) v.visibility = vis
    }

    private fun syncResponsiveLayout(force: Boolean = false) {
        val padOrNote = padBox.visibility == View.VISIBLE || noteOpen
        val isRinging = isCurrentlyRinging()
        val densityPx = resources.displayMetrics.density
        val normalizedMiddleHeightDp = if (::middleScroll.isInitialized && middleScroll.height > 0) {
            val measuredDp = middleScroll.height / densityPx
            val avatarVisible = avatarStage.visibility == View.VISIBLE
            val avatarSizeDp = if (avatarVisible) (avatarStage.layoutParams?.height ?: 0) / densityPx else 0f
            CallScreenLayoutPolicy.normalizeMiddleHeightDp(
                measuredMiddleHeightDp = measuredDp,
                currentAvatarVisible = avatarVisible,
                currentAvatarSizeDp = avatarSizeDp.toInt()
            )
        } else {
            240f
        }
        val plan = CallScreenLayoutPolicy.compute(
            middleHeightDp = normalizedMiddleHeightDp,
            fontScale = resources.configuration.fontScale,
            isRinging = isRinging,
            padOrNoteOpen = padOrNote,
            imeVisible = imeVisible,
            previousDensity = lastAppliedPlan?.density
        )
        if (!force && plan == lastAppliedPlan) return
        lastAppliedPlan = plan
        applyLayoutPlan(plan)
    }

    private fun applyLayoutPlan(plan: CallScreenLayoutPlan) {
        setVisIfChanged(avatarStage, if (plan.showAvatar) View.VISIBLE else View.GONE)
        if (plan.showAvatar) {
            val sizePx = px(plan.avatarSizeDp)
            val lp = avatarStage.layoutParams
            if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
                lp.width = sizePx
                lp.height = sizePx
                avatarStage.layoutParams = lp
            }
            val frameLp = avatarFrame.layoutParams
            if (frameLp != null && (frameLp.width != sizePx || frameLp.height != sizePx)) {
                frameLp.width = sizePx
                frameLp.height = sizePx
                avatarFrame.layoutParams = frameLp
            }
            val haloSizePx = px(plan.avatarSizeDp + 64)
            val haloLp = avatarHaloView.layoutParams
            if (haloLp != null && (haloLp.width != haloSizePx || haloLp.height != haloSizePx)) {
                haloLp.width = haloSizePx
                haloLp.height = haloSizePx
                avatarHaloView.layoutParams = haloLp
            }
            avatarLetter.textSize = plan.avatarSizeDp * 0.38f
        }
        refreshWarnVisibility()

        val hPad = px(plan.cardPaddingHorizontalDp)
        val vPad = px(plan.cardPaddingVerticalDp)
        val gap = px(plan.cardGapDp)

        setPaddingIfChanged(incomingStatsCard, hPad, vPad, hPad, vPad)
        setBottomMarginIfChanged(incomingStatsCard, gap)
        setPaddingIfChanged(incomingQuickCard, hPad, vPad, hPad, vPad)
        setPaddingIfChanged(activeAudioCard, hPad, vPad, hPad, vPad)
        setBottomMarginIfChanged(activeAudioCard, gap)
        setPaddingIfChanged(lastInteractionCard, hPad, vPad, hPad, vPad)

        setBottomMarginIfChanged(ringExtraRow, px(plan.ringActionBottomMarginDp))

        setVisIfChanged(incomingMiddleBox, if (plan.showIncomingStats || plan.showIncomingQuickReplies) View.VISIBLE else View.GONE)
        setVisIfChanged(incomingStatsCard, if (plan.showIncomingStats) View.VISIBLE else View.GONE)
        setVisIfChanged(incomingQuickCard, if (plan.showIncomingQuickReplies) View.VISIBLE else View.GONE)
        setVisIfChanged(quickRemindRow, if (plan.showIncomingQuickReminders) View.VISIBLE else View.GONE)

        setVisIfChanged(activeMiddleBox, if (plan.showAudioRouteBar || plan.showLastInteractionSummary) View.VISIBLE else View.GONE)
        setVisIfChanged(activeAudioCard, if (plan.showWaveform || plan.showAudioRouteBar) View.VISIBLE else View.GONE)
        setVisIfChanged(waveformView, if (plan.showWaveform) View.VISIBLE else View.GONE)
        setVisIfChanged(audioRouteTrack, if (plan.showAudioRouteBar) View.VISIBLE else View.GONE)
        setVisIfChanged(lastInteractionCard, if (plan.showLastInteractionSummary) View.VISIBLE else View.GONE)
        setVisIfChanged(lastInteractionNoteRow, if (plan.showLastInteractionNote) View.VISIBLE else View.GONE)
        applyVisualPresentation()
    }

    private fun applyVisualPresentation() {
        val phase = currentCallPhase()
        val isMuted = if (previewMode) previewMuted else CallManager.isMuted()
        val hasNote = !latestCallerNote.isNullOrBlank()
        val visual = CallScreenVisualPolicy.compute(
            phase = phase,
            isWarningDanger = currentWarnDanger,
            isMuted = isMuted,
            noteOpen = noteOpen,
            hasSavedNote = hasNote
        )

        backdropView.setMood(visual.mood)
        avatarHaloView.setHaloMode(visual.haloMode)
        waveformView.setVisualMode(visual.waveformMode)
        setVisIfChanged(statusLiveDot, if (visual.showLiveTimerDot) View.VISIBLE else View.GONE)

        // Top phase pill styling
        val (phaseLabel, dotColor, pillStroke) = when (phase) {
            CallUiPhase.INCOMING -> Triple(
                getString(R.string.incoming),
                if (currentWarnDanger) 0xFFE55353.toInt() else mint,
                if (currentWarnDanger) 0x88E55353.toInt() else 0x554AD295
            )
            CallUiPhase.OUTGOING -> Triple(
                getString(R.string.outgoing_call),
                gold,
                0x66F5C84C
            )
            CallUiPhase.ACTIVE -> if (isMuted) {
                Triple(getString(R.string.call_muted), 0xFFE55353.toInt(), 0x66E55353)
            } else {
                Triple(getString(R.string.active_call), mint, 0x554AD295)
            }
            CallUiPhase.HOLDING -> Triple(
                getString(R.string.on_hold),
                gold,
                0x77F5C84C
            )
            CallUiPhase.ENDED -> Triple(
                getString(R.string.ended),
                muted,
                0x33FFFFFF
            )
        }
        phaseTv.text = phaseLabel
        phaseDot.background = oval(dotColor)
        phasePill.background = round(0x2B051813, 14f, pillStroke)

        // Avatar ring tint adapts to warning/state
        val ringStroke = when (visual.mood) {
            CallBackdropMood.INCOMING_WARNING -> 0xDDE55353.toInt()
            CallBackdropMood.OUTGOING, CallBackdropMood.HOLD -> 0xDDF5C84C.toInt()
            CallBackdropMood.ACTIVE -> 0xBB4AD295.toInt()
            else -> 0xCCF5C84C.toInt()
        }
        avatarFrame.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF08221B.toInt())
            setStroke(px(2), ringStroke)
        }

        // Hold & Add Call disabled cleanly during outgoing dialing/connecting
        setTileState("hold", phase == CallUiPhase.HOLDING, enabled = visual.canHold)
        setTileState(
            "note",
            active = visual.noteTileState == NoteTileVisualState.OPEN_ACTIVE,
            showBadgeDot = visual.noteTileState == NoteTileVisualState.HAS_SAVED_NOTE
        )
        secondaryPills["add"]?.let { addBtn ->
            addBtn.isEnabled = visual.canAddCall
            addBtn.alpha = if (visual.canAddCall) 1f else 0.42f
        }

        if (::answerPulseRing.isInitialized) {
            answerPulseRing.setAnimating(phase == CallUiPhase.INCOMING && tapRingBox.visibility == View.VISIBLE && visible)
        }
        if (::slideRingView.isInitialized) {
            slideRingView.setAnimating(phase == CallUiPhase.INCOMING && slideRingView.visibility == View.VISIBLE && visible)
        }
    }

    private fun styleAvatarMonogram(resolvedName: String) {
        val base = avatarColor(resolvedName)
        val lighter = blendColor(base, white, 0.16f)
        val darker = blendColor(base, 0xFF041410.toInt(), 0.28f)
        avatarBox.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(lighter, base, darker)
        ).apply {
            shape = GradientDrawable.OVAL
        }
        avatarLetter.text = Norm.section(resolvedName).let { if (it == "#") "۞" else it }
    }

    private fun blendColor(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (((a shr 16) and 0xFF) * inv + ((b shr 16) and 0xFF) * ratio).toInt().coerceIn(0, 255)
        val g = (((a shr 8) and 0xFF) * inv + ((b shr 8) and 0xFF) * ratio).toInt().coerceIn(0, 255)
        val bl = ((a and 0xFF) * inv + (b and 0xFF) * ratio).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    private fun showPad(on: Boolean) {
        if (on && noteOpen) toggleNotePanel(false)
        padBox.visibility = if (on) View.VISIBLE else View.GONE
        syncCompactMode()
        if (previewMode) renderPreview() else render()
    }

    private fun toggleNotePanel(open: Boolean) {
        if (previewMode) {
            if (open) {
                if (padBox.visibility == View.VISIBLE) padBox.visibility = View.GONE
                if (noteEdit.text.isNullOrEmpty() && previewNoteText.isNotEmpty()) {
                    noteEdit.setText(previewNoteText)
                    noteEdit.setSelection(previewNoteText.length)
                }
                noteOpen = true
                notePanel.visibility = View.VISIBLE
                noteEdit.requestFocus()
            } else {
                noteOpen = false
                notePanel.visibility = View.GONE
                hideKeyboard()
            }
            syncCompactMode()
            renderPreview()
            return
        }
        if (open) {
            val call = CallManager.primary() ?: return
            val num = call.number()
            if (num.isBlank()) return
            if (padBox.visibility == View.VISIBLE) padBox.visibility = View.GONE
            val callTime = call.details.creationTimeMillis.takeIf { it > 0L }
                ?: call.details.connectTimeMillis.takeIf { it > 0L }
                ?: System.currentTimeMillis()
            val existing = CallNotes.get(this, num, callTime, backfill = false) ?: ""
            if (noteEdit.text.isNullOrEmpty() && existing.isNotEmpty()) {
                noteEdit.setText(existing)
                noteEdit.setSelection(existing.length)
            }
            noteOpen = true
            notePanel.visibility = View.VISIBLE
            noteEdit.requestFocus()
        } else {
            noteOpen = false
            notePanel.visibility = View.GONE
            hideKeyboard()
        }
        syncCompactMode()
        render()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(noteEdit.windowToken, 0)
    }

    private fun saveInCallNote(copy: Boolean = false, toContact: Boolean = false, closeAfter: Boolean = false) {
        if (previewMode) {
            val txt = noteEdit.text.toString().trim()
            previewNoteText = txt
            latestCallerNote = txt.ifBlank { null }
            updateMiddleCards()
            if (copy && txt.isNotEmpty()) {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("note", txt))
                toast(R.string.copied)
            }
            if (toContact && txt.isNotEmpty()) {
                android.widget.Toast.makeText(
                    this,
                    if (rtl) "وضع المعاينة · لم يتم تعديل جهات الاتصال" else "Preview Mode · Contact not modified",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            if (closeAfter || copy || toContact) toggleNotePanel(false)
            return
        }
        val call = CallManager.primary() ?: return
        val num = call.number()
        if (num.isBlank()) return
        val callTime = call.details.creationTimeMillis.takeIf { it > 0L }
            ?: call.details.connectTimeMillis.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val txt = noteEdit.text.toString().trim()
        CallNotes.set(this, num, callTime, txt)
        latestCallerNote = txt.ifBlank { null }
        updateMiddleCards()
        if (copy && txt.isNotEmpty()) {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("note", txt))
            toast(R.string.copied)
        }
        if (toContact && txt.isNotEmpty()) {
            Thread {
                val ref = Data.contactForNumber(this, num)
                val ok = ref != null && try {
                    contentResolver.update(
                        Uri.parse("${Sahl.CONTACTS_UNION}/append_note/${ref.first}"),
                        ContentValues().apply { put("note", txt) },
                        null,
                        null
                    ) > 0
                } catch (_: Exception) {
                    false
                }
                runOnUiThread { if (ok) toast(R.string.saved_to_contact) }
            }.start()
        }
        if (closeAfter || copy || toContact) toggleNotePanel(false)
    }

    @Deprecated("Back")
    override fun onBackPressed() {
        when {
            noteOpen -> toggleNotePanel(false)
            padBox.visibility == View.VISIBLE -> showPad(false)
            previewMode -> finish()
            CallManager.primary() != null -> moveTaskToBack(true)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------- Audio route helpers (strictly bound to confirmed CallManager state) ----------

    private fun confirmedAudioUiState(): ConfirmedAudioState =
        CallAudioRoutingPolicy.resolveConfirmedState(
            kind = CallManager.confirmedOutputKind(),
            activeName = CallManager.activeOutputName(this),
            earpieceLabel = getString(R.string.earpiece),
            wiredLabel = getString(R.string.wired_headset),
            speakerLabel = getString(R.string.speaker),
            bluetoothFallbackLabel = getString(R.string.bluetooth)
        )

    private fun currentAudioLabel(): String = confirmedAudioUiState().activeLabel

    private fun audioIconForKind(kind: AudioOutputKind): Int = when (kind) {
        AudioOutputKind.BLUETOOTH -> R.drawable.ic_bluetooth
        AudioOutputKind.WIRED_HEADSET -> R.drawable.ic_headset
        AudioOutputKind.SPEAKER,
        AudioOutputKind.EARPIECE -> R.drawable.ic_volume
    }

    private fun onAudioPressed() {
        val btCount = CallManager.confirmedBluetoothDevicesCount()
        if (!CallAudioRoutingPolicy.shouldOpenPicker(btCount)) {
            CallManager.toggleSpeaker()
            return
        }
        val options = CallManager.buildAudioOptions(this)
        if (options.isEmpty()) {
            CallManager.toggleSpeaker()
            return
        }
        showAudioOutputSheet(options) { option ->
            CallManager.routeToOption(option)
        }
    }

    private fun showAudioOutputSheet(
        options: List<AudioOutputOption>,
        onPick: (AudioOutputOption) -> Unit
    ) {
        audioSheetDialog?.dismiss()
        val sheetBgColor = 0xFF091E18.toInt()
        val rowBgColor = 0xFF0E2A22.toInt()
        val rowSelectedBgColor = 0xFF143A2F.toInt()
        val goldColor = 0xFFE5BC54.toInt()
        val subtleStroke = 0x2EFFFFFF

        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

        val r = 26f * dp
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(sheetBgColor)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(px(1), 0x55E5BC54)
            }
            setPadding(px(16), px(10), px(16), px(16))
        }

        box.addView(
            View(this).apply { background = round(0x44E5BC54, 3f) },
            LinearLayout.LayoutParams(px(38), px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = px(12)
            }
        )

        box.addView(
            text(getString(R.string.audio_output), 18f, goldColor, true).apply {
                setPadding(px(6), px(2), px(6), px(12))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (option in options) {
            val selected = option.isSelected
            val rowBg = round(
                if (selected) rowSelectedBgColor else rowBgColor,
                16f,
                if (selected) goldColor else subtleStroke
            ).apply {
                if (selected) setStroke((1.5f * dp).toInt().coerceAtLeast(1), goldColor)
            }
            val rowMask = round(0xFF000000.toInt(), 16f)
            val rowIconRes = when (option.kind) {
                AudioOutputKind.SPEAKER -> R.drawable.ic_volume
                AudioOutputKind.WIRED_HEADSET -> R.drawable.ic_headset
                AudioOutputKind.BLUETOOTH -> R.drawable.ic_bluetooth
                AudioOutputKind.EARPIECE -> R.drawable.ic_call
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = RippleDrawable(ColorStateList.valueOf(0x33E5BC54), rowBg, rowMask)
                setPadding(px(14), px(13), px(14), px(13))
                isClickable = true
                isFocusable = true
                addView(
                    FrameLayout(this@InCallActivity).apply {
                        background = oval(if (selected) 0x33E5BC54 else 0x1AFFFFFF)
                        addView(
                            icon(rowIconRes, if (selected) goldColor else white, 20),
                            FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER)
                        )
                    },
                    LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(12) }
                )
                addView(
                    text(option.label, 15.5f, if (selected) goldColor else white, selected).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                if (selected) {
                    addView(
                        icon(R.drawable.ic_check, goldColor, 20),
                        LinearLayout.LayoutParams(px(20), px(20)).apply { marginStart = px(10) }
                    )
                }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    dialog.dismiss()
                    onPick(option)
                }
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
        }

        val maxListHeight = (resources.displayMetrics.heightPixels * 0.55f).toInt()
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        box.addView(
            scroll,
            if (options.size > 6) LinearLayout.LayoutParams(-1, maxListHeight)
            else LinearLayout.LayoutParams(-1, -2)
        )

        dialog.setContentView(box)
        dialog.window?.let { w ->
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
            }
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        applySheetInsets(box, px(16))
        dialog.setOnDismissListener {
            if (audioSheetDialog === dialog) audioSheetDialog = null
        }
        audioSheetDialog = dialog
        dialog.show()
        box.requestApplyInsets()
    }

    // ---------- Active SIM badge helper ----------

    private fun resolveSimBadge(call: Call): String? {
        val handle = call.details?.accountHandle ?: return null
        val tm = getSystemService(TelecomManager::class.java) ?: return null
        val label = try {
            tm.getPhoneAccount(handle)?.label?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
        val accounts = try {
            tm.callCapablePhoneAccounts
        } catch (_: SecurityException) {
            emptyList()
        }
        val idx = accounts.indexOfFirst { it.id == handle.id }
        return when {
            accounts.size > 1 && idx >= 0 -> {
                val simN = getString(R.string.sim_n, idx + 1)
                if (label != null && !label.contains(simN, ignoreCase = true)) "$simN · $label" else (label ?: simN)
            }
            label != null -> label
            idx >= 0 -> getString(R.string.sim_n, idx + 1)
            else -> null
        }
    }

    // ---------- Quick replies & reminders ----------

    private fun replyAndDecline() {
        val call = CallManager.primary() ?: return
        val items = QuickReplies.list(this)
        sahlChoiceSheet(getString(R.string.reply), items) { i -> call.reject(true, items[i]) }
    }

    private fun openActiveQuickReplies() {
        val call = CallManager.primary() ?: return
        val num = call.number()
        val items = QuickReplies.list(this)
        sahlChoiceSheet(getString(R.string.quick_replies), items) { i ->
            val msg = items[i]
            if (num.isNotBlank()) {
                try {
                    startActivity(
                        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num)))
                            .putExtra("sms_body", msg)
                    )
                    return@sahlChoiceSheet
                } catch (_: Exception) { }
            }
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("reply", msg))
            toast(R.string.copied)
        }
    }

    private fun remindAndDecline() {
        val call = CallManager.primary() ?: return
        val num = call.number()
        val callTs = call.details.creationTimeMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        sahlRemindSheet(num, if (num.isNotBlank()) Lookup.caller(this, num).name else null, callTs) {
            call.reject(false, null)
        }
    }

    // ---------- Offline Preview Mode (4 full states: Incoming Slide/Tap, Outgoing, Active) ----------

    private fun buildPreviewBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0x40051612, 20f, 0x88F5C84C.toInt())
            setPadding(px(12), px(6), px(8), px(6))
        }
        bar.addView(
            text(if (rtl) "وضع المعاينة" else "Preview", 11.5f, gold, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val toggle = text("", 11.5f, white, true).apply {
            background = round(0x2EFFFFFF, 14f, glassStroke)
            setPadding(px(10), px(5), px(10), px(5))
            maxLines = 1
            isClickable = true
            isFocusable = true
            setOnClickListener {
                previewStage = when (previewStage) {
                    PreviewStage.OUTGOING_RINGING -> PreviewStage.INCOMING_TAP
                    PreviewStage.INCOMING_TAP -> PreviewStage.INCOMING_SLIDE
                    PreviewStage.INCOMING_SLIDE -> PreviewStage.ACTIVE_CALL
                    PreviewStage.ACTIVE_CALL -> PreviewStage.OUTGOING_RINGING
                }
                if (isCurrentlyRinging()) {
                    if (noteOpen) toggleNotePanel(false)
                    if (padBox.visibility == View.VISIBLE) padBox.visibility = View.GONE
                } else {
                    previewStartMs = System.currentTimeMillis() - 42_000L
                }
                renderPreview()
            }
        }
        previewToggleTv = toggle
        bar.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(6) })

        val exitBtn = text(if (rtl) "إنهاء" else "Close", 11.5f, white, true).apply {
            background = round(col(R.color.danger), 14f)
            setPadding(px(10), px(5), px(10), px(5))
            maxLines = 1
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        bar.addView(exitBtn)
        return bar
    }

    private fun previewAudioLabel(): String = when (previewAudioRoute) {
        1 -> getString(R.string.speaker)
        2 -> if (rtl) "بلوتوث تجريبي" else "Bluetooth Demo"
        else -> getString(R.string.earpiece)
    }

    private fun openPreviewAudioPicker() {
        val btLabel = if (rtl) "بلوتوث تجريبي" else "Bluetooth Demo"
        val options = listOf(
            AudioOutputOption("p:ear", AudioOutputKind.EARPIECE, getString(R.string.earpiece), previewAudioRoute == 0),
            AudioOutputOption("p:spk", AudioOutputKind.SPEAKER, getString(R.string.speaker), previewAudioRoute == 1),
            AudioOutputOption("p:bt", AudioOutputKind.BLUETOOTH, btLabel, previewAudioRoute == 2)
        )
        showAudioOutputSheet(options) { picked ->
            previewAudioRoute = when (picked.kind) {
                AudioOutputKind.SPEAKER -> 1
                AudioOutputKind.BLUETOOTH -> 2
                AudioOutputKind.EARPIECE, AudioOutputKind.WIRED_HEADSET -> 0
            }
            renderPreview()
        }
    }

    private fun openPreviewQuickReplies() {
        val items = QuickReplies.list(this)
        sahlChoiceSheet(getString(R.string.quick_replies), items) { i ->
            android.widget.Toast.makeText(
                this,
                (if (rtl) "معاينة الرد: " else "Preview reply: ") + items[i],
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun renderPreview() {
        if (isFinishing || isDestroyed) return
        val mockName = if (rtl) "أحمد المنصور" else "Ahmed Al-Mansoor"
        val mockNumber = "+974 5512 3456"
        val mockCountry = if (rtl) "قطر" else "Qatar"

        setCallerNameStable(mockName)
        numberTv.text = "$mockNumber  ·  $mockCountry"
        numberTv.visibility = View.VISIBLE
        styleAvatarMonogram(mockName)
        avatarImg.setImageDrawable(null)
        avatarLetter.visibility = View.VISIBLE

        simBadgeTv.text = "${getString(R.string.sim_n, 1)} · Ooredoo"
        simBadgeTv.visibility = View.VISIBLE

        warnTv.visibility = View.GONE
        currentWarnDanger = false
        refreshWarnVisibility()

        latestCallerFacts = CallerFacts(
            count = 12,
            last = System.currentTimeMillis() - 86_400_000L,
            note = previewNoteText.ifBlank { null },
            starred = false,
            lastDurationSec = 135L,
            lastType = android.provider.CallLog.Calls.INCOMING_TYPE,
            missedCount = 2
        )
        latestCallerNote = previewNoteText.ifBlank { null }
        latestCallerSms = if (rtl) "وصلت الآن بانتظارك عند المدخل الرئيسي" else "Just arrived, waiting by the main entrance"
        updateMiddleCards()

        previewToggleTv?.text = when (previewStage) {
            PreviewStage.OUTGOING_RINGING -> if (rtl) "التالي: واردة (أزرار)" else "Next: Incoming (Tap)"
            PreviewStage.INCOMING_TAP -> if (rtl) "التالي: واردة (سحب)" else "Next: Incoming (Slide)"
            PreviewStage.INCOMING_SLIDE -> if (rtl) "التالي: مكالمة نشطة" else "Next: Active Call"
            PreviewStage.ACTIVE_CALL -> if (rtl) "التالي: مكالمة صادرة" else "Next: Outgoing"
        }

        val ringing = isCurrentlyRinging()
        ringBox.visibility = if (ringing) View.VISIBLE else View.GONE
        if (ringing) {
            val useSlide = previewStage == PreviewStage.INCOMING_SLIDE
            tapRingBox.visibility = if (useSlide) View.GONE else View.VISIBLE
            slideRingView.visibility = if (useSlide) View.VISIBLE else View.GONE
        }
        activeBox.visibility = when {
            ringing -> View.GONE
            imeVisible && noteOpen -> View.GONE
            else -> View.VISIBLE
        }
        prayerWindowBanner.visibility = View.GONE
        prayerQuickReplyPill.visibility = View.GONE
        prayerTv.visibility = View.GONE
        heldTv.visibility = View.GONE
        btRecoveryTv.visibility = View.GONE

        setTileState("mute", previewMuted)
        setTileState(
            "audio",
            previewAudioRoute != 0,
            iconRes = if (previewAudioRoute == 2) R.drawable.ic_bluetooth else R.drawable.ic_volume,
            labelText = previewAudioLabel()
        )
        setTileState("pad", padBox.visibility == View.VISIBLE)
        setTileState("replies", false)

        secondaryPills["bt_reconnect"]?.visibility = if (!ringing && previewAudioRoute != 2) View.VISIBLE else View.GONE
        secondaryPills["swap"]?.visibility = View.GONE
        secondaryPills["merge"]?.visibility = View.GONE

        updateAudioRouteRow()
        applyVisualPresentation()
        syncCompactMode()
        renderPreviewStatus()
    }

    private fun renderPreviewStatus() {
        val next = when (previewStage) {
            PreviewStage.INCOMING_SLIDE, PreviewStage.INCOMING_TAP -> getString(R.string.ringing)
            PreviewStage.OUTGOING_RINGING -> getString(R.string.ringing)
            PreviewStage.ACTIVE_CALL -> if (previewHeld) {
                getString(R.string.on_hold)
            } else {
                val s = ((System.currentTimeMillis() - previewStartMs) / 1000).coerceAtLeast(0)
                if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
            }
        }
        if (statusTv.text.toString() != next) statusTv.text = next
    }

    companion object {
        @Volatile var isForeground = false
        const val EXTRA_PREVIEW = "com.sahl.phone.extra.PREVIEW_IN_CALL"
    }

    override fun onResume() {
        super.onResume()
        visible = true
        backdropView.setAnimating(true)
        avatarHaloView.setAnimating(true)
        if (previewMode) {
            main.post(tick)
            renderPreview()
            return
        }
        isForeground = true
        if (CallManager.primary() == null) {
            finishAndRemoveTask()
            return
        }
        main.post(tick)
        render()
    }

    override fun onPause() {
        super.onPause()
        visible = false
        backdropView.setAnimating(false)
        avatarHaloView.setAnimating(false)
        if (::answerPulseRing.isInitialized) answerPulseRing.setAnimating(false)
        if (::slideRingView.isInitialized) slideRingView.setAnimating(false)
        if (!previewMode) {
            isForeground = false
            prox?.release()
        }
        main.removeCallbacks(tick)
    }

    override fun onDestroy() {
        super.onDestroy()
        audioSheetDialog?.dismiss()
        audioSheetDialog = null
        if (!previewMode) {
            CallManager.listeners.remove(listener)
            prox?.release()
        }
        main.removeCallbacks(finishTask)
        main.removeCallbacks(tick)
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val call = CallManager.primary()
        if (call == null) {
            val busy = CallManager.lastDisconnectCause == android.telecom.DisconnectCause.BUSY
            statusTv.text = getString(if (busy) R.string.busy else R.string.ended)
            ringBox.visibility = View.GONE
            btRecoveryTv.visibility = View.GONE
            applyVisualPresentation()
            prox?.release()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            main.removeCallbacks(finishTask)
            if (!visible) finishAndRemoveTask() else main.postDelayed(finishTask, 900)
            return
        }
        main.removeCallbacks(finishTask)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val num = call.number()
        val display = Lookup.caller(this, num).name ?: call.displayName()
        if (num != shownNumber || (display != null && nameTv.text.toString() != display)) {
            shownNumber = num
            val who = Lookup.caller(this, num)
            val showName = who.name ?: call.displayName()
            val resolvedName = showName ?: num.ifBlank { getString(R.string.private_number) }
            setCallerNameStable(resolvedName)
            val country = if (num.isNotBlank()) Countries.of(num, Sahl.countryCode(this), rtl) else null
            numberTv.text = listOfNotNull(if (showName != null) num else null, country).joinToString("  ·  ")
            numberTv.visibility = if (numberTv.text.isNullOrBlank()) View.GONE else View.VISIBLE
            styleAvatarMonogram(resolvedName)
            Thumbs.load(this, who.photo, avatarImg, avatarLetter)
            loadFacts(num)
        }

        // Active SIM badge
        val accId = call.details?.accountHandle?.id
        if (accId != shownAccountId || simBadgeTv.text.isNullOrEmpty()) {
            shownAccountId = accId
            val simText = resolveSimBadge(call)
            if (!simText.isNullOrBlank()) {
                simBadgeTv.text = simText
                simBadgeTv.visibility = View.VISIBLE
            } else {
                simBadgeTv.visibility = View.GONE
            }
        }

        val st = call.st()
        val ringing = st == Call.STATE_RINGING
        ringBox.visibility = if (ringing) View.VISIBLE else View.GONE
        if (ringing) {
            val km = getSystemService(android.app.KeyguardManager::class.java)
            val useSlide = km?.isKeyguardLocked == true && Sahl.prefs(this).getBoolean("slide_to_answer", true)
            tapRingBox.visibility = if (useSlide) View.GONE else View.VISIBLE
            slideRingView.visibility = if (useSlide) View.VISIBLE else View.GONE
            refreshIncomingPrayerQuickReply(call)
        } else {
            prayerStateCheckedCall = null
            currentPrayerPrompt = PrayerReplyPrompt.HIDDEN
            prayerWindowBanner.visibility = View.GONE
            prayerQuickReplyPill.visibility = View.GONE
        }
        activeBox.visibility = when {
            ringing -> View.GONE
            imeVisible && noteOpen -> View.GONE
            else -> View.VISIBLE
        }
        prayerTv.visibility = if (
            ringing &&
            PrayerSilence.silenced === call &&
            prayerWindowBanner.visibility != View.VISIBLE
        ) View.VISIBLE else View.GONE
        btRecoveryTv.visibility = if (!ringing && CallManager.btReconnecting) View.VISIBLE else View.GONE
        if (st == Call.STATE_SELECT_PHONE_ACCOUNT && askedSim !== call) {
            askedSim = call
            chooseSim(call)
        }

        // Update 3x2 action grid states (audio button strictly bound to confirmed system state)
        val audioUi = confirmedAudioUiState()
        setTileState("mute", CallManager.isMuted())
        setTileState(
            "audio",
            audioUi.isActiveHighlight,
            iconRes = audioIconForKind(audioUi.kind),
            labelText = audioUi.activeLabel
        )
        setTileState("pad", padBox.visibility == View.VISIBLE)
        setTileState("replies", false)

        updateAudioRouteRow()
        applyVisualPresentation()
        syncResponsiveLayout()

        // Two calls: show who is on hold, enable swap/merge pills; 1-tap BT reconnect when BT is available
        val others = CallManager.calls.filter { it !== call && it.st() != Call.STATE_DISCONNECTED }
        val two = others.isNotEmpty()
        secondaryPills["bt_reconnect"]?.visibility =
            if (!ringing && CallManager.hasBluetooth() && !CallManager.isBluetooth()) View.VISIBLE else View.GONE
        secondaryPills["swap"]?.visibility = if (two) View.VISIBLE else View.GONE
        secondaryPills["merge"]?.visibility = if (two) View.VISIBLE else View.GONE

        val heldCall = others.firstOrNull { it.st() == Call.STATE_HOLDING }
        if (heldCall != null) {
            val hn = heldCall.number()
            heldTv.text = getString(R.string.on_hold_x, Lookup.caller(this, hn).name ?: hn)
            heldTv.visibility = View.VISIBLE
        } else {
            heldTv.visibility = View.GONE
        }

        // Screen off near the ear for earpiece calls (dialing, connecting, and active)
        val nearEar = (st == Call.STATE_ACTIVE || st == Call.STATE_DIALING || st == Call.STATE_CONNECTING) &&
            CallManager.isEarpiece()
        if (visible && nearEar) prox?.acquire(3 * 3600_000L) else prox?.release()
        renderStatus()
    }

    /** Smart caller info: how often you talk, last call, saved note, and latest SMS. */
    private fun loadFacts(num: String) {
        latestCallerFacts = null
        latestCallerNote = null
        latestCallerSms = null
        warnTv.visibility = View.GONE
        currentWarnDanger = false
        warnCard.background = round(cardFill, 16f, cardStroke)
        refreshWarnVisibility()
        updateMiddleCards()

        if (num.isBlank()) {
            warnTv.text = getString(R.string.warn_hidden)
            warnTv.setTextColor(white)
            warnIcon.imageTintList = ColorStateList.valueOf(white)
            warnTv.visibility = View.VISIBLE
            currentWarnDanger = true
            warnCard.background = round(0xCC9E2222.toInt(), 16f, 0xFFE55353.toInt())
            refreshWarnVisibility()
            applyVisualPresentation()
            return
        }
        Thread {
            val f = Facts.of(this, num)
            val latestNote = CallNotes.latestForNumber(this, num) ?: f.note
            val warn = try { Warning.of(this, num, Lookup.caller(this, num).name, f) } catch (_: Exception) { null }
            val sms = Union.lastSms(this, num)
            runOnUiThread {
                if (shownNumber != num) return@runOnUiThread
                latestCallerFacts = f
                latestCallerNote = latestNote
                latestCallerSms = sms?.body?.trim()?.takeIf { it.isNotEmpty() }
                if (warn != null) {
                    warnTv.text = warn.first
                    currentWarnDanger = warn.second
                    warnTv.setTextColor(if (warn.second) white else gold)
                    warnIcon.setImageResource(if (warn.second) R.drawable.ic_block else R.drawable.ic_bell)
                    warnIcon.imageTintList = ColorStateList.valueOf(if (warn.second) white else gold)
                    warnTv.visibility = View.VISIBLE
                    warnCard.background = round(
                        if (warn.second) 0xCC9E2222.toInt() else 0x2AD4AF37,
                        16f,
                        if (warn.second) 0xFFE55353.toInt() else 0x77F5C84C
                    )
                }
                refreshWarnVisibility()
                updateMiddleCards()
                applyVisualPresentation()
            }
        }.start()
    }

    private fun relDay(t: Long): String {
        val d = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        return when (d) {
            today -> getString(R.string.today)
            today.minusDays(1) -> getString(R.string.yesterday)
            else -> d.format(DateTimeFormatter.ofPattern("d MMM", resources.configuration.locales[0]))
        }
    }

    private fun renderStatus() {
        if (previewMode) {
            renderPreviewStatus()
            return
        }
        val call = CallManager.primary() ?: return
        val next = when (call.st()) {
            Call.STATE_RINGING -> getString(R.string.ringing)
            Call.STATE_DIALING -> {
                if (dialingSince == 0L || dialingCall !== call) {
                    dialingSince = System.currentTimeMillis()
                    dialingCall = call
                }
                getString(if (System.currentTimeMillis() - dialingSince > 3000) R.string.ringing else R.string.calling)
            }
            Call.STATE_CONNECTING, Call.STATE_SELECT_PHONE_ACCOUNT -> getString(R.string.connecting)
            Call.STATE_HOLDING -> getString(R.string.on_hold)
            Call.STATE_ACTIVE -> {
                val start = call.details.connectTimeMillis
                val s = if (start > 0) ((System.currentTimeMillis() - start) / 1000).coerceAtLeast(0) else 0
                if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
            }
            Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> getString(R.string.ended)
            else -> ""
        }
        if (statusTv.text.toString() != next) statusTv.text = next
    }

    // ---------- Incoming & Active middle cards ----------

    private fun buildIncomingMiddleBox(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        // Unified Incoming Insights Glass Card: 3-column stats + optional note/SMS context strip
        incomingStatsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(cardFill, 20f, cardStroke)
            setPadding(px(14), px(10), px(14), px(10))
        }

        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statTotalValTv = text("0", 15.5f, white, true).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statTotalLblTv = text(getString(R.string.stat_total_calls), 11f, soft).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statLastValTv = text("—", 13.5f, gold, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statLastLblTv = text(getString(R.string.stat_last_call), 11f, soft).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statMissedValTv = text("0", 15.5f, white, true).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statMissedLblTv = text(getString(R.string.stat_missed_calls), 11f, soft).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        statsRow.addView(statColumn(statTotalValTv, statTotalLblTv), LinearLayout.LayoutParams(0, -2, 1f))
        statsRow.addView(statDivider())
        statsRow.addView(statColumn(statLastValTv, statLastLblTv), LinearLayout.LayoutParams(0, -2, 1.45f))
        statsRow.addView(statDivider())
        statsRow.addView(statColumn(statMissedValTv, statMissedLblTv), LinearLayout.LayoutParams(0, -2, 1f))
        incomingStatsCard.addView(statsRow, LinearLayout.LayoutParams(-1, -2))

        incomingContextDivider = View(this).apply {
            setBackgroundColor(0x22FFFFFF)
            visibility = View.GONE
        }
        incomingStatsCard.addView(
            incomingContextDivider,
            LinearLayout.LayoutParams(-1, px(1)).apply { topMargin = px(8); bottomMargin = px(6) }
        )

        incomingNotePreviewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(icon(R.drawable.ic_note, gold, 13), LinearLayout.LayoutParams(px(13), px(13)).apply { marginEnd = px(6) })
        }
        incomingNotePreviewTv = text("", 12f, white).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        incomingNotePreviewRow.addView(incomingNotePreviewTv, LinearLayout.LayoutParams(0, -2, 1f))
        incomingStatsCard.addView(incomingNotePreviewRow, LinearLayout.LayoutParams(-1, -2))

        incomingSmsPreviewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(icon(R.drawable.ic_chat, mint, 13), LinearLayout.LayoutParams(px(13), px(13)).apply { marginEnd = px(6) })
        }
        incomingSmsPreviewTv = text("", 12f, soft).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        incomingSmsPreviewRow.addView(incomingSmsPreviewTv, LinearLayout.LayoutParams(0, -2, 1f))
        incomingStatsCard.addView(incomingSmsPreviewRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })

        box.addView(incomingStatsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })

        // Quick Reply & Quick Remind glass card
        incomingQuickCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(cardFill, 20f, cardStroke)
            setPadding(px(14), px(10), px(14), px(10))
        }

        quickReplyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickReplyScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(quickReplyRow, FrameLayout.LayoutParams(-2, -2))
        }
        renderIncomingQuickReplies(promotePrayer = false)
        incomingQuickCard.addView(quickReplyScroll, LinearLayout.LayoutParams(-1, -2))

        quickRemindRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(7), 0, 0)
        }
        val reminds = listOf(
            getString(R.string.quick_remind_15m) to 15,
            getString(R.string.quick_remind_30m) to 30,
            getString(R.string.quick_remind_1h) to 60
        )
        reminds.forEachIndexed { idx, (label, mins) ->
            quickRemindRow.addView(
                quickChip(label, goldAccent = true, iconRes = R.drawable.ic_bell) {
                    scheduleQuickRemindAndDecline(mins)
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx < reminds.lastIndex) marginEnd = px(6)
                }
            )
        }
        incomingQuickCard.addView(quickRemindRow, LinearLayout.LayoutParams(-1, -2))
        box.addView(incomingQuickCard, LinearLayout.LayoutParams(-1, -2))
        return box
    }

    private fun statColumn(valTv: TextView, lblTv: TextView) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(px(4), 0, px(4), 0)
        addView(valTv, LinearLayout.LayoutParams(-1, -2))
        addView(lblTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) })
    }

    private fun statDivider() = View(this).apply {
        setBackgroundColor(0x28FFFFFF)
        layoutParams = LinearLayout.LayoutParams(px(1), px(26)).apply {
            setMargins(px(2), 0, px(2), 0)
        }
    }

    private fun quickChip(
        label: String,
        goldAccent: Boolean,
        iconRes: Int? = null,
        onClick: () -> Unit
    ): LinearLayout {
        val fill = if (goldAccent) 0x26D4AF37 else 0x1EFFFFFF
        val stroke = if (goldAccent) 0x99F5C84C.toInt() else 0x2EFFFFFF
        val textColor = if (goldAccent) gold else white
        val bg = round(fill, 16f, stroke)
        val mask = round(0xFF000000.toInt(), 16f)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(12), px(7), px(12), px(7))
            if (iconRes != null) {
                addView(icon(iconRes, textColor, 13), LinearLayout.LayoutParams(px(13), px(13)).apply {
                    marginEnd = px(5)
                })
            }
            addView(text(label, 12.5f, textColor, true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            attachPressScale(this)
        }
    }

    private fun buildActiveMiddleBox(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        // Live Waveform + Segmented Audio Route Switcher Card
        activeAudioCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(cardFill, 22f, cardStroke)
            setPadding(px(14), px(10), px(14), px(10))
        }
        waveformView = CallWaveformView(this).apply {
            minimumHeight = px(26)
        }
        activeAudioCard.addView(waveformView, LinearLayout.LayoutParams(-1, px(26)).apply { bottomMargin = px(8) })

        // Recessed segmented track for clean 1-tap audio switching
        audioRouteTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(trackFill, 16f, 0x22FFFFFF)
            setPadding(px(3), px(3), px(3), px(3))
        }
        audioRouteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        routePhonePill = audioRoutePill(R.string.audio_route_phone, R.drawable.ic_call) {
            selectAudioRoute(CallAudioRouteTab.PHONE)
        }
        routeSpeakerPill = audioRoutePill(R.string.speaker, R.drawable.ic_volume) {
            selectAudioRoute(CallAudioRouteTab.SPEAKER)
        }
        val (btPill, btLbl) = audioRoutePillWithLabel(getString(R.string.bluetooth), R.drawable.ic_bluetooth) {
            selectAudioRoute(CallAudioRouteTab.BLUETOOTH)
        }
        routeBtPill = btPill
        routeBtLabelTv = btLbl

        audioRouteRow.addView(routePhonePill, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(3) })
        audioRouteRow.addView(routeSpeakerPill, LinearLayout.LayoutParams(0, -2, 1f))
        audioRouteRow.addView(routeBtPill, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(3) })
        audioRouteTrack.addView(audioRouteRow, LinearLayout.LayoutParams(-1, -2))
        activeAudioCard.addView(audioRouteTrack, LinearLayout.LayoutParams(-1, -2))
        box.addView(activeAudioCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })

        // Unified Caller Context Card: Last interaction + Note + Last SMS
        lastInteractionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(cardFill, 20f, cardStroke)
            setPadding(px(14), px(10), px(14), px(10))
        }
        val summaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(R.drawable.ic_history, soft, 14), LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(7) })
        }
        lastInteractionSummaryTv = text("", 12.5f, soft, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        summaryRow.addView(lastInteractionSummaryTv, LinearLayout.LayoutParams(0, -2, 1f))
        lastInteractionCard.addView(summaryRow, LinearLayout.LayoutParams(-1, -2))

        lastInteractionNoteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val bg = round(0x1EFFFFFF, 13f, 0x22FFFFFF)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, round(0xFF000000.toInt(), 13f))
            setPadding(px(10), px(7), px(10), px(7))
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleNotePanel(true) }
        }
        lastInteractionNoteRow.addView(
            icon(R.drawable.ic_note, gold, 14),
            LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(7) }
        )
        lastInteractionNoteTv = text("", 12.5f, white).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        lastInteractionNoteRow.addView(lastInteractionNoteTv, LinearLayout.LayoutParams(0, -2, 1f))
        lastInteractionNoteRow.addView(
            icon(R.drawable.ic_edit, soft, 13),
            LinearLayout.LayoutParams(px(13), px(13)).apply { marginStart = px(6) }
        )
        lastInteractionCard.addView(
            lastInteractionNoteRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(7) }
        )

        lastInteractionSmsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0x16FFFFFF, 12f)
            setPadding(px(10), px(6), px(10), px(6))
            visibility = View.GONE
            addView(icon(R.drawable.ic_chat, mint, 13), LinearLayout.LayoutParams(px(13), px(13)).apply { marginEnd = px(7) })
        }
        lastInteractionSmsTv = text("", 12f, soft).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        lastInteractionSmsRow.addView(lastInteractionSmsTv, LinearLayout.LayoutParams(0, -2, 1f))
        lastInteractionCard.addView(
            lastInteractionSmsRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) }
        )

        box.addView(lastInteractionCard, LinearLayout.LayoutParams(-1, -2))
        return box
    }

    private fun audioRoutePill(labelRes: Int, iconRes: Int, onClick: () -> Unit): LinearLayout {
        return audioRoutePillWithLabel(getString(labelRes), iconRes, onClick).first
    }

    private fun audioRoutePillWithLabel(
        label: String,
        iconRes: Int,
        onClick: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val iv = icon(iconRes, white, 15)
        val tv = text(label, 12.5f, white, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(px(6), 0, 0, 0)
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = round(0x00000000, 13f)
            setPadding(px(8), px(8), px(8), px(8))
            addView(iv, LinearLayout.LayoutParams(px(15), px(15)))
            addView(tv)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
        }
        return pill to tv
    }

    private fun styleAudioRoutePill(pill: LinearLayout, active: Boolean) {
        val fill = if (active) white else 0x00000000
        val stroke = if (active) gold else 0
        val contentColor = if (active) 0xFF08241D.toInt() else soft
        val bg = round(fill, 13f, stroke)
        val mask = round(0xFF000000.toInt(), 13f)
        pill.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask)
        pill.elevation = if (active) 2f * dp else 0f
        (pill.getChildAt(0) as? ImageView)?.imageTintList = ColorStateList.valueOf(contentColor)
        (pill.getChildAt(1) as? TextView)?.setTextColor(contentColor)
    }

    private fun updateAudioRouteRow() {
        val state = if (previewMode) {
            CallScreenLayoutPolicy.computeAudioRouteState(
                isSpeaker = previewAudioRoute == 1,
                isBluetooth = previewAudioRoute == 2,
                hasBluetooth = true,
                btDeviceName = if (rtl) "بلوتوث تجريبي" else "Bluetooth Demo"
            )
        } else {
            val btName = if (CallManager.hasBluetooth()) CallManager.firstAvailableBluetoothName(this) else null
            CallScreenLayoutPolicy.computeAudioRouteState(
                isSpeaker = CallManager.isSpeaker(),
                isBluetooth = CallManager.isBluetooth(),
                hasBluetooth = CallManager.hasBluetooth(),
                btDeviceName = btName
            )
        }

        styleAudioRoutePill(routePhonePill, state.activeTab == CallAudioRouteTab.PHONE)
        styleAudioRoutePill(routeSpeakerPill, state.activeTab == CallAudioRouteTab.SPEAKER)
        routeBtPill.visibility = if (state.showBluetooth) View.VISIBLE else View.GONE
        if (state.showBluetooth) {
            routeBtLabelTv.text = state.bluetoothLabel ?: getString(R.string.bluetooth)
            styleAudioRoutePill(routeBtPill, state.activeTab == CallAudioRouteTab.BLUETOOTH)
        }
    }

    private fun selectAudioRoute(tab: CallAudioRouteTab) {
        if (previewMode) {
            previewAudioRoute = when (tab) {
                CallAudioRouteTab.PHONE -> 0
                CallAudioRouteTab.SPEAKER -> 1
                CallAudioRouteTab.BLUETOOTH -> 2
            }
            renderPreview()
            return
        }
        when (tab) {
            CallAudioRouteTab.PHONE -> {
                CallManager.routeToKind(
                    if (CallManager.hasWiredHeadset()) AudioOutputKind.WIRED_HEADSET else AudioOutputKind.EARPIECE
                )
            }
            CallAudioRouteTab.SPEAKER -> {
                CallManager.routeToKind(AudioOutputKind.SPEAKER)
            }
            CallAudioRouteTab.BLUETOOTH -> {
                if (CallManager.confirmedBluetoothDevicesCount() > 1) {
                    val options = CallManager.buildAudioOptions(this)
                    if (options.isNotEmpty()) {
                        showAudioOutputSheet(options) { CallManager.routeToOption(it) }
                        return
                    }
                }
                CallManager.reconnectBluetoothNow()
            }
        }
    }

    private fun updateMiddleCards() {
        val f = latestCallerFacts
        if (f == null || f.count == 0) {
            statTotalValTv.text = "0"
            statLastValTv.text = "—"
            statMissedValTv.text = "0"
            statMissedValTv.setTextColor(white)
            lastInteractionSummaryTv.text = getString(R.string.first_call)
        } else {
            statTotalValTv.text = f.count.toString()
            val dayStr = relDay(f.last)
            val durStr = CallScreenLayoutPolicy.formatCompactDuration(f.lastDurationSec, rtl)
            statLastValTv.text = getString(R.string.last_interaction_summary, dayStr, durStr)
            statMissedValTv.text = f.missedCount.toString()
            statMissedValTv.setTextColor(if (f.missedCount > 0) gold else white)
            lastInteractionSummaryTv.text = "${getString(R.string.last_interaction)} · $dayStr · $durStr"
        }

        val note = latestCallerNote?.trim().orEmpty()
        if (note.isNotEmpty()) {
            lastInteractionNoteTv.text = note
            lastInteractionNoteTv.setTextColor(white)
            incomingNotePreviewTv.text = note
            incomingNotePreviewRow.visibility = View.VISIBLE
        } else {
            lastInteractionNoteTv.text = getString(R.string.tap_to_edit_note)
            lastInteractionNoteTv.setTextColor(soft)
            incomingNotePreviewRow.visibility = View.GONE
        }

        val sms = latestCallerSms?.trim().orEmpty()
        if (sms.isNotEmpty()) {
            val smsLine = "${getString(R.string.sms_preview_label)}: $sms"
            lastInteractionSmsTv.text = smsLine
            lastInteractionSmsRow.visibility = View.VISIBLE
            incomingSmsPreviewTv.text = smsLine
            incomingSmsPreviewRow.visibility = View.VISIBLE
        } else {
            lastInteractionSmsRow.visibility = View.GONE
            incomingSmsPreviewRow.visibility = View.GONE
        }

        incomingContextDivider.visibility =
            if (incomingNotePreviewRow.visibility == View.VISIBLE || incomingSmsPreviewRow.visibility == View.VISIBLE) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun renderIncomingQuickReplies(promotePrayer: Boolean, state: SahlPrayerState = SahlPrayerState.UNAVAILABLE) {
        if (!::quickReplyRow.isInitialized) return
        val isFri = state.isFriday
        if (renderedPrayerChipPromoted == promotePrayer && renderedPrayerFriday == isFri) return
        renderedPrayerChipPromoted = promotePrayer
        renderedPrayerFriday = isFri
        val baseReplies = listOf(
            getString(R.string.quick_reply_chip_on_way),
            getString(R.string.quick_reply_chip_shortly),
            getString(R.string.quick_reply_chip_meeting)
        )
        val prompt = if (promotePrayer) {
            PrayerReplyStore.resolvePrompt(this, state, rtl)
        } else {
            PrayerReplyPrompt.HIDDEN
        }
        val chips = ArrayList<QuickReplyChipItem>(baseReplies.size + 3)
        if (prompt.shouldShow) {
            chips.addAll(prompt.presets)
        }
        for (reply in baseReplies) {
            if (reply.isNotBlank()) {
                chips.add(QuickReplyChipItem(label = reply, smsBody = reply, isPrayerPromoted = false))
            }
        }
        quickReplyRow.removeAllViews()
        chips.forEachIndexed { idx, chip ->
            quickReplyRow.addView(
                quickChip(
                    label = chip.label,
                    goldAccent = chip.isPrayerPromoted,
                    iconRes = if (chip.isPrayerPromoted) R.drawable.ic_moon else null
                ) { sendQuickReplyAndDecline(chip.smsBody) },
                LinearLayout.LayoutParams(-2, -2).apply {
                    if (idx < chips.lastIndex) marginEnd = px(6)
                }
            )
        }
        quickReplyScroll.post {
            if (rtl) quickReplyScroll.fullScroll(View.FOCUS_RIGHT) else quickReplyScroll.scrollTo(0, 0)
        }
    }

    private fun applyPrayerWindowUi(state: SahlPrayerState) {
        val prompt = PrayerReplyStore.resolvePrompt(this, state, rtl)
        currentPrayerPrompt = prompt
        if (prompt.shouldShow) {
            prayerWindowBannerTv.text = prompt.bannerLabel
            prayerWindowBanner.visibility = View.VISIBLE
            prayerQuickReplyPill.visibility = View.VISIBLE
            prayerTv.visibility = View.GONE
            renderIncomingQuickReplies(promotePrayer = true, state = state)
        } else {
            prayerWindowBanner.visibility = View.GONE
            prayerQuickReplyPill.visibility = View.GONE
            renderIncomingQuickReplies(promotePrayer = false, state = SahlPrayerState.UNAVAILABLE)
        }
    }

    private fun refreshIncomingPrayerQuickReply(call: Call) {
        if (!PrayerReplyStore.isEnabled(this)) {
            applyPrayerWindowUi(SahlPrayerState.UNAVAILABLE)
            return
        }
        applyPrayerWindowUi(SahlPrayerStateClient.peekCached())
        if (prayerStateCheckedCall === call) return
        prayerStateCheckedCall = call
        SahlPrayerStateClient.refreshAsync(this) { state ->
            if (isFinishing || isDestroyed) return@refreshAsync
            val primary = CallManager.primary()
            if (primary !== call || primary.st() != Call.STATE_RINGING) return@refreshAsync
            applyPrayerWindowUi(state)
        }
    }

    private fun sendQuickReplyAndDecline(msg: String) {
        if (previewMode) {
            android.widget.Toast.makeText(
                this,
                (if (rtl) "معاينة الرد: " else "Preview reply: ") + msg,
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        val call = CallManager.primary() ?: return
        val num = call.number()
        try {
            call.reject(true, msg)
        } catch (_: Throwable) {
            try { call.reject(false, null) } catch (_: Throwable) { }
            if (num.isNotBlank()) {
                try {
                    startActivity(PrayerReplyStore.buildSafeSmsIntent(num, msg))
                } catch (_: Throwable) { }
            }
        }
    }

    private fun scheduleQuickRemindAndDecline(minutes: Int) {
        if (previewMode) {
            android.widget.Toast.makeText(
                this,
                if (rtl) "معاينة التذكير ($minutes د)" else "Preview Mode · Reminder (${minutes}m)",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        val call = CallManager.primary() ?: return
        val num = call.number()
        val callerName = if (num.isNotBlank()) Lookup.caller(this, num).name else null
        val callTs = call.details.creationTimeMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        Reminders.schedule(this, num, callerName, minutes, callTs)
        toast(R.string.reminder_set)
        call.reject(false, null)
    }

    @Suppress("DEPRECATION")
    private fun chooseSim(call: Call) {
        val list: List<PhoneAccountHandle> = if (Build.VERSION.SDK_INT >= 33) {
            call.details.intentExtras
                ?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, PhoneAccountHandle::class.java) ?: emptyList()
        } else {
            call.details.intentExtras
                ?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS) ?: emptyList()
        }
        if (list.isEmpty()) return
        val tm = getSystemService(TelecomManager::class.java)
        val labels = list.map { h -> try { tm.getPhoneAccount(h)?.label?.toString() } catch (_: Exception) { null } ?: h.id }
        val items = list.mapIndexed { i, h ->
            Triple(R.drawable.ic_call, labels[i]) { call.phoneAccountSelected(h, false) }
        }
        sheet(getString(R.string.choose_sim), items, onCancel = { call.disconnect() })
    }

    // ---------- Custom Atmospheric & Kinetic Views ----------

    /**
     * Full-bleed atmospheric backdrop with state-responsive radial ambient glow
     * and ultra-subtle Sahl geometric octagram filigree behind the caller stage.
     */
    private inner class CallBackdropView(ctx: Context) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val motifPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * dp
            color = 0x10F5C84C
        }
        private var mood = CallBackdropMood.ACTIVE
        private var phase = 0f
        private var motifAngle = 0f
        private var running = false
        private var cachedW = 0
        private var cachedH = 0
        private var cachedMood: CallBackdropMood? = null

        private val frame = object : Runnable {
            override fun run() {
                if (!running || !isAttachedToWindow) return
                phase = (phase + 0.028f) % (2f * PI.toFloat())
                motifAngle = (motifAngle + 0.06f) % 45f
                invalidate()
                postOnAnimation(this)
            }
        }

        fun setMood(next: CallBackdropMood) {
            if (mood == next) return
            mood = next
            cachedMood = null
            invalidate()
        }

        fun setAnimating(on: Boolean) {
            if (running == on) return
            running = on
            removeCallbacks(frame)
            if (on && isAttachedToWindow) postOnAnimation(frame)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (running) postOnAnimation(frame)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(frame)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return

            if (w != cachedW || h != cachedH || mood != cachedMood) {
                cachedW = w
                cachedH = h
                cachedMood = mood
                val colors = when (mood) {
                    CallBackdropMood.INCOMING -> intArrayOf(0xFF0E4538.toInt(), 0xFF07231C.toInt(), 0xFF04130F.toInt())
                    CallBackdropMood.INCOMING_WARNING -> intArrayOf(0xFF47181B.toInt(), 0xFF1D0D10.toInt(), 0xFF081412.toInt())
                    CallBackdropMood.OUTGOING -> intArrayOf(0xFF103F34.toInt(), 0xFF08221C.toInt(), 0xFF04130F.toInt())
                    CallBackdropMood.ACTIVE -> intArrayOf(0xFF0C382E.toInt(), 0xFF07201A.toInt(), 0xFF04130F.toInt())
                    CallBackdropMood.HOLD -> intArrayOf(0xFF282818.toInt(), 0xFF121C18.toInt(), 0xFF05130F.toInt())
                    CallBackdropMood.ENDED -> intArrayOf(0xFF112621.toInt(), 0xFF091714.toInt(), 0xFF040F0C.toInt())
                }
                bgPaint.shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    colors,
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            // Breathing radial spotlight centered behind the hero caller stage
            val cx = w * 0.5f
            val cy = h * 0.22f
            val pulse = 0.5f + 0.5f * sin(phase)
            val radius = (min(w, h) * (0.64f + 0.08f * pulse)).coerceAtLeast(1f)
            val glowColor = when (mood) {
                CallBackdropMood.INCOMING -> 0x44259E74
                CallBackdropMood.INCOMING_WARNING -> 0x48D64545
                CallBackdropMood.OUTGOING -> 0x3EF5C84C
                CallBackdropMood.ACTIVE -> 0x361E8B6B
                CallBackdropMood.HOLD -> 0x30D4AF37
                CallBackdropMood.ENDED -> 0x18FFFFFF
            }
            glowPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(glowColor, 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, glowPaint)

            // Subtle Sahl octagram / Rub-el-Hizb geometric filigree watermark
            val starR = min(w, h) * 0.34f
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(motifAngle)
            canvas.drawRect(-starR * 0.68f, -starR * 0.68f, starR * 0.68f, starR * 0.68f, motifPaint)
            canvas.rotate(45f)
            canvas.drawRect(-starR * 0.68f, -starR * 0.68f, starR * 0.68f, starR * 0.68f, motifPaint)
            canvas.drawCircle(0f, 0f, starR * 0.96f, motifPaint)
            canvas.restore()
        }
    }

    /**
     * Concentric sonar/breathing halo rings behind the caller avatar.
     * Adapts motion and color for Incoming Ringing, Warning, Outgoing Dialing, and Active calls.
     */
    private inner class AvatarHaloView(ctx: Context) : View(ctx) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var mode = AvatarHaloMode.CALM
        private var progress = 0f
        private var running = false

        private val frame = object : Runnable {
            override fun run() {
                if (!running || !isAttachedToWindow || mode == AvatarHaloMode.CALM) return
                val step = when (mode) {
                    AvatarHaloMode.INCOMING_PULSE, AvatarHaloMode.WARNING_PULSE -> 0.014f
                    AvatarHaloMode.OUTGOING_SONAR -> 0.011f
                    AvatarHaloMode.ACTIVE_BREATHE -> 0.008f
                    AvatarHaloMode.CALM -> 0f
                }
                progress = (progress + step) % 1f
                invalidate()
                postOnAnimation(this)
            }
        }

        fun setHaloMode(next: AvatarHaloMode) {
            if (mode == next) return
            mode = next
            removeCallbacks(frame)
            if (running && isAttachedToWindow && mode != AvatarHaloMode.CALM) {
                postOnAnimation(frame)
            }
            invalidate()
        }

        fun setAnimating(on: Boolean) {
            if (running == on) return
            running = on
            removeCallbacks(frame)
            if (on && isAttachedToWindow && mode != AvatarHaloMode.CALM) {
                postOnAnimation(frame)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (running && mode != AvatarHaloMode.CALM) postOnAnimation(frame)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(frame)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = min(cx, cy) - px(2)
            if (maxR <= 0f) return
            val baseR = maxR * 0.56f

            when (mode) {
                AvatarHaloMode.INCOMING_PULSE, AvatarHaloMode.WARNING_PULSE -> {
                    val isWarn = mode == AvatarHaloMode.WARNING_PULSE
                    val primaryRgb = if (isWarn) 0xE55353 else 0x4AD295
                    val accentRgb = if (isWarn) 0xF5C84C else 0xF5C84C
                    for (i in 0 until 3) {
                        val t = (progress + i / 3f) % 1f
                        val r = baseR + (maxR - baseR) * t
                        val alpha = ((1f - t) * (1f - t) * 145f).toInt().coerceIn(0, 255)
                        val rgb = if (i == 1) accentRgb else primaryRgb
                        ringPaint.strokeWidth = (2.2f - 1.2f * t) * dp
                        ringPaint.color = (alpha shl 24) or rgb
                        canvas.drawCircle(cx, cy, r, ringPaint)
                    }
                }
                AvatarHaloMode.OUTGOING_SONAR -> {
                    for (i in 0 until 2) {
                        val t = (progress + i * 0.5f) % 1f
                        val r = baseR + (maxR - baseR) * t
                        val alpha = ((1f - t) * (1f - t) * 150f).toInt().coerceIn(0, 255)
                        ringPaint.strokeWidth = (2.0f - 1.0f * t) * dp
                        ringPaint.color = (alpha shl 24) or 0xF5C84C
                        canvas.drawCircle(cx, cy, r, ringPaint)
                    }
                    glowFillPaint.color = 0x1AF5C84C
                    canvas.drawCircle(cx, cy, baseR * 1.12f, glowFillPaint)
                }
                AvatarHaloMode.ACTIVE_BREATHE -> {
                    val breathe = 0.5f + 0.5f * sin(progress * 2f * PI.toFloat())
                    val r = baseR * (1.06f + 0.14f * breathe)
                    val alpha = (40 + 45 * breathe).toInt()
                    glowFillPaint.color = (alpha shl 24) or 0x4AD295
                    canvas.drawCircle(cx, cy, r, glowFillPaint)
                    ringPaint.strokeWidth = 1.4f * dp
                    ringPaint.color = ((alpha + 35) shl 24) or 0x4AD295
                    canvas.drawCircle(cx, cy, r, ringPaint)
                }
                AvatarHaloMode.CALM -> {
                    ringPaint.strokeWidth = 1.2f * dp
                    ringPaint.color = 0x26FFFFFF
                    canvas.drawCircle(cx, cy, baseR * 1.08f, ringPaint)
                }
            }
        }
    }

    /** Soft breathing halo around the green Answer button in unlocked tap mode. */
    private inner class AnswerPulseView(ctx: Context, private val haloColor: Int) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var t = 0f
        private var running = false
        private val rgb = haloColor and 0x00FFFFFF

        private val frame = object : Runnable {
            override fun run() {
                if (!running || !isAttachedToWindow) return
                t = (t + 0.018f) % 1f
                invalidate()
                postOnAnimation(this)
            }
        }

        fun setAnimating(on: Boolean) {
            if (running == on) return
            running = on
            removeCallbacks(frame)
            if (on && isAttachedToWindow) postOnAnimation(frame)
            invalidate()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(frame)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = min(cx, cy)
            val innerR = maxR * 0.66f
            val r = innerR + (maxR - innerR) * t
            val alpha = ((1f - t) * 115f).toInt().coerceIn(0, 255)
            paint.color = (alpha shl 24) or rgb
            canvas.drawCircle(cx, cy, r, paint)
        }
    }

    /**
     * 24-bar smooth visualizer supporting:
     * - OUTGOING_SIGNAL: traveling golden-emerald radar sweep while dialing/ringing
     * - LIVE_VOICE: multi-harmonic emerald+gold live voice bars when connected
     * - IDLE_MUTED: calm dotted baseline when muted or on hold
     */
    private inner class CallWaveformView(ctx: Context) : View(ctx) {
        private val barCount = 24
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var amplitude = 0.16f
        private var animating = false
        private var mode = WaveformVisualMode.IDLE_MUTED

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow) {
                    animating = false
                    return
                }
                when (mode) {
                    WaveformVisualMode.LIVE_VOICE -> {
                        phase += 0.17f
                        amplitude += (1f - amplitude) * 0.22f
                        invalidate()
                        postOnAnimation(this)
                    }
                    WaveformVisualMode.OUTGOING_SIGNAL -> {
                        phase = (phase + 0.055f) % 1f
                        amplitude += (0.85f - amplitude) * 0.20f
                        invalidate()
                        postOnAnimation(this)
                    }
                    WaveformVisualMode.IDLE_MUTED -> {
                        if (amplitude > 0.17f) {
                            amplitude += (0.16f - amplitude) * 0.25f
                            invalidate()
                            postOnAnimation(this)
                        } else {
                            amplitude = 0.16f
                            animating = false
                            invalidate()
                        }
                    }
                }
            }
        }

        fun setVisualMode(next: WaveformVisualMode) {
            if (mode == next && (animating || next == WaveformVisualMode.IDLE_MUTED)) return
            mode = next
            if (!animating && isAttachedToWindow) {
                animating = true
                postOnAnimation(frameRunnable)
            } else {
                invalidate()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (mode != WaveformVisualMode.IDLE_MUTED && !animating) {
                animating = true
                postOnAnimation(frameRunnable)
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(frameRunnable)
            animating = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barW = px(3).toFloat()
            val step = w / barCount.toFloat()
            val cy = h / 2f
            val maxHalfH = (h * 0.44f).coerceAtLeast(px(3).toFloat())
            val minHalfH = px(2).toFloat()

            for (i in 0 until barCount) {
                val normPos = i.toFloat() / (barCount - 1).coerceAtLeast(1)
                val centerBias = 1f - abs((normPos - 0.5f) * 2f) * 0.48f
                val frac = when (mode) {
                    WaveformVisualMode.LIVE_VOICE -> {
                        val w1 = 0.5f + 0.5f * sin((phase + i * 0.52f).toDouble()).toFloat()
                        val w2 = 0.5f + 0.5f * cos((phase * 1.45f - i * 0.37f).toDouble()).toFloat()
                        (0.15f + ((w1 * 0.62f + w2 * 0.38f) * centerBias * 0.85f) * amplitude).coerceIn(0.14f, 1f)
                    }
                    WaveformVisualMode.OUTGOING_SIGNAL -> {
                        val dist = abs(normPos - phase)
                        val wrapDist = min(dist, 1f - dist)
                        val crest = (1f - (wrapDist / 0.24f)).coerceIn(0f, 1f)
                        (0.16f + (crest * crest * 0.78f * centerBias) * amplitude).coerceIn(0.14f, 0.94f)
                    }
                    WaveformVisualMode.IDLE_MUTED -> 0.16f
                }

                val halfH = (maxHalfH * frac).coerceAtLeast(minHalfH)
                val cx = step * (i + 0.5f)
                barPaint.color = when (mode) {
                    WaveformVisualMode.LIVE_VOICE ->
                        if (i % 3 == 1) gold else 0xCC4AD295.toInt()
                    WaveformVisualMode.OUTGOING_SIGNAL ->
                        if (frac > 0.36f) gold else 0x48F5C84C
                    WaveformVisualMode.IDLE_MUTED ->
                        if (i % 3 == 1) 0x44F5C84C else 0x36FFFFFF
                }
                canvas.drawRoundRect(
                    cx - barW / 2f,
                    cy - halfH,
                    cx + barW / 2f,
                    cy + halfH,
                    barW / 2f,
                    barW / 2f,
                    barPaint
                )
            }
        }
    }

    /**
     * Flagship bi-directional Slide-to-Answer / Decline track with flowing animated
     * shimmer chevrons, dynamic endpoint glow, and crisp tactile detent.
     */
    private inner class SlideToAnswerView(
        ctx: Context,
        private val onAnswer: () -> Unit,
        private val onDecline: () -> Unit
    ) : LinearLayout(ctx) {
        private var startX = 0f
        private var dx = 0f
        private var armed = false

        private val chevronView = ChevronShimmerView(ctx)
        private val handleIcon = icon(R.drawable.ic_call, 0xFF08241D.toInt(), 26)
        private val handle = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(white)
                setStroke(px(2), gold)
            }
            elevation = 8f * dp
            addView(handleIcon, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER))
        }
        private val declineBadge = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x38D64545)
                setStroke(px(1), 0x66E55353)
            }
            addView(icon(R.drawable.ic_call_end, 0xFFFF7A7A.toInt(), 22), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        }
        private val answerBadge = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x381E9E63)
                setStroke(px(1), 0x664AD295)
            }
            addView(icon(R.drawable.ic_call, 0xFF66E6A9.toInt(), 22), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        }
        private val track = FrameLayout(ctx).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                setColor(0x3E041410)
                cornerRadius = 40f * dp
                setStroke(px(1), 0x42F5C84C)
            }
            addView(chevronView, FrameLayout.LayoutParams(-1, -1))
            addView(
                declineBadge,
                FrameLayout.LayoutParams(px(48), px(48), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = px(13) }
            )
            addView(
                answerBadge,
                FrameLayout.LayoutParams(px(48), px(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = px(13) }
            )
            addView(handle, FrameLayout.LayoutParams(px(64), px(64), Gravity.CENTER))
        }

        fun setAnimating(on: Boolean) {
            chevronView.setAnimating(on)
        }

        private fun updateHandleVisual(offset: Float, max: Float, isArmed: Boolean) {
            val ratio = (abs(offset) / max.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val fill = when {
                isArmed && offset > 0 -> col(R.color.ok)
                isArmed && offset < 0 -> col(R.color.danger)
                else -> white
            }
            val tint = if (isArmed) white else 0xFF08241D.toInt()
            handle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke(px(2), if (isArmed) white else gold)
            }
            handleIcon.imageTintList = ColorStateList.valueOf(tint)
            handleIcon.rotation = if (offset < 0) (ratio * 135f) else 0f

            // Dynamically scale and brighten the target pad the user slides toward
            val ansScale = if (offset > 0) 1f + 0.18f * ratio else 1f - 0.08f * ratio
            val decScale = if (offset < 0) 1f + 0.18f * ratio else 1f - 0.08f * ratio
            answerBadge.scaleX = ansScale
            answerBadge.scaleY = ansScale
            declineBadge.scaleX = decScale
            declineBadge.scaleY = decScale
            chevronView.alpha = (1f - ratio * 1.15f).coerceIn(0.15f, 1f)
        }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                text(getString(R.string.slide_answer_hint), 12.5f, soft, true).apply { gravity = Gravity.CENTER },
                LayoutParams(-1, -2).apply { bottomMargin = px(8) }
            )
            addView(track, LayoutParams(-1, px(76)))
            track.setOnTouchListener { v, e ->
                val max = (v.width / 2f - px(42)).coerceAtLeast(1f)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = e.rawX
                        dx = 0f
                        armed = false
                        handle.animate().cancel()
                        updateHandleVisual(0f, max, false)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        dx = (e.rawX - startX).coerceIn(-max, max)
                        handle.translationX = dx
                        val now = abs(dx) > max * 0.72f
                        if (now != armed) {
                            armed = now
                            if (now) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        updateHandleVisual(dx, max, now)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val th = max * 0.72f
                        if (e.actionMasked == MotionEvent.ACTION_UP && abs(dx) > th) {
                            if (dx > 0) onAnswer() else onDecline()
                        }
                        armed = false
                        updateHandleVisual(0f, max, false)
                        handle.animate().translationX(0f).setDuration(200).start()
                    }
                }
                true
            }
        }
    }

    /** Animated outward-flowing shimmer chevrons inside SlideToAnswerView. */
    private inner class ChevronShimmerView(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.2f * dp
        }
        private var phase = 0f
        private var running = false

        private val frame = object : Runnable {
            override fun run() {
                if (!running || !isAttachedToWindow) return
                phase = (phase + 0.032f) % 1f
                invalidate()
                postOnAnimation(this)
            }
        }

        fun setAnimating(on: Boolean) {
            if (running == on) return
            running = on
            removeCallbacks(frame)
            if (on && isAttachedToWindow) postOnAnimation(frame)
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (running) postOnAnimation(frame)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(frame)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val cy = height / 2f
            if (w <= 0f || cy <= 0f) return
            val chevHalf = px(5).toFloat()
            val gap = px(11).toFloat()
            val leftStart = w * 0.5f - px(48)
            val rightStart = w * 0.5f + px(48)

            for (i in 0 until 3) {
                val wave = 0.5f + 0.5f * sin(((phase - i * 0.22f) * 2f * PI).toDouble()).toFloat()
                val alpha = (45 + (145 * wave)).toInt().coerceIn(0, 255)

                // Left (decline) coral chevrons
                paint.color = (alpha shl 24) or 0xFF7A7A
                val lx = leftStart - i * gap
                canvas.drawLine(lx + chevHalf * 0.6f, cy - chevHalf, lx - chevHalf * 0.6f, cy, paint)
                canvas.drawLine(lx - chevHalf * 0.6f, cy, lx + chevHalf * 0.6f, cy + chevHalf, paint)

                // Right (answer) mint chevrons
                paint.color = (alpha shl 24) or 0x66E6A9
                val rx = rightStart + i * gap
                canvas.drawLine(rx - chevHalf * 0.6f, cy - chevHalf, rx + chevHalf * 0.6f, cy, paint)
                canvas.drawLine(rx + chevHalf * 0.6f, cy, rx - chevHalf * 0.6f, cy + chevHalf, paint)
            }
        }
    }
}
