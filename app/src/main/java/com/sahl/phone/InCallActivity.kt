package com.sahl.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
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
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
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

class InCallActivity : SahlActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val white = 0xFFFFFFFF.toInt()
    private val soft = 0xC8FFFFFF.toInt()
    private val glassFill = 0x24FFFFFF
    private val glassStroke = 0x38FFFFFF
    private val cardFill = 0x26051612
    private val cardStroke = 0x38FFFFFF

    private data class GridTile(
        val container: LinearLayout,
        val circle: FrameLayout,
        val iconView: ImageView,
        val labelView: TextView
    )

    private lateinit var root: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var nameTv: TextView
    private lateinit var numberTv: TextView
    private lateinit var statusTv: TextView
    private lateinit var simBadgeTv: TextView
    private lateinit var warnCard: LinearLayout
    private lateinit var warnTv: TextView
    private lateinit var prayerTv: TextView
    private lateinit var heldTv: TextView
    private lateinit var btRecoveryTv: TextView
    private lateinit var lastSmsPillTv: TextView
    private lateinit var extraRow: LinearLayout
    private lateinit var avatarLetter: TextView
    private lateinit var avatarImg: ImageView
    private lateinit var avatarBox: FrameLayout
    private lateinit var ringBox: LinearLayout
    private lateinit var ringExtraRow: LinearLayout
    private lateinit var tapRingBox: LinearLayout
    private lateinit var slideRingView: SlideToAnswerView
    private lateinit var activeBox: LinearLayout
    private lateinit var padBox: LinearLayout
    private lateinit var dtmfTv: TextView
    private lateinit var notePanel: LinearLayout
    private lateinit var noteEdit: EditText
    private lateinit var middleScroll: ScrollView
    private lateinit var middleContent: LinearLayout

    // Incoming middle cards
    private lateinit var incomingMiddleBox: LinearLayout
    private lateinit var incomingStatsCard: LinearLayout
    private lateinit var statTotalValTv: TextView
    private lateinit var statLastValTv: TextView
    private lateinit var statMissedValTv: TextView
    private lateinit var incomingQuickCard: LinearLayout
    private lateinit var quickReplyScroll: HorizontalScrollView
    private lateinit var quickReplyRow: LinearLayout
    private lateinit var quickRemindRow: LinearLayout

    // Active middle cards
    private lateinit var activeMiddleBox: LinearLayout
    private lateinit var activeAudioCard: LinearLayout
    private lateinit var waveformView: CallWaveformView
    private lateinit var audioRouteRow: LinearLayout
    private lateinit var routePhonePill: LinearLayout
    private lateinit var routeSpeakerPill: LinearLayout
    private lateinit var routeBtPill: LinearLayout
    private lateinit var routeBtLabelTv: TextView
    private lateinit var lastInteractionCard: LinearLayout
    private lateinit var lastInteractionSummaryTv: TextView
    private lateinit var lastInteractionNoteRow: LinearLayout
    private lateinit var lastInteractionNoteTv: TextView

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
    private var lastAppliedPlan: CallScreenLayoutPlan? = null
    private var renderedPrayerChipPromoted: Boolean? = null
    private var prayerStateCheckedCall: Call? = null
    private var audioSheetDialog: android.app.Dialog? = null
    private var previewMode = false
    private var previewRinging = false
    private var previewMuted = false
    private var previewHeld = false
    private var previewAudioRoute = 0 // 0 = Earpiece, 1 = Speaker, 2 = Bluetooth Demo
    private var previewStartMs = 0L
    private var previewNoteText = ""
    private var previewToggleTv: TextView? = null

    private val listener: () -> Unit = { render() }
    private val tick = object : Runnable { override fun run() { renderStatus(); main.postDelayed(this, 1000) } }
    private val finishTask = Runnable {
        if (CallManager.primary() == null) finishAndRemoveTask()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previewMode = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!previewMode) {
            CallManager.listeners.add(listener)
            if (CallManager.primary() == null) { finishAndRemoveTask(); return }
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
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

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(col(R.color.w_left), col(R.color.w_right))
            )
            setPadding(px(20), px(12), px(20), px(16))
        }

        if (previewMode) {
            root.addView(buildPreviewBar(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
        }

        // Pinned top caller header so bottom controls never shift or clip.
        topHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, px(4))
        }

        // Top badges (Prayer silence / Held call)
        prayerTv = glassPill(getString(R.string.silenced_prayer), 0x33D4AF37, col(R.color.w_gold), col(R.color.w_gold)).apply {
            visibility = View.GONE
        }
        topHeader.addView(prayerTv, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })

        heldTv = glassPill("", glassFill, glassStroke, white).apply { visibility = View.GONE }
        topHeader.addView(heldTv, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })

        btRecoveryTv = glassPill(getString(R.string.bt_reconnecting), 0x33D4AF37, col(R.color.w_gold), col(R.color.w_gold)).apply {
            visibility = View.GONE
        }
        topHeader.addView(btRecoveryTv, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(4) })

        // Caller identity section
        val (f, iv, letter) = avatar(88)
        avatarBox = f; avatarImg = iv; avatarLetter = letter
        topHeader.addView(f, LinearLayout.LayoutParams(px(88), px(88)).apply { topMargin = px(2) })

        nameTv = text("", 24f, white, true).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            includeFontPadding = false
            setPadding(px(8), px(6), px(8), 0)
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
        statusTv = text("", 15f, col(R.color.w_gold), true).apply {
            gravity = Gravity.CENTER
            minWidth = px(92)
            fontFeatureSettings = "tnum"
            setPadding(0, px(2), 0, 0)
            maxLines = 1
        }
        simBadgeTv = text("", 12f, col(R.color.w_gold), true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0x28D4AF37)
                cornerRadius = 14f * dp
                setStroke(px(1), col(R.color.w_gold))
            }
            setPadding(px(12), px(3), px(12), px(3))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }

        topHeader.addView(nameTv, LinearLayout.LayoutParams(-1, -2))
        topHeader.addView(numberTv)
        topHeader.addView(statusTv)
        topHeader.addView(simBadgeTv, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(5) })
        lastSmsPillTv = text("", 12f, soft).apply {
            gravity = Gravity.CENTER
            background = round(0x22FFFFFF, 14f, glassStroke)
            setPadding(px(12), px(4), px(12), px(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        topHeader.addView(lastSmsPillTv, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(5) })
        root.addView(topHeader, LinearLayout.LayoutParams(-1, -2))

        // Flexible middle container between pinned header and pinned bottom controls.
        middleContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, px(4), 0, px(6))
        }

        warnCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(cardFill, 16f, cardStroke)
            setPadding(px(12), px(6), px(12), px(6))
            visibility = View.GONE
        }
        warnTv = text("", 12.5f, white, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(px(10), px(3), px(10), px(3))
            visibility = View.GONE
        }
        warnCard.addView(warnTv, LinearLayout.LayoutParams(-2, -2))
        middleContent.addView(warnCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(6) })

        incomingMiddleBox = buildIncomingMiddleBox()
        middleContent.addView(incomingMiddleBox, LinearLayout.LayoutParams(-1, -2))

        activeMiddleBox = buildActiveMiddleBox()
        middleContent.addView(activeMiddleBox, LinearLayout.LayoutParams(-1, -2))

        // Collapsible inline in-call notes panel
        notePanel = buildNotePanel()
        middleContent.addView(notePanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })

        // Polished DTMF keypad surface (hidden until requested)
        padBox = buildKeypadSurface()
        middleContent.addView(padBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })

        middleScroll = ScrollView(this).apply {
            isFillViewport = false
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
        root.addView(middleScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Active-call controls: balanced 3x2 grid + contextual secondary pill bar + End button
        activeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val gridCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(cardFill, 24f, cardStroke)
            setPadding(px(10), px(8), px(10), px(6))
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
            setPadding(0, px(4), 0, 0)
        }
        row2.addView(makeGridTile("hold", R.drawable.ic_pause, getString(R.string.hold)) {
            if (previewMode) {
                previewHeld = !previewHeld
                renderPreview()
            } else {
                val c = CallManager.primary()
                if (c != null) { if (c.st() == Call.STATE_HOLDING) c.unhold() else c.hold() }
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
        activeBox.addView(gridCard, LinearLayout.LayoutParams(-1, -2))

        // Secondary contextual pill row: Reconnect BT · Add call · Swap · Merge
        extraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(6), 0, 0)
        }
        val btReconnectPill = secondaryPill("bt_reconnect", R.drawable.ic_bluetooth, R.string.bt_reconnect) {
            if (previewMode) {
                previewAudioRoute = 2
                renderPreview()
            } else {
                CallManager.reconnectBluetoothNow()
            }
        }.apply {
            val bg = round(0x33D4AF37, 20f, col(R.color.w_gold))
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
                startActivity(Intent(this, MainActivity::class.java).putExtra("tab", 0)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        val swapPill = secondaryPill("swap", R.drawable.ic_history, R.string.swap) {
            if (previewMode) return@secondaryPill
            val active = CallManager.calls.firstOrNull { it.st() == Call.STATE_ACTIVE }
            val held = CallManager.calls.firstOrNull { it.st() == Call.STATE_HOLDING }
            if (held != null) { active?.hold(); held.unhold() }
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
        activeBox.addView(extraRow, LinearLayout.LayoutParams(-1, -2))

        activeBox.addView(
            endCallPill(),
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(8) }
        )
        root.addView(activeBox, LinearLayout.LayoutParams(-1, -2))

        // Ringing controls: reply · remind, then decline · answer (or slide-to-answer when locked)
        ringBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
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
        ringBox.addView(ringExtraRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(16) })

        tapRingBox = LinearLayout(this).apply { gravity = Gravity.CENTER }
        tapRingBox.addView(
            bigButton(R.drawable.ic_call_end, col(R.color.danger), R.string.decline) {
                if (previewMode) finish() else CallManager.primary()?.reject(false, null)
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        tapRingBox.addView(
            bigButton(R.drawable.ic_call, col(R.color.ok), R.string.answer) {
                if (previewMode) {
                    previewRinging = false
                    previewStartMs = System.currentTimeMillis()
                    renderPreview()
                } else {
                    CallManager.primary()?.answer(VideoProfile.STATE_AUDIO_ONLY)
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        ringBox.addView(tapRingBox, LinearLayout.LayoutParams(-1, -2))

        slideRingView = SlideToAnswerView(
            this,
            onAnswer = {
                if (previewMode) {
                    previewRinging = false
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
        ringBox.addView(slideRingView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        root.addView(ringBox, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)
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
        val baseL = px(20)
        val baseT = px(12)
        val baseR = px(20)
        val baseB = px(16)
        root.setOnApplyWindowInsetsListener { v, insets ->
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
            v.setPadding(baseL + il, baseT + it, baseR + ir, baseB + ib)
            val nowIme = imeBottom > 0
            if (nowIme != imeVisible) {
                imeVisible = nowIme
                syncCompactMode()
            }
            insets
        }
        root.requestApplyInsets()
    }

    private fun buildNotePanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(cardFill, 20f, col(R.color.w_gold))
            setPadding(px(14), px(12), px(14), px(12))
            visibility = View.GONE
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(8))
        }
        head.addView(icon(R.drawable.ic_note, col(R.color.w_gold), 18))
        head.addView(
            text(getString(R.string.call_note), 14f, col(R.color.w_gold), true).apply {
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
            setHintTextColor(0x99FFFFFF.toInt())
            background = round(0x22FFFFFF, 14f, glassStroke)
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
            background = round(cardFill, 24f, cardStroke)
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
                    setColor(0x24FFFFFF)
                    setStroke(px(1), 0x30FFFFFF)
                }
                val keyMask = oval(0xFF000000.toInt())
                val keyView = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), keyBg, keyMask)
                    isClickable = true
                    isFocusable = true
                    addView(text(digit, 24f, white, true).apply { gravity = Gravity.CENTER })
                    if (sub.isNotEmpty()) {
                        addView(text(sub, 9.5f, soft).apply { gravity = Gravity.CENTER })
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
                r.addView(
                    keyView,
                    LinearLayout.LayoutParams(px(62), px(62)).apply { setMargins(px(10), px(4), px(10), px(4)) }
                )
            }
            box.addView(r)
        }
        return box
    }

    private fun makeGridTile(key: String, ic: Int, labelText: String, onClick: () -> Unit): GridTile {
        val iv = ImageView(this).apply {
            setImageResource(ic)
            imageTintList = ColorStateList.valueOf(white)
        }
        val circle = FrameLayout(this).apply {
            background = makeCircleRipple(glassFill, glassStroke, 0x44FFFFFF)
            addView(iv, FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
        }
        val lbl = text(labelText, 12f, soft).apply {
            gravity = Gravity.CENTER
            setPadding(px(4), px(4), px(4), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(4), px(3), px(4), px(3))
            addView(circle, LinearLayout.LayoutParams(px(54), px(54)))
            addView(lbl, LinearLayout.LayoutParams(-1, -2))
        }
        val tile = GridTile(box, circle, iv, lbl)
        tiles[key] = tile
        return tile
    }

    private fun setTileState(key: String, active: Boolean, iconRes: Int? = null, labelText: String? = null) {
        val t = tiles[key] ?: return
        if (iconRes != null) t.iconView.setImageResource(iconRes)
        if (labelText != null) t.labelView.text = labelText
        if (active) {
            t.circle.background = makeCircleRipple(white, col(R.color.w_gold), 0x330B5D4B, strokeDp = 2)
            t.iconView.imageTintList = ColorStateList.valueOf(col(R.color.w_right))
            t.labelView.setTextColor(col(R.color.w_gold))
            t.labelView.typeface = Typeface.create(font, Typeface.BOLD)
        } else {
            t.circle.background = makeCircleRipple(glassFill, glassStroke, 0x44FFFFFF, strokeDp = 1)
            t.iconView.imageTintList = ColorStateList.valueOf(white)
            t.labelView.setTextColor(soft)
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
        val bg = round(glassFill, 20f, glassStroke)
        val mask = round(0xFF000000.toInt(), 20f)
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(14), px(8), px(16), px(8))
            addView(icon(ic, white, 16))
            addView(text(getString(labelRes), 13f, white, true).apply {
                setPaddingRelative(px(6), 0, 0, 0)
            })
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(5), 0, px(5), 0) }
        }
        secondaryPills[key] = v
        return v
    }

    private fun endCallPill(): LinearLayout {
        val bg = round(col(R.color.danger), 32f)
        val mask = round(0xFF000000.toInt(), 32f)
        val label = if (previewMode) {
            if (rtl) "إنهاء المعاينة" else "End Preview"
        } else {
            getString(R.string.end)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask)
            elevation = 4f * dp
            setPadding(px(32), px(13), px(34), px(13))
            addView(icon(R.drawable.ic_call_end, white, 26))
            addView(text(label, 16f, white, true).apply {
                setPaddingRelative(px(10), 0, 0, 0)
            })
            isClickable = true
            isFocusable = true
            setOnClickListener { if (previewMode) finish() else CallManager.primary()?.disconnect() }
        }
    }

    private fun darkPillButton(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val bg = round(
            if (primary) col(R.color.emerald) else 0x26FFFFFF,
            18f,
            if (primary) col(R.color.w_gold) else glassStroke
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

    private fun glassPill(s: String, fill: Int, stroke: Int, textColor: Int) = text(s, 13f, textColor, true).apply {
        background = round(fill, 16f, stroke)
        setPadding(px(14), px(6), px(14), px(6))
        gravity = Gravity.CENTER
    }

    private fun bigButton(ic: Int, color: Int, label: Int, go: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(circularRippleButton(ic, color, 0, white, 74, 30, go).apply { elevation = 4f * dp })
        addView(text(getString(label), 13f, soft, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, 0)
        })
    }

    private fun smallAction(ic: Int, label: Int, go: () -> Unit): LinearLayout {
        val bg = round(glassFill, 22f, glassStroke)
        val mask = round(0xFF000000.toInt(), 22f)
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(16), px(10), px(18), px(10))
            addView(icon(ic, white, 18))
            addView(text(getString(label), 14f, white, true).apply { setPaddingRelative(px(8), 0, 0, 0) })
            isClickable = true
            isFocusable = true
            setOnClickListener { go() }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(6), 0, px(6), 0) }
        }
    }

    /** Compact layout when DTMF keypad, inline notes, or soft keyboard is open so nothing clips. */
    private fun syncCompactMode() {
        syncResponsiveLayout(force = true)
        val isRinging = if (previewMode) previewRinging else CallManager.primary()?.st() == Call.STATE_RINGING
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
        val isRinging = if (previewMode) previewRinging else CallManager.primary()?.st() == Call.STATE_RINGING
        val densityPx = resources.displayMetrics.density
        val normalizedMiddleHeightDp = if (::middleScroll.isInitialized && middleScroll.height > 0) {
            val measuredDp = middleScroll.height / densityPx
            val avatarVisible = avatarBox.visibility == View.VISIBLE
            val avatarSizeDp = if (avatarVisible) (avatarBox.layoutParams?.height ?: 0) / densityPx else 0f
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
        setVisIfChanged(avatarBox, if (plan.showAvatar) View.VISIBLE else View.GONE)
        if (plan.showAvatar) {
            val sizePx = px(plan.avatarSizeDp)
            val lp = avatarBox.layoutParams
            if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
                lp.width = sizePx
                lp.height = sizePx
                avatarBox.layoutParams = lp
            }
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
        setVisIfChanged(audioRouteRow, if (plan.showAudioRouteBar) View.VISIBLE else View.GONE)
        setVisIfChanged(lastInteractionCard, if (plan.showLastInteractionSummary) View.VISIBLE else View.GONE)
        setVisIfChanged(lastInteractionNoteRow, if (plan.showLastInteractionNote) View.VISIBLE else View.GONE)
        updateWaveformState()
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
            if (closeAfter || copy || toContact) {
                toggleNotePanel(false)
            }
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
                } catch (e: Exception) {
                    false
                }
                runOnUiThread { if (ok) toast(R.string.saved_to_contact) }
            }.start()
        }
        if (closeAfter || copy || toContact) {
            toggleNotePanel(false)
        }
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

    private fun currentAudioIcon(): Int = audioIconForKind(CallManager.confirmedOutputKind())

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

    /**
     * Sahl-styled dark emerald/gold audio output picker bottom sheet (#091E18 / #0E2A22 / #E5BC54).
     * Uses Thmanyah font, vector icons (zero emoji/Unicode chrome), edge-to-edge insets, and RTL parity.
     */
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

        // Drag handle
        box.addView(
            View(this).apply { background = round(0x44E5BC54, 3f) },
            LinearLayout.LayoutParams(px(38), px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = px(12)
            }
        )

        // Header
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
            w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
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

    // ---------- Quick replies ----------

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

    // ---------- Offline Preview Mode helpers (never touches Calls/Telecom/AudioManager/CallLog) ----------

    private fun buildPreviewBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0x38051612, 20f, col(R.color.w_gold))
            setPadding(px(12), px(6), px(8), px(6))
        }
        bar.addView(
            text(if (rtl) "وضع المعاينة" else "Preview Mode", 12f, col(R.color.w_gold), true).apply {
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
                previewRinging = !previewRinging
                if (previewRinging) {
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

        val exitBtn = text(if (rtl) "إنهاء" else "End Preview", 11.5f, white, true).apply {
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
        avatarBox.background = oval(avatarColor(mockName))
        avatarLetter.text = Norm.section(mockName).let { if (it == "#") "A" else it }
        avatarImg.setImageDrawable(null)
        avatarLetter.visibility = View.VISIBLE

        simBadgeTv.text = "${getString(R.string.sim_n, 1)} · Ooredoo"
        simBadgeTv.visibility = View.VISIBLE

        warnTv.text = if (rtl) "تنبيه معاينة · مكالمة تجريبية" else "Preview Alert · Verified Caller"
        warnTv.background = round(0x26D4AF37, 12f)
        warnTv.setTextColor(col(R.color.w_gold))
        warnTv.visibility = View.VISIBLE
        warnCard.background = round(cardFill, 16f, cardStroke)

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
        updateMiddleCards()

        previewToggleTv?.text = if (previewRinging) {
            if (rtl) "وضع: مكالمة نشطة" else "Switch: Active Call"
        } else {
            if (rtl) "وضع: رنين (اسحب)" else "Switch: Ringing"
        }

        ringBox.visibility = if (previewRinging) View.VISIBLE else View.GONE
        if (previewRinging) {
            tapRingBox.visibility = View.GONE
            slideRingView.visibility = View.VISIBLE
        }
        activeBox.visibility = when {
            previewRinging -> View.GONE
            imeVisible && noteOpen -> View.GONE
            else -> View.VISIBLE
        }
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
        setTileState("hold", previewHeld)
        setTileState("note", noteOpen || !latestCallerNote.isNullOrBlank())
        setTileState("replies", false)

        secondaryPills["bt_reconnect"]?.visibility = if (!previewRinging && previewAudioRoute != 2) View.VISIBLE else View.GONE
        secondaryPills["swap"]?.visibility = View.GONE
        secondaryPills["merge"]?.visibility = View.GONE

        updateAudioRouteRow()
        updateWaveformState()
        syncCompactMode()
        renderPreviewStatus()
    }

    private fun renderPreviewStatus() {
        val next = when {
            previewRinging -> getString(R.string.incoming)
            previewHeld -> getString(R.string.on_hold)
            else -> {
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
        if (previewMode) {
            main.post(tick)
            renderPreview()
            return
        }
        isForeground = true
        if (CallManager.primary() == null) { finishAndRemoveTask(); return }
        main.post(tick)
        render()
    }

    override fun onPause() {
        super.onPause()
        visible = false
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
            avatarBox.background = oval(avatarColor(resolvedName))
            avatarLetter.text = Norm.section(resolvedName).let { if (it == "#") "" else it }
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
        }
        activeBox.visibility = when {
            ringing -> View.GONE
            imeVisible && noteOpen -> View.GONE
            else -> View.VISIBLE
        }
        prayerTv.visibility = if (ringing && PrayerSilence.silenced === call) View.VISIBLE else View.GONE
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
        setTileState("hold", st == Call.STATE_HOLDING)
        setTileState("note", noteOpen || !latestCallerNote.isNullOrBlank())
        setTileState("replies", false)

        updateAudioRouteRow()
        updateWaveformState()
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

    /** Smart caller info: how often you talk, last call, and the contact's note. */
    private fun loadFacts(num: String) {
        latestCallerFacts = null
        latestCallerNote = null
        lastSmsPillTv.visibility = View.GONE
        warnTv.visibility = View.GONE
        currentWarnDanger = false
        warnCard.background = round(cardFill, 16f, cardStroke)
        refreshWarnVisibility()
        updateMiddleCards()

        if (num.isBlank()) {
            warnTv.text = getString(R.string.warn_hidden)
            warnTv.background = round(0xCCB3261E.toInt(), 12f)
            warnTv.visibility = View.VISIBLE
            currentWarnDanger = true
            warnCard.background = round(cardFill, 16f, col(R.color.danger))
            refreshWarnVisibility()
            return
        }
        Thread {
            val f = Facts.of(this, num)
            val latestNote = CallNotes.latestForNumber(this, num) ?: f.note
            val warn = try { Warning.of(this, num, Lookup.caller(this, num).name, f) } catch (e: Exception) { null }
            val sms = Union.lastSms(this, num)
            runOnUiThread {
                if (shownNumber != num) return@runOnUiThread
                latestCallerFacts = f
                latestCallerNote = latestNote
                if (sms != null) {
                    val prefix = if (rtl) "رسالة: " else "SMS: "
                    lastSmsPillTv.text = prefix + sms.body
                    lastSmsPillTv.visibility = View.VISIBLE
                } else {
                    lastSmsPillTv.visibility = View.GONE
                }
                if (warn != null) {
                    warnTv.text = warn.first
                    currentWarnDanger = warn.second
                    warnTv.background = round(if (warn.second) 0xCCB3261E.toInt() else 0x26D4AF37, 12f)
                    warnTv.setTextColor(if (warn.second) white else col(R.color.w_gold))
                    warnTv.visibility = View.VISIBLE
                    warnCard.background = round(cardFill, 16f, if (warn.second) col(R.color.danger) else cardStroke)
                }
                refreshWarnVisibility()
                updateMiddleCards()
                setTileState("note", noteOpen || !latestCallerNote.isNullOrBlank())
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
            Call.STATE_RINGING -> getString(R.string.incoming)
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

        // 3-column balanced stats bar: Total calls | Last call & duration | Missed calls
        incomingStatsCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(cardFill, 18f, cardStroke)
            setPadding(px(14), px(10), px(14), px(10))
        }
        statTotalValTv = text("0", 15f, white, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statTotalLblTv = text(getString(R.string.stat_total_calls), 11f, soft).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statLastValTv = text("—", 13.5f, col(R.color.w_gold), true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statLastLblTv = text(getString(R.string.stat_last_call), 11f, soft).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statMissedValTv = text("0", 15f, white, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statMissedLblTv = text(getString(R.string.stat_missed_calls), 11f, soft).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        incomingStatsCard.addView(statColumn(statTotalValTv, statTotalLblTv), LinearLayout.LayoutParams(0, -2, 1f))
        incomingStatsCard.addView(statDivider())
        incomingStatsCard.addView(statColumn(statLastValTv, statLastLblTv), LinearLayout.LayoutParams(0, -2, 1.45f))
        incomingStatsCard.addView(statDivider())
        incomingStatsCard.addView(statColumn(statMissedValTv, statMissedLblTv), LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(incomingStatsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })

        // Quick Reply & Quick Remind card
        incomingQuickCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(cardFill, 18f, cardStroke)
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
        setBackgroundColor(glassStroke)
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
        val fill = if (goldAccent) 0x26D4AF37 else glassFill
        val stroke = if (goldAccent) col(R.color.w_gold) else glassStroke
        val textColor = if (goldAccent) col(R.color.w_gold) else white
        val bg = round(fill, 16f, stroke)
        val mask = round(0xFF000000.toInt(), 16f)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, mask)
            setPadding(px(11), px(6), px(11), px(6))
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
        }
    }

    private fun buildActiveMiddleBox(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        // Waveform + 1-tap Audio Route Switcher
        activeAudioCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = round(cardFill, 18f, cardStroke)
            setPadding(px(14), px(10), px(14), px(10))
        }
        waveformView = CallWaveformView(this).apply {
            minimumHeight = px(24)
        }
        activeAudioCard.addView(waveformView, LinearLayout.LayoutParams(-1, px(24)).apply { bottomMargin = px(6) })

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

        audioRouteRow.addView(routePhonePill, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(6) })
        audioRouteRow.addView(routeSpeakerPill, LinearLayout.LayoutParams(0, -2, 1f))
        audioRouteRow.addView(routeBtPill, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(6) })
        activeAudioCard.addView(audioRouteRow, LinearLayout.LayoutParams(-1, -2))
        box.addView(activeAudioCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })

        // Compact "Last interaction" card (capped to 2 single-line ellipsized rows)
        lastInteractionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(cardFill, 18f, cardStroke)
            setPadding(px(14), px(9), px(14), px(9))
        }
        lastInteractionSummaryTv = text("", 12.5f, soft, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        lastInteractionCard.addView(lastInteractionSummaryTv, LinearLayout.LayoutParams(-1, -2))

        lastInteractionNoteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0x22FFFFFF, 12f)
            setPadding(px(9), px(5), px(9), px(5))
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleNotePanel(true) }
        }
        lastInteractionNoteRow.addView(
            icon(R.drawable.ic_note, col(R.color.w_gold), 14),
            LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(6) }
        )
        lastInteractionNoteTv = text("", 12.5f, white).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        lastInteractionNoteRow.addView(lastInteractionNoteTv, LinearLayout.LayoutParams(0, -2, 1f))
        lastInteractionCard.addView(
            lastInteractionNoteRow,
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
        val tv = text(label, 12f, white, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(px(5), 0, 0, 0)
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = round(glassFill, 14f, glassStroke)
            setPadding(px(8), px(7), px(8), px(7))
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
        val fill = if (active) white else glassFill
        val stroke = if (active) col(R.color.w_gold) else glassStroke
        val contentColor = if (active) col(R.color.w_right) else white
        val bg = round(fill, 14f, stroke)
        val mask = round(0xFF000000.toInt(), 14f)
        pill.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask)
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

    private fun updateWaveformState() {
        if (!::waveformView.isInitialized) return
        val isActiveAndLive = if (previewMode) {
            !previewRinging && !previewMuted && !previewHeld
        } else {
            val c = CallManager.primary()
            c != null && c.st() == Call.STATE_ACTIVE && !CallManager.isMuted()
        }
        waveformView.setActive(isActiveAndLive)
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
            statMissedValTv.setTextColor(if (f.missedCount > 0) col(R.color.w_gold) else white)
            lastInteractionSummaryTv.text = "${getString(R.string.last_interaction)} · $dayStr · $durStr"
        }

        val note = latestCallerNote?.trim().orEmpty()
        if (note.isNotEmpty()) {
            lastInteractionNoteTv.text = note
            lastInteractionNoteTv.setTextColor(white)
        } else {
            lastInteractionNoteTv.text = getString(R.string.tap_to_edit_note)
            lastInteractionNoteTv.setTextColor(soft)
        }
    }

    private fun renderIncomingQuickReplies(promotePrayer: Boolean) {
        if (!::quickReplyRow.isInitialized) return
        if (renderedPrayerChipPromoted == promotePrayer) return
        renderedPrayerChipPromoted = promotePrayer
        val baseReplies = listOf(
            getString(R.string.quick_reply_chip_on_way),
            getString(R.string.quick_reply_chip_shortly),
            getString(R.string.quick_reply_chip_meeting)
        )
        val effectiveState = if (promotePrayer) {
            SahlPrayerState(available = true, inPrayerWindow = true, gentleRemembranceEnabled = true)
        } else {
            SahlPrayerState.UNAVAILABLE
        }
        val chips = IncomingQuickReplyPolicy.buildChips(
            baseReplies = baseReplies,
            state = effectiveState,
            localGentleRemembranceEnabled = promotePrayer,
            prayerChipLabel = getString(R.string.quick_reply_chip_prayer),
            prayerSmsBody = getString(R.string.quick_reply_sms_prayer)
        )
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

    private fun refreshIncomingPrayerQuickReply(call: Call) {
        val localEnabled = SilatAlRahimStore.isGentleRemembranceEnabled(this)
        if (!localEnabled) {
            renderIncomingQuickReplies(promotePrayer = false)
            return
        }
        val cachedPromote = IncomingQuickReplyPolicy.shouldPromotePrayerChip(
            state = SahlPrayerStateClient.peekCached(),
            localGentleRemembranceEnabled = true
        )
        renderIncomingQuickReplies(promotePrayer = cachedPromote)
        if (prayerStateCheckedCall === call) return
        prayerStateCheckedCall = call
        SahlPrayerStateClient.refreshAsync(this) { state ->
            if (isFinishing || isDestroyed) return@refreshAsync
            val primary = CallManager.primary()
            if (primary !== call || primary.st() != Call.STATE_RINGING) return@refreshAsync
            val promote = IncomingQuickReplyPolicy.shouldPromotePrayerChip(
                state = state,
                localGentleRemembranceEnabled = SilatAlRahimStore.isGentleRemembranceEnabled(this)
            )
            renderIncomingQuickReplies(promotePrayer = promote)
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
        CallManager.primary()?.reject(true, msg)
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

    private inner class CallWaveformView(ctx: Context) : View(ctx) {
        private val barCount = 18
        private val activePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var amplitude = 0.16f
        private var animating = false
        private var isLive = false

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow) {
                    animating = false
                    return
                }
                if (isLive) {
                    phase += 0.18f
                    amplitude += (1f - amplitude) * 0.22f
                    invalidate()
                    postOnAnimation(this)
                } else if (amplitude > 0.17f) {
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

        fun setActive(live: Boolean) {
            if (isLive == live && (animating || !live)) return
            isLive = live
            if (!animating && isAttachedToWindow) {
                animating = true
                postOnAnimation(frameRunnable)
            } else {
                invalidate()
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(frameRunnable)
            animating = false
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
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
                val centerBias = 1f - kotlin.math.abs((i - (barCount - 1) / 2f) / (barCount / 2f)) * 0.45f
                val wave = 0.5f + 0.5f * kotlin.math.sin((phase + i * 0.55f).toDouble()).toFloat()
                val frac = (0.16f + (wave * centerBias * 0.84f) * amplitude).coerceIn(0.14f, 1f)
                val halfH = (maxHalfH * frac).coerceAtLeast(minHalfH)
                val cx = step * (i + 0.5f)
                activePaint.color = if (i % 3 == 1) {
                    if (isLive) col(R.color.w_gold) else 0x55F5C84C
                } else {
                    if (isLive) 0xAA4AD295.toInt() else 0x44FFFFFF
                }
                canvas.drawRoundRect(
                    cx - barW / 2f,
                    cy - halfH,
                    cx + barW / 2f,
                    cy + halfH,
                    barW / 2f,
                    barW / 2f,
                    activePaint
                )
            }
        }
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
        val labels = list.map { h -> try { tm.getPhoneAccount(h)?.label?.toString() } catch (e: Exception) { null } ?: h.id }
        val items = list.mapIndexed { i, h ->
            Triple(R.drawable.ic_call, labels[i]) { call.phoneAccountSelected(h, false) }
        }
        sheet(getString(R.string.choose_sim), items, onCancel = { call.disconnect() })
    }

    private inner class SlideToAnswerView(
        ctx: Context,
        private val onAnswer: () -> Unit,
        private val onDecline: () -> Unit
    ) : LinearLayout(ctx) {
        private var startX = 0f
        private var dx = 0f
        private var armed = false

        private val handleIcon = icon(R.drawable.ic_call, col(R.color.w_right), 26)
        private val handle = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(white)
                setStroke(px(2), col(R.color.w_gold))
            }
            elevation = 6f * dp
            addView(handleIcon, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER))
        }
        private val declineBadge = FrameLayout(ctx).apply {
            background = oval(0x33D64545)
            addView(icon(R.drawable.ic_call_end, col(R.color.danger), 22), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        }
        private val answerBadge = FrameLayout(ctx).apply {
            background = oval(0x331E9E63)
            addView(icon(R.drawable.ic_call, col(R.color.ok), 22), FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        }
        private val track = FrameLayout(ctx).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = round(0x28051612, 38f, 0x44FFFFFF)
            addView(
                declineBadge,
                FrameLayout.LayoutParams(px(44), px(44), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = px(14) }
            )
            addView(
                text("‹‹", 16f, 0x77FFFFFF).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = px(68) }
            )
            addView(
                text("››", 16f, 0x77FFFFFF).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = px(68) }
            )
            addView(
                answerBadge,
                FrameLayout.LayoutParams(px(44), px(44), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = px(14) }
            )
            addView(handle, FrameLayout.LayoutParams(px(62), px(62), Gravity.CENTER))
        }

        private fun updateHandleVisual(offset: Float, isArmed: Boolean) {
            val fill = when {
                isArmed && offset > 0 -> col(R.color.ok)
                isArmed && offset < 0 -> col(R.color.danger)
                else -> white
            }
            val tint = if (isArmed) white else col(R.color.w_right)
            handle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke(px(2), if (isArmed) white else col(R.color.w_gold))
            }
            handleIcon.imageTintList = ColorStateList.valueOf(tint)
        }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                text(getString(R.string.slide_answer_hint), 13f, soft, true).apply { gravity = Gravity.CENTER },
                LayoutParams(-1, -2).apply { bottomMargin = px(10) }
            )
            addView(track, LayoutParams(-1, px(76)))
            track.setOnTouchListener { v, e ->
                val max = (v.width / 2f - px(40)).coerceAtLeast(1f)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = e.rawX
                        dx = 0f
                        armed = false
                        updateHandleVisual(0f, false)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        dx = (e.rawX - startX).coerceIn(-max, max)
                        handle.translationX = dx
                        val now = kotlin.math.abs(dx) > max * 0.72f
                        if (now != armed) {
                            armed = now
                            updateHandleVisual(dx, now)
                            if (now) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val th = max * 0.72f
                        if (e.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(dx) > th) {
                            if (dx > 0) onAnswer() else onDecline()
                        }
                        armed = false
                        updateHandleVisual(0f, false)
                        handle.animate().translationX(0f).setDuration(180).start()
                    }
                }
                true
            }
        }
    }
}
