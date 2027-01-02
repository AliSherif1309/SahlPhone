package com.sahl.phone

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Calm optional post-call action card shown after a call ends. */
class PostCallActivity : SahlActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val number = intent.getStringExtra("number")?.takeIf { it.isNotBlank() } ?: run { finish(); return }
        val durSec = intent.getLongExtra("dur", 0L)
        val callTs = intent.getLongExtra("callTimestamp", 0L).takeIf { it > 0L }
            ?: (System.currentTimeMillis() - durSec * 1000L)
        val who = Lookup.caller(this, number)
        val saved = who.name != null && who.saved
        val title = who.name ?: number
        val existingNote = CallNotes.get(this, number, callTs, backfill = false)

        systemBars(0, !night)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(0x66000000)
            setOnClickListener { finish() }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(col(R.color.card))
                val r = 26f * dp
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(px(16), px(12), px(16), px(20))
            setOnClickListener { } // consume clicks inside card
        }
        box.addView(View(this).apply { background = round(col(R.color.line), 3f) },
            LinearLayout.LayoutParams(px(36), px(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = px(12) })

        val durStr = if (durSec >= 3600) "%d:%02d:%02d".format(durSec / 3600, durSec / 60 % 60, durSec % 60) else "%d:%02d".format(durSec / 60, durSec % 60)
        box.addView(text(title, 20f, col(R.color.text), true))
        box.addView(text(getString(R.string.call_ended_dur, durStr), 13f, col(R.color.emerald)).apply { setPadding(0, px(2), 0, px(if (existingNote.isNullOrBlank()) 14 else 8)) })

        val isAr = resources.configuration.locales[0].language == "ar"
        val prayerReplyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0x220E4D3B, 16f, col(R.color.gold))
            setPadding(px(12), px(10), px(12), px(10))
            visibility = View.GONE
        }
        val prayerBannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        prayerBannerRow.addView(icon(R.drawable.ic_moon, col(R.color.gold), 16), LinearLayout.LayoutParams(px(16), px(16)).apply { marginEnd = px(8) })
        val prayerBannerTv = text("", 12.5f, col(R.color.gold), true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        prayerBannerRow.addView(prayerBannerTv, LinearLayout.LayoutParams(0, -2, 1f))
        prayerReplyCard.addView(prayerBannerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
        var activePrayerMessage = PrayerReplyPolicy.defaultMessage(isAr)
        val sendPrayerChip = pillButton(getString(R.string.prayer_post_call_reply), PillStyle.PRIMARY) {
            try {
                startActivity(PrayerReplyStore.buildSafeSmsIntent(number, activePrayerMessage))
            } catch (_: Exception) {
                toast(R.string.copied)
            }
            finish()
        }
        prayerReplyCard.addView(sendPrayerChip, LinearLayout.LayoutParams(-1, -2))
        box.addView(prayerReplyCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(12) })

        fun applyPrayerState(state: SahlPrayerState) {
            val prompt = PrayerReplyStore.resolvePrompt(this, state, isAr)
            if (prompt.shouldShow) {
                activePrayerMessage = prompt.replyMessage
                prayerBannerTv.text = prompt.bannerLabel
                prayerReplyCard.visibility = View.VISIBLE
            } else {
                prayerReplyCard.visibility = View.GONE
            }
        }
        applyPrayerState(SahlPrayerStateClient.peekCached())
        SahlPrayerStateClient.refreshAsync(this) { state ->
            if (!isFinishing && !isDestroyed) applyPrayerState(state)
        }

        val openNoteDialog: () -> Unit = {
            val current = CallNotes.get(this, number, callTs, backfill = false) ?: ""
            sahlNoteDialog(getString(R.string.call_note), current, onSave = { txt ->
                CallNotes.set(this, number, callTs, txt)
                if (txt.isNotBlank()) {
                    CallNotes.linkCallLogIdAsync(this, number, callTs)
                }
                finish()
            })
        }
        if (!existingNote.isNullOrBlank()) {
            val notePreview = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = round(col(R.color.note_card_bg), 12f, col(R.color.note_card_stroke))
                setPaddingRelative(px(10), px(8), px(12), px(8))
                setOnClickListener { openNoteDialog() }
            }.press(12f)
            notePreview.addView(icon(R.drawable.ic_note, col(R.color.note_card_icon), 16))
            notePreview.addView(text(existingNote, 13f, col(R.color.note_card_text)).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                setPaddingRelative(px(8), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(notePreview, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(12) })
        }

        fun row(ic: Int, label: Int, danger: Boolean = false, go: () -> Unit) {
            val r = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), px(12), px(12), px(12))
                setOnClickListener { go() }
            }.press(16f)
            r.addView(icon(ic, if (danger) col(R.color.danger) else col(R.color.emerald), 22))
            r.addView(text(getString(label), 16f, if (danger) col(R.color.danger) else col(R.color.text)).apply { setPadding(px(16), 0, 0, 0) })
            box.addView(r)
        }

        row(R.drawable.ic_note, R.string.call_note) {
            openNoteDialog()
        }
        if (!saved) {
            row(R.drawable.ic_person_add, R.string.add_contact) {
                sahlSaveContactSheet(number, who.name, onLaunched = { finish() })
            }
        }
        row(R.drawable.ic_whatsapp, R.string.whatsapp) {
            val d = Norm.international(number, Sahl.countryCode(this))
            val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
                try { packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
            }
            if (pkg == null) toast(R.string.no_whatsapp)
            else try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d")).setPackage(pkg)) } catch (e: Exception) { }
            finish()
        }
        row(R.drawable.ic_bell, R.string.remind_me) {
            sahlRemindSheet(number, who.name, callTs) { finish() }
        }
        row(R.drawable.ic_block, R.string.block, true) {
            toast(if (Guard.block(this, number)) R.string.blocked_done else R.string.make_default)
            finish()
        }

        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
        // Override SahlActivity's root padding so the scrim extends behind system bars while the card handles insets.
        root.setPadding(0, 0, 0, 0)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val (il, ir, ib) = if (Build.VERSION.SDK_INT >= 30) {
                val ins = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() or
                        android.view.WindowInsets.Type.displayCutout() or
                        android.view.WindowInsets.Type.ime()
                )
                intArrayOf(ins.left, ins.right, ins.bottom)
            } else {
                @Suppress("DEPRECATION")
                intArrayOf(insets.systemWindowInsetLeft, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            box.setPadding(px(16) + il, px(12), px(16) + ir, px(20) + ib)
            insets
        }
        root.requestApplyInsets()
    }
}
