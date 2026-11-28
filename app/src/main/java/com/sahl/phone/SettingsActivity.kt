package com.sahl.phone

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.*

class SettingsActivity : SahlActivity() {
    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(col(R.color.bg)) }
        root.addView(header(getString(R.string.settings), true))
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(8), px(16), px(32)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        val p = Sahl.prefs(this)

        choice(R.string.language, listOf("system" to getString(R.string.system), "ar" to "العربية", "en" to "English"), "lang")
        choice(R.string.theme, listOf("system" to getString(R.string.system), "light" to getString(R.string.light), "dark" to getString(R.string.dark)), "theme")

        val dcard = card(R.string.default_phone)
        if (Dialer.isDefault(this)) dcard.addView(text(getString(R.string.is_default), 14f, col(R.color.emerald)))
        else {
            dcard.addView(text(getString(R.string.make_default), 14f, col(R.color.sub)))
            dcard.addView(Button(this).apply {
                text = getString(R.string.set_default); typeface = font
                setOnClickListener { finish(); startActivity(Intent(this@SettingsActivity, MainActivity::class.java)) }
            })
        }

        // Prayer-time silence (prayer times come from Sahl Adhan through Sahl Union)
        val pr = card(R.string.prayer_silence)
        val adhanOk = PrayerSilence.available(this)
        pr.addView(text(getString(if (adhanOk) R.string.adhan_ok else R.string.adhan_missing), 13f,
            if (adhanOk) col(R.color.emerald) else col(R.color.sub)).apply { setPadding(0, px(2), 0, px(6)) })
        fun sw(label: Int, key: String, def: Boolean) = pr.addView(Switch(this).apply {
            text = getString(label); typeface = font; setTextColor(col(R.color.text)); textSize = 15f
            isChecked = p.getBoolean(key, def); isEnabled = adhanOk
            setPadding(0, px(6), 0, px(6))
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean(key, on).apply() }
        })
        sw(R.string.prayer_silence_on, "prayer_silence", false)
        pr.addView(text(getString(R.string.prayer_window), 14f, col(R.color.sub)).apply { setPadding(0, px(8), 0, 0) })
        val mins = intArrayOf(10, 15, 20, 30, 45)
        pr.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, mins.map { it.toString() })
            setSelection(mins.indexOf(PrayerSilence.minutes(this@SettingsActivity)).coerceAtLeast(0))
            isEnabled = adhanOk
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(a: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { p.edit().putInt("prayer_minutes", mins[pos]).apply() }
                override fun onNothingSelected(a: AdapterView<*>?) {}
            }
        })
        sw(R.string.prayer_allow_fav, "prayer_allow_fav", true)
        sw(R.string.prayer_auto_reply, "prayer_auto_reply", false)

        // Helpful extras
        val ex = card(R.string.extras)
        fun sw2(label: Int, key: String, def: Boolean) = ex.addView(Switch(this).apply {
            text = getString(label); typeface = font; setTextColor(col(R.color.text)); textSize = 15f
            isChecked = p.getBoolean(key, def); setPadding(0, px(6), 0, px(6))
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean(key, on).apply() }
        })
        sw2(R.string.flip_setting, "flip_silence", true)
        sw2(R.string.slide_to_answer_setting, "slide_to_answer", true)
        sw2(R.string.vibrate_connect_setting, "vibrate_connect", true)
        sw2(R.string.sim_memory_setting, "sim_memory", true)
        sw2(R.string.post_call_setting, "post_call_card", true)
        sw2(R.string.prayer_callback_setting, "prayer_callback", true)
        sw2(R.string.weekly_setting, "weekly_summary", true)
        sw2(R.string.call_when_free_setting, "call_when_free", true)

        choice(R.string.announce_caller, listOf(
            "off" to getString(R.string.announce_off),
            "headset" to getString(R.string.announce_headset),
            "always" to getString(R.string.announce_always)
        ), "announce_caller", defaultVal = "off", restart = false)

        val sd = card(R.string.speed_dial)
        sd.addView(Button(this).apply {
            text = getString(R.string.speed_dial); typeface = font
            setOnClickListener { showSpeedDialManager() }
        })
        sd.addView(Button(this).apply {
            text = getString(R.string.export_csv); typeface = font
            setOnClickListener {
                val title = "SahlCalls-" + java.time.LocalDate.now() + ".csv"
                try {
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/csv").putExtra(Intent.EXTRA_TITLE, title), 50)
                } catch (e: Exception) { }
            }
        })

        // Call Guard (in Sahl Tools) and call notes
        val gd = card(R.string.call_guard)
        val gOn = Guard.installed(this) && Guard.active(this)
        gd.addView(text(getString(when { !Guard.installed(this) -> R.string.guard_missing; gOn -> R.string.guard_on; else -> R.string.guard_off }), 13f,
            if (gOn) col(R.color.emerald) else col(R.color.sub)).apply { setPadding(0, px(2), 0, px(6)) })
        if (Guard.installed(this)) gd.addView(Button(this).apply {
            text = getString(R.string.guard_settings); typeface = font
            setOnClickListener { Guard.openSettings(this@SettingsActivity) }
        })
        gd.addView(Switch(this).apply {
            text = getString(R.string.note_prompt_setting); typeface = font; setTextColor(col(R.color.text)); textSize = 15f
            isChecked = p.getBoolean("note_prompt", true); setPadding(0, px(8), 0, px(4))
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean("note_prompt", on).apply() }
        })

        // Quick replies
        val qr = card(R.string.quick_replies)
        val qrText = text(QuickReplies.list(this).joinToString("\n") { "• $it" }, 14f, col(R.color.sub))
        qr.addView(qrText)
        qr.addView(Button(this).apply {
            text = getString(R.string.edit_replies); typeface = font
            setOnClickListener {
                val et = EditText(this@SettingsActivity).apply {
                    setText(QuickReplies.list(this@SettingsActivity).joinToString("\n")); typeface = font; minLines = 4
                }
                android.app.AlertDialog.Builder(this@SettingsActivity).setTitle(R.string.quick_replies).setView(et)
                    .setPositiveButton(R.string.save) { _, _ ->
                        QuickReplies.save(this@SettingsActivity, et.text.toString().split('\n').map { it.trim() }.filter { it.isNotEmpty() })
                        qrText.text = QuickReplies.list(this@SettingsActivity).joinToString("\n") { "• $it" }
                    }
                    .setNegativeButton(R.string.cancel, null).show()
            }
        })

        // Country code (for showing where unknown callers are from)
        val cc = card(R.string.country_code)
        cc.addView(EditText(this).apply {
            setText(Sahl.countryCode(this@SettingsActivity)); inputType = android.text.InputType.TYPE_CLASS_NUMBER
            textSize = 16f; typeface = font; setTextColor(col(R.color.text))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    val v = Norm.digits(s?.toString() ?: ""); if (v.isNotEmpty()) p.edit().putString("cc", v).apply()
                }
            })
        })

        val up = card(R.string.check_updates)
        up.addView(text(getString(R.string.version, BuildConfig.VERSION_NAME), 14f, col(R.color.sub)))
        up.addView(Button(this).apply {
            text = getString(R.string.check_updates); typeface = font
            setOnClickListener { checkUpdates(this) }
        })

        val un = card(R.string.union)
        un.addView(text(getString(R.string.union_desc), 14f, col(R.color.sub)))
        un.addView(SahlUnionApps.strip(this))
    }

    private fun card(title: Int): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(col(R.color.card), 22f)
            setPadding(px(16), px(12), px(16), px(12))
        }
        val goldHdr = if ((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES) 0xFFF5C84C.toInt() else 0xFFB88922.toInt()
        c.addView(text(getString(title), 13f, goldHdr, true))
        body.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        return c
    }

    @Deprecated("Activity result")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req != 50 || res != RESULT_OK) return
        Thread {
            val list = try { Data.recents(this, 500) } catch (e: Exception) { emptyList() }
            try {
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                    w.write("Date,Time,Name,Number,Type,DurationSec,Note\n")
                    val df = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")
                    val tf = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
                    for (r in list) {
                        val z = java.time.Instant.ofEpochMilli(r.date).atZone(java.time.ZoneId.systemDefault())
                        val nm = (Lookup.caller(this, r.number).name ?: r.name ?: "").replace("\"", "\"\"")
                        val t = when (r.type) {
                            android.provider.CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                            android.provider.CallLog.Calls.MISSED_TYPE -> "Missed"
                            android.provider.CallLog.Calls.REJECTED_TYPE -> "Rejected"
                            android.provider.CallLog.Calls.BLOCKED_TYPE -> "Blocked"
                            else -> "Incoming"
                        }
                        val note = (CallNotes.get(this, r.number, r.date) ?: "").replace("\"", "\"\"")
                        w.write("${z.format(df)},${z.format(tf)},\"$nm\",\"${r.number}\",$t,${r.duration},\"$note\"\n")
                    }
                }
                runOnUiThread { Toast.makeText(this, getString(R.string.exported_csv, list.size), Toast.LENGTH_LONG).show() }
            } catch (e: Exception) { }
        }.start()
    }

    private fun showSpeedDialManager() {
        val digits = ('2'..'9').toList()
        val labels = digits.map { d ->
            val s = SpeedDial.get(this, d)
            if (s == null) "$d  —  ${getString(R.string.empty_slot)}" else "$d  —  ${s.second} (${s.first})"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle(R.string.speed_dial)
            .setItems(labels) { _, i ->
                val d = digits[i]
                if (SpeedDial.get(this, d) != null) {
                    SpeedDial.clear(this, d)
                    showSpeedDialManager()
                } else {
                    Thread {
                        val list = try { Data.contacts(this) } catch (e: Exception) { emptyList() }
                        runOnUiThread {
                            if (list.isEmpty()) return@runOnUiThread
                            AlertDialog.Builder(this).setTitle(getString(R.string.assign_speed_dial, d.toString()))
                                .setItems(list.map { "${it.name} · ${it.number}" }.toTypedArray()) { _, j ->
                                    SpeedDial.set(this, d, list[j].number, list[j].name)
                                    showSpeedDialManager()
                                }.setNegativeButton(R.string.cancel, null).show()
                        }
                    }.start()
                }
            }
            .setNegativeButton(R.string.close, null).show()
    }

    private fun choice(title: Int, options: List<Pair<String, String>>, key: String,
                       defaultVal: String = "system", restart: Boolean = true) {
        val c = card(title)
        val p = Sahl.prefs(this)
        val cur = p.getString(key, defaultVal)
        val group = RadioGroup(this)
        options.forEachIndexed { i, (value, label) ->
            group.addView(RadioButton(this).apply {
                id = 1000 + i; text = label; typeface = font; setTextColor(col(R.color.text))
                isChecked = value == cur
            })
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            val v = options[checkedId - 1000].first
            if (v == p.getString(key, defaultVal)) return@setOnCheckedChangeListener
            p.edit().putString(key, v).commit()
            if (restart) {
                finishAffinity()
                startActivity(Intent(this, MainActivity::class.java))
            }
        }
        c.addView(group)
    }

    private fun checkUpdates(btn: Button) {
        btn.isEnabled = false; btn.text = getString(R.string.checking)
        Thread {
            val r = Updater.fetchNewer()
            runOnUiThread {
                btn.isEnabled = true; btn.text = getString(R.string.check_updates)
                if (r == null) { toast(R.string.up_to_date); return@runOnUiThread }
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.update_available, r.name))
                    .setMessage(r.notes)
                    .setPositiveButton(R.string.install) { _, _ -> Updater.downloadAndInstall(this, r) }
                    .setNegativeButton(R.string.later, null).show()
            }
        }.start()
    }
}
