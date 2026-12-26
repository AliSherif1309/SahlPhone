package com.sahl.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Details of one number: who, where from, and every call with them. */
class CallDetailActivity : SahlActivity() {
    private lateinit var number: String
    private lateinit var headerSlot: FrameLayout
    private lateinit var listView: ListView
    private lateinit var topContainer: LinearLayout
    private lateinit var footerContainer: LinearLayout
    private lateinit var historyAdapter: HistoryAdapter

    private data class Row(val id: Long, val type: Int, val date: Long, val duration: Long)
    private data class DisplayRow(val row: Row, val dayHeader: String?, val note: String?)
    private data class Loaded(
        val who: Caller,
        val facts: CallerFacts,
        val rows: List<Row>,
        val ref: Pair<Long, String>?,
        val notesById: Map<Long, String>,
        val lastSms: Union.LastSms? = null
    )

    private var dateFilter = 0          // 0 any · 1 today · 2 yesterday · 3 last 7 days · 4 last 30 days · 5 picked day
    private var pickedDay: LocalDate? = null
    private var last: Loaded? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        number = intent.getStringExtra("number") ?: run { finish(); return }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(R.color.bg))
        }
        headerSlot = FrameLayout(this)
        headerSlot.addView(header(getString(R.string.call_details), true, listOf(R.drawable.ic_delete to { deleteAll() }), large = false))
        root.addView(headerSlot)

        topContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(4), 0, px(6))
        }
        footerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(10), 0, px(16))
        }

        historyAdapter = HistoryAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            selector = ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(px(16), px(4), px(16), px(24))
            addHeaderView(topContainer, null, false)
            addFooterView(footerContainer, null, false)
            adapter = historyAdapter
        }
        root.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        Thread {
            var who = Lookup.caller(this, number)
            val facts = Facts.of(this, number)
            val ref = Data.contactForNumber(this, number)
            val lastSms = Union.lastSms(this, number)
            val key = Norm.phoneKey(number)
            val rows = ArrayList<Row>()
            var cachedName: String? = null
            try {
                val (sel, selArgs) = CallLogSql.suffixSelection(CallLog.Calls.NUMBER, number)
                contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(
                        CallLog.Calls._ID,
                        CallLog.Calls.NUMBER,
                        CallLog.Calls.TYPE,
                        CallLog.Calls.DATE,
                        CallLog.Calls.DURATION,
                        CallLog.Calls.CACHED_NAME
                    ),
                    sel,
                    selArgs,
                    CallLog.Calls.DATE + " DESC"
                )?.use {
                    while (it.moveToNext() && rows.size < 200) {
                        val n = it.getString(1) ?: continue
                        if (Norm.phoneKey(n) == key) {
                            rows.add(Row(it.getLong(0), it.getInt(2), it.getLong(3), it.getLong(4)))
                            if (cachedName == null) cachedName = it.getString(5)?.takeIf { s -> s.isNotBlank() }
                        }
                    }
                }
            } catch (e: Exception) { }
            val targets = rows.map {
                CallNoteTarget(callLogIds = listOf(it.id), number = number, callTimestamp = it.date, allowBackfill = true)
            }
            val resolved = CallNotes.resolveForTargets(this, targets, backfill = true)
            val notesById = HashMap<Long, String>(resolved.size)
            for ((idx, entry) in resolved) {
                notesById[rows[idx].id] = entry.text
            }
            if (who.name == null && cachedName != null) {
                Lookup.remember(this, number, cachedName)
                who = Lookup.caller(this, number)
            }
            runOnUiThread { build(who, facts, rows, ref, notesById, lastSms) }
        }.start()
    }

    private fun inPeriod(t: Long): Boolean {
        val d = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        return when (dateFilter) {
            1 -> d == today
            2 -> d == today.minusDays(1)
            3 -> !d.isBefore(today.minusDays(6))
            4 -> !d.isBefore(today.minusDays(29))
            5 -> d == pickedDay
            else -> true
        }
    }

    private fun rebuild() { last?.let { build(it.who, it.facts, it.rows, it.ref, it.notesById, it.lastSms) } }

    private fun borderedCard(): LinearLayout = card().apply {
        background = round(col(R.color.card), 22f, col(R.color.line))
    }

    private fun actionPill(
        ic: Int,
        labelText: String,
        style: PillStyle = PillStyle.TONAL,
        onClick: () -> Unit
    ): LinearLayout {
        val fillColor = when (style) {
            PillStyle.PRIMARY -> col(R.color.emerald)
            PillStyle.TONAL -> col(R.color.tonal)
            PillStyle.OUTLINED -> 0x00000000
        }
        val fgColor = when (style) {
            PillStyle.PRIMARY -> 0xFFFFFFFF.toInt()
            PillStyle.TONAL, PillStyle.OUTLINED -> col(R.color.emerald)
        }
        val strokeColor = when (style) {
            PillStyle.PRIMARY -> 0
            PillStyle.TONAL, PillStyle.OUTLINED -> col(R.color.line)
        }
        val rippleColor = if (style == PillStyle.PRIMARY) 0x33FFFFFF else col(R.color.ripple)
        val bg = round(fillColor, 20f, strokeColor)
        val mask = round(0xFF000000.toInt(), 20f)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), bg, mask)
            setPadding(px(14), px(9), px(15), px(9))
            isClickable = true
            isFocusable = true
            addView(icon(ic, fgColor, 17))
            addView(text(labelText, 13.5f, fgColor, true).apply {
                setPaddingRelative(px(7), 0, 0, 0)
                maxLines = 1
            })
            setOnClickListener { onClick() }
        }
    }

    private fun build(
        who: Caller,
        facts: CallerFacts,
        allRows: List<Row>,
        ref: Pair<Long, String>?,
        notesById: Map<Long, String>,
        lastSms: Union.LastSms? = null
    ) {
        last = Loaded(who, facts, allRows, ref, notesById, lastSms)

        // Top app bar
        headerSlot.removeAllViews()
        val headActions = if (ref != null) listOf(
            R.drawable.ic_edit to { editContact(ref.first, ref.second) },
            R.drawable.ic_share to { exportCsv() },
            R.drawable.ic_delete to { deleteAll() }
        ) else listOf(
            R.drawable.ic_share to { exportCsv() },
            R.drawable.ic_delete to { deleteAll() }
        )
        headerSlot.addView(header(getString(R.string.call_details), true, headActions, large = false))

        val rows = allRows.filter { inPeriod(it.date) }
        topContainer.removeAllViews()

        // 1) Caller summary card
        val name = who.name
        val saved = name != null && who.saved
        val summaryCard = borderedCard()

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(px(8), px(4), px(8), px(4))
            if (ref != null) {
                setOnClickListener { openContact(ref.first, ref.second) }
                press(18f)
            }
        }
        val (av, iv, letter) = avatar(86)
        av.background = oval(avatarColor(name ?: number))
        letter.text = if (name != null) Norm.section(name).let { if (it == "#") "" else it } else ""
        Thumbs.load(this, who.photo, iv, letter)
        hero.addView(av, LinearLayout.LayoutParams(px(86), px(86)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        hero.addView(text(name ?: number, 22f, col(R.color.text), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(12), 0, px(4))
            setLineSpacing(px(4).toFloat(), 1f)
            if (Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = true
        }, LinearLayout.LayoutParams(-1, -2))
        summaryCard.addView(hero, LinearLayout.LayoutParams(-1, -2))

        val sub = listOfNotNull(
            if (name != null) number else null,
            Countries.of(number, Sahl.countryCode(this), rtl),
            if (name != null && !saved) getString(R.string.not_saved) else null
        ).joinToString("  ·  ")
        if (sub.isNotEmpty()) {
            summaryCard.addView(text(sub, 13.5f, col(R.color.sub)).apply {
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_LTR
                setPadding(px(10), px(2), px(10), px(4))
                setOnClickListener {
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("number", number))
                    toast(R.string.copied)
                }
            }.press(12f), LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }

        val totalTalk = rows.sumOf { it.duration }
        summaryCard.addView(text(getString(R.string.detail_facts, rows.size, dur(totalTalk)), 12.5f, col(R.color.emerald), true).apply {
            gravity = Gravity.CENTER
            background = round(col(R.color.tonal), 14f)
            setPadding(px(12), px(5), px(12), px(5))
        }, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = px(8)
        })

        // Compact horizontal action pills: Call, WhatsApp, Contact, Note, Export CSV (+ Message, Remind)
        val pillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(14), 0, px(2))
        }
        fun addActionPill(v: View) {
            pillsRow.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
        }
        addActionPill(actionPill(R.drawable.ic_call, getString(R.string.call), PillStyle.PRIMARY) {
            Dialer.call(this, number)
        })
        addActionPill(actionPill(R.drawable.ic_whatsapp, getString(R.string.whatsapp), PillStyle.TONAL) {
            whatsapp(number)
        })
        when {
            ref != null -> addActionPill(actionPill(R.drawable.ic_people, getString(R.string.contact_btn), PillStyle.TONAL) {
                openContact(ref.first, ref.second)
            })
            !saved -> addActionPill(actionPill(R.drawable.ic_person_add, getString(R.string.add_contact), PillStyle.TONAL) {
                addContact(name)
            })
            else -> addActionPill(actionPill(R.drawable.ic_copy, getString(R.string.copy), PillStyle.TONAL) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("number", number))
                toast(R.string.copied)
            })
        }
        addActionPill(actionPill(R.drawable.ic_note, getString(R.string.note), PillStyle.TONAL) {
            val target = rows.firstOrNull { it.duration > 0 } ?: rows.firstOrNull() ?: allRows.firstOrNull()
            editNote(
                date = target?.date ?: System.currentTimeMillis(),
                callLogId = target?.id,
                knownNote = target?.let { notesById[it.id] }
            )
        })
        addActionPill(actionPill(R.drawable.ic_share, if (rtl) "تصدير CSV" else "Export CSV", PillStyle.OUTLINED) {
            exportCsv()
        })
        addActionPill(actionPill(R.drawable.ic_chat, getString(R.string.message), PillStyle.OUTLINED) {
            go(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))))
        })
        addActionPill(actionPill(R.drawable.ic_bell, getString(R.string.remind_me), PillStyle.OUTLINED) {
            remind()
        })

        summaryCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(pillsRow)
        }, LinearLayout.LayoutParams(-1, -2))

        topContainer.addView(summaryCard, LinearLayout.LayoutParams(-1, -2))

        // 2) Last SMS context chip (when SahlMessages is installed and has history)
        if (lastSms != null) {
            val smsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = round(col(R.color.card), 16f, col(R.color.line))
                setPaddingRelative(px(14), px(10), px(14), px(10))
                setOnClickListener {
                    go(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))))
                }
            }.press(16f)
            smsRow.addView(icon(R.drawable.ic_chat, col(R.color.emerald), 18))
            val smsText = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(px(10), 0, px(6), 0)
            }
            val smsPrefix = if (lastSms.outgoing) (if (rtl) "آخر رسالة (صادرة)" else "Last SMS (Sent)")
                else (if (rtl) "آخر رسالة" else "Last SMS")
            smsText.addView(text(smsPrefix, 11.5f, col(R.color.emerald), true))
            smsText.addView(text(lastSms.body, 13.5f, col(R.color.text)).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            })
            smsRow.addView(smsText, LinearLayout.LayoutParams(0, -2, 1f))
            if (lastSms.dateMs > 0L) {
                smsRow.addView(text(time(lastSms.dateMs), 11.5f, col(R.color.sub)))
            }
            topContainer.addView(smsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        }

        // 3) Contact note card (if any)
        val contactNote = facts.note
        if (!contactNote.isNullOrBlank()) {
            val c = borderedCard()
            c.addView(label(getString(R.string.note)))
            c.addView(text(contactNote, 14.5f, col(R.color.text)))
            topContainer.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        }

        // 3) History section label + date-filter chips
        topContainer.addView(label(getString(R.string.call_history)).apply {
            setPaddingRelative(px(4), px(16), 0, px(6))
        })
        val dates = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(2), 0, px(6))
        }
        fun dchip(lbl: String, on: Boolean, go: () -> Unit) {
            dates.addView(text(lbl, 12.5f, if (on) 0xFFFFFFFF.toInt() else col(R.color.sub), on).apply {
                background = if (on) round(col(R.color.emerald), 16f, col(R.color.gold))
                else round(col(R.color.card), 16f, col(R.color.line))
                setPadding(px(13), px(7), px(13), px(7))
                setOnClickListener { go() }
            }.press(16f), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
        }
        fun pick(i: Int) { dateFilter = i; rebuild() }
        dchip(getString(R.string.any_time), dateFilter == 0) { pick(0) }
        dchip(getString(R.string.today_t), dateFilter == 1) { pick(1) }
        dchip(getString(R.string.yesterday_t), dateFilter == 2) { pick(2) }
        dchip(getString(R.string.last_7), dateFilter == 3) { pick(3) }
        dchip(getString(R.string.last_30), dateFilter == 4) { pick(4) }
        dchip(
            if (dateFilter == 5 && pickedDay != null) pickedDay!!.format(DateTimeFormatter.ofPattern("d MMM", loc()))
            else getString(R.string.pick_date),
            dateFilter == 5
        ) {
            val d = pickedDay ?: LocalDate.now()
            android.app.DatePickerDialog(
                this,
                { _, y, m, day -> pickedDay = LocalDate.of(y, m + 1, day); pick(5) },
                d.year, d.monthValue - 1, d.dayOfMonth
            ).show()
        }
        topContainer.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(dates)
        }, LinearLayout.LayoutParams(-1, -2))

        // 4) Precompute display rows for ViewHolder-backed ListView
        val displayRows = ArrayList<DisplayRow>(rows.size)
        var lastDay: LocalDate? = null
        for (r in rows) {
            val day = Instant.ofEpochMilli(r.date).atZone(ZoneId.systemDefault()).toLocalDate()
            val dayHdr = if (day != lastDay) { lastDay = day; dayLabel(day) } else null
            displayRows.add(DisplayRow(r, dayHdr, notesById[r.id]))
        }
        historyAdapter.submit(displayRows)

        // 5) Footer: empty/hint state + Block / Never block pill buttons
        footerContainer.removeAllViews()
        if (rows.isEmpty()) {
            val emptyCard = borderedCard()
            emptyCard.addView(text(getString(R.string.no_recents), 14f, col(R.color.sub)).apply {
                gravity = Gravity.CENTER
                setPadding(0, px(8), 0, px(8))
            })
            footerContainer.addView(emptyCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14) })
        } else {
            footerContainer.addView(text(getString(R.string.tap_to_note), 12.5f, col(R.color.sub)).apply {
                gravity = Gravity.CENTER
                setPadding(0, px(2), 0, px(14))
            })
        }

        val blockBtn = pillButton(getString(R.string.block), PillStyle.OUTLINED, danger = true) {
            toast(if (Guard.block(this@CallDetailActivity, number)) R.string.blocked_done else R.string.make_default)
        }
        footerContainer.addView(blockBtn, LinearLayout.LayoutParams(-1, -2))

        if (Guard.installed(this)) {
            val allowBtn = pillButton(getString(R.string.never_block), PillStyle.TONAL) {
                if (Guard.allow(this@CallDetailActivity, number)) toast(R.string.allowed_done)
            }
            footerContainer.addView(allowBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
        }

        if (intent.getBooleanExtra("addNote", false) && rows.isNotEmpty()) {
            intent.removeExtra("addNote")
            val requestedTs = intent.getLongExtra("callTimestamp", 0L)
            intent.removeExtra("callTimestamp")
            val target = if (requestedTs > 0L) {
                rows.minByOrNull { kotlin.math.abs(it.date - requestedTs) }
                    ?.takeIf { kotlin.math.abs(it.date - requestedTs) <= CallNotesCodec.MATCH_WINDOW_MS }
                    ?: rows.firstOrNull { it.duration > 0 } ?: rows.first()
            } else {
                rows.firstOrNull { it.duration > 0 } ?: rows.first()
            }
            editNote(target.date, target.id, notesById[target.id])
        }
    }

    private inner class HistoryAdapter : BaseAdapter() {
        private var items: List<DisplayRow> = emptyList()

        private inner class Holder(
            val root: LinearLayout,
            val dayTv: TextView,
            val rowCard: LinearLayout,
            val typeIcon: ImageView,
            val typeTv: TextView,
            val metaTv: TextView,
            val noteCard: LinearLayout,
            val noteTv: TextView
        ) {
            var boundId: Long = 0L
            var boundDate: Long = 0L
            var boundNote: String? = null
        }

        fun submit(newItems: List<DisplayRow>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): DisplayRow = items[position]
        override fun getItemId(position: Int): Long = items[position].row.id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder: Holder
            val view: View
            if (convertView == null) {
                val wrap = LinearLayout(this@CallDetailActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, px(3), 0, px(3))
                }
                val dayTv = text("", 12f, col(R.color.sub), true).apply {
                    setPaddingRelative(px(4), px(8), 0, px(4))
                }
                val rowCard = LinearLayout(this@CallDetailActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = round(col(R.color.card), 16f, col(R.color.line))
                    setPadding(px(14), px(11), px(14), px(11))
                }.press(16f)

                val line = LinearLayout(this@CallDetailActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val typeIcon = icon(R.drawable.ic_arrow_in, col(R.color.ok), 19)
                val typeTv = text("", 15f, col(R.color.text), true).apply {
                    setPaddingRelative(px(12), 0, px(8), 0)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val metaTv = text("", 13f, col(R.color.sub)).apply {
                    maxLines = 1
                }
                line.addView(typeIcon)
                line.addView(typeTv, LinearLayout.LayoutParams(0, -2, 1f))
                line.addView(metaTv)
                rowCard.addView(line, LinearLayout.LayoutParams(-1, -2))

                val noteCard = LinearLayout(this@CallDetailActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = round(col(R.color.note_card_bg), 12f, col(R.color.note_card_stroke))
                    setPaddingRelative(px(10), px(8), px(12), px(8))
                }.press(12f)
                val noteIcon = icon(R.drawable.ic_note, col(R.color.note_card_icon), 16)
                val noteTv = text("", 13.5f, col(R.color.note_card_text)).apply {
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setPaddingRelative(px(8), 0, px(8), 0)
                    setLineSpacing(px(2).toFloat(), 1f)
                    if (Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = true
                }
                val editIcon = icon(R.drawable.ic_edit, col(R.color.note_card_icon), 14).apply {
                    alpha = 0.85f
                }
                noteCard.addView(noteIcon)
                noteCard.addView(noteTv, LinearLayout.LayoutParams(0, -2, 1f))
                noteCard.addView(editIcon)
                rowCard.addView(noteCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })

                wrap.addView(dayTv, LinearLayout.LayoutParams(-1, -2))
                wrap.addView(rowCard, LinearLayout.LayoutParams(-1, -2))

                holder = Holder(wrap, dayTv, rowCard, typeIcon, typeTv, metaTv, noteCard, noteTv)
                rowCard.setOnClickListener { editNote(holder.boundDate, holder.boundId.takeIf { it > 0L }, holder.boundNote) }
                noteCard.setOnClickListener { editNote(holder.boundDate, holder.boundId.takeIf { it > 0L }, holder.boundNote) }
                wrap.tag = holder
                view = wrap
            } else {
                view = convertView
                holder = convertView.tag as Holder
            }

            val item = items[position]
            val r = item.row
            holder.boundId = r.id
            holder.boundDate = r.date
            holder.boundNote = item.note

            if (item.dayHeader != null) {
                holder.dayTv.text = item.dayHeader
                holder.dayTv.visibility = View.VISIBLE
            } else {
                holder.dayTv.visibility = View.GONE
            }

            val (ic, color, labelRes) = when (r.type) {
                CallLog.Calls.OUTGOING_TYPE -> if (r.duration == 0L) Triple(R.drawable.ic_arrow_out, col(R.color.gold), R.string.didnt_answer)
                else Triple(R.drawable.ic_arrow_out, col(R.color.emerald), R.string.outgoing)
                CallLog.Calls.MISSED_TYPE -> Triple(R.drawable.ic_call_missed, col(R.color.danger), R.string.missed)
                CallLog.Calls.REJECTED_TYPE -> Triple(R.drawable.ic_call_missed, col(R.color.danger), R.string.rejected)
                CallLog.Calls.BLOCKED_TYPE -> Triple(R.drawable.ic_block, col(R.color.sub), R.string.blocked)
                else -> Triple(R.drawable.ic_arrow_in, col(R.color.ok), R.string.incoming_t)
            }
            holder.typeIcon.setImageResource(ic)
            holder.typeIcon.imageTintList = ColorStateList.valueOf(color)
            holder.typeTv.text = getString(labelRes)
            holder.metaTv.text = listOf(time(r.date), if (r.duration > 0) dur(r.duration) else "")
                .filter { it.isNotEmpty() }
                .joinToString("  ·  ")

            if (!item.note.isNullOrBlank()) {
                holder.noteTv.text = item.note
                holder.noteCard.visibility = View.VISIBLE
            } else {
                holder.noteCard.visibility = View.GONE
            }
            return view
        }
    }

    /** Write or change the note for one call, pre-filling any existing note text. */
    private fun editNote(date: Long, callLogId: Long? = null, knownNote: String? = null) {
        val existing = knownNote?.takeIf { it.isNotBlank() }
            ?: CallNotes.get(this, number, date, callLogId, backfill = true)
            ?: ""
        sahlNoteDialog(getString(R.string.call_note), existing, onSave = { txt ->
            CallNotes.set(this, number, date, txt, callLogId = callLogId)
            load()
        })
    }

    private fun whatsapp(n: String) {
        val d = Norm.international(n, Sahl.countryCode(this))
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { packageInstalled(it) }
        if (pkg == null) { toast(R.string.no_whatsapp); return }
        go(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d")).setPackage(pkg))
    }

    private fun loc() = resources.configuration.locales[0]
    private fun dayLabel(d: LocalDate): String {
        val today = LocalDate.now()
        return when (d) {
            today -> getString(R.string.today_t)
            today.minusDays(1) -> getString(R.string.yesterday_t)
            else -> d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", loc()))
        }
    }
    private fun time(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm", loc()))
    private fun dur(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

    private fun remind() = sahlRemindSheet(number, Lookup.caller(this, number).name, last?.rows?.firstOrNull()?.date ?: 0L)

    private fun addContact(name: String? = null) {
        sahlSaveContactSheet(number, name)
    }

    private fun deleteAll() {
        sahlAlertDialog(
            title = getString(R.string.delete_entry),
            message = getString(R.string.delete_history_q),
            positiveText = getString(R.string.delete_entry),
            onPositive = {
                Thread {
                    val key = Norm.phoneKey(number)
                    val ids = ArrayList<Long>()
                    try {
                        val (sel, selArgs) = CallLogSql.suffixSelection(CallLog.Calls.NUMBER, number)
                        contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER), sel, selArgs, null)?.use {
                            while (it.moveToNext()) if (Norm.phoneKey(it.getString(1) ?: "") == key) ids.add(it.getLong(0))
                        }
                        for (chunk in CallLogSql.chunkIds(ids)) {
                            contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} IN (${chunk.joinToString(",")})", null)
                        }
                    } catch (e: Exception) { }
                    runOnUiThread { finish() }
                }.start()
            },
            negativeText = getString(R.string.cancel),
            danger = true
        )
    }

    private fun packageInstalled(p: String) = try { packageManager.getPackageInfo(p, 0); true } catch (e: Exception) { false }

    private fun openContact(id: Long, lookup: String) {
        if (packageInstalled("com.sahl.contacts")) {
            go(Intent("com.sahl.contacts.action.OPEN").setPackage("com.sahl.contacts").putExtra("id", id))
            return
        }
        go(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(id, lookup)))
    }

    private fun editContact(id: Long, lookup: String) {
        if (packageInstalled("com.sahl.contacts")) {
            go(Intent("com.sahl.contacts.action.EDIT").setPackage("com.sahl.contacts").putExtra("id", id))
            return
        }
        go(Intent(Intent.ACTION_EDIT, ContactsContract.Contacts.getLookupUri(id, lookup)))
    }

    private fun exportCsv() {
        val name = (last?.who?.name ?: number).replace(Regex("[^a-zA-Z0-9_-]"), "_")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "Calls-$name.csv"),
                41
            )
        } catch (e: Exception) { }
    }

    @Deprecated("Activity result")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req != 41 || res != RESULT_OK) return
        val rows = last?.rows ?: return
        val whoName = last?.who?.name ?: ""
        Thread {
            try {
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                    w.write("Date,Time,Name,Number,Type,DurationSec,Note\n")
                    val df = DateTimeFormatter.ofPattern("yyyy-MM-dd")
                    val tf = DateTimeFormatter.ofPattern("HH:mm:ss")
                    for (r in rows) {
                        val z = Instant.ofEpochMilli(r.date).atZone(ZoneId.systemDefault())
                        val t = when (r.type) {
                            CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                            CallLog.Calls.MISSED_TYPE -> "Missed"
                            CallLog.Calls.REJECTED_TYPE -> "Rejected"
                            CallLog.Calls.BLOCKED_TYPE -> "Blocked"
                            else -> "Incoming"
                        }
                        val note = (last?.notesById?.get(r.id) ?: CallNotes.get(this, number, r.date, r.id, backfill = false) ?: "").replace("\"", "\"\"")
                        w.write("${z.format(df)},${z.format(tf)},\"${whoName.replace("\"", "\"\"")}\",\"$number\",$t,${r.duration},\"$note\"\n")
                    }
                }
                runOnUiThread { Toast.makeText(this, getString(R.string.exported_csv, rows.size), Toast.LENGTH_SHORT).show() }
            } catch (e: Exception) { }
        }.start()
    }

    private fun go(i: Intent) { try { startActivity(i) } catch (e: Exception) { } }
}
