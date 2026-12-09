package com.sahl.phone

import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import java.text.Collator
import kotlin.math.roundToInt
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Installed Union activities are discovered at runtime; legacy apps remain visible. */
object SahlUnionApps {
    private data class UnionApp(
        val pkgs: List<String>,
        val en: String,
        val ar: String,
        val repo: String
    )

    private val apps = listOf(
        UnionApp(listOf("com.sahl.phone"), "Phone", "الهاتف", "SahlPhone"),
        UnionApp(listOf("com.sahl.contacts"), "Contacts", "الجهات", "SahlContacts"),
        UnionApp(listOf("com.sahl.messages"), "Messages", "الرسائل", "SahlMessages"),
        UnionApp(listOf("com.sahl.camera"), "Camera", "الكاميرا", "SahlCamera"),
        UnionApp(listOf("com.sahl.gallery"), "Gallery", "المعرض", "SahlGallery"),
        UnionApp(listOf("com.sahl.files"), "Files", "الملفات", "SahlFiles"),
        UnionApp(listOf("com.sahl.adhan"), "Adhan", "الأذان", "SahlAdhan"),
        UnionApp(listOf("com.sahl.qibla", "com.aly.trueqibla"), "Qibla", "القبلة", "SahlQibla"),
        UnionApp(listOf("com.sahl.tasks"), "Tasks", "المهام", "SahlTasks"),
        UnionApp(listOf("com.sahl.voice"), "Voice", "الصوت", "SahlVoice"),
        UnionApp(listOf("com.sahl.tools"), "Tools", "الأدوات", "SahlTools"),
        UnionApp(listOf("com.aly.sahlsync"), "Sync", "المزامنة", "SahlSync"),
        UnionApp(listOf("com.aly.sahlpdf", "com.sahl.pdf"), "PDF", "PDF", "SahlPDF"),
        UnionApp(listOf("com.sahl.home"), "Theme", "الثيم", "SahlHome")
    )

    private const val ACTION = "com.sahl.action.UNION_APP"
    private const val LABEL = "com.sahl.union.short_label"
    private const val ORDER = "com.sahl.union.order"

    private data class Entry(val pkg: String, val label: String, val order: Int, val intent: Intent)

    @Suppress("DEPRECATION")
    private fun discover(c: Context): List<Entry> {
        val pm = c.packageManager
        val locale = c.resources.configuration.locales[0]
        val ar = locale.language == "ar"
        val flags = PackageManager.GET_META_DATA or PackageManager.MATCH_DEFAULT_ONLY
        val query = Intent(ACTION)
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else pm.queryIntentActivities(query, flags)
        val entries = linkedMapOf<String, Entry>()
        val collator = Collator.getInstance(locale)
        for (r in resolved.sortedWith(compareBy({ it.activityInfo.packageName }, { it.activityInfo.name }))) {
            val a = r.activityInfo
            if (a.packageName == c.packageName || !a.exported || !a.enabled) continue
            val legacy = apps.firstOrNull { a.packageName in it.pkgs }
            val id = a.metaData?.getInt(LABEL, 0) ?: 0
            val localized = if (id != 0) runCatching {
                val config = android.content.res.Configuration(c.resources.configuration)
                c.createPackageContext(a.packageName, 0).createConfigurationContext(config).resources.getString(id)
            }.getOrNull() else null
            val label = localized?.takeIf { it.isNotBlank() }
                ?: legacy?.let { if (ar) it.ar else it.en }
                ?: r.loadLabel(pm).toString()
            val order = a.metaData?.getInt(ORDER, legacyOrder(a.packageName)) ?: legacyOrder(a.packageName)
            val entry = Entry(a.packageName, label, order, Intent(ACTION).setComponent(ComponentName(a.packageName, a.name)))
            val previous = entries[a.packageName]
            if (previous == null || entry.order < previous.order) entries[a.packageName] = entry
        }
        for (app in apps) for (pkg in app.pkgs) {
            if (pkg == c.packageName || pkg in entries) continue
            val launch = pm.getLaunchIntentForPackage(pkg) ?: continue
            entries[pkg] = Entry(pkg, if (ar) app.ar else app.en, legacyOrder(pkg), launch)
        }
        return entries.values.sortedWith(Comparator { a, b ->
            val order = a.order.compareTo(b.order)
            if (order != 0) order else {
                val label = collator.compare(a.label, b.label)
                if (label != 0) label else a.pkg.compareTo(b.pkg)
            }
        })
    }

    private fun legacyOrder(pkg: String): Int = when (pkg) {
        "com.sahl.phone" -> 10
        "com.sahl.contacts" -> 20
        "com.sahl.messages" -> 30
        "com.sahl.camera" -> 40
        "com.sahl.gallery" -> 50
        "com.sahl.adhan" -> 60
        "com.sahl.tasks" -> 70
        "com.sahl.voice" -> 80
        "com.sahl.tools" -> 90
        "com.sahl.pdf", "com.aly.sahlpdf" -> 100
        "com.sahl.files" -> 110
        else -> 1000
    }

    fun strip(c: Context, textColor: Int = c.getColor(R.color.sub)): View {
        val pm = c.packageManager
        val density = c.resources.displayMetrics.density
        fun px(v: Float) = (v * density).roundToInt()
        val ar = c.resources.configuration.locales[0].language == "ar"
        val font = c.resources.getFont(R.font.thmanyah)
        fun label(value: String) = TextView(c).apply {
            text = value
            textSize = 12f
            typeface = font
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(px(4f), px(4f), px(4f), 0)
        }
        fun tile(name: String, icon: android.graphics.drawable.Drawable?, action: () -> Unit): View =
            LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(px(4f), px(4f), px(4f), px(4f))
                isFocusable = true
                contentDescription = name
                setOnClickListener { action() }
                addView(FrameLayout(c).apply {
                    background = GradientDrawable().apply {
                        setColor(0xFF0E4D3B.toInt())
                        cornerRadius = px(14f).toFloat()
                        setStroke(px(1.5f), 0xFFD4A359.toInt())
                    }
                    addView(ImageView(c).apply {
                        setImageDrawable(icon ?: c.getDrawable(R.drawable.ic_add))
                        if (icon == null) setColorFilter(0xFFD4A359.toInt())
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }, FrameLayout.LayoutParams(px(38f), px(38f), Gravity.CENTER))
                }, LinearLayout.LayoutParams(px(56f), px(56f)))
                addView(label(name), LinearLayout.LayoutParams(-2, -2))
            }
        fun scroll(items: List<View>) = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                items.forEach { addView(it, LinearLayout.LayoutParams(-2, -2)) }
            })
        }
        val installed = discover(c)
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            if (installed.isEmpty()) addView(label(c.getString(R.string.union_installed_empty)))
            else addView(scroll(installed.map { entry ->
                tile(entry.label, runCatching { pm.getApplicationIcon(entry.pkg) }.getOrNull()) {
                    try { c.startActivity(entry.intent) } catch (_: Exception) {
                        Toast.makeText(c, R.string.union_open_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }))
            val missing = apps.filter { app ->
                c.packageName !in app.pkgs && app.pkgs.none { pkg ->
                    installed.any { it.pkg == pkg } || runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
                }
            }
            if (missing.isNotEmpty()) {
                addView(label(c.getString(R.string.union_install_apps)).apply {
                    gravity = Gravity.START
                    setPadding(0, px(12f), 0, px(4f))
                })
                addView(scroll(missing.map { app ->
                    tile(if (ar) app.ar else app.en, null) { openLatestApk(c, app, ar) }
                }))
            }
        }
    }

    private fun openLatestApk(c: Context, app: UnionApp, ar: Boolean) {
        val appCtx = c.applicationContext
        Toast.makeText(
            appCtx,
            c.getString(R.string.union_downloading, if (ar) app.ar else app.en),
            Toast.LENGTH_SHORT
        ).show()

        Thread {
            val fallback = "https://github.com/AliSherif1309/${app.repo}/releases/latest"
            val target = try {
                val con = (URL("https://api.github.com/repos/AliSherif1309/${app.repo}/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "SahlUnion")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (con.responseCode in 200..299) {
                    val body = con.inputStream.bufferedReader().readText()
                    val assets = JSONObject(body).optJSONArray("assets")
                    var apkUrl: String? = null
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            val name = a.optString("name", "")
                            if (name.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = a.optString("browser_download_url", "").takeIf { it.isNotEmpty() }
                                break
                            }
                        }
                    }
                    apkUrl ?: fallback
                } else fallback
            } catch (_: Exception) {
                fallback
            }

            Handler(Looper.getMainLooper()).post {
                try {
                    appCtx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) { }
            }
        }.start()
    }
}
