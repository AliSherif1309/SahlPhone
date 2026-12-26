package com.sahl.phone

import android.Manifest
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : SahlActivity() {
    private var tab = 0
    private lateinit var content: FrameLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var banner: LinearLayout
    private lateinit var callBar: LinearLayout
    private lateinit var updates: AppUpdates
    private val callListener: () -> Unit = { renderCallBar() }
    private var contacts: List<Entry> = emptyList()
    private var people: List<Person> = emptyList()
    private var groups: Map<String, Set<Long>> = emptyMap()
    private var members: Map<Long, Set<Long>> = emptyMap()
    private var bdayIds: Set<Long> = emptySet()
    private var hiddenLookups: Set<String> = emptySet()
    private var groupFilter: String? = null
    private var contactQuery = ""
    private var recents: List<Recent> = emptyList()
    private var typed = ""
    private var recentFilter = 0               // 0 all · 1 missed · 2 unreturned · 3 with notes · 4 unknown · 5 SIM1 · 6 SIM2 · 7 blocked
    private var recentQuery = ""
    private var dateFilter = 0                 // 0 any · 1 today · 2 yesterday · 3 last 7 days · 4 last 30 days · 5 picked day
    private var pickedDay: LocalDate? = null
    private var stopped: List<Guard.Stopped> = emptyList()
    private var renderedMissed = -1
    private var weekHasCalls = false
    private var weekExpanded = false
    private var refreshWeek: (() -> Unit)? = null
    private var refreshWeekVisibility: (() -> Unit)? = null
    private var refreshStopped: (() -> Unit)? = null
    private var refreshContacts: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recentsIo = Executors.newSingleThreadExecutor()
    private val contactsIo = Executors.newSingleThreadExecutor()
    private val recentsGen = AtomicInteger(0)
    private val topInsertionGuard = TopInsertionTapGuard(350L)
    private var callLogObserverRegistered = false
    private var unionReceiverRegistered = false
    private val unionReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: android.content.Context, intent: Intent) {
            if (intent.getStringExtra(Sahl.EXTRA_EVENT) == Sahl.EVENT_CONTACTS_CHANGED) {
                Lookup.clear()
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        load()
                    }
                }
            }
        }
    }
    private val callLogRefreshRunnable = Runnable {
        if (!isFinishing && !isDestroyed) loadRecentsTwoStage()
    }
    private val callLogObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            scheduleCallLogRefresh()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleCallLogRefresh()
        }
    }
    private val recentsStoreListener: () -> Unit = {
        mainHandler.post {
            if (!isFinishing && !isDestroyed) {
                applyRecentsList(RecentsStore.snapshot())
            }
        }
    }
    private var lastRenderedNotesVersion: Long = -1L
    private val callNotesListener: () -> Unit = {
        mainHandler.post {
            if (!isFinishing && !isDestroyed && tab == 1 && recentFilter != 7) {
                refreshRecents?.invoke(false)
            }
        }
    }

    private val perms = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG, Manifest.permission.READ_CONTACTS)

    private fun granted() = perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Updater.clean(this)
        updates = AppUpdates(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(col(R.color.bg)) }
        root.addView(header(getString(R.string.app_name), false, listOf(
            R.drawable.ic_tune to { startActivity(Intent(this, SettingsActivity::class.java)) }
        )))
        banner = card().apply { background = round(col(R.color.tonal), 22f); elevation = 0f; visibility = View.GONE }
        root.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(16), px(4), px(16), px(6)) })
        // "Return to call" bar while a call is going on
        callBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = round(col(R.color.ok), 22f); visibility = View.GONE
            setPadding(px(16), px(12), px(16), px(12)); elevation = 4f * dp
            setOnClickListener { SahlInCallService.openScreen(this@MainActivity) }
        }
        root.addView(callBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(16), px(4), px(16), px(6)) })
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        tabBar = LinearLayout(this).apply {
            setPadding(px(12), px(8), px(12), px(10)); setBackgroundColor(col(R.color.card)); elevation = 8f * dp
        }
        root.addView(tabBar)
        setContentView(root)
        // Edge-to-edge bottom seam fix: let tabBar absorb the navigation bar inset so card color fills cleanly.
        val tabPadL = tabBar.paddingLeft
        val tabPadT = tabBar.paddingTop
        val tabPadR = tabBar.paddingRight
        val tabPadB = tabBar.paddingBottom
        val rootPadL = root.paddingLeft
        val rootPadT = root.paddingTop
        val rootPadR = root.paddingRight
        root.setOnApplyWindowInsetsListener { v, insets ->
            val (il, it, ir, ib) = if (Build.VERSION.SDK_INT >= 30) {
                val ins = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() or
                        android.view.WindowInsets.Type.displayCutout() or
                        android.view.WindowInsets.Type.ime()
                )
                intArrayOf(ins.left, ins.top, ins.right, ins.bottom)
            } else {
                @Suppress("DEPRECATION")
                intArrayOf(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
            v.setPadding(rootPadL + il, rootPadT + it, rootPadR + ir, 0)
            tabBar.setPadding(tabPadL, tabPadT, tabPadR, tabPadB + ib)
            insets
        }
        root.requestApplyInsets()
        systemBars(col(R.color.bg), !night)
        window.navigationBarColor = col(R.color.card)
        registerUnionReceiver()

        handleIntent(intent)
        if (RecentsStore.snapshot().isEmpty()) {
            RecentsStore.seedIfEmpty(readCache())
        }
        recents = RecentsStore.snapshot()
        ContactLastCalledCache.mergeRecents(recents)
        renderTabs(); show()          // keypad appears at once — it needs no data
        // Draw first, then do the background chores
        root.post {
            WeeklySummary.schedule(this)
            SilatAlRahimScheduler.syncSchedule(this)
            PrayerSilence.refreshAsync(this)
            SahlPrayerStateClient.refreshAsync(this)
            if (!crashOpen && !granted()) askPermissions()
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent); if (::content.isInitialized) show() }

    /** tel: links and "Dial" from other apps open the keypad with the number. */
    private fun handleIntent(i: Intent?) {
        val d = i?.data
        if (d != null && d.scheme == "tel") { typed = d.schemeSpecificPart ?: ""; tab = 0 }
        if (i?.hasExtra("tab") == true) tab = i.getIntExtra("tab", 0)
    }

    override fun onResume() {
        super.onResume()
        updates.onResume()
        if (!crashOpen) updates.check(false)
        registerCallLogObserver()
        RecentsStore.listeners.add(recentsStoreListener)
        CallNotes.listeners.add(callNotesListener)
        val snap = RecentsStore.snapshot()
        if (snap.isNotEmpty()) recents = snap
        renderTabs(); renderCallBar()
        refreshWeekVisibility?.invoke()
        if (tab == 1 && recentFilter != 7 && lastRenderedNotesVersion != CallNotes.version) {
            refreshRecents?.invoke(false)
        }
        CallManager.listeners.add(callListener)
        content.post { renderBanner(); load() }
        // Opening the app on Recents clears the missed-call notice and badge
        if (tab == 1) markRecentsSeen()
    }

    override fun onPause() {
        super.onPause()
        updates.onPause()
        mainHandler.removeCallbacks(callLogRefreshRunnable)
        unregisterCallLogObserver()
        unregisterUnionReceiver()
        RecentsStore.listeners.remove(recentsStoreListener)
        CallNotes.listeners.remove(callNotesListener)
        CallManager.listeners.remove(callListener)
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(callLogRefreshRunnable)
        unregisterCallLogObserver()
        unregisterUnionReceiver()
        RecentsStore.listeners.remove(recentsStoreListener)
        CallNotes.listeners.remove(callNotesListener)
        recentsIo.shutdownNow()
        contactsIo.shutdownNow()
    }

    private fun scheduleCallLogRefresh() {
        mainHandler.removeCallbacks(callLogRefreshRunnable)
        mainHandler.postDelayed(callLogRefreshRunnable, 100L)
    }

    private fun registerCallLogObserver() {
        if (callLogObserverRegistered) return
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return
        try {
            contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, callLogObserver)
            callLogObserverRegistered = true
        } catch (_: Exception) { }
    }

    private fun unregisterCallLogObserver() {
        if (!callLogObserverRegistered) return
        try {
            contentResolver.unregisterContentObserver(callLogObserver)
        } catch (_: Exception) { }
        callLogObserverRegistered = false
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerUnionReceiver() {
        if (unionReceiverRegistered) return
        try {
            val filter = android.content.IntentFilter(Sahl.ACTION_EVENT)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(unionReceiver, filter, Sahl.PERMISSION, null, RECEIVER_EXPORTED)
            } else {
                registerReceiver(unionReceiver, filter, Sahl.PERMISSION, null)
            }
            unionReceiverRegistered = true
        } catch (_: Exception) { }
    }

    private fun unregisterUnionReceiver() {
        if (!unionReceiverRegistered) return
        try { unregisterReceiver(unionReceiver) } catch (_: Exception) { }
        unionReceiverRegistered = false
    }

    private fun renderCallBar() {
        val call = CallManager.primary()
        if (call == null) { callBar.visibility = View.GONE; return }
        callBar.removeAllViews(); callBar.visibility = View.VISIBLE
        callBar.addView(icon(R.drawable.ic_call, 0xFFFFFFFF.toInt(), 22))
        val n = call.number()
        callBar.addView(text(getString(R.string.return_to_call, Lookup.caller(this, n).name ?: call.displayName() ?: n.ifBlank { getString(R.string.private_number) }),
            15f, 0xFFFFFFFF.toInt(), true).apply { setPaddingRelative(px(12), 0, 0, 0); maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
        callBar.addView(icon(R.drawable.ic_back, 0xFFFFFFFF.toInt(), 20).apply { rotation = if (rtl) 0f else 180f })
    }

    private fun askPermissions() {
        val p = perms.toMutableList()
        if (Build.VERSION.SDK_INT >= 31) p.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r); registerCallLogObserver(); renderBanner(); load()
    }

    private fun requestDefault() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = getSystemService(RoleManager::class.java)
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), 5)
            } else {
                startActivityForResult(Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName), 5)
            }
        } catch (e: Exception) { }
    }

    @Deprecated("Activity result")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data); renderBanner(); if (!granted()) askPermissions()
    }

    private fun renderBanner() {
        banner.removeAllViews()
        val msg: Int; val btn: Int; val go: () -> Unit
        when {
            !Dialer.isDefault(this) -> { msg = R.string.make_default; btn = R.string.set_default; go = { requestDefault() } }
            !granted() -> { msg = R.string.need_permission; btn = R.string.allow; go = { askPermissions() } }
            Build.VERSION.SDK_INT >= 34 && !getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent() -> {
                msg = R.string.need_fullscreen; btn = R.string.allow
                go = { try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))) } catch (e: Exception) { } }
            }
            else -> { banner.visibility = View.GONE; return }
        }
        banner.visibility = View.VISIBLE
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(icon(R.drawable.ic_call, col(R.color.emerald), 22))
        row.addView(text(getString(msg), 14f).apply { setPadding(px(12), 0, px(8), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(pillButton(getString(btn), PillStyle.PRIMARY) { go() }.apply {
            setPadding(px(14), px(8), px(14), px(8))
        })
        banner.addView(row)
    }

    private fun markRecentsSeen() {
        val t = maxOf(System.currentTimeMillis(), recents.maxOfOrNull { it.date } ?: 0L)
        Sahl.prefs(this).edit().putLong("recents_seen_at", t).apply()
        Missed.clear(this)
        if (renderedMissed != 0) renderTabs()
    }

    private fun missedCount(list: List<Recent>): Int {
        val since = maxOf(System.currentTimeMillis() - 86_400_000L, Sahl.prefs(this).getLong("recents_seen_at", 0L))
        return list.count { it.type == CallLog.Calls.MISSED_TYPE && it.date > since }
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        val missed = missedCount(recents)
        renderedMissed = missed
        listOf(Triple(R.drawable.ic_dialpad, R.string.keypad, 0), Triple(R.drawable.ic_history, R.string.recents, missed),
            Triple(R.drawable.ic_people, R.string.contacts, 0)).forEachIndexed { i, (ic, label, badge) ->
            val on = i == tab
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setOnClickListener { if (tab != i) { tab = i; if (i == 1) markRecentsSeen(); renderTabs(); show() } }
            }
            val pillBox = FrameLayout(this).apply { background = if (on) round(col(R.color.tonal), 16f) else null }
            pillBox.addView(ImageView(this).apply {
                setImageResource(ic); imageTintList = ColorStateList.valueOf(if (on) col(R.color.emerald) else col(R.color.sub))
            }, FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER))
            if (badge > 0) pillBox.addView(text(badge.toString(), 10f, 0xFFFFFFFF.toInt(), true).apply {
                gravity = Gravity.CENTER; background = oval(col(R.color.danger))
            }, FrameLayout.LayoutParams(px(16), px(16), Gravity.TOP or Gravity.END))
            b.addView(pillBox, LinearLayout.LayoutParams(px(64), px(32)))
            b.addView(text(getString(label), 12f, if (on) col(R.color.emerald) else col(R.color.sub), on).apply {
                gravity = Gravity.CENTER; setPadding(0, px(4), 0, 0)
            })
            tabBar.addView(b.press(16f), LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    /** Recents are saved so the list shows instantly next time while it refreshes. */
    private fun saveCache(r: List<Recent>) {
        val a = org.json.JSONArray()
        for (x in r.take(80)) {
            val obj = org.json.JSONObject().put("n", x.number).put("nm", x.name ?: "").put("t", x.type).put("d", x.date)
                .put("du", x.duration).put("c", x.count)
            if (!x.accountId.isNullOrEmpty()) obj.put("a", x.accountId)
            if (x.subIds.isNotEmpty()) obj.put("s", org.json.JSONArray(x.subIds))
            if (x.numberType != 0) obj.put("nt", x.numberType)
            if (!x.photoUri.isNullOrEmpty()) obj.put("p", x.photoUri)
            a.put(obj)
        }
        Sahl.prefs(this).edit().putString("recents_cache", a.toString()).apply()
    }

    private fun readCache(): List<Recent> = try {
        val a = org.json.JSONArray(Sahl.prefs(this).getString("recents_cache", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { obj ->
            val subs = obj.optJSONArray("s")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optString(i, "").ifEmpty { null } }
            } ?: emptyList()
            Recent(
                ids = emptyList(),
                number = obj.getString("n"),
                name = obj.getString("nm").ifEmpty { null },
                type = obj.getInt("t"),
                date = obj.getLong("d"),
                duration = obj.getLong("du"),
                count = obj.getInt("c"),
                accountId = obj.optString("a", "").ifEmpty { null },
                subIds = subs,
                numberType = obj.optInt("nt", 0),
                photoUri = obj.optString("p", "").ifEmpty { null }
            )
        }
    } catch (e: Exception) { emptyList() }

    private fun sameRecents(a: List<Recent>, b: List<Recent>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            val x = a[i]; val y = b[i]
            if (x.number != y.number || x.name != y.name || x.type != y.type ||
                x.date != y.date || x.duration != y.duration || x.count != y.count ||
                x.photoUri != y.photoUri || x.optimistic != y.optimistic) return false
        }
        return true
    }

    private fun applyRecentsList(r: List<Recent>, forceEnrichRefresh: Boolean = false) {
        val changed = r != recents
        val visualChange = !sameRecents(r, recents) || forceEnrichRefresh
        recents = r
        val lastCalledUpdated = ContactLastCalledCache.mergeRecents(r)
        if (missedCount(r) != renderedMissed) renderTabs()
        if (tab == 1 && recentFilter != 7) {
            if (refreshRecents != null) {
                if (changed || forceEnrichRefresh) refreshRecents?.invoke(false)
            } else {
                show()
            }
        }
        if (tab == 2 && lastCalledUpdated) {
            refreshContacts?.invoke()
        }
        if (visualChange) {
            WeeklySummary.invalidate()
            refreshWeek?.invoke()
        }
    }

    private fun load() {
        if (!granted()) { show(); return }
        if (recents.isEmpty()) {
            val cached = RecentsStore.seedIfEmpty(readCache())
            if (cached.isNotEmpty()) {
                recents = cached
                ContactLastCalledCache.mergeRecents(cached)
                renderTabs()
                if (tab == 0) refreshPad()
                if (tab == 1 && recentFilter != 7) {
                    if (refreshRecents != null) refreshRecents?.invoke(false) else show()
                }
            }
        }
        loadRecentsTwoStage()
        loadSecondaryData()
    }

    private fun loadRecentsTwoStage() {
        if (!granted()) return
        val gen = recentsGen.incrementAndGet()
        val app = applicationContext
        recentsIo.execute {
            val fast = try {
                Data.recents(app, limit = RecentsStore.FAST_RAW_LIMIT, rawRowLimit = RecentsStore.FAST_RAW_LIMIT)
            } catch (_: Exception) { emptyList() }
            if (recentsGen.get() != gen) return@execute
            val mergedFast = RecentsStore.reconcileWithCallLog(fast, isFullSnapshot = false)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && recentsGen.get() == gen) {
                    applyRecentsList(mergedFast)
                }
            }

            val full = try {
                Data.recents(app, limit = RecentsStore.FULL_GROUPED_LIMIT, rawRowLimit = null)
            } catch (_: Exception) { emptyList() }
            if (recentsGen.get() != gen) return@execute
            val mergedFull = RecentsStore.reconcileWithCallLog(full, isFullSnapshot = true)
            CallNotes.resolveForRecents(app, mergedFull, backfillSingle = true)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && recentsGen.get() == gen) {
                    applyRecentsList(mergedFull)
                }
            }
            saveCache(mergedFull)

            val lastCalledChanged = ContactLastCalledCache.refresh(app)
            if (lastCalledChanged && recentsGen.get() == gen) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && recentsGen.get() == gen && tab == 2) {
                        refreshContacts?.invoke()
                    }
                }
            }

            val enriched = try { Lookup.batchEnrich(app, mergedFull) } catch (_: Exception) { false }
            if (enriched && recentsGen.get() == gen) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && recentsGen.get() == gen) {
                        if (tab == 0) refreshPad()
                        if (tab == 1 && recentFilter != 7) refreshRecents?.invoke(false)
                    }
                }
            }
        }
    }

    private fun loadSecondaryData() {
        val app = applicationContext
        contactsIo.execute {
            val c = try { Data.contacts(app) } catch (e: Exception) { emptyList() }
            val ppl = try { Data.people(app) } catch (e: Exception) { emptyList() }
            val grp = try { Data.groups(app) } catch (e: Exception) { emptyMap() }
            val mem = try { Data.members(app) } catch (e: Exception) { emptyMap() }
            val bd = try { Data.birthdaysThisMonth(app) } catch (e: Exception) { emptySet() }
            val hid = Data.hiddenLookups(app)
            val g = Guard.log(app, 100)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val peopleChanged = ppl != people || grp != groups || mem != members || bd != bdayIds || hid != hiddenLookups
                val stoppedChanged = g != stopped
                contacts = c; people = ppl; groups = grp; members = mem; bdayIds = bd; hiddenLookups = hid; stopped = g
                if (groupFilter != null && !groupFilter!!.startsWith("*") && !groups.containsKey(groupFilter)) groupFilter = null
                when {
                    tab == 0 -> refreshPad()
                    tab == 2 && peopleChanged -> show()
                    tab == 1 && recentFilter == 7 && stoppedChanged -> refreshStopped?.invoke() ?: show()
                }   // never rebuild the keypad
                MissedWidget.refresh(this)
            }
        }
    }

    private fun show() {
        topInsertionGuard.reset()
        refreshRecents = null
        refreshWeek = null
        refreshWeekVisibility = null
        refreshStopped = null
        refreshContacts = null
        content.removeAllViews()
        when (tab) { 0 -> keypad(); 1 -> recentsView(); else -> contactsView() }
    }

    private fun call(n: String, forceAskSim: Boolean = false, onPlaced: () -> Unit = {}) {
        if (n.isNotBlank()) Dialer.call(this, n, forceAskSim = forceAskSim, onPlaced = onPlaced)
    }
    private fun sms(n: String) = go(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(n))))

    private fun addContactWithNumber(number: String, name: String? = null) {
        sahlSaveContactSheet(number, name)
    }

    // ---------- Keypad ----------
    private fun keypad() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val matches = ListView(this).apply { divider = null; selector = android.graphics.drawable.ColorDrawable(0) }
        val padAdapter = PadMatchAdapter()
        matches.adapter = padAdapter
        box.addView(matches, LinearLayout.LayoutParams(-1, 0, 1f))
        val numTv = text(typed, 32f, col(R.color.text)).apply {
            gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_LTR; maxLines = 1; setPadding(px(16), px(2), px(16), 0)
            setOnLongClickListener {
                val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
                if (!clip.isNullOrBlank()) { typed = clip.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }; refreshPad() }
                true
            }
        }
        val hint = text("", 13f, col(R.color.sub)).apply { gravity = Gravity.CENTER; setPadding(px(12), px(2), px(12), px(4)) }
        var exactRecentName: String? = null
        val addBtn = iconButton(R.drawable.ic_person_add, col(R.color.tonal), col(R.color.emerald), 52, 22) {
            if (typed.isNotBlank()) addContactWithNumber(typed, exactRecentName)
        }.apply { visibility = View.INVISIBLE }
        padRefresh = {
            numTv.text = typed
            val q = Norm.digits(typed)
            val savedMatches = if (q.isEmpty()) emptyList() else contacts.filter { e ->
                e.digits.contains(q) || e.t9.split(' ').any { w -> w.startsWith(q) } || e.t9.replace(" ", "").startsWith(q)
            }.take(30)
            val recentMatches = if (q.isEmpty()) emptyList() else {
                val savedKeys = contacts.map { Norm.phoneKey(it.number) }.toHashSet()
                val seenRecent = HashSet<String>()
                recents.filter { r ->
                    if (r.number.isBlank()) return@filter false
                    val k = Norm.phoneKey(r.number)
                    k !in savedKeys && Norm.digits(r.number).contains(q) && seenRecent.add(k)
                }.take(10)
            }
            padAdapter.update(savedMatches, recentMatches)
            val exact = savedMatches.firstOrNull { Norm.phoneKey(it.number) == Norm.phoneKey(typed) && q.length >= 7 }
            val exactRecents = if (exact == null && q.length >= 7) {
                recents.filter { it.number.isNotBlank() && Norm.phoneKey(it.number) == Norm.phoneKey(typed) }
            } else emptyList()
            exactRecentName = exactRecents.firstNotNullOfOrNull { Lookup.caller(this, it.number).name ?: it.name }
            addBtn.visibility = if (typed.isNotBlank() && exact == null) View.VISIBLE else View.INVISIBLE
            when {
                exact != null -> {
                    val simBadge = try {
                        val tm = getSystemService(TelecomManager::class.java)
                        SimMemory.badge(this, typed, tm.callCapablePhoneAccounts)
                    } catch (_: SecurityException) { null } catch (e: Exception) { null }
                    hint.text = listOfNotNull(exact.name, simBadge).joinToString("  ·  ")
                    hint.setTextColor(col(R.color.sub))
                    hint.setOnClickListener(null); hint.isClickable = false
                }
                exactRecents.isNotEmpty() -> {
                    val total = exactRecents.sumOf { it.count }
                    val latest = exactRecents.maxOf { it.date }
                    hint.text = if (total == 1) getString(R.string.one_call_fact, dayLabel(latest))
                        else getString(R.string.call_facts, total, dayLabel(latest))
                    hint.setTextColor(col(R.color.emerald))
                    hint.setOnClickListener { startActivity(Intent(this, CallDetailActivity::class.java).putExtra("number", typed)) }
                }
                else -> {
                    hint.text = if (typed.isNotBlank()) Countries.of(typed, Sahl.countryCode(this), rtl) ?: "" else ""
                    hint.setTextColor(col(R.color.sub))
                    hint.setOnClickListener(null); hint.isClickable = false
                }
            }
        }
        box.addView(numTv); box.addView(hint)
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.CENTER_HORIZONTAL }
        val letters = if (rtl) mapOf(
            '1' to "بريد",
            '2' to "ABC · ابتث",
            '3' to "DEF · جحخ",
            '4' to "GHI · دذرز",
            '5' to "JKL · سشصض",
            '6' to "MNO · طظعغ",
            '7' to "PQRS · فـقـكـل",
            '8' to "TUV · منه",
            '9' to "WXYZ · وي",
            '0' to "+"
        ) else mapOf(
            '1' to "VM",
            '2' to "ABC", '3' to "DEF", '4' to "GHI", '5' to "JKL",
            '6' to "MNO", '7' to "PQRS", '8' to "TUV", '9' to "WXYZ", '0' to "+"
        )
        for (row in listOf("123", "456", "789", "*0#")) {
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER }
            for (ch in row) {
                val k = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = oval(col(R.color.tonal))
                    setOnClickListener { typed += ch; performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); refreshPad() }
                    if (ch == '0') setOnLongClickListener { typed += "+"; refreshPad(); true }
                    if (ch == '1') setOnLongClickListener {
                        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        dialVoicemail()
                        true
                    }
                    if (ch in '2'..'9') setOnLongClickListener {
                        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        val slot = SpeedDial.get(this@MainActivity, ch)
                        if (slot != null) {
                            call(slot.first)
                        } else {
                            if (contacts.isEmpty()) toast(R.string.no_contacts)
                            else sahlChoiceSheet(
                                getString(R.string.assign_speed_dial, ch.toString()),
                                contacts.map { "${it.name} · ${it.number}" }
                            ) { idx ->
                                SpeedDial.set(this@MainActivity, ch, contacts[idx].number, contacts[idx].name)
                                toast(R.string.save)
                            }
                        }
                        true
                    }
                }.press(circle = true)
                k.addView(text(ch.toString(), 26f, col(R.color.text)).apply { gravity = Gravity.CENTER })
                k.addView(text(letters[ch] ?: " ", if (rtl && ch in '2'..'9') 7.5f else 9f, col(R.color.sub)).apply {
                    gravity = Gravity.CENTER
                    letterSpacing = if (rtl) 0f else 0.15f
                    maxLines = 1
                })
                r.addView(k, LinearLayout.LayoutParams(px(64), px(64)).apply { setMargins(px(12), px(4), px(12), px(4)) })
            }
            pad.addView(r)
        }
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(24), px(6), px(24), px(10)); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val left = LinearLayout(this).apply { gravity = Gravity.CENTER }
        left.addView(addBtn)
        actions.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(iconButton(R.drawable.ic_call, col(R.color.ok), 0xFFFFFFFF.toInt(), 64, 28) {
            if (typed.isEmpty()) { typed = recents.firstOrNull { r -> r.type == CallLog.Calls.OUTGOING_TYPE }?.number ?: ""; refreshPad() }
            else call(typed) { typed = ""; refreshPad() }
        }.apply {
            elevation = 4f * dp
            setOnLongClickListener {
                if (typed.isNotBlank()) { call(typed, forceAskSim = true) { typed = ""; refreshPad() }; true } else false
            }
        })
        val back = LinearLayout(this).apply { gravity = Gravity.CENTER }
        back.addView(iconButton(R.drawable.ic_backspace, 0, col(R.color.sub), 52, 22) { typed = typed.dropLast(1); refreshPad() }.apply {
            setOnLongClickListener { typed = ""; refreshPad(); true }
        })
        actions.addView(back, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(pad); box.addView(actions)
        content.addView(box)
        refreshPad()
    }

    private fun dialVoicemail() {
        val vm = try {
            getSystemService(android.telephony.TelephonyManager::class.java)?.voiceMailNumber
        } catch (_: SecurityException) { null }
        if (!vm.isNullOrBlank()) {
            call(vm)
        } else {
            go(Intent("com.android.phone.CallFeaturesSetting.ADD_VOICEMAIL"))
        }
    }

    private var padRefresh: () -> Unit = {}
    private fun refreshPad() = padRefresh()

    // ---------- Recents ----------
    private fun recentsView() {
        markRecentsSeen()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val (search, searchEt) = searchBox(getString(R.string.search_history)) { q ->
            recentQuery = q
            refreshRecents?.invoke(false)
        }
        searchEt.setPadding(px(10), px(10), px(10), px(10))
        if (recentQuery.isNotEmpty()) searchEt.setText(recentQuery)
        box.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(16), px(2), px(16), px(6)) })

        val chips = LinearLayout(this).apply { setPadding(px(16), 0, px(6), px(6)); gravity = Gravity.CENTER_VERTICAL }
        val filterSpecs = mutableListOf(
            0 to getString(R.string.all),
            1 to getString(R.string.missed),
            2 to getString(R.string.unreturned),
            3 to getString(R.string.with_notes),
            4 to getString(R.string.unknown)
        )
        if (SimMatcher.fromContext(this).hasDualSim()) {
            filterSpecs.add(5 to getString(R.string.sim_n, 1))
            filterSpecs.add(6 to getString(R.string.sim_n, 2))
        }
        if (Guard.installed(this)) filterSpecs.add(7 to getString(R.string.stopped))

        val filterChips = ArrayList<Pair<Int, TextView>>()
        lateinit var dateChip: TextView
        lateinit var calendarBtn: FrameLayout
        lateinit var applyFilter: () -> Unit
        lateinit var openCalendarSheet: (LocalDate?) -> Unit

        for ((id, lbl) in filterSpecs) {
            val tv = text(lbl, 13f, col(R.color.text), false).apply {
                setPadding(px(14), px(7), px(14), px(7))
                setOnClickListener {
                    if (recentFilter != id) {
                        recentFilter = id
                        applyFilter()
                    }
                }
            }.press(18f)
            filterChips.add(id to tv)
            chips.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(6) })
        }

        fun dateChipLabel(): String = when (dateFilter) {
            1 -> getString(R.string.today_t)
            2 -> getString(R.string.yesterday_t)
            3 -> getString(R.string.last_7)
            4 -> getString(R.string.last_30)
            5 -> pickedDay?.format(DateTimeFormatter.ofPattern("d MMM", resources.configuration.locales[0])) ?: getString(R.string.pick_date)
            else -> getString(R.string.any_time)
        }

        dateChip = text("", 12.5f, col(R.color.sub), false).apply {
            setPadding(px(13), px(7), px(13), px(7))
            setOnClickListener {
                val options = listOf(
                    getString(R.string.any_time),
                    getString(R.string.today_t),
                    getString(R.string.yesterday_t),
                    getString(R.string.last_7),
                    getString(R.string.last_30),
                    getString(R.string.pick_date)
                )
                sahlChoiceSheet(getString(R.string.pick_date), options, dateFilter) { picked ->
                    if (picked == 5) {
                        openCalendarSheet(pickedDay)
                    } else {
                        if (picked == 0) pickedDay = null
                        dateFilter = picked
                        applyFilter()
                    }
                }
            }
        }.press(18f)
        chips.addView(dateChip, LinearLayout.LayoutParams(-2, -2))

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filterRow.addView(
            HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        calendarBtn = iconButton(R.drawable.ic_calendar, col(R.color.tonal), col(R.color.emerald), 36, 18) {
            openCalendarSheet(pickedDay)
        }.apply {
            contentDescription = getString(R.string.recents_calendar)
        }
        filterRow.addView(calendarBtn, LinearLayout.LayoutParams(px(36), px(36)).apply {
            marginStart = px(4)
            marginEnd = px(16)
            bottomMargin = px(6)
        })
        box.addView(filterRow, LinearLayout.LayoutParams(-1, -2))

        val recentsArea = FrameLayout(this)
        val lv = ListView(this).apply {
            divider = null; selector = android.graphics.drawable.ColorDrawable(0)
            clipToPadding = false; setPadding(0, 0, 0, px(12))
        }
        val week = weekCard()
        lv.addHeaderView(FrameLayout(this).apply { addView(week, FrameLayout.LayoutParams(-1, -2)) }, null, false)

        var stickyBoundDay: LocalDate? = null
        val (stickyPill, stickyGregTv, stickyHijriTv) = buildDayPillView {
            openCalendarSheet(stickyBoundDay)
        }
        stickyPill.elevation = 4f * dp
        val stickyWrap = FrameLayout(this).apply {
            setPadding(px(16), px(6), px(16), px(4))
            visibility = View.GONE
            addView(stickyPill, FrameLayout.LayoutParams(-1, -2))
        }

        val initialPair = filteredRecentsWithNotes()
        val adapter = RecentsAdapter(initialPair.first, initialPair.second) { day ->
            openCalendarSheet(day)
        }
        lastRenderedNotesVersion = CallNotes.version
        lv.adapter = adapter
        recentsArea.addView(lv, FrameLayout.LayoutParams(-1, -1))
        recentsArea.addView(stickyWrap, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        fun updateStickyDayHeader() {
            val list = adapter.list
            if (list.isEmpty() || lv.visibility != View.VISIBLE || lv.childCount == 0) {
                stickyWrap.visibility = View.GONE
                return
            }
            val headerCount = lv.headerViewsCount
            val firstPos = lv.firstVisiblePosition
            var topAdapterIdx = -1
            var topChild: View? = null
            for (i in 0 until lv.childCount) {
                val idx = (firstPos + i) - headerCount
                if (idx in list.indices) {
                    val c = lv.getChildAt(i)
                    if (c != null && c.bottom > 0) {
                        topAdapterIdx = idx
                        topChild = c
                        break
                    }
                }
            }
            if (topAdapterIdx !in list.indices || topChild == null) {
                stickyWrap.visibility = View.GONE
                return
            }
            val posInfo = RecentsDayGrouper.groupPosition(list, topAdapterIdx)
            if (posInfo.isFirstInDay && topChild.top >= 0) {
                stickyWrap.visibility = View.GONE
                return
            }
            stickyBoundDay = posInfo.day
            bindDayPill(stickyGregTv, stickyHijriTv, posInfo.day)
            stickyWrap.visibility = View.VISIBLE

            val stickyH = stickyWrap.height
            var nextHeaderTop = Int.MAX_VALUE
            if (stickyH > 0) {
                for (i in 0 until lv.childCount) {
                    val idx = (firstPos + i) - headerCount
                    if (idx in list.indices && idx > topAdapterIdx) {
                        if (RecentsDayGrouper.groupPosition(list, idx).isFirstInDay) {
                            nextHeaderTop = lv.getChildAt(i)?.top ?: Int.MAX_VALUE
                            break
                        }
                    }
                }
            }
            stickyWrap.translationY = if (nextHeaderTop < stickyH) (nextHeaderTop - stickyH).toFloat() else 0f
        }

        lv.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                updateStickyDayHeader()
            }
        })

        val emptyTitle = text("", 15f, col(R.color.sub)).apply {
            gravity = Gravity.CENTER
            setPadding(px(24), px(12), px(24), 0)
        }
        val showAllBtn = text(getString(R.string.show_all), 13.5f, col(R.color.emerald), true).apply {
            background = round(col(R.color.tonal), 18f, col(R.color.line))
            setPadding(px(18), px(8), px(18), px(8))
            visibility = View.GONE
            setOnClickListener {
                recentFilter = 0
                dateFilter = 0
                pickedDay = null
                if (recentQuery.isNotEmpty()) {
                    recentQuery = ""
                    searchEt.setText("")
                }
                applyFilter()
            }
        }.press(18f)
        val emptyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            addView(icon(R.drawable.ic_history, col(R.color.line), 56))
            addView(emptyTitle)
            addView(showAllBtn, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(14) })
        }
        recentsArea.addView(emptyBox, FrameLayout.LayoutParams(-1, -1))
        box.addView(recentsArea, LinearLayout.LayoutParams(-1, 0, 1f))

        val stoppedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        box.addView(stoppedBox, LinearLayout.LayoutParams(-1, 0, 1f))
        refreshStopped = {
            stoppedBox.removeAllViews()
            stoppedView(stoppedBox)
        }

        fun updateWeekVisibility() {
            week.visibility = if (
                RecentsSummaryBarPolicy.shouldShowSummaryBar(
                    enabled = RecentsSummaryBarPolicy.isEnabled(this),
                    recentFilter = recentFilter,
                    dateFilter = dateFilter,
                    recentQuery = recentQuery,
                    weekHasCalls = weekHasCalls
                )
            ) View.VISIBLE else View.GONE
        }
        refreshWeekVisibility = {
            if (RecentsSummaryBarPolicy.isEnabled(this) && WeeklySummary.peek() == null) {
                refreshWeek?.invoke()
            } else {
                updateWeekVisibility()
            }
        }

        refreshRecents = { force ->
            val prev = adapter.list
            val prevNotes = adapter.notes
            val notesVersion = CallNotes.version
            val (next, nextNotes) = filteredRecentsWithNotes()
            val headerCount = lv.headerViewsCount
            val firstPos = lv.firstVisiblePosition
            val firstTop = lv.getChildAt(0)?.top ?: 0
            val wasAtTop = firstPos <= headerCount && (firstPos < headerCount || firstTop >= -px(4))
            val listVisible = tab == 1 && recentFilter != 7 && lv.visibility == View.VISIBLE
            val shift = if (force) {
                TopInsertionTapGuard.TopInsertionResult(false, 0)
            } else {
                topInsertionGuard.onListUpdated(prev, next, listVisible, SystemClock.uptimeMillis())
            }
            val notesChanged = lastRenderedNotesVersion != notesVersion || nextNotes != prevNotes
            val visualChange = force || !sameRecents(next, prev) || notesChanged
            adapter.list = next
            adapter.notes = nextNotes
            lastRenderedNotesVersion = notesVersion
            if (visualChange) adapter.notifyDataSetChanged()
            val isEmpty = next.isEmpty()
            lv.visibility = if (isEmpty) View.GONE else View.VISIBLE
            emptyBox.visibility = if (isEmpty) View.VISIBLE else View.GONE
            if (isEmpty) {
                stickyWrap.visibility = View.GONE
                val hasActiveFilter = recentFilter != 0 || dateFilter != 0 || recentQuery.isNotBlank()
                emptyTitle.text = when {
                    recentQuery.isNotBlank() || dateFilter != 0 -> getString(R.string.no_matching_calls)
                    recentFilter == 5 -> getString(R.string.no_calls_sim, 1)
                    recentFilter == 6 -> getString(R.string.no_calls_sim, 2)
                    recentFilter != 0 -> getString(R.string.no_matching_calls)
                    else -> getString(R.string.no_recents)
                }
                showAllBtn.visibility = if (hasActiveFilter) View.VISIBLE else View.GONE
            } else if (force) {
                lv.setSelection(0)
            } else if (shift.topInserted) {
                if (wasAtTop) {
                    lv.setSelection(0)
                } else if (shift.insertedCount > 0) {
                    lv.setSelectionFromTop(firstPos + shift.insertedCount, firstTop)
                }
            }
            updateWeekVisibility()
            lv.post { updateStickyDayHeader() }
        }

        applyFilter = {
            topInsertionGuard.reset()
            for ((id, tv) in filterChips) {
                val on = recentFilter == id
                tv.background = round(if (on) col(R.color.emerald) else col(R.color.tonal), 18f)
                tv.setTextColor(if (on) 0xFFFFFFFF.toInt() else col(R.color.text))
                tv.typeface = android.graphics.Typeface.create(font, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
            val dateOn = dateFilter != 0
            dateChip.text = "${dateChipLabel()} ▾"
            dateChip.background = if (dateOn) round(col(R.color.tonal), 18f, col(R.color.gold)) else round(0, 18f, col(R.color.line))
            dateChip.setTextColor(if (dateOn) col(R.color.emerald) else col(R.color.sub))
            dateChip.typeface = android.graphics.Typeface.create(font, if (dateOn) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

            val calOn = dateFilter == 5
            calendarBtn.background = round(
                if (calOn) col(R.color.emerald) else col(R.color.tonal),
                18f,
                if (dateOn && !calOn) col(R.color.gold) else 0
            )
            (calendarBtn.getChildAt(0) as? ImageView)?.imageTintList = ColorStateList.valueOf(
                if (calOn) 0xFFFFFFFF.toInt() else col(R.color.emerald)
            )

            val isStopped = recentFilter == 7
            search.visibility = if (isStopped) View.GONE else View.VISIBLE
            dateChip.visibility = if (isStopped) View.GONE else View.VISIBLE
            calendarBtn.visibility = if (isStopped) View.GONE else View.VISIBLE
            recentsArea.visibility = if (isStopped) View.GONE else View.VISIBLE
            stoppedBox.visibility = if (isStopped) View.VISIBLE else View.GONE
            if (isStopped) {
                stickyWrap.visibility = View.GONE
                refreshStopped?.invoke()
            } else {
                refreshRecents?.invoke(true)
            }
        }

        openCalendarSheet = { initialDay ->
            showRecentsCalendarSheet(
                initialDay = initialDay,
                onJumpToDay = { targetDay ->
                    var idx = RecentsDayGrouper.findFirstIndexForDay(adapter.list, targetDay)
                    if (idx < 0 && dateFilter != 0) {
                        dateFilter = 0
                        pickedDay = null
                        applyFilter()
                        idx = RecentsDayGrouper.findFirstIndexForDay(adapter.list, targetDay)
                    }
                    if (idx >= 0) {
                        lv.post {
                            lv.setSelectionFromTop(lv.headerViewsCount + idx, 0)
                            lv.post { updateStickyDayHeader() }
                        }
                    }
                },
                onFilterDay = { targetDay ->
                    pickedDay = targetDay
                    dateFilter = 5
                    applyFilter()
                },
                onClearFilter = {
                    dateFilter = 0
                    pickedDay = null
                    applyFilter()
                }
            )
        }

        content.addView(box)
        applyFilter()
    }

    private var refreshRecents: ((Boolean) -> Unit)? = null

    /** Recents filtered by chip and by search, paired with their strictly per-call resolved note previews. */
    private fun filteredRecentsWithNotes(): Pair<List<Recent>, List<String?>> {
        val today = LocalDate.now()
        val resolvedByIndex = CallNotes.resolveForRecents(this, recents, backfillSingle = false)
        val paired = ArrayList<Pair<Recent, String?>>(recents.size)
        for (i in recents.indices) {
            paired.add(recents[i] to resolvedByIndex[i]?.text)
        }
        val simMatcher = if (recentFilter == 5 || recentFilter == 6) SimMatcher.fromContext(this) else null
        val unreturnedKeys = if (recentFilter == 2) {
            val latestOut = HashMap<String, Long>()
            for (r in recents) if (r.type == CallLog.Calls.OUTGOING_TYPE && r.number.isNotBlank()) {
                val k = Norm.phoneKey(r.number)
                latestOut[k] = maxOf(latestOut[k] ?: 0L, r.date)
            }
            recents.filter {
                (it.type == CallLog.Calls.MISSED_TYPE || it.type == CallLog.Calls.REJECTED_TYPE) &&
                    it.number.isNotBlank() && it.date > (latestOut[Norm.phoneKey(it.number)] ?: 0L)
            }.map { Norm.phoneKey(it.number) }.toSet()
        } else emptySet()

        val base = paired.filter { (r, noteText) ->
            when (recentFilter) {
                1 -> r.type == CallLog.Calls.MISSED_TYPE || r.type == CallLog.Calls.REJECTED_TYPE
                2 -> (r.type == CallLog.Calls.MISSED_TYPE || r.type == CallLog.Calls.REJECTED_TYPE) &&
                    r.number.isNotBlank() && Norm.phoneKey(r.number) in unreturnedKeys
                3 -> !noteText.isNullOrBlank()
                4 -> r.number.isNotBlank() && (Lookup.cachedCaller(r.number)?.let { !it.saved } ?: r.name.isNullOrBlank())
                5 -> simMatcher?.matchesSlot(0, r.accountId, r.subIds) == true
                6 -> simMatcher?.matchesSlot(1, r.accountId, r.subIds) == true
                else -> true
            }
        }.filter { (r, _) ->
            val d = dayOf(r.date)
            when (dateFilter) {
                1 -> d == today
                2 -> d == today.minusDays(1)
                3 -> !d.isBefore(today.minusDays(6))
                4 -> !d.isBefore(today.minusDays(29))
                5 -> d == pickedDay
                else -> true
            }
        }
        val q = recentQuery.trim()
        val finalPairs = if (q.isEmpty()) {
            base
        } else {
            val normQ = Norm.text(q).trim()
            val words = normQ.split(' ').filter { it.isNotBlank() }
            val dq = Norm.digits(q)
            base.filter { (r, noteText) ->
                val name = Norm.text(Lookup.cachedCaller(r.number)?.name ?: r.name ?: "")
                val noteMatch = normQ.length >= 2 && !noteText.isNullOrBlank() && Norm.text(noteText).contains(normQ)
                words.all { name.contains(it) } || (dq.length >= 3 && Norm.digits(r.number).contains(dq)) || noteMatch
            }
        }
        return finalPairs.map { it.first } to finalPairs.map { it.second }
    }

    private fun buildDayPillView(onTap: () -> Unit): Triple<LinearLayout, TextView, TextView> {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(col(R.color.recents_day_pill_bg), 20f, col(R.color.recents_day_pill_stroke))
            setPaddingRelative(px(14), px(7), px(14), px(7))
            setOnClickListener { onTap() }
        }.press(20f)
        val gregTv = text("", 12.5f, col(R.color.emerald), true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val hijriTv = text("", 12f, col(R.color.sub), true).apply {
            maxLines = 1
            setPaddingRelative(px(10), 0, 0, 0)
        }
        pill.addView(gregTv, LinearLayout.LayoutParams(0, -2, 1f))
        pill.addView(hijriTv, LinearLayout.LayoutParams(-2, -2))
        return Triple(pill, gregTv, hijriTv)
    }

    private fun bindDayPill(gregTv: TextView, hijriTv: TextView, day: LocalDate) {
        val locale = resources.configuration.locales[0]
        val today = LocalDate.now()
        gregTv.text = RecentsHijriFormatter.formatGregorianDayHeader(
            date = day,
            today = today,
            locale = locale,
            todayLabel = getString(R.string.today_t),
            yesterdayLabel = getString(R.string.yesterday_t)
        )
        hijriTv.text = RecentsHijriFormatter.formatCompactHijri(day, isArabicLocale())
    }

    private fun showRecentsCalendarSheet(
        initialDay: LocalDate?,
        onJumpToDay: (LocalDate) -> Unit,
        onFilterDay: (LocalDate) -> Unit,
        onClearFilter: () -> Unit
    ) {
        val callCounts = RecentsDayGrouper.callCountByDay(recents)
        val today = LocalDate.now()
        val arabic = isArabicLocale()
        val locale = resources.configuration.locales[0]
        val firstDayOfWeek = WeekFields.of(locale).firstDayOfWeek

        var selectedDay = initialDay ?: pickedDay ?: today
        var currentMonth = YearMonth.from(selectedDay)

        val d = android.app.Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(col(R.color.card))
                val r = 26f * dp
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(px(16), px(10), px(16), px(16))
        }
        box.addView(
            View(this).apply { background = round(col(R.color.line), 3f) },
            LinearLayout.LayoutParams(px(36), px(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = px(10) }
        )

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4), px(2), px(4), px(8))
        }
        titleRow.addView(
            text(getString(R.string.recents_calendar), 17f, col(R.color.text), true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        if (dateFilter != 0) {
            val clearPill = text(getString(R.string.clear_date_filter), 12f, col(R.color.emerald), true).apply {
                background = round(col(R.color.tonal), 14f, col(R.color.line))
                setPadding(px(12), px(6), px(12), px(6))
                setOnClickListener {
                    d.dismiss()
                    onClearFilter()
                }
            }.press(14f)
            titleRow.addView(clearPill, LinearLayout.LayoutParams(-2, -2))
        }
        box.addView(titleRow)

        val monthRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(2), 0, px(8))
        }
        val prevBtn = text(if (arabic) "›" else "‹", 20f, col(R.color.emerald), true).apply {
            gravity = Gravity.CENTER
            background = round(col(R.color.tonal), 16f)
            setPadding(px(12), px(4), px(12), px(4))
        }.press(16f)
        val monthCenter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val gregMonthTv = text("", 15f, col(R.color.text), true).apply { gravity = Gravity.CENTER }
        val hijriMonthTv = text("", 12f, col(R.color.sub), false).apply { gravity = Gravity.CENTER }
        monthCenter.addView(gregMonthTv)
        monthCenter.addView(hijriMonthTv)
        val nextBtn = text(if (arabic) "‹" else "›", 20f, col(R.color.emerald), true).apply {
            gravity = Gravity.CENTER
            background = round(col(R.color.tonal), 16f)
            setPadding(px(12), px(4), px(12), px(4))
        }.press(16f)
        monthRow.addView(prevBtn, LinearLayout.LayoutParams(px(40), px(36)))
        monthRow.addView(monthCenter, LinearLayout.LayoutParams(0, -2, 1f))
        monthRow.addView(nextBtn, LinearLayout.LayoutParams(px(40), px(36)))
        box.addView(monthRow)

        val weekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(2), 0, px(4))
        }
        for (offset in 0 until 7) {
            val dow = DayOfWeek.of(((firstDayOfWeek.value - 1 + offset) % 7) + 1)
            val label = dow.getDisplayName(TextStyle.SHORT, locale)
            weekRow.addView(
                text(label, 11.5f, col(R.color.sub), true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(0, -2, 1f)
            )
        }
        box.addView(weekRow)

        val gridBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(gridBox, LinearLayout.LayoutParams(-1, -2))

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(col(R.color.tonal), 16f, col(R.color.line))
            setPadding(px(14), px(10), px(14), px(10))
        }
        val infoTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val selGregTv = text("", 13.5f, col(R.color.emerald), true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val selHijriTv = text("", 12.5f, col(R.color.sub), true).apply {
            maxLines = 1
            setPaddingRelative(px(8), 0, 0, 0)
        }
        infoTop.addView(selGregTv, LinearLayout.LayoutParams(0, -2, 1f))
        infoTop.addView(selHijriTv, LinearLayout.LayoutParams(-2, -2))
        val selCountTv = text("", 12.5f, col(R.color.text), false).apply {
            setPadding(0, px(4), 0, 0)
        }
        infoCard.addView(infoTop)
        infoCard.addView(selCountTv)
        box.addView(infoCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lateinit var jumpBtn: TextView
        lateinit var filterBtn: TextView
        jumpBtn = pillButton(getString(R.string.jump_to_day), PillStyle.TONAL) {
            d.dismiss()
            onJumpToDay(selectedDay)
        }
        filterBtn = pillButton(getString(R.string.filter_by_day), PillStyle.PRIMARY) {
            d.dismiss()
            onFilterDay(selectedDay)
        }
        actionsRow.addView(jumpBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(8) })
        actionsRow.addView(filterBtn, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(actionsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })

        fun renderSelectedInfo() {
            selGregTv.text = RecentsHijriFormatter.formatGregorianSelectedDay(selectedDay, locale)
            selHijriTv.text = RecentsHijriFormatter.formatCompactHijri(selectedDay, arabic)
            val count = callCounts[selectedDay] ?: 0
            selCountTv.text = when (count) {
                0 -> getString(R.string.no_calls_on_day)
                1 -> getString(R.string.one_call_on_day)
                else -> getString(R.string.calls_on_day, count)
            }
            val hasCalls = count > 0
            jumpBtn.isEnabled = hasCalls
            jumpBtn.alpha = if (hasCalls) 1f else 0.45f
        }

        fun renderMonth() {
            val monthTitle = currentMonth.atDay(1).format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
            gregMonthTv.text = if (arabic) RecentsHijriFormatter.toArabicDigits(monthTitle) else monthTitle
            hijriMonthTv.text = RecentsHijriFormatter.formatHijriMonthSpan(currentMonth, arabic)

            gridBox.removeAllViews()
            val cells = RecentsCalendarGrid.buildMonthGrid(currentMonth, today, callCounts, firstDayOfWeek)
            for (rowStart in cells.indices step 7) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, px(2), 0, px(2))
                }
                for (colIdx in 0 until 7) {
                    val cell = cells[rowStart + colIdx]
                    val date = cell.date
                    if (date == null) {
                        row.addView(View(this), LinearLayout.LayoutParams(0, px(42), 1f))
                    } else {
                        val isSelected = date == selectedDay
                        val cellView = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            setPadding(px(2), px(4), px(2), px(4))
                            background = when {
                                isSelected -> round(col(R.color.emerald), 14f)
                                cell.isToday -> round(0, 14f, col(R.color.gold))
                                else -> null
                            }
                            alpha = if (!isSelected && cell.isFuture) 0.45f else 1f
                            setOnClickListener {
                                selectedDay = date
                                renderMonth()
                                renderSelectedInfo()
                            }
                        }
                        val dayText = if (arabic) RecentsHijriFormatter.toArabicDigits(date.dayOfMonth.toString()) else date.dayOfMonth.toString()
                        val dayTv = text(
                            dayText,
                            13f,
                            when {
                                isSelected -> 0xFFFFFFFF.toInt()
                                cell.isToday -> col(R.color.emerald)
                                cell.hasCalls -> col(R.color.text)
                                else -> col(R.color.sub)
                            },
                            isSelected || cell.isToday || cell.hasCalls
                        ).apply { gravity = Gravity.CENTER }
                        val dot = View(this).apply {
                            background = oval(
                                when {
                                    isSelected -> 0xFFFFFFFF.toInt()
                                    cell.isToday -> col(R.color.gold)
                                    else -> col(R.color.emerald)
                                }
                            )
                            visibility = if (cell.hasCalls) View.VISIBLE else View.INVISIBLE
                        }
                        cellView.addView(dayTv)
                        cellView.addView(dot, LinearLayout.LayoutParams(px(5), px(5)).apply { topMargin = px(2) })
                        row.addView(cellView, LinearLayout.LayoutParams(0, px(42), 1f))
                    }
                }
                gridBox.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }

        prevBtn.setOnClickListener { currentMonth = currentMonth.minusMonths(1); renderMonth() }
        nextBtn.setOnClickListener { currentMonth = currentMonth.plusMonths(1); renderMonth() }

        renderMonth()
        renderSelectedInfo()

        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(box)
        d.window?.let { w ->
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        applySheetInsets(box, px(16))
        d.show()
        box.requestApplyInsets()
    }

    private inner class RecentsAdapter(
        var list: List<Recent>,
        var notes: List<String?>,
        private val onDayPillTap: (LocalDate) -> Unit
    ) : BaseAdapter() {
        override fun getCount() = list.size
        override fun getItem(p: Int) = list[p]
        override fun hasStableIds() = true
        override fun getItemId(p: Int): Long {
            val r = list[p]
            r.ids.firstOrNull()?.let { return it }
            var h = Norm.phoneKey(r.number).hashCode().toLong()
            h = 31L * h + r.date
            h = 31L * h + r.type
            return h
        }

        inner class Holder(
            val headWrap: FrameLayout,
            val gregTv: TextView,
            val hijriTv: TextView,
            val cardWrap: FrameLayout,
            val divider: View,
            val swipe: SwipeRow,
            val av: FrameLayout,
            val iv: ImageView,
            val letter: TextView,
            val fallbackIcon: ImageView,
            val title: TextView,
            val sub: TextView,
            val noteRow: LinearLayout,
            val noteTv: TextView,
            val trailIcon: ImageView,
            val waBtn: FrameLayout,
            val addBtn: FrameLayout,
            val callBtn: FrameLayout
        ) {
            var boundDay: LocalDate? = null
            var boundRecent: Recent? = null
            var boundName: String? = null
            var boundSaved: Boolean = false
        }

        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val r = list[p]
            val outer: LinearLayout
            val h: Holder
            val reuse = cv?.tag as? Holder
            if (reuse == null) {
                outer = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                lateinit var holderRef: Holder
                val (pill, gregTv, hijriTv) = buildDayPillView {
                    holderRef.boundDay?.let { onDayPillTap(it) }
                }
                val headWrap = FrameLayout(this@MainActivity).apply {
                    setPadding(px(16), px(8), px(16), px(6))
                    addView(pill, FrameLayout.LayoutParams(-1, -2))
                }
                val row = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(px(14), px(10), px(8), px(10))
                }.press(0f)
                val (f, iv, letter) = avatar(46)
                val fallbackIcon = ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_people)
                    imageTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
                    visibility = View.GONE
                }
                f.addView(fallbackIcon, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
                row.addView(f)
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; setPaddingRelative(px(14), 0, px(8), 0)
                }
                val titleTv = text("", 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                val subTv = text("", 13f, col(R.color.sub)).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                }
                texts.addView(titleTv); texts.addView(subTv)
                val noteRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = round(col(R.color.note_card_bg), 10f, col(R.color.note_card_stroke))
                    setPaddingRelative(px(7), px(3), px(8), px(3))
                    visibility = View.GONE
                }
                val noteIcon = icon(R.drawable.ic_note, col(R.color.note_card_icon), 12)
                val noteTv = text("", 11.5f, col(R.color.note_card_text)).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setPaddingRelative(px(5), 0, 0, 0)
                }
                noteRow.addView(noteIcon)
                noteRow.addView(noteTv, LinearLayout.LayoutParams(-2, -2))
                texts.addView(noteRow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(4) })
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                val trailIcon = icon(R.drawable.ic_arrow_in, col(R.color.ok), 18)
                row.addView(trailIcon)

                val waBtn = iconButton(R.drawable.ic_whatsapp, 0, col(R.color.emerald), 38, 19) {
                    holderRef.boundRecent?.number?.takeIf { it.isNotBlank() }?.let { whatsapp(it) }
                }
                val addBtn = iconButton(R.drawable.ic_person_add, 0, col(R.color.gold), 38, 19) {
                    val rec = holderRef.boundRecent ?: return@iconButton
                    if (rec.number.isNotBlank()) addContactWithNumber(rec.number, holderRef.boundName)
                }
                val callBtn = iconButton(R.drawable.ic_call, 0, col(R.color.emerald), 44, 22) {
                    if (topInsertionGuard.shouldIgnoreDirectCallTap(SystemClock.uptimeMillis())) return@iconButton
                    holderRef.boundRecent?.number?.takeIf { it.isNotBlank() }?.let { call(it) }
                }
                row.addView(waBtn); row.addView(addBtn); row.addView(callBtn)

                val swipe = SwipeRow(
                    this@MainActivity, row, col(R.color.recents_day_card),
                    R.drawable.ic_call, col(R.color.ok), {
                        if (topInsertionGuard.shouldIgnoreDirectCallTap(SystemClock.uptimeMillis())) return@SwipeRow
                        holderRef.boundRecent?.number?.takeIf { it.isNotBlank() }?.let { call(it) }
                    },
                    R.drawable.ic_chat, col(R.color.emerald), { holderRef.boundRecent?.number?.takeIf { it.isNotBlank() }?.let { sms(it) } }
                )
                val divider = View(this@MainActivity).apply {
                    setBackgroundColor(col(R.color.recents_day_divider))
                }
                val cardWrap = FrameLayout(this@MainActivity).apply {
                    clipToOutline = true
                    outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                    addView(swipe, FrameLayout.LayoutParams(-1, -2))
                    addView(
                        divider,
                        FrameLayout.LayoutParams(-1, px(1).coerceAtLeast(1), Gravity.BOTTOM).apply {
                            marginStart = px(16)
                            marginEnd = px(16)
                        }
                    )
                }
                h = Holder(headWrap, gregTv, hijriTv, cardWrap, divider, swipe, f, iv, letter, fallbackIcon, titleTv, subTv, noteRow, noteTv, trailIcon, waBtn, addBtn, callBtn)
                holderRef = h
                row.setOnClickListener {
                    val num = holderRef.boundRecent?.number ?: ""
                    if (num.isNotBlank()) startActivity(Intent(this@MainActivity, CallDetailActivity::class.java).putExtra("number", num))
                }
                row.setOnLongClickListener {
                    val rec = holderRef.boundRecent ?: return@setOnLongClickListener true
                    recentMenu(rec, holderRef.boundName, holderRef.boundSaved)
                    true
                }
                outer.addView(headWrap, LinearLayout.LayoutParams(-1, -2))
                outer.addView(cardWrap, LinearLayout.LayoutParams(-1, -2).apply {
                    marginStart = px(16)
                    marginEnd = px(16)
                })
                outer.tag = h
            } else {
                outer = cv as LinearLayout
                h = reuse
            }

            val posInfo = RecentsDayGrouper.groupPosition(list, p)
            h.headWrap.visibility = if (posInfo.isFirstInDay) View.VISIBLE else View.GONE
            if (posInfo.isFirstInDay) {
                h.boundDay = posInfo.day
                bindDayPill(h.gregTv, h.hijriTv, posInfo.day)
            }
            val rPx = 18f * dp
            val topR = if (posInfo.isFirstInDay) rPx else 0f
            val botR = if (posInfo.isLastInDay) rPx else 0f
            h.cardWrap.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(col(R.color.recents_day_card))
                cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
            }
            (h.cardWrap.layoutParams as LinearLayout.LayoutParams).bottomMargin = if (posInfo.isLastInDay) px(10) else 0
            h.divider.visibility = if (posInfo.isLastInDay) View.GONE else View.VISIBLE

            val who = Lookup.cachedCaller(r.number)
            val name = who?.name ?: r.name
            val saved = when {
                who != null -> who.name != null && who.saved
                else -> !r.name.isNullOrBlank()
            }
            val unsavedName = who != null && name != null && !saved
            val photoUri = who?.photo ?: r.photoUri
            val missed = r.type == CallLog.Calls.MISSED_TYPE || r.type == CallLog.Calls.REJECTED_TYPE
            val unanswered = r.type == CallLog.Calls.OUTGOING_TYPE && r.duration == 0L
            val (ic, color) = when (r.type) {
                CallLog.Calls.OUTGOING_TYPE -> R.drawable.ic_arrow_out to col(if (unanswered) R.color.gold else R.color.emerald)
                CallLog.Calls.BLOCKED_TYPE -> R.drawable.ic_block to col(R.color.sub)
                CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> R.drawable.ic_call_missed to col(R.color.danger)
                else -> R.drawable.ic_arrow_in to col(R.color.ok)
            }
            val titleText = (name ?: r.number.ifBlank { getString(R.string.private_number) }) + if (r.count > 1) "  (${r.count})" else ""
            val subText = (if (name != null) r.number + "  ·  " else (Countries.of(r.number, Sahl.countryCode(this@MainActivity), rtl)?.let { "$it  ·  " } ?: "")) +
                time(r.date) + (if (unanswered) "  ·  " + getString(R.string.didnt_answer) else "") +
                (if (unsavedName) "  ·  " + getString(R.string.not_saved) else "")

            h.boundRecent = r
            h.boundName = name
            h.boundSaved = saved
            h.swipe.reset()
            h.swipe.swipeEnabled = r.number.isNotBlank()

            val avatarName = name ?: "#"
            h.av.background = oval(avatarColor(avatarName))
            val initStr = initial(avatarName)
            h.letter.text = initStr
            h.fallbackIcon.visibility = if (initStr.isEmpty()) View.VISIBLE else View.GONE
            Thumbs.load(this@MainActivity, photoUri, h.iv, h.letter)

            h.title.text = titleText
            h.title.setTextColor(if (missed) col(R.color.danger) else col(R.color.text))
            h.sub.text = subText
            val noteText = notes.getOrNull(p)
            if (!noteText.isNullOrBlank()) {
                h.noteTv.text = noteText
                h.noteRow.visibility = View.VISIBLE
            } else {
                h.noteRow.visibility = View.GONE
            }
            h.trailIcon.setImageResource(ic)
            h.trailIcon.imageTintList = ColorStateList.valueOf(color)

            val showQuickAdd = !saved && r.number.isNotBlank()
            h.waBtn.visibility = if (showQuickAdd) View.VISIBLE else View.GONE
            h.addBtn.visibility = if (showQuickAdd) View.VISIBLE else View.GONE
            h.callBtn.visibility = if (r.number.isNotBlank()) View.VISIBLE else View.GONE
            return outer
        }
    }

    /** Slim collapsible "This week" summary at the top of Recents. */
    private fun weekCard(): View {
        weekHasCalls = false
        val box = LinearLayout(this).apply { setPaddingRelative(px(16), px(2), px(16), px(4)); visibility = View.GONE }
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(col(R.color.tonal), 18f, col(R.color.line))
            setPadding(px(14), px(10), px(14), px(10))
        }
        box.addView(c, LinearLayout.LayoutParams(-1, -2))
        fun bind(w: Week) {
            weekHasCalls = w.calls > 0
            if (w.calls == 0) { box.visibility = View.GONE; return }
            c.removeAllViews()
            val summaryRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            summaryRow.addView(text(getString(R.string.this_week), 12.5f, col(R.color.emerald), true).apply {
                setPaddingRelative(0, 0, px(8), 0)
            })
            summaryRow.addView(text(getString(R.string.weekly_line, w.calls, (w.talk / 60).toInt()), 13f, col(R.color.text)).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (w.missedNotReturned.isNotEmpty()) {
                summaryRow.addView(text("${w.missedNotReturned.size}", 11f, 0xFFFFFFFF.toInt(), true).apply {
                    gravity = Gravity.CENTER
                    background = round(col(R.color.danger), 10f)
                    setPadding(px(7), px(2), px(7), px(2))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(6) })
            }
            val chevron = text(if (weekExpanded) "▴" else "▾", 14f, col(R.color.sub), true)
            summaryRow.addView(chevron)

            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (weekExpanded) View.VISIBLE else View.GONE
            }
            if (w.top.isNotEmpty()) {
                details.addView(text(getString(R.string.most_talked) + " " +
                    w.top.joinToString(" · ") { "${it.first.substringBefore(' ')} (${it.second})" }, 12.5f, col(R.color.sub)).apply {
                    setPadding(0, px(6), 0, 0)
                })
            }
            if (w.missedNotReturned.isNotEmpty()) {
                details.addView(text(getString(R.string.weekly_not_returned, w.missedNotReturned.size), 12.5f, col(R.color.danger), true).apply {
                    setPadding(0, px(8), 0, px(4))
                })
                val row = LinearLayout(this)
                for (n in w.missedNotReturned.take(4)) {
                    val nm = (Lookup.caller(this, n).name ?: n).substringBefore(' ')
                    row.addView(text(nm, 12.5f, col(R.color.emerald), true).apply {
                        background = round(col(R.color.card), 16f, col(R.color.line)); setPadding(px(12), px(6), px(12), px(6))
                        setOnClickListener { call(n) }
                    }.press(16f), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(6) })
                }
                details.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
            }
            summaryRow.press(14f).setOnClickListener {
                weekExpanded = !weekExpanded
                details.visibility = if (weekExpanded) View.VISIBLE else View.GONE
                chevron.text = if (weekExpanded) "▴" else "▾"
            }
            c.addView(summaryRow, LinearLayout.LayoutParams(-1, -2))
            if (details.childCount > 0) c.addView(details, LinearLayout.LayoutParams(-1, -2))
            box.visibility = if (
                RecentsSummaryBarPolicy.shouldShowSummaryBar(
                    enabled = RecentsSummaryBarPolicy.isEnabled(this),
                    recentFilter = recentFilter,
                    dateFilter = dateFilter,
                    recentQuery = recentQuery,
                    weekHasCalls = weekHasCalls
                )
            ) View.VISIBLE else View.GONE
        }
        fun fetch() {
            Thread {
                val w = WeeklySummary.compute(this)
                runOnUiThread { bind(w) }
            }.start()
        }
        refreshWeek = { fetch() }
        val cached = WeeklySummary.peek()
        if (cached != null) bind(cached) else if (RecentsSummaryBarPolicy.isEnabled(this)) fetch()
        return box
    }

    /** Calls that Call Guard (Sahl Tools) blocked or silenced. */
    private fun stoppedView(box: LinearLayout) {
        if (stopped.isEmpty()) { box.addView(empty(R.drawable.ic_block, R.string.no_stopped), LinearLayout.LayoutParams(-1, 0, 1f)); return }
        val lv = ListView(this).apply { divider = null; selector = android.graphics.drawable.ColorDrawable(0) }
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = stopped.size
            override fun getItem(p: Int) = stopped[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                val g = stopped[p]
                val title = g.number.ifBlank { getString(R.string.private_number) }
                val sub = g.label + "  ·  " + dayLabel(g.time) + " " + time(g.time)
                val row = personRow(title, sub, col(R.color.text), "#", null,
                    if (g.action == Guard.BLOCK) R.drawable.ic_block else R.drawable.ic_volume, col(R.color.sub))
                row.setOnClickListener { if (g.number.isNotBlank()) startActivity(Intent(this@MainActivity, CallDetailActivity::class.java).putExtra("number", g.number)) }
                return row
            }
        }
        box.addView(lv, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(pillButton(getString(R.string.guard_settings), PillStyle.TONAL) {
            Guard.openSettings(this@MainActivity)
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(16), px(8), px(16), px(12)) })
    }

    private fun dayOf(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun dayLabel(t: Long): String {
        val d = dayOf(t); val today = LocalDate.now()
        return when (d) {
            today -> getString(R.string.today_t)
            today.minusDays(1) -> getString(R.string.yesterday_t)
            else -> d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", resources.configuration.locales[0]))
        }
    }
    private fun time(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm", resources.configuration.locales[0]))

    private fun recentMenu(r: Recent, name: String?, saved: Boolean) {
        if (r.number.isBlank()) return
        val key = Norm.phoneKey(r.number)
        val person = people.firstOrNull { p -> p.numbers.any { Norm.phoneKey(it) == key } }
        val ref = if (person != null) person.id to person.lookup else if (saved) Data.contactForNumber(this, r.number) else null
        val items = mutableListOf(
            Triple(R.drawable.ic_history, getString(R.string.call_details)) {
                startActivity(Intent(this, CallDetailActivity::class.java).putExtra("number", r.number))
            }
        )
        if (ref != null) {
            items.add(Triple(R.drawable.ic_people, getString(R.string.view_contact)) {
                if (packageInstalled("com.sahl.contacts")) {
                    go(Intent("com.sahl.contacts.action.OPEN").setPackage("com.sahl.contacts").putExtra("id", ref.first))
                } else {
                    go(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(ref.first, ref.second)))
                }
            })
            items.add(Triple(R.drawable.ic_edit, getString(R.string.edit_contact)) {
                if (packageInstalled("com.sahl.contacts")) {
                    go(Intent("com.sahl.contacts.action.EDIT").setPackage("com.sahl.contacts").putExtra("id", ref.first))
                } else {
                    go(Intent(Intent.ACTION_EDIT, ContactsContract.Contacts.getLookupUri(ref.first, ref.second)))
                }
            })
        }
        items.addAll(listOf(
            Triple(R.drawable.ic_call, getString(R.string.call)) { call(r.number) },
            Triple(R.drawable.ic_chat, getString(R.string.message)) { sms(r.number) },
            Triple(R.drawable.ic_whatsapp, getString(R.string.whatsapp)) { whatsapp(r.number) },
            Triple(R.drawable.ic_bell, getString(R.string.remind_me)) { remind(r.number, name, r.date) },
            Triple(R.drawable.ic_copy, getString(R.string.copy)) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("number", r.number)); toast(R.string.copied)
            }
        ))
        if (!saved) items.add(Triple(R.drawable.ic_person_add, getString(R.string.add_contact)) {
            addContactWithNumber(r.number, name)
        })
        items.add(Triple(R.drawable.ic_block, getString(R.string.block)) { toast(if (Guard.block(this, r.number)) R.string.blocked_done else R.string.make_default) })
        items.add(Triple(R.drawable.ic_delete, getString(R.string.delete_entry)) {
            RecentsStore.remove(r)
            Data.deleteRecent(this, r)
            loadRecentsTwoStage()
        })
        sheet(name ?: r.number, items)
    }

    private fun remind(number: String, name: String?, callTimestampMs: Long = 0L) = sahlRemindSheet(number, name, callTimestampMs)

    // ---------- Contacts (mirrors Sahl Contacts criteria & behaviors) ----------
    private fun whatsapp(n: String) {
        val d = Norm.international(n, Sahl.countryCode(this))
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { packageInstalled(it) }
        if (pkg == null) { toast(R.string.no_whatsapp); return }
        go(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d")).setPackage(pkg))
    }

    private fun shareContact(lookup: String) {
        if (lookup.isEmpty()) return
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, lookup)
        val i = Intent(Intent.ACTION_SEND).setType(ContactsContract.Contacts.CONTENT_VCARD_TYPE)
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(i, getString(R.string.share))) } catch (e: Exception) { }
    }

    private fun isArabicLocale(): Boolean = resources.configuration.locales[0].language == "ar"

    private fun pickNumber(
        title: String,
        iconRes: Int,
        numbers: List<String>,
        contactId: Long = -1L,
        go: (String) -> Unit
    ) {
        if (numbers.size == 1) { go(numbers[0]); return }
        val lastCalled = ContactLastCalledCache.lookupCached(contactId, numbers)
        val ordered = LastCalledLookup.orderNumbersWithLastCalledFirst(numbers, lastCalled)
        val nowMs = System.currentTimeMillis()
        val arabic = isArabicLocale()

        val d = android.app.Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(col(R.color.card))
                val r = 26f * dp
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(px(14), px(10), px(14), px(16))
        }
        box.addView(View(this).apply { background = round(col(R.color.line), 3f) },
            LinearLayout.LayoutParams(px(36), px(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = px(10) })
        box.addView(text(title, 17f, col(R.color.text), true).apply {
            setPadding(px(8), px(2), px(8), px(12)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (num in ordered) {
            val isLast = lastCalled != null && LastCalledLookup.isLastCalledNumber(num, lastCalled)
            if (isLast && lastCalled != null) {
                val cardRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(px(14), px(13), px(14), px(13))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(col(R.color.tonal))
                        cornerRadius = 16f * dp
                        setStroke(px(2).coerceAtLeast(2), col(R.color.gold))
                    }
                    setOnClickListener { d.dismiss(); go(num) }
                }.press(16f)

                val leadBadge = FrameLayout(this).apply {
                    background = oval(col(R.color.emerald))
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(iconRes)
                        imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
                    }, FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER))
                }
                cardRow.addView(leadBadge, LinearLayout.LayoutParams(px(36), px(36)))

                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPaddingRelative(px(12), 0, 0, 0)
                }
                info.addView(text(num, 16f, col(R.color.emerald), true).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_LTR
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                })

                val metaRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val badge = text(getString(R.string.last_called_badge), 11f, 0xFF1B2A26.toInt(), true).apply {
                    background = round(col(R.color.gold), 10f)
                    setPadding(px(8), px(2), px(8), px(2))
                    maxLines = 1
                }
                metaRow.addView(badge, LinearLayout.LayoutParams(-2, -2))
                val recency = LastCalledLookup.formatRecency(lastCalled.dateMs, nowMs, arabic)
                metaRow.addView(text(recency, 12f, col(R.color.sub)).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(8) })
                info.addView(metaRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })

                cardRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                list.addView(cardRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
            } else {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(px(14), px(13), px(14), px(13))
                    setOnClickListener { d.dismiss(); go(num) }
                }.press(16f)
                row.addView(icon(iconRes, col(R.color.emerald), 22))
                row.addView(text(num, 16f, col(R.color.text)).apply {
                    setPaddingRelative(px(16), 0, 0, 0)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_LTR
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                }, LinearLayout.LayoutParams(0, -2, 1f))
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(2) })
            }
        }

        val scroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(list)
        }
        val maxListHeight = (resources.displayMetrics.heightPixels * 0.58f).toInt()
        box.addView(scroll, LinearLayout.LayoutParams(-1, if (ordered.size > 6) maxListHeight else -2))

        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(box)
        d.window?.let { w ->
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        applySheetInsets(box, px(16))
        d.show()
        box.requestApplyInsets()
    }

    private fun openContact(p: Person) {
        if (packageInstalled("com.sahl.contacts")) {
            go(Intent("com.sahl.contacts.action.OPEN").setPackage("com.sahl.contacts").putExtra("id", p.id))
            return
        }
        when {
            p.numbers.size == 1 -> call(p.numbers[0])
            p.numbers.size > 1 -> pickNumber(p.name, R.drawable.ic_call, p.numbers, p.id) { call(it) }
            else -> go(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(p.id, p.lookup)))
        }
    }

    private fun addContact() {
        ContactSaveHelper.launchSafely(
            this,
            ContactSaveHelper.createNewContactIntent(""),
            preferredPackage = ContactSaveHelper.SAHL_CONTACTS_PACKAGE
        )
    }

    private fun editContact(p: Person) {
        if (packageInstalled("com.sahl.contacts")) {
            go(Intent("com.sahl.contacts.action.EDIT").setPackage("com.sahl.contacts").putExtra("id", p.id))
            return
        }
        go(Intent(Intent.ACTION_EDIT, ContactsContract.Contacts.getLookupUri(p.id, p.lookup)))
    }

    private fun contactActions(p: Person) {
        val items = ArrayList<Triple<Int, String, () -> Unit>>()
        if (p.numbers.isNotEmpty()) {
            items.add(Triple(R.drawable.ic_call, getString(R.string.call)) { pickNumber(getString(R.string.call), R.drawable.ic_call, p.numbers, p.id) { call(it) } })
            items.add(Triple(R.drawable.ic_chat, getString(R.string.message)) { pickNumber(getString(R.string.message), R.drawable.ic_chat, p.numbers, p.id) { sms(it) } })
            items.add(Triple(R.drawable.ic_whatsapp, getString(R.string.whatsapp)) { pickNumber(getString(R.string.whatsapp), R.drawable.ic_whatsapp, p.numbers, p.id) { whatsapp(it) } })
            items.add(Triple(R.drawable.ic_bell, getString(R.string.remind_me)) { pickNumber(getString(R.string.remind_me), R.drawable.ic_bell, p.numbers, p.id) { remind(it, p.name) } })
            items.add(Triple(R.drawable.ic_copy, getString(R.string.copy)) {
                pickNumber(getString(R.string.copy), R.drawable.ic_copy, p.numbers, p.id) {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("number", it)); toast(R.string.copied)
                }
            })
        }
        if (packageInstalled("com.sahl.contacts")) {
            items.add(Triple(if (p.starred) R.drawable.ic_star else R.drawable.ic_star_border,
                getString(if (p.starred) R.string.unfavorite else R.string.favorite)) {
                Thread { if (Data.setStar(this, p.id, !p.starred)) runOnUiThread { load() } }.start()
            })
        }
        items.add(Triple(R.drawable.ic_edit, getString(R.string.edit_contact)) { editContact(p) })
        items.add(Triple(R.drawable.ic_share, getString(R.string.share)) { shareContact(p.lookup) })
        sheet(p.name, items)
    }

    private fun contactsView() {
        val container = FrameLayout(this)
        val fabParams = FrameLayout.LayoutParams(px(58), px(58), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(22), px(22)) }
        val visibleAll = people.filter { it.lookup !in hiddenLookups }
        if (visibleAll.isEmpty()) {
            container.addView(empty(R.drawable.ic_people, R.string.no_contacts))
            container.addView(fab(R.drawable.ic_add) { addContact() }, fabParams)
            content.addView(container)
            return
        }

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val chips = LinearLayout(this).apply { setPadding(px(12), px(4), px(12), px(4)) }
        val body = FrameLayout(this)
        val lv = ListView(this).apply {
            divider = null; clipToPadding = false; selector = android.graphics.drawable.ColorDrawable(0)
            setPadding(0, 0, 0, px(96)); isVerticalScrollBarEnabled = false
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lv.addHeaderView(top, null, false)
        val count = text("", 12f, col(R.color.sub)).apply { gravity = Gravity.CENTER; setPadding(0, px(14), 0, px(14)) }
        lv.addFooterView(count, null, false)

        val emptyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE
            addView(icon(R.drawable.ic_search, col(R.color.line), 64))
            addView(text(getString(R.string.no_results), 15f, col(R.color.sub)).apply { gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0) })
        }
        val index = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val bubble = text("", 34f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER; background = oval(col(R.color.emerald)); visibility = View.GONE; elevation = 6f * dp
        }
        body.addView(lv, FrameLayout.LayoutParams(-1, -1))
        body.addView(emptyBox, FrameLayout.LayoutParams(-1, -1))
        body.addView(index, FrameLayout.LayoutParams(px(26), -1, Gravity.END).apply { topMargin = px(8); bottomMargin = px(96) })
        body.addView(bubble, FrameLayout.LayoutParams(px(76), px(76), Gravity.CENTER))

        val talkedKeys = recents.mapNotNull { it.number.takeIf(String::isNotBlank)?.let(Norm::phoneKey) }.toSet()
        val byKey = HashMap<String, Person>()
        for (p in visibleAll) for (n in p.numbers) byKey[Norm.phoneKey(n)] = p
        val recentPeople = recents.mapNotNull { byKey[Norm.phoneKey(it.number)] }.distinctBy { it.id }.take(12)

        fun smartGroups() = listOf(
            "*bday" to R.string.sg_birthdays, "*intl" to R.string.sg_international, "*quiet" to R.string.sg_quiet,
            "*nophoto" to R.string.sg_no_photo, "*nonumber" to R.string.sg_no_number)

        fun smartMatch(key: String, p: Person): Boolean = when (key) {
            "*bday" -> p.id in bdayIds
            "*intl" -> p.numbers.any { Countries.of(it, Sahl.countryCode(this), false) != null }
            "*quiet" -> talkedKeys.isNotEmpty() && p.numbers.isNotEmpty() && p.numbers.none { Norm.phoneKey(it) in talkedKeys } && p.starred
            "*nophoto" -> p.photo == null
            "*nonumber" -> p.numbers.isEmpty()
            else -> false
        }

        fun buildTop() {
            top.removeAllViews()
            fun strip(title: Int, list: List<Person>) {
                if (list.isEmpty()) return
                top.addView(label(getString(title)).apply { setPaddingRelative(px(20), px(10), 0, px(6)) })
                val row = LinearLayout(this).apply { setPadding(px(12), 0, px(12), px(6)) }
                for (p in list) {
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(px(6), px(6), px(6), px(6))
                        setOnClickListener { openContact(p) }
                        setOnLongClickListener { contactActions(p); true }
                    }.press(18f)
                    val (f, iv, letter) = avatar(58)
                    f.background = oval(avatarColor(p.name)); letter.text = initial(p.name)
                    if (letter.text.isEmpty()) f.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_people); imageTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
                    }, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
                    Thumbs.load(this, p.photo, iv, letter)
                    cell.addView(f)
                    cell.addView(text(p.name.substringBefore(' '), 12f).apply {
                        maxLines = 1; gravity = Gravity.CENTER; setPadding(0, px(6), 0, 0)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(px(70), -2))
                    row.addView(cell)
                }
                top.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
            }
            strip(R.string.favorites, visibleAll.filter { it.starred })
            strip(R.string.recent, recentPeople)
        }
        buildTop()

        var shown: List<Person> = emptyList()
        val adapter = PeopleAdapter { shown }
        lv.adapter = adapter
        refreshContacts = { adapter.notifyDataSetChanged() }

        fun buildIndex() {
            index.removeAllViews()
            if (contactQuery.isNotBlank()) return
            val starts = LinkedHashMap<String, Int>()
            shown.forEachIndexed { i, p -> if (p.section !in starts) starts[p.section] = i }
            if (starts.size < 2) return
            val keys = starts.keys.toList()
            val step = Math.ceil(keys.size / 24.0).toInt().coerceAtLeast(1)
            val shownKeys = keys.filterIndexed { i, _ -> i % step == 0 }
            for (k in shownKeys) index.addView(text(k, 11f, col(R.color.sub), true).apply {
                gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            index.setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) {
                    val i = ((e.y / v.height) * keys.size).toInt().coerceIn(0, keys.size - 1)
                    lv.setSelection(starts[keys[i]]!! + lv.headerViewsCount)
                    bubble.text = keys[i]; bubble.visibility = View.VISIBLE
                } else bubble.visibility = View.GONE
                true
            }
        }

        fun filter() {
            val words = Norm.text(contactQuery).split(' ').filter { it.isNotBlank() }
            val dq = Norm.digits(contactQuery)
            val gfKey = groupFilter
            val smart = gfKey != null && gfKey.startsWith("*")
            val inGroup = if (smart) null else gfKey?.let { t -> groups[t]?.flatMap { members[it] ?: emptySet() }?.toSet() ?: emptySet() }
            shown = visibleAll.filter { p ->
                (inGroup == null || p.id in inGroup) && (!smart || smartMatch(gfKey!!, p)) &&
                    (words.isEmpty() || words.all { w -> p.key.contains(w) || p.searchBlob.contains(w) } || (dq.length >= 3 && p.digits.contains(dq)))
            }
            val showTop = contactQuery.isBlank() && groupFilter == null
            for (i in 0 until top.childCount) top.getChildAt(i).visibility = if (showTop) View.VISIBLE else View.GONE
            adapter.notifyDataSetChanged()
            emptyBox.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            count.text = getString(R.string.contacts_count, shown.size)
            buildIndex()
        }

        fun buildChips() {
            chips.removeAllViews()
            fun chip(lbl: String, key: String?) {
                val on = groupFilter == key
                chips.addView(text(lbl, 13f, if (on) 0xFFFFFFFF.toInt() else col(R.color.text), on).apply {
                    background = round(if (on) col(R.color.emerald) else col(R.color.tonal), 18f)
                    setPadding(px(16), px(8), px(16), px(8))
                    setOnClickListener { groupFilter = key; buildChips(); filter() }
                }.press(18f), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
            }
            chip(getString(R.string.all), null)
            for (t in groups.keys) chip(t, t)
            for ((key, lbl) in smartGroups()) if (visibleAll.any { smartMatch(key, it) }) chip("✦ " + getString(lbl), key)
        }
        buildChips()

        lv.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView?, state: Int) {}
            override fun onScroll(v: AbsListView?, first: Int, visible: Int, total: Int) {
                val headerOnScreen = first == 0 && top.height > px(40) && top.childCount > 0 && top.getChildAt(0).visibility == View.VISIBLE
                index.visibility = if (headerOnScreen) View.INVISIBLE else View.VISIBLE
            }
        })

        val (search, et) = searchBox(getString(R.string.search)) { contactQuery = it; filter() }
        if (contactQuery.isNotEmpty()) et.setText(contactQuery)
        if (packageInstalled("com.sahl.contacts")) {
            val searchRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            searchRow.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
            searchRow.addView(iconButton(R.drawable.ic_qr, col(R.color.tonal), col(R.color.emerald), 44, 22) {
                go(Intent("com.sahl.contacts.action.MY_CARD").setPackage("com.sahl.contacts"))
            }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = px(8) })
            box.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(16), px(2), px(16), px(6)) })
        } else {
            box.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(16), px(2), px(16), px(6)) })
        }
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        box.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        container.addView(box, FrameLayout.LayoutParams(-1, -1))
        container.addView(fab(R.drawable.ic_add) { addContact() }, fabParams)
        content.addView(container)
        filter()
    }

    private inner class PeopleAdapter(val getList: () -> List<Person>) : BaseAdapter() {
        override fun getCount() = getList().size
        override fun getItem(position: Int) = getList()[position]
        override fun getItemId(position: Int) = getList()[position].id

        inner class Holder(val head: TextView, val swipe: SwipeRow, val av: FrameLayout, val iv: ImageView, val letter: TextView,
                           val name: TextView, val lastPill: TextView, val sub: TextView, val star: ImageView)

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val list = getList()
            val p = list[position]
            val outer: LinearLayout
            val h: Holder
            val reuse = convertView?.tag as? Holder
            if (reuse == null) {
                outer = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                val head = text("", 13f, col(R.color.emerald), true).apply { setPaddingRelative(px(22), px(14), px(22), px(4)) }
                val row = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(px(18), px(9), px(34), px(9))
                }
                val (f, iv, letter) = avatar(46)
                row.addView(f)
                val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPaddingRelative(px(14), 0, px(8), 0) }
                val name = text("", 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                val goldBorder = (col(R.color.gold) and 0x00FFFFFF) or 0x88000000.toInt()
                val lastPill = text("", 11.5f, col(R.color.emerald), true).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_LOCALE
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    background = round(col(R.color.tonal), 10f, goldBorder)
                    setPadding(px(8), px(2), px(8), px(2))
                    visibility = View.GONE
                }
                val sub = text("", 13f, col(R.color.sub)).apply { maxLines = 1; textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START }
                texts.addView(name)
                texts.addView(lastPill, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(3) })
                texts.addView(sub)
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                val star = icon(R.drawable.ic_star, col(R.color.gold), 18)
                row.addView(star)
                lateinit var swipe: SwipeRow
                swipe = SwipeRow(this@MainActivity, row.press(0f), col(R.color.bg),
                    R.drawable.ic_call, col(R.color.ok), { (swipe.tag as? Person)?.numbers?.firstOrNull()?.let { call(it) } },
                    R.drawable.ic_chat, col(R.color.emerald), { (swipe.tag as? Person)?.numbers?.firstOrNull()?.let { sms(it) } })
                outer.addView(head); outer.addView(swipe)
                h = Holder(head, swipe, f, iv, letter, name, lastPill, sub, star)
                outer.tag = h
            } else { outer = convertView as LinearLayout; h = reuse }

            h.swipe.tag = p
            h.swipe.content.setOnClickListener { openContact(p) }
            h.swipe.content.setOnLongClickListener { contactActions(p); true }
            val showHead = contactQuery.isBlank() && (position == 0 || list[position - 1].section != p.section)
            h.head.visibility = if (showHead) View.VISIBLE else View.GONE
            h.head.text = p.section
            h.av.background = oval(avatarColor(p.name))
            h.letter.text = initial(p.name)
            h.name.text = p.name
            val words = if (contactQuery.isNotBlank()) Norm.text(contactQuery).split(' ').filter { it.isNotBlank() } else emptyList()
            val reason = if (words.isNotEmpty()) p.matchReason(words, this@MainActivity) else null
            val lastCalled = if (reason == null) ContactLastCalledCache.lookupCached(p.id, p.numbers) else null
            if (lastCalled != null) {
                val recency = LastCalledLookup.formatRecency(lastCalled.dateMs, System.currentTimeMillis(), isArabicLocale())
                h.lastPill.text = getString(
                    R.string.last_called_subtitle,
                    LastCalledLookup.isolateLtrNumber(lastCalled.contactNumber),
                    recency
                )
                h.lastPill.visibility = View.VISIBLE
                h.sub.visibility = View.GONE
            } else {
                h.lastPill.visibility = View.GONE
                h.sub.text = reason ?: (p.numbers.firstOrNull() ?: "")
                h.sub.setTextColor(if (reason != null) col(R.color.emerald) else col(R.color.sub))
                h.sub.visibility = if (h.sub.text.isEmpty()) View.GONE else View.VISIBLE
            }
            h.star.visibility = if (p.starred) View.VISIBLE else View.GONE
            Thumbs.load(this@MainActivity, p.photo, h.iv, h.letter)
            return outer
        }
    }

    // ---------- Shared rows ----------
    private inner class PadMatchAdapter : BaseAdapter() {
        private var saved: List<Entry> = emptyList()
        private var unsaved: List<Recent> = emptyList()

        fun update(nextSaved: List<Entry>, nextUnsaved: List<Recent>) {
            saved = nextSaved
            unsaved = nextUnsaved
            notifyDataSetChanged()
        }

        override fun getCount() = saved.size + unsaved.size
        override fun getItem(p: Int): Any = if (p < saved.size) saved[p] else unsaved[p - saved.size]
        override fun getItemId(p: Int) = p.toLong()

        inner class Holder(
            val swipe: SwipeRow,
            val av: FrameLayout,
            val iv: ImageView,
            val letter: TextView,
            val fallbackIcon: ImageView,
            val title: TextView,
            val sub: TextView,
            val trailIcon: ImageView,
            val addBtn: FrameLayout
        ) {
            var boundNumber: String = ""
            var boundEntry: Entry? = null
            var boundRecent: Recent? = null
            var boundFetchedName: String? = null
        }

        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val swipe: SwipeRow
            val h: Holder
            val reuse = cv?.tag as? Holder
            if (reuse == null) {
                val row = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(px(18), px(9), px(10), px(9))
                }.press(0f)
                val (f, iv, letter) = avatar(46)
                val fallbackIcon = ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_people)
                    imageTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
                    visibility = View.GONE
                }
                f.addView(fallbackIcon, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
                row.addView(f)
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; setPaddingRelative(px(14), 0, px(8), 0)
                }
                val titleTv = text("", 16f, col(R.color.text)).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                val subTv = text("", 13f, col(R.color.sub)).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                }
                texts.addView(titleTv); texts.addView(subTv)
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                val trailIcon = icon(R.drawable.ic_star, col(R.color.gold), 18)
                row.addView(trailIcon)

                lateinit var holderRef: Holder
                val addBtn = iconButton(R.drawable.ic_person_add, 0, col(R.color.emerald), 40, 20) {
                    val num = holderRef.boundNumber
                    if (num.isNotBlank()) addContactWithNumber(num, holderRef.boundFetchedName)
                }
                row.addView(addBtn)

                swipe = SwipeRow(
                    this@MainActivity, row, col(R.color.bg),
                    R.drawable.ic_call, col(R.color.ok), { holderRef.boundNumber.takeIf { it.isNotBlank() }?.let { call(it) } },
                    R.drawable.ic_chat, col(R.color.emerald), { holderRef.boundNumber.takeIf { it.isNotBlank() }?.let { sms(it) } }
                )
                h = Holder(swipe, f, iv, letter, fallbackIcon, titleTv, subTv, trailIcon, addBtn)
                holderRef = h
                row.setOnClickListener {
                    val entry = holderRef.boundEntry
                    if (entry != null) call(entry.number)
                    else holderRef.boundRecent?.number?.takeIf { it.isNotBlank() }?.let { num ->
                        startActivity(Intent(this@MainActivity, CallDetailActivity::class.java).putExtra("number", num))
                    }
                }
                row.setOnLongClickListener {
                    val entry = holderRef.boundEntry
                    if (entry != null) {
                        sheet(entry.name, listOf(
                            Triple(R.drawable.ic_call, getString(R.string.call)) { call(entry.number) },
                            Triple(R.drawable.ic_chat, getString(R.string.message)) { sms(entry.number) },
                            Triple(R.drawable.ic_bell, getString(R.string.remind_me)) { remind(entry.number, entry.name) },
                            Triple(R.drawable.ic_copy, getString(R.string.copy)) {
                                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("number", entry.number)); toast(R.string.copied)
                            }
                        ))
                    } else {
                        val rec = holderRef.boundRecent
                        if (rec != null) recentMenu(rec, holderRef.boundFetchedName, false)
                    }
                    true
                }
                swipe.tag = h
            } else {
                swipe = cv as SwipeRow
                h = reuse
            }

            h.swipe.reset()
            if (p < saved.size) {
                val e = saved[p]
                h.boundNumber = e.number
                h.boundEntry = e
                h.boundRecent = null
                h.boundFetchedName = null
                h.swipe.swipeEnabled = e.number.isNotBlank()

                h.av.background = oval(avatarColor(e.name))
                val initStr = initial(e.name)
                h.letter.text = initStr
                h.fallbackIcon.visibility = if (initStr.isEmpty() && e.photo == null) View.VISIBLE else View.GONE
                Thumbs.load(this@MainActivity, e.photo, h.iv, h.letter)

                h.title.text = e.name
                h.sub.text = e.number
                if (e.starred) {
                    h.trailIcon.visibility = View.VISIBLE
                    h.trailIcon.setImageResource(R.drawable.ic_star)
                    h.trailIcon.imageTintList = ColorStateList.valueOf(col(R.color.gold))
                } else {
                    h.trailIcon.visibility = View.GONE
                }
                h.addBtn.visibility = View.GONE
                return swipe
            }

            val r = unsaved[p - saved.size]
            val who = Lookup.caller(this@MainActivity, r.number)
            val fetchedName = who.name ?: r.name
            val unanswered = r.type == CallLog.Calls.OUTGOING_TYPE && r.duration == 0L
            val (ic, color) = when (r.type) {
                CallLog.Calls.OUTGOING_TYPE -> R.drawable.ic_arrow_out to col(if (unanswered) R.color.gold else R.color.emerald)
                CallLog.Calls.BLOCKED_TYPE -> R.drawable.ic_block to col(R.color.sub)
                CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> R.drawable.ic_call_missed to col(R.color.danger)
                else -> R.drawable.ic_arrow_in to col(R.color.ok)
            }
            val titleText = fetchedName ?: r.number
            val subText = (if (fetchedName != null) r.number + "  ·  " else "") +
                dayLabel(r.date) + " " + time(r.date) + "  ·  " + getString(R.string.not_saved)

            h.boundNumber = r.number
            h.boundEntry = null
            h.boundRecent = r
            h.boundFetchedName = fetchedName
            h.swipe.swipeEnabled = r.number.isNotBlank()

            val avatarName = fetchedName ?: "#"
            h.av.background = oval(avatarColor(avatarName))
            val initStr = initial(avatarName)
            h.letter.text = initStr
            h.fallbackIcon.visibility = if (initStr.isEmpty()) View.VISIBLE else View.GONE
            Thumbs.load(this@MainActivity, null, h.iv, h.letter)

            h.title.text = titleText
            h.sub.text = subText
            h.trailIcon.visibility = View.VISIBLE
            h.trailIcon.setImageResource(ic)
            h.trailIcon.imageTintList = ColorStateList.valueOf(color)
            h.addBtn.visibility = View.VISIBLE
            return swipe
        }
    }

    private fun initial(name: String) = Norm.section(name).let { if (it == "#") "" else it }

    private fun personRow(title: String, sub: String, color: Int, avatarName: String, photo: String?, trailIcon: Int, trailColor: Int): LinearLayout {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(px(18), px(9), px(10), px(9)) }.press(0f)
        val (f, iv, letter) = avatar(46)
        f.background = oval(avatarColor(avatarName))
        letter.text = initial(avatarName)
        if (letter.text.isEmpty()) f.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_people); imageTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
        }, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        Thumbs.load(this, photo, iv, letter)
        r.addView(f)
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPaddingRelative(px(14), 0, px(8), 0) }
        t.addView(text(title, 16f, color).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.addView(text(sub, 13f, col(R.color.sub)).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
        r.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        if (trailIcon != 0) r.addView(icon(trailIcon, trailColor, 18))
        return r
    }

    private fun empty(ic: Int, id: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(icon(ic, col(R.color.line), 64))
        addView(text(getString(id), 15f, col(R.color.sub)).apply { gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0) })
        layoutParams = FrameLayout.LayoutParams(-1, -1)
    }

    private fun go(i: Intent) { try { startActivity(i) } catch (e: Exception) { } }
    private fun packageInstalled(p: String) = try { packageManager.getPackageInfo(p, 0); true } catch (e: Exception) { false }
}
