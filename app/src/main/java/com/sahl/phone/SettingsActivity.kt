package com.sahl.phone

import android.Manifest
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*

class SettingsActivity : SahlActivity() {
    private lateinit var body: LinearLayout
    private var healthSheet: PhoneHealthCheck.SheetHandle? = null
    private var healthBadgeTv: TextView? = null
    private var defaultDialerContainer: LinearLayout? = null
    private var isAr: Boolean = false
    private var unionContainer: FrameLayout? = null
    private var silatKinListBox: LinearLayout? = null
    private var silatControlsBox: LinearLayout? = null
    private var silatRefreshGen: Int = 0
    private lateinit var updates: AppUpdates

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates = AppUpdates(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(col(R.color.bg)) }
        root.addView(header(getString(R.string.settings), true))
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(4), px(16), px(32)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        val p = Sahl.prefs(this)
        val ar = resources.configuration.locales[0].language == "ar"
        isAr = ar

        fun addToggle(parent: LinearLayout, labelRes: Int, key: String, def: Boolean, enabled: Boolean = true, subtitleRes: Int? = null) {
            parent.addView(sahlToggleRow(getString(labelRes), p.getBoolean(key, def), subtitle = subtitleRes?.let(::getString), enabled = enabled) { on ->
                p.edit().putBoolean(key, on).apply()
            })
        }

        fun addChoice(
            parent: LinearLayout,
            titleRes: Int,
            options: List<Pair<String, String>>,
            key: String,
            defaultVal: String = "system",
            restart: Boolean = true
        ) {
            val cur = p.getString(key, defaultVal) ?: defaultVal
            val curLabel = options.firstOrNull { it.first == cur }?.second ?: options.first().second
            lateinit var valueTv: TextView
            val (row, tv) = sahlPickerRow(getString(titleRes), curLabel) {
                val now = p.getString(key, defaultVal) ?: defaultVal
                val idx = options.indexOfFirst { it.first == now }
                sahlChoiceSheet(getString(titleRes), options.map { it.second }, idx) { picked ->
                    val v = options[picked].first
                    if (v == p.getString(key, defaultVal)) return@sahlChoiceSheet
                    p.edit().putString(key, v).commit()
                    valueTv.text = "${options[picked].second}  ▾"
                    if (restart) {
                        finishAffinity()
                        startActivity(Intent(this, MainActivity::class.java))
                    }
                }
            }
            valueTv = tv
            parent.addView(row)
        }

        // 1. General & Appearance
        val general = section(if (ar) "العام والمظهر" else "General & Appearance", first = true)
        addChoice(general, R.string.language, listOf("system" to getString(R.string.system), "ar" to "العربية", "en" to "English"), "lang")
        addDivider(general)
        addChoice(general, R.string.theme, listOf("system" to getString(R.string.system), "light" to getString(R.string.light), "dark" to getString(R.string.dark)), "theme")
        addDivider(general)
        val ccRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4), px(8), px(4), px(8))
        }
        ccRow.addView(text(getString(R.string.country_code), 15f, col(R.color.text)).apply {
            setPaddingRelative(0, 0, px(12), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        ccRow.addView(EditText(this).apply {
            setText(Sahl.countryCode(this@SettingsActivity))
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            textSize = 15f; typeface = font; setTextColor(col(R.color.text))
            background = round(col(R.color.tonal), 14f, col(R.color.line))
            setPadding(px(14), px(8), px(14), px(8))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val v = Norm.digits(s?.toString() ?: "")
                    if (v.isNotEmpty()) p.edit().putString("cc", v).apply()
                }
            })
        }, LinearLayout.LayoutParams(px(88), -2))
        general.addView(ccRow)
        addDivider(general)
        general.addView(subLabel(R.string.default_phone))
        defaultDialerContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also {
            general.addView(it, LinearLayout.LayoutParams(-1, -2))
        }
        refreshDefaultDialerCard()

        addDivider(general)
        val healthBadge = text("", 12f, col(R.color.ok), true).apply {
            setPadding(px(10), px(5), px(10), px(5))
            maxLines = 1
        }
        healthBadgeTv = healthBadge
        val setupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4), px(10), px(4), px(10))
            addView(
                text(if (ar) "الإعداد والأذونات" else "Setup & Permissions", 15f, col(R.color.text), true).apply {
                    setPaddingRelative(0, 0, px(10), 0)
                },
                LinearLayout.LayoutParams(0, -2, 1f)
            )
            addView(healthBadge)
        }.press(14f)
        setupRow.setOnClickListener {
            healthSheet = PhoneHealthCheck.showSheet(this@SettingsActivity)
        }
        general.addView(setupRow)
        refreshHealthSummary()

        // 2. Calls & Protection
        val calls = section(if (ar) "المكالمات والحماية" else "Calls & Protection")
        calls.addView(subLabel(R.string.prayer_silence))
        val adhanOk = PrayerSilence.available(this)
        calls.addView(text(getString(if (adhanOk) R.string.adhan_ok else R.string.adhan_missing), 13f,
            if (adhanOk) col(R.color.emerald) else col(R.color.sub)).apply { setPadding(px(4), 0, px(4), px(4)) })
        addToggle(calls, R.string.prayer_silence_on, "prayer_silence", false, enabled = adhanOk)
        val mins = intArrayOf(10, 15, 20, 30, 45)
        val curMins = PrayerSilence.minutes(this)
        lateinit var minsTv: TextView
        val (minsRow, mTv) = sahlPickerRow(getString(R.string.prayer_window), curMins.toString(), enabled = adhanOk) {
            val idx = mins.indexOf(PrayerSilence.minutes(this)).coerceAtLeast(0)
            sahlChoiceSheet(getString(R.string.prayer_window), mins.map { it.toString() }, idx) { pos ->
                p.edit().putInt("prayer_minutes", mins[pos]).apply()
                minsTv.text = "${mins[pos]}  ▾"
            }
        }
        minsTv = mTv
        calls.addView(minsRow)
        addToggle(calls, R.string.prayer_allow_fav, "prayer_allow_fav", true, enabled = adhanOk)
        addToggle(calls, R.string.prayer_auto_reply, "prayer_auto_reply", false, enabled = adhanOk)
        addDivider(calls)
        val prayerReplyOn = PrayerReplyStore.isEnabled(this)
        calls.addView(
            sahlToggleRow(
                getString(R.string.prayer_quick_reply_title),
                prayerReplyOn,
                subtitle = getString(R.string.prayer_quick_reply_desc)
            ) { on ->
                PrayerReplyStore.setEnabled(this@SettingsActivity, on)
            }
        )
        val prayerMsgPreview = text(
            PrayerReplyStore.effectiveMessage(this, ar),
            13f,
            col(R.color.sub)
        ).apply {
            setPadding(px(4), px(2), px(4), px(8))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        calls.addView(prayerMsgPreview)
        calls.addView(pillButton(getString(R.string.prayer_quick_reply_edit), PillStyle.TONAL) {
            val et = EditText(this@SettingsActivity).apply {
                setText(PrayerReplyStore.customMessage(this@SettingsActivity, ar))
                hint = getString(R.string.prayer_quick_reply_hint)
                typeface = font; textSize = 14.5f; minLines = 3
                setTextColor(col(R.color.text)); setHintTextColor(col(R.color.sub))
                background = round(col(R.color.tonal), 16f, col(R.color.line))
                gravity = Gravity.TOP or Gravity.START
                setPadding(px(14), px(12), px(14), px(12))
            }
            sahlAlertDialog(
                title = getString(R.string.prayer_quick_reply_title),
                contentView = et,
                positiveText = getString(R.string.save),
                onPositive = {
                    PrayerReplyStore.setCustomMessage(this@SettingsActivity, ar, et.text.toString())
                    prayerMsgPreview.text = PrayerReplyStore.effectiveMessage(this@SettingsActivity, ar)
                },
                negativeText = getString(R.string.cancel)
            )
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4) })

        addDivider(calls)
        calls.addView(subLabel(R.string.call_guard))
        val gOn = Guard.installed(this) && Guard.active(this)
        calls.addView(text(getString(when { !Guard.installed(this) -> R.string.guard_missing; gOn -> R.string.guard_on; else -> R.string.guard_off }), 13f,
            if (gOn) col(R.color.emerald) else col(R.color.sub)).apply { setPadding(px(4), 0, px(4), px(6)) })
        if (Guard.installed(this)) {
            calls.addView(pillButton(getString(R.string.guard_settings), PillStyle.TONAL) {
                Guard.openSettings(this@SettingsActivity)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4) })
        }

        addDivider(calls)
        addToggle(calls, R.string.flip_setting, "flip_silence", true)
        addToggle(calls, R.string.slide_to_answer_setting, "slide_to_answer", true)
        addToggle(calls, R.string.vibrate_connect_setting, "vibrate_connect", true)
        addToggle(calls, R.string.sim_memory_setting, "sim_memory", true)
        addToggle(calls, R.string.bt_auto_reconnect_setting, BtCallRecoveryPolicy.PREF_KEY, true)
        addDivider(calls)
        addChoice(calls, R.string.announce_caller, listOf(
            "off" to getString(R.string.announce_off),
            "headset" to getString(R.string.announce_headset),
            "always" to getString(R.string.announce_always)
        ), "announce_caller", defaultVal = "off", restart = false)
        addDivider(calls)
        calls.addView(pillButton(if (ar) "معاينة شاشة المكالمة" else "Preview In-Call UI", PillStyle.TONAL) {
            startActivity(
                Intent(this@SettingsActivity, InCallActivity::class.java)
                    .putExtra(InCallActivity.EXTRA_PREVIEW, true)
            )
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4); bottomMargin = px(4) })

        // 3. Gentle Remembrance & Silat al-Rahim
        val silat = section(getString(R.string.gentle_remembrance_section))
        val gentleOn = SilatAlRahimStore.isGentleRemembranceEnabled(this)
        silat.addView(
            sahlToggleRow(
                getString(R.string.gentle_remembrance),
                gentleOn,
                subtitle = getString(R.string.gentle_remembrance_desc)
            ) { on ->
                SilatAlRahimStore.setGentleRemembranceEnabled(this@SettingsActivity, on)
                silatControlsBox?.alpha = if (on) 1f else 0.5f
            }
        )

        val silatControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = if (gentleOn) 1f else 0.5f
        }
        silatControlsBox = silatControls

        addDivider(silatControls)
        val cadenceOptions = SilatAlRahimPolicy.CADENCE_OPTIONS
        lateinit var cadenceTv: TextView
        val (cadenceRow, cTv) = sahlPickerRow(
            getString(R.string.silat_cadence),
            formatCadenceDays(SilatAlRahimStore.cadenceDays(this))
        ) {
            val cur = SilatAlRahimStore.cadenceDays(this)
            val idx = cadenceOptions.indexOf(cur).coerceAtLeast(0)
            sahlChoiceSheet(
                getString(R.string.silat_cadence),
                cadenceOptions.map(::formatCadenceDays),
                idx
            ) { pos ->
                val picked = cadenceOptions[pos]
                SilatAlRahimStore.setCadenceDays(this@SettingsActivity, picked)
                cadenceTv.text = "${formatCadenceDays(picked)}  ▾"
                refreshSilatKinList()
            }
        }
        cadenceTv = cTv
        silatControls.addView(cadenceRow)

        addDivider(silatControls)
        silatControls.addView(subLabel(R.string.silat_kin_title))
        silatKinListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also {
            silatControls.addView(it, LinearLayout.LayoutParams(-1, -2))
        }
        silatControls.addView(
            pillButton(getString(R.string.silat_add_kin), PillStyle.TONAL) {
                showSilatKinPicker()
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8); bottomMargin = px(2) }
        )
        silat.addView(silatControls, LinearLayout.LayoutParams(-1, -2))
        refreshSilatKinList()

        // 4. Smart Tools & Reminders
        val smart = section(if (ar) "الأدوات الذكية والتذكيرات" else "Smart Tools & Reminders")
        addToggle(smart, R.string.post_call_setting, "post_call_card", true)
        addToggle(smart, R.string.note_prompt_setting, "note_prompt", true)
        addToggle(smart, R.string.prayer_callback_setting, "prayer_callback", true)
        addToggle(smart, R.string.call_when_free_setting, "call_when_free", true)
        addToggle(smart, R.string.weekly_setting, "weekly_summary", true)
        addToggle(
            smart,
            R.string.recents_summary_bar_setting,
            RecentsSummaryBarPolicy.PREF_KEY,
            RecentsSummaryBarPolicy.DEFAULT_ENABLED,
            subtitleRes = R.string.recents_summary_bar_desc
        )

        addDivider(smart)
        smart.addView(subLabel(R.string.quick_replies))
        val qrText = text(QuickReplies.list(this).joinToString("\n") { "• $it" }, 13.5f, col(R.color.sub)).apply {
            setPadding(px(4), px(2), px(4), px(8))
        }
        smart.addView(qrText)
        smart.addView(pillButton(getString(R.string.edit_replies), PillStyle.TONAL) {
            val et = EditText(this@SettingsActivity).apply {
                setText(QuickReplies.list(this@SettingsActivity).joinToString("\n"))
                typeface = font; textSize = 14.5f; minLines = 4
                setTextColor(col(R.color.text)); setHintTextColor(col(R.color.sub))
                background = round(col(R.color.tonal), 16f, col(R.color.line))
                gravity = Gravity.TOP or Gravity.START
                setPadding(px(14), px(12), px(14), px(12))
            }
            sahlAlertDialog(
                title = getString(R.string.quick_replies),
                contentView = et,
                positiveText = getString(R.string.save),
                onPositive = {
                    QuickReplies.save(this@SettingsActivity, et.text.toString().split('\n').map { it.trim() }.filter { it.isNotEmpty() })
                    qrText.text = QuickReplies.list(this@SettingsActivity).joinToString("\n") { "• $it" }
                },
                negativeText = getString(R.string.cancel)
            )
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4) })

        addDivider(smart)
        smart.addView(pillButton(getString(R.string.speed_dial), PillStyle.TONAL) {
            showSpeedDialManager()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4); bottomMargin = px(2) })

        // 4. Data & Updates
        val data = section(if (ar) "البيانات والتحديثات" else "Data & Updates")
        data.addView(pillButton(getString(R.string.export_csv), PillStyle.OUTLINED) {
            val title = "SahlCalls-" + java.time.LocalDate.now() + ".csv"
            try {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/csv").putExtra(Intent.EXTRA_TITLE, title), 50)
            } catch (e: Exception) { }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2); bottomMargin = px(6) })

        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backupRow.addView(
            pillButton(if (ar) "تصدير النسخة الاحتياطية" else "Export Backup", PillStyle.TONAL) {
                try {
                    startActivityForResult(
                        Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/json")
                            .putExtra(Intent.EXTRA_TITLE, PhoneBackup.DEFAULT_FILENAME),
                        51
                    )
                } catch (_: Exception) { }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(6) }
        )
        backupRow.addView(
            pillButton(if (ar) "استيراد نسخة احتياطية" else "Import Backup", PillStyle.OUTLINED) {
                try {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*")
                            .putExtra(
                                Intent.EXTRA_MIME_TYPES,
                                arrayOf("application/json", "text/plain", "application/octet-stream")
                            ),
                        52
                    )
                } catch (_: Exception) { }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        data.addView(backupRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4) })

        addDivider(data)
        data.addView(text(getString(R.string.update_version, BuildConfig.VERSION_NAME), 13.5f, col(R.color.sub)).apply {
            setPadding(px(4), px(2), px(4), px(6))
        })
        val updateBtn = pillButton(getString(R.string.check_updates), PillStyle.PRIMARY) { updates.check(true) }
        data.addView(updateBtn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4) })
        val updateStatus = text(getString(R.string.update_check_prompt), 13f, col(R.color.sub)).apply {
            setPadding(px(4), px(2), px(4), px(6))
        }
        data.addView(updateStatus)
        updates.onStatus = { updateStatus.text = it }
        data.addView(sahlToggleRow(getString(R.string.update_auto), Updater.automatic(this)) { on ->
            Updater.setAutomatic(this, on)
        })

        addDivider(data)
        data.addView(subLabel(R.string.union))
        data.addView(text(getString(R.string.union_desc), 13.5f, col(R.color.sub)).apply {
            setPadding(px(4), 0, px(4), px(4))
        })
        unionContainer = FrameLayout(this).also { data.addView(it) }
    }

    override fun onResume() {
        super.onResume()
        updates.onResume()
        refreshDefaultDialerCard()
        refreshHealthSummary()
        refreshSilatKinList()
        healthSheet?.refresh()
        unionContainer?.apply {
            removeAllViews()
            addView(SahlUnionApps.strip(this@SettingsActivity))
        }
    }

    override fun onPause() {
        super.onPause()
        updates.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshHealthSummary()
        healthSheet?.refresh()
    }

    private fun refreshDefaultDialerCard() {
        val box = defaultDialerContainer ?: return
        box.removeAllViews()
        if (Dialer.isDefault(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(4), px(2), px(4), px(4))
                addView(icon(R.drawable.ic_check, col(R.color.emerald), 18), LinearLayout.LayoutParams(px(18), px(18)).apply {
                    marginEnd = px(8)
                })
                addView(text(getString(R.string.default_dialer_active), 14f, col(R.color.emerald), true))
            }
            box.addView(row)
        } else {
            box.addView(text(getString(R.string.default_dialer_missing_audio), 13.5f, col(R.color.sub)).apply {
                setPadding(px(4), px(2), px(4), px(8))
            })
            box.addView(pillButton(getString(R.string.set_default), PillStyle.PRIMARY) {
                PhoneHealthCheck.requestDialerRole(this@SettingsActivity)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2); bottomMargin = px(4) })
        }
    }

    private fun refreshHealthSummary() {
        val tv = healthBadgeTv ?: return
        val (label, ready) = PhoneHealthCheck.summary(this, isAr)
        tv.text = label
        val amberText = 0xFFB45309.toInt()
        tv.setTextColor(if (ready) col(R.color.ok) else amberText)
        tv.background = round(
            if (ready) 0x201E9E63 else 0x24F59E0B,
            12f,
            if (ready) 0x661E9E63 else 0x66F59E0B
        )
    }

    private fun section(title: String, first: Boolean = false): LinearLayout {
        body.addView(text(title, 13f, col(R.color.emerald), true).apply {
            setPaddingRelative(px(6), px(if (first) 6 else 18), px(6), px(8))
        })
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(col(R.color.card), 22f, col(R.color.line))
            setPadding(px(14), px(12), px(14), px(12))
            elevation = 1f * dp
        }
        body.addView(c, LinearLayout.LayoutParams(-1, -2))
        return c
    }

    private fun subLabel(res: Int) = text(getString(res), 12.5f, col(R.color.gold), true).apply {
        setPadding(px(4), px(4), px(4), px(4))
    }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(col(R.color.line)) },
            LinearLayout.LayoutParams(-1, 1).apply { topMargin = px(8); bottomMargin = px(8) })
    }

    @Deprecated("Activity result")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == PhoneHealthCheck.REQ_ROLE_DIALER) {
            refreshDefaultDialerCard()
            refreshHealthSummary()
            healthSheet?.refresh()
            return
        }
        val uri = data?.data ?: return
        if (res != RESULT_OK) return
        when (req) {
            50 -> Thread {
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
                            val note = (CallNotes.get(this, r.number, r.date, r.ids.firstOrNull(), backfill = false) ?: "").replace("\"", "\"\"")
                            w.write("${z.format(df)},${z.format(tf)},\"$nm\",\"${r.number}\",$t,${r.duration},\"$note\"\n")
                        }
                    }
                    runOnUiThread { Toast.makeText(this, getString(R.string.exported_csv, list.size), Toast.LENGTH_LONG).show() }
                } catch (_: Exception) { }
            }.start()

            51 -> Thread {
                val ok = try {
                    val payload = PhoneBackup.exportPrefs(this)
                    contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) }
                    true
                } catch (_: Exception) {
                    false
                }
                runOnUiThread {
                    val msg = if (ok) {
                        if (isAr) "تم تصدير النسخة الاحتياطية بنجاح" else "Backup exported successfully"
                    } else {
                        if (isAr) "فشل تصدير النسخة الاحتياطية" else "Failed to export backup"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }.start()

            52 -> Thread {
                val rawText = try {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                } catch (_: Exception) {
                    ""
                }
                val parsed = PhoneBackup.parseBackup(rawText)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    when (parsed) {
                        is PhoneBackup.ParseResult.Error -> {
                            val msg = if (isAr) "ملف النسخة الاحتياطية غير صالح" else "Invalid backup file: ${parsed.reason}"
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        }
                        is PhoneBackup.ParseResult.Ok -> {
                            val count = parsed.entries.size
                            sahlAlertDialog(
                                title = if (isAr) "استعادة النسخة الاحتياطية؟" else "Restore Backup?",
                                message = if (isAr) {
                                    "تم العثور على $count عنصر من الإعدادات والبيانات. سيتم تحديث القيم المطابقة دون مسح سجل المكالمات."
                                } else {
                                    "Found $count settings & records to restore. Existing matching preferences will be updated."
                                },
                                positiveText = if (isAr) "استعادة" else "Restore",
                                onPositive = {
                                    val restored = PhoneBackup.applyBackup(Sahl.prefs(this), parsed)
                                    CallNotes.invalidateCache()
                                    Lookup.clear()
                                    val doneMsg = if (isAr) {
                                        "تمت استعادة $restored عنصر بنجاح"
                                    } else {
                                        "Restored $restored items"
                                    }
                                    Toast.makeText(this, doneMsg, Toast.LENGTH_LONG).show()
                                    recreate()
                                },
                                negativeText = getString(R.string.cancel)
                            )
                        }
                    }
                }
            }.start()
        }
    }

    private fun formatCadenceDays(days: Int): String =
        if (days in 3..10) getString(R.string.silat_every_days, days)
        else getString(R.string.silat_every_days_many, days)

    private fun refreshSilatKinList() {
        val box = silatKinListBox ?: return
        val gen = ++silatRefreshGen
        val kinList = SilatAlRahimStore.loadKin(this)
        if (kinList.isEmpty()) {
            box.removeAllViews()
            box.addView(
                text(getString(R.string.silat_kin_empty), 13f, col(R.color.sub)).apply {
                    setPadding(px(4), px(2), px(4), px(4))
                }
            )
            return
        }
        val cadence = SilatAlRahimStore.cadenceDays(this)
        val appCtx = applicationContext
        Thread {
            val latestByKey = SilatAlRahimCallLog.loadLatestAnsweredByPhoneKey(appCtx)
            val nowMs = System.currentTimeMillis()
            val evals = kinList.map { SilatAlRahimPolicy.evaluateKin(it, latestByKey, cadence, nowMs) }
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != silatRefreshGen) return@runOnUiThread
                box.removeAllViews()
                evals.forEachIndexed { idx, eval ->
                    val kin = eval.kin
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = round(col(R.color.tonal), 16f, col(R.color.line))
                        setPaddingRelative(px(10), px(8), px(8), px(8))
                    }
                    val av = FrameLayout(this).apply {
                        background = oval(avatarColor(kin.name))
                        val initial = Norm.section(kin.name).let { if (it == "#") "" else it }
                        addView(
                            text(initial, 14f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER },
                            FrameLayout.LayoutParams(-1, -1)
                        )
                    }
                    row.addView(av, LinearLayout.LayoutParams(px(36), px(36)))

                    val info = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPaddingRelative(px(10), 0, px(8), 0)
                    }
                    info.addView(
                        text(kin.name, 14.5f, col(R.color.text), true).apply {
                            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    )
                    val lastText = SilatAlRahimPolicy.formatLastCalledLabel(eval.daysSinceLastCall, isAr)
                    val subColor = if (eval.isOverdue) col(R.color.gold) else col(R.color.sub)
                    info.addView(
                        text(lastText, 12.5f, subColor, eval.isOverdue).apply {
                            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, px(1), 0, 0)
                        }
                    )
                    row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

                    row.addView(
                        iconButton(R.drawable.ic_call, col(R.color.emerald), 0xFFFFFFFF.toInt(), 36, 18) {
                            Dialer.call(this@SettingsActivity, kin.number)
                        },
                        LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(4) }
                    )
                    row.addView(
                        iconButton(R.drawable.ic_close, 0, col(R.color.sub), 32, 16) {
                            val remaining = SilatAlRahimStore.loadKin(this@SettingsActivity)
                                .filterNot { it.matchesIdentity(kin.contactId, kin.number) }
                            SilatAlRahimStore.saveKin(this@SettingsActivity, remaining)
                            refreshSilatKinList()
                        }
                    )
                    box.addView(
                        row,
                        LinearLayout.LayoutParams(-1, -2).apply {
                            if (idx < evals.lastIndex) bottomMargin = px(6)
                        }
                    )
                }
            }
        }.start()
    }

    private fun showSilatKinPicker() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, getString(R.string.silat_no_contacts_perm), Toast.LENGTH_SHORT).show()
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), PhoneHealthCheck.REQ_PERMS)
            return
        }

        val existingList = SilatAlRahimStore.loadKin(this)
        val selectedByKey = LinkedHashMap<String, KinContact>()
        for (kin in existingList) {
            val k = if (kin.contactId > 0L) "id:${kin.contactId}" else "num:${Norm.phoneKey(kin.number)}"
            selectedByKey[k] = kin
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 26f * dp
            background = GradientDrawable().apply {
                setColor(col(R.color.card))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(px(1), col(R.color.line))
            }
            setPadding(px(16), px(10), px(16), px(16))
        }
        box.addView(
            View(this).apply { background = round(col(R.color.line), 3f) },
            LinearLayout.LayoutParams(px(36), px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = px(10)
            }
        )
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4), 0, px(4), px(10))
        }
        headRow.addView(
            text(getString(R.string.silat_picker_title), 18f, col(R.color.text), true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val countBadge = text("", 12f, col(R.color.emerald), true).apply {
            background = round(col(R.color.tonal), 12f, col(R.color.line))
            setPadding(px(10), px(4), px(10), px(4))
        }
        fun updateCount() {
            countBadge.text = selectedByKey.size.toString()
        }
        updateCount()
        headRow.addView(countBadge)
        box.addView(headRow, LinearLayout.LayoutParams(-1, -2))

        var allPeople: List<Person> = emptyList()
        var query = ""
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun personKey(p: Person): String =
            if (p.id > 0L) "id:${p.id}" else "num:${Norm.phoneKey(p.numbers.firstOrNull().orEmpty())}"

        fun renderPickerRows() {
            listContainer.removeAllViews()
            val qNorm = Norm.text(query).trim()
            val qDigits = Norm.digits(query)
            val filtered = allPeople.filter { p ->
                if (qNorm.isEmpty() && qDigits.isEmpty()) true
                else p.key.contains(qNorm) || (qDigits.isNotEmpty() && p.digits.contains(qDigits))
            }
            if (filtered.isEmpty()) {
                listContainer.addView(
                    text(getString(R.string.no_results), 14f, col(R.color.sub)).apply {
                        gravity = Gravity.CENTER
                        setPadding(px(12), px(20), px(12), px(20))
                    }
                )
                return
            }
            val nowMs = System.currentTimeMillis()
            for (person in filtered.take(120)) {
                val primaryNum = person.numbers.firstOrNull() ?: continue
                val key = personKey(person)
                var isSelected = key in selectedByKey

                val checkCircle = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(px(26), px(26))
                }
                val checkIcon = icon(R.drawable.ic_check, 0xFFFFFFFF.toInt(), 15)
                checkCircle.addView(checkIcon, FrameLayout.LayoutParams(px(15), px(15), Gravity.CENTER))

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPaddingRelative(px(10), px(9), px(10), px(9))
                }.press(14f)

                fun styleSelection() {
                    row.background = if (isSelected) {
                        round(col(R.color.tonal), 14f, col(R.color.gold))
                    } else {
                        null
                    }
                    checkCircle.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isSelected) col(R.color.emerald) else 0x00000000)
                        setStroke(px(1).coerceAtLeast(1), if (isSelected) col(R.color.emerald) else col(R.color.line))
                    }
                    checkIcon.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
                }

                val av = FrameLayout(this).apply {
                    background = oval(avatarColor(person.name))
                    val initial = Norm.section(person.name).let { if (it == "#") "" else it }
                    addView(
                        text(initial, 14f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER },
                        FrameLayout.LayoutParams(-1, -1)
                    )
                }
                row.addView(av, LinearLayout.LayoutParams(px(34), px(34)))

                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPaddingRelative(px(10), 0, px(8), 0)
                }
                val titleLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (person.starred) {
                    titleLine.addView(
                        icon(R.drawable.ic_star, col(R.color.gold), 14),
                        LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(5) }
                    )
                }
                titleLine.addView(
                    text(person.name, 15f, col(R.color.text), true).apply {
                        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                info.addView(titleLine, LinearLayout.LayoutParams(-1, -2))
                info.addView(
                    text(LastCalledLookup.isolateLtrNumber(primaryNum), 12.5f, col(R.color.sub)).apply {
                        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                )
                row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(checkCircle)

                styleSelection()
                row.setOnClickListener {
                    row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    isSelected = !isSelected
                    if (isSelected) {
                        val existing = existingList.firstOrNull { it.matchesIdentity(person.id, primaryNum) }
                        selectedByKey[key] = existing?.copy(
                            contactId = person.id,
                            name = person.name,
                            number = primaryNum,
                            numbers = person.numbers,
                        ) ?: KinContact(
                            contactId = person.id,
                            name = person.name,
                            number = primaryNum,
                            numbers = person.numbers,
                            addedAtMs = nowMs,
                        )
                    } else {
                        selectedByKey.remove(key)
                    }
                    styleSelection()
                    updateCount()
                }
                listContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(4) })
            }
        }

        val (searchRow, _) = searchBox(getString(R.string.search)) { q ->
            query = q
            renderPickerRows()
        }
        box.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10) })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(listContainer)
        }
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))

        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(12), 0, 0)
        }
        btns.addView(
            pillButton(getString(R.string.cancel), PillStyle.TONAL) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(8) }
        )
        btns.addView(
            pillButton(getString(R.string.silat_done), PillStyle.PRIMARY) {
                SilatAlRahimStore.saveKin(this@SettingsActivity, selectedByKey.values.toList())
                dialog.dismiss()
                refreshSilatKinList()
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        box.addView(btns, LinearLayout.LayoutParams(-1, -2))

        dialog.setContentView(box)
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(0))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
            }
            @Suppress("DEPRECATION")
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        applySheetInsets(box, px(16))
        dialog.show()
        box.requestApplyInsets()

        Thread {
            val loaded = try {
                Data.people(this)
                    .filter { it.numbers.isNotEmpty() }
                    .sortedWith(compareByDescending<Person> { it.starred }.thenBy { Norm.group(it.section) }.thenBy { it.key })
            } catch (_: Exception) {
                emptyList()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                allPeople = loaded
                renderPickerRows()
            }
        }.start()
    }

    private fun showSpeedDialManager() {
        val digits = ('2'..'9').toList()
        val labels = digits.map { d ->
            val s = SpeedDial.get(this, d)
            if (s == null) "$d  —  ${getString(R.string.empty_slot)}" else "$d  —  ${s.second} (${s.first})"
        }
        sahlChoiceSheet(getString(R.string.speed_dial), labels) { i ->
            val d = digits[i]
            if (SpeedDial.get(this, d) != null) {
                SpeedDial.clear(this, d)
                showSpeedDialManager()
            } else {
                Thread {
                    val list = try { Data.contacts(this) } catch (e: Exception) { emptyList() }
                    runOnUiThread {
                        if (list.isEmpty()) return@runOnUiThread
                        sahlChoiceSheet(
                            getString(R.string.assign_speed_dial, d.toString()),
                            list.map { "${it.name} · ${it.number}" }
                        ) { j ->
                            SpeedDial.set(this, d, list[j].number, list[j].name)
                            showSpeedDialManager()
                        }
                    }
                }.start()
            }
        }
    }
}
