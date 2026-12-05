package com.sahl.phone

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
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
        val who = Lookup.caller(this, number)
        val saved = who.name != null && who.saved
        val title = who.name ?: number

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
        box.addView(text(getString(R.string.call_ended_dur, durStr), 13f, col(R.color.emerald)).apply { setPadding(0, px(2), 0, px(14)) })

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
            sahlNoteDialog(getString(R.string.call_note), onSave = { txt ->
                CallNotes.set(this, number, System.currentTimeMillis(), txt)
                finish()
            })
        }
        if (!saved) {
            row(R.drawable.ic_person_add, R.string.add_contact) {
                val i = Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE)
                    .putExtra(ContactsContract.Intents.Insert.PHONE, number)
                    .apply {
                        if (!who.name.isNullOrBlank()) putExtra(ContactsContract.Intents.Insert.NAME, who.name)
                        try { packageManager.getPackageInfo("com.sahl.contacts", 0); setPackage("com.sahl.contacts") } catch (e: Exception) { }
                    }
                try { startActivity(i) } catch (e: Exception) { }
                finish()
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
            sahlRemindSheet(number, who.name) { finish() }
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
