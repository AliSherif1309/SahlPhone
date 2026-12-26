package com.sahl.phone

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON backup/restore engine for SahlPhone's SharedPreferences("sahl").
 * Preserves exact SharedPreferences types, skips purely transient cache keys,
 * and validates strictly before mutating any preferences.
 */
object PhoneBackup {
    const val SCHEMA_VERSION = 1
    const val APP_ID = "com.sahl.phone"
    const val DEFAULT_FILENAME = "sahl-phone-backup.json"

    private val EXCLUDED_KEYS = setOf(
        "recents_cache",
        "recents_seen_at",
        "crash"
    )

    sealed class ParseResult {
        data class Ok(val entries: Map<String, Any>) : ParseResult()
        data class Error(val reason: String) : ParseResult()
    }

    /** Returns true if a SharedPreferences key should be included in backups. */
    fun shouldIncludeKey(key: String): Boolean {
        if (key.isBlank()) return false
        if (key in EXCLUDED_KEYS) return false
        if (key.endsWith("_cache") || key.startsWith("cache_") || key.startsWith("tmp_")) return false
        return true
    }

    /** Pure JVM phone-digit normalizer supporting Latin, Arabic-Indic, and Eastern Arabic digits. */
    fun normalizePhoneDigits(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '0'..'9' -> sb.append(ch)
                in '٠'..'٩' -> sb.append('0' + (ch - '٠'))
                in '۰'..'۹' -> sb.append('0' + (ch - '۰'))
            }
        }
        return sb.toString()
    }

    /** Pure JVM phone-key helper matching Sahl's 8-digit suffix matching key. */
    fun normalizePhoneKey(raw: String): String {
        val d = normalizePhoneDigits(raw)
        return if (d.length > 8) d.takeLast(8) else d
    }

    /** Serializes a SharedPreferences map to versioned JSON with explicit per-entry types. */
    fun exportJson(allPrefs: Map<String, *>, exportedAtMs: Long = System.currentTimeMillis()): String {
        val entriesObj = JSONObject()
        for (key in allPrefs.keys.sorted()) {
            if (!shouldIncludeKey(key)) continue
            val value = allPrefs[key] ?: continue
            val item = JSONObject()
            when (value) {
                is Boolean -> {
                    item.put("type", "boolean")
                    item.put("value", value)
                }
                is Int -> {
                    item.put("type", "int")
                    item.put("value", value)
                }
                is Long -> {
                    item.put("type", "long")
                    item.put("value", value)
                }
                is Float -> {
                    if (!value.isFinite()) continue
                    item.put("type", "float")
                    item.put("value", value.toDouble())
                }
                is String -> {
                    item.put("type", "string")
                    item.put("value", value)
                }
                is Set<*> -> {
                    val arr = JSONArray()
                    value.filterIsInstance<String>().sorted().forEach { arr.put(it) }
                    item.put("type", "string_set")
                    item.put("value", arr)
                }
                else -> continue
            }
            entriesObj.put(key, item)
        }
        return JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("appId", APP_ID)
            put("exportedAt", exportedAtMs)
            put("entries", entriesObj)
        }.toString(2)
    }

    /** Exports SahlPhone's "sahl" SharedPreferences to JSON. */
    fun exportPrefs(context: Context): String = exportJson(Sahl.prefs(context).all)

    /** Strictly parses and validates backup JSON without mutating any preferences. */
    fun parseBackup(jsonText: String): ParseResult {
        if (jsonText.isBlank()) return ParseResult.Error("Empty backup file")
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return ParseResult.Error("Malformed JSON")
        }

        val rawVersion = root.opt("schemaVersion")
        val versionValid = (rawVersion is Int && rawVersion == SCHEMA_VERSION) ||
            (rawVersion is Long && rawVersion == SCHEMA_VERSION.toLong())
        if (!versionValid) {
            return ParseResult.Error("Unsupported backup schema version")
        }

        val rawAppId = root.opt("appId")
        if (rawAppId !is String || rawAppId != APP_ID) {
            return ParseResult.Error("Backup belongs to another app")
        }

        val entriesObj = root.opt("entries") as? JSONObject
            ?: return ParseResult.Error("Missing entries object")

        val parsed = LinkedHashMap<String, Any>()
        val keys = entriesObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val item = entriesObj.opt(key) as? JSONObject
                ?: return ParseResult.Error("Invalid entry for key: $key")
            val type = item.opt("type") as? String
                ?: return ParseResult.Error("Missing type for key: $key")
            if (!item.has("value") || item.isNull("value")) {
                return ParseResult.Error("Missing value for key: $key")
            }
            val rawVal = item.get("value")
            val typedVal: Any = when (type) {
                "boolean" -> {
                    if (rawVal !is Boolean) return ParseResult.Error("Expected boolean for key: $key")
                    rawVal
                }
                "int" -> {
                    when (rawVal) {
                        is Int -> rawVal
                        is Long -> {
                            if (rawVal < Int.MIN_VALUE || rawVal > Int.MAX_VALUE) {
                                return ParseResult.Error("Int out of range for key: $key")
                            }
                            rawVal.toInt()
                        }
                        else -> return ParseResult.Error("Expected int for key: $key")
                    }
                }
                "long" -> {
                    when (rawVal) {
                        is Int -> rawVal.toLong()
                        is Long -> rawVal
                        else -> return ParseResult.Error("Expected long for key: $key")
                    }
                }
                "float" -> {
                    if (rawVal !is Number) return ParseResult.Error("Expected float for key: $key")
                    val d = rawVal.toDouble()
                    if (!d.isFinite()) return ParseResult.Error("Non-finite float for key: $key")
                    d.toFloat()
                }
                "string" -> {
                    if (rawVal !is String) return ParseResult.Error("Expected string for key: $key")
                    rawVal
                }
                "string_set" -> {
                    if (rawVal !is JSONArray) return ParseResult.Error("Expected string_set array for key: $key")
                    val set = LinkedHashSet<String>(rawVal.length())
                    for (i in 0 until rawVal.length()) {
                        val el = rawVal.get(i)
                        if (el !is String) return ParseResult.Error("Non-string element in string_set for key: $key")
                        set.add(el)
                    }
                    set
                }
                else -> return ParseResult.Error("Unsupported pref type '$type' for key: $key")
            }
            if (shouldIncludeKey(key)) {
                parsed[key] = typedVal
            }
        }
        return ParseResult.Ok(parsed)
    }

    /** Writes a validated backup into SharedPreferences, preserving exact types. Returns restored count. */
    @Suppress("UNCHECKED_CAST")
    fun applyBackup(prefs: SharedPreferences, parsed: ParseResult.Ok): Int {
        val editor = prefs.edit()
        for ((key, value) in parsed.entries) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, LinkedHashSet(value as Set<String>))
            }
        }
        editor.commit()
        return parsed.entries.size
    }
}

/**
 * Setup & Permissions Health Check sheet for SahlPhone.
 * Checks critical dialer, lock-screen full-screen intent, battery exemption,
 * notification, and core call/contacts permissions with 1-tap Fix actions.
 */
object PhoneHealthCheck {
    const val REQ_ROLE_DIALER = 61
    const val REQ_PERMS = 62

    val CORE_PERMISSIONS = arrayOf(
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.WRITE_CALL_LOG,
        Manifest.permission.READ_CONTACTS
    )

    data class HealthItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val ready: Boolean,
        val fixAction: (Activity) -> Unit
    )

    class SheetHandle(val dialog: Dialog, private val onRefresh: () -> Unit) {
        fun refresh() {
            if (dialog.isShowing) onRefresh()
        }
    }

    private var requestedCoreOnce = false
    private var requestedNotifOnce = false

    fun evaluate(context: Context, ar: Boolean): List<HealthItem> {
        val items = ArrayList<HealthItem>(5)

        // 1. Default Dialer Role
        val isDialer = Dialer.isDefault(context) ||
            (Build.VERSION.SDK_INT >= 29 &&
                context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true)
        items.add(
            HealthItem(
                id = "dialer",
                title = if (ar) "تطبيق الهاتف الافتراضي" else "Default Dialer Role",
                subtitle = if (ar) "مطلوب لعرض شاشة المكالمات وإدارة الاتصال" else "Required to handle calls and show the in-call UI",
                ready = isDialer,
                fixAction = { act -> requestDialerRole(act) }
            )
        )

        // 2. Lock-Screen Call UI (Full-Screen Intent — critical on API 34+ / Honor / MagicOS)
        val nm = context.getSystemService(NotificationManager::class.java)
        val fsiReady = if (Build.VERSION.SDK_INT >= 34) {
            nm?.canUseFullScreenIntent() == true
        } else {
            true
        }
        items.add(
            HealthItem(
                id = "fsi",
                title = if (ar) "شاشة المكالمة عند القفل (ملء الشاشة)" else "Lock-Screen Call UI (Full-Screen Intent)",
                subtitle = if (ar) "يسمح بظهور المكالمة الواردة فوق شاشة القفل" else "Allows incoming calls to wake and display on lock screen",
                ready = fsiReady,
                fixAction = { act -> openFullScreenIntentSettings(act) }
            )
        )

        // 3. Battery Optimization Exemption
        val pm = context.getSystemService(PowerManager::class.java)
        val batteryReady = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        items.add(
            HealthItem(
                id = "battery",
                title = if (ar) "استثناء تحسين البطارية" else "Battery Optimization Exemption",
                subtitle = if (ar) "يمنع إيقاف شاشة المكالمات أو التذكيرات في الخلفية" else "Prevents the system from delaying incoming call alerts",
                ready = batteryReady,
                fixAction = { act -> openBatteryOptimizationSettings(act) }
            )
        )

        // 4. Notifications
        val notifPermOk = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val notifReady = notifPermOk && (nm?.areNotificationsEnabled() == true)
        items.add(
            HealthItem(
                id = "notifications",
                title = if (ar) "الإشعارات" else "Notifications",
                subtitle = if (ar) "لإشعارات المكالمات الواردة والفائتة والتذكيرات" else "Needed for incoming calls, missed calls, and reminders",
                ready = notifReady,
                fixAction = { act -> fixNotifications(act) }
            )
        )

        // 5. Core Call & Contacts Permissions
        val missingCore = CORE_PERMISSIONS.filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        val grantedCount = CORE_PERMISSIONS.size - missingCore.size
        val coreReady = missingCore.isEmpty()
        items.add(
            HealthItem(
                id = "core_perms",
                title = if (ar) "أذونات المكالمات وجهات الاتصال" else "Core Call & Contacts Permissions",
                subtitle = if (coreReady) {
                    if (ar) "تم منح جميع الأذونات الأساسية (${CORE_PERMISSIONS.size}/${CORE_PERMISSIONS.size})"
                    else "All core permissions granted (${CORE_PERMISSIONS.size}/${CORE_PERMISSIONS.size})"
                } else {
                    if (ar) "تم منح $grantedCount من ${CORE_PERMISSIONS.size} (الاتصال، السجل، جهات الاتصال)"
                    else "$grantedCount/${CORE_PERMISSIONS.size} granted (Call, Phone State, Call Log, Contacts)"
                },
                ready = coreReady,
                fixAction = { act -> fixCorePermissions(act, missingCore) }
            )
        )

        // 6. Bluetooth headset names (API 31+)
        if (Build.VERSION.SDK_INT >= 31) {
            val btOk = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            items.add(
                HealthItem(
                    id = "bluetooth",
                    title = if (ar) "أسماء سماعات البلوتوث" else "Bluetooth Headset Names",
                    subtitle = if (ar) "لعرض اسم السماعة المتصلة أثناء المكالمة" else "Shows the connected Bluetooth device name in calls",
                    ready = btOk,
                    fixAction = { act ->
                        act.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_PERMS)
                    }
                )
            )
        }

        return items
    }

    fun summary(context: Context, ar: Boolean): Pair<String, Boolean> {
        val items = evaluate(context, ar)
        val readyCount = items.count { it.ready }
        val allReady = readyCount == items.size
        val text = if (allReady) {
            if (ar) "جاهز ($readyCount/${items.size})" else "Ready ($readyCount/${items.size})"
        } else {
            val missing = items.size - readyCount
            if (ar) "يحتاج إعداد ($missing)" else "Needs setup ($missing)"
        }
        return text to allReady
    }

    fun showSheet(activity: SahlActivity): SheetHandle {
        val ar = activity.resources.configuration.locales[0].language == "ar"
        val dialog = Dialog(activity)
        val amberText = 0xFFB45309.toInt()
        val amberBg = 0x24F59E0B
        val amberStroke = 0x66F59E0B
        val greenBg = 0x201E9E63
        val greenStroke = 0x661E9E63

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val r = 26f * activity.dp
            background = GradientDrawable().apply {
                setColor(activity.col(R.color.card))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(activity.px(1), activity.col(R.color.line))
            }
            setPadding(activity.px(16), activity.px(10), activity.px(16), activity.px(16))
        }

        // Drag handle
        box.addView(
            View(activity).apply { background = activity.round(activity.col(R.color.line), 3f) },
            LinearLayout.LayoutParams(activity.px(36), activity.px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = activity.px(10)
            }
        )

        // Header row with title + summary badge
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.px(4), 0, activity.px(4), activity.px(10))
        }
        headerRow.addView(
            activity.text(
                if (ar) "الإعداد والأذونات" else "Setup & Permissions",
                18f,
                activity.col(R.color.text),
                true
            ).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val summaryBadge = activity.text("", 12f, activity.col(R.color.ok), true).apply {
            setPadding(activity.px(10), activity.px(4), activity.px(10), activity.px(4))
        }
        headerRow.addView(summaryBadge)
        box.addView(headerRow, LinearLayout.LayoutParams(-1, -2))

        val listContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = true
            addView(listContainer)
        }
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))

        val closeBtn = activity.pillButton(if (ar) "تم" else "Done", SahlActivity.PillStyle.TONAL) {
            dialog.dismiss()
        }
        box.addView(closeBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.px(12) })

        fun populate() {
            listContainer.removeAllViews()
            val items = evaluate(activity, ar)
            val readyCount = items.count { it.ready }
            val allReady = readyCount == items.size
            summaryBadge.text = if (allReady) {
                if (ar) "جاهز · $readyCount/${items.size}" else "Ready · $readyCount/${items.size}"
            } else {
                if (ar) "يحتاج إعداد · $readyCount/${items.size}" else "Needs setup · $readyCount/${items.size}"
            }
            summaryBadge.setTextColor(if (allReady) activity.col(R.color.ok) else amberText)
            summaryBadge.background = activity.round(
                if (allReady) greenBg else amberBg,
                14f,
                if (allReady) greenStroke else amberStroke
            )

            for (item in items) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = activity.round(activity.col(R.color.tonal), 18f, activity.col(R.color.line))
                    setPadding(activity.px(14), activity.px(12), activity.px(14), activity.px(12))
                }
                val top = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPaddingRelative(0, 0, activity.px(10), 0)
                }
                info.addView(activity.text(item.title, 14.5f, activity.col(R.color.text), true))
                info.addView(
                    activity.text(item.subtitle, 12.5f, activity.col(R.color.sub)).apply {
                        setPadding(0, activity.px(2), 0, 0)
                    }
                )
                top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

                val statusLabel = if (item.ready) {
                    if (ar) "جاهز" else "Ready"
                } else {
                    if (ar) "يحتاج إعداد" else "Needs setup"
                }
                val badge = activity.text(
                    statusLabel,
                    11.5f,
                    if (item.ready) activity.col(R.color.ok) else amberText,
                    true
                ).apply {
                    background = activity.round(
                        if (item.ready) greenBg else amberBg,
                        12f,
                        if (item.ready) greenStroke else amberStroke
                    )
                    setPadding(activity.px(10), activity.px(4), activity.px(10), activity.px(4))
                    maxLines = 1
                }
                top.addView(badge)
                card.addView(top, LinearLayout.LayoutParams(-1, -2))

                if (!item.ready) {
                    val fixBtn = activity.pillButton(
                        if (ar) "إصلاح" else "Fix",
                        SahlActivity.PillStyle.PRIMARY
                    ) {
                        item.fixAction(activity)
                    }.apply {
                        textSize = 13f
                        setPadding(activity.px(16), activity.px(8), activity.px(16), activity.px(8))
                    }
                    card.addView(
                        fixBtn,
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.px(10) }
                    )
                }

                listContainer.addView(
                    card,
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.px(8) }
                )
            }
        }

        populate()

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(0))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
            }
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        activity.applySheetInsets(box, activity.px(16))
        dialog.show()
        box.requestApplyInsets()

        return SheetHandle(dialog) { populate() }
    }

    @Suppress("DEPRECATION")
    internal fun requestDialerRole(activity: Activity) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = activity.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                    activity.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_ROLE_DIALER)
                    return
                }
            }
            activity.startActivityForResult(
                Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, activity.packageName),
                REQ_ROLE_DIALER
            )
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            } catch (_: Exception) { }
        }
    }

    private fun openFullScreenIntentSettings(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${activity.packageName}"))
                )
                return
            } catch (_: Exception) { }
        }
        openNotificationSettings(activity)
    }

    private fun openBatteryOptimizationSettings(activity: Activity) {
        try {
            activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            return
        } catch (_: Exception) { }
        openAppDetails(activity)
    }

    private fun fixNotifications(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !requestedNotifOnce
        ) {
            requestedNotifOnce = true
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERMS)
            return
        }
        openNotificationSettings(activity)
    }

    private fun fixCorePermissions(activity: Activity, missing: List<String>) {
        if (missing.isEmpty()) return
        if (!requestedCoreOnce) {
            requestedCoreOnce = true
            activity.requestPermissions(missing.toTypedArray(), REQ_PERMS)
            return
        }
        openAppDetails(activity)
    }

    private fun openNotificationSettings(activity: Activity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            )
            return
        } catch (_: Exception) { }
        openAppDetails(activity)
    }

    private fun openAppDetails(activity: Activity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
            )
        } catch (_: Exception) { }
    }
}
