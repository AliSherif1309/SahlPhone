package com.sahl.phone

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract

/**
 * Sahl Union doors of Sahl Phone (only Sahl-signed apps can open them):
 *   content://com.sahl.phone.union/recent?limit=30          -> distinct recent numbers (number, date)
 *   content://com.sahl.phone.union/history/<number>?limit=20 -> number, type, date, duration
 *   action com.sahl.phone.action.CALL (extra "number")      -> places the call (asks SIM if needed)
 */
class UnionProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val c = context ?: return null
        val limit = uri.getQueryParameter("limit")?.toIntOrNull()?.coerceIn(1, 500) ?: 30
        return try {
            when (uri.pathSegments.firstOrNull()) {
                "recent" -> {
                    val out = MatrixCursor(arrayOf("number", "date"))
                    val seen = HashSet<String>()
                    c.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                        null, null, CallLog.Calls.DATE + " DESC")?.use {
                        while (it.moveToNext() && out.count < limit) {
                            val n = it.getString(0) ?: continue
                            if (n.isBlank() || !seen.add(Norm.phoneKey(n))) continue
                            out.addRow(arrayOf<Any>(n, it.getLong(1)))
                        }
                    }
                    out
                }
                "history" -> {
                    val out = MatrixCursor(arrayOf("number", "type", "date", "duration"))
                    val raw = uri.pathSegments.getOrNull(1) ?: return out
                    val key = Norm.phoneKey(raw)
                    if (key.isEmpty()) return out
                    val (sel, selArgs) = CallLogSql.suffixSelection(CallLog.Calls.NUMBER, raw)
                    c.contentResolver.query(CallLog.Calls.CONTENT_URI,
                        arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                        sel, selArgs, CallLog.Calls.DATE + " DESC")?.use {
                        while (it.moveToNext() && out.count < limit) {
                            val n = it.getString(0) ?: continue
                            if (Norm.phoneKey(n) == key) out.addRow(arrayOf<Any>(n, it.getInt(1), it.getLong(2), it.getLong(3)))
                        }
                    }
                    out
                }
                // Sahl Search: numbers/names in your call history and your call notes
                "search" -> {
                    val out = MatrixCursor(arrayOf("kind", "title", "subtitle", "date", "action", "key", "value", "package"))
                    val q = uri.getQueryParameter("q") ?: return out
                    val t = Norm.text(q).trim(); val dq = Norm.digits(q)
                    if (t.length < 2) return out
                    val noteKeys = CallNotes.numbersMatching(c, q)
                    val seen = HashSet<String>()
                    c.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
                        null, null, CallLog.Calls.DATE + " DESC")?.use {
                        var n = 0
                        while (it.moveToNext() && n++ < 3000 && out.count < 12) {
                            val num = it.getString(0) ?: continue; val k = Norm.phoneKey(num)
                            if (k.isEmpty() || k in seen) continue
                            val name = it.getString(1) ?: ""
                            val byNote = k in noteKeys
                            if (byNote || (dq.length >= 3 && Norm.digits(num).contains(dq)) || (name.isNotBlank() && Norm.text(name).contains(t))) {
                                seen.add(k)
                                out.addRow(arrayOf<Any>(if (byNote) "note" else "call", name.ifBlank { num },
                                    if (byNote) Sahl.wrap(c).getString(R.string.found_in_note) else num, it.getLong(2),
                                    "com.sahl.phone.action.DETAILS", "number", num, c.packageName))
                            }
                        }
                    }
                    out
                }
                // Fetched carrier/network display name for an unsaved number (name, saved)
                "fetched" -> {
                    val out = MatrixCursor(arrayOf("name", "saved"))
                    val num = uri.pathSegments.getOrNull(1) ?: return out
                    var who = Lookup.caller(c, num)
                    if (who.name == null) {
                        val key = Norm.phoneKey(num)
                        val (sel, selArgs) = CallLogSql.suffixSelection(CallLog.Calls.NUMBER, num)
                        if (key.isNotEmpty()) c.contentResolver.query(CallLog.Calls.CONTENT_URI,
                            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME), sel, selArgs, CallLog.Calls.DATE + " DESC")?.use {
                            var checked = 0
                            while (it.moveToNext() && checked++ < 500) {
                                val n = it.getString(0) ?: continue
                                val cn = it.getString(1)?.takeIf { s -> s.isNotBlank() } ?: continue
                                if (Norm.phoneKey(n) == key) {
                                    Lookup.remember(c, num, cn)
                                    who = Lookup.caller(c, num)
                                    break
                                }
                            }
                        }
                    }
                    who.name?.let { name -> out.addRow(arrayOf<Any>(name, if (who.saved) 1 else 0)) }
                    out
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

/** Invisible screen other Sahl apps open to place a call through Sahl Phone. */
class CallActivity : Activity() {
    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(Sahl.wrap(newBase)) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cancelNotifId = intent.getIntExtra("cancel_notif_id", 0)
        if (cancelNotifId != 0) {
            getSystemService(android.app.NotificationManager::class.java)?.cancel(cancelNotifId)
        }
        val n = intent.getStringExtra("number") ?: intent.data?.schemeSpecificPart
        if (n.isNullOrBlank()) { finish(); return }
        Dialer.call(this, n) { finish() }
    }
}

/** Facts about a caller for the call screen. */
data class CallerFacts(
    val count: Int,
    val last: Long,
    val note: String?,
    val starred: Boolean,
    val lastDurationSec: Long = 0L,
    val lastType: Int = 0,
    val missedCount: Int = 0
)

object Facts {
    fun of(c: Context, number: String): CallerFacts {
        val key = Norm.phoneKey(number)
        var count = 0
        var last = 0L
        var lastDurationSec = 0L
        var lastType = 0
        var missedCount = 0
        if (key.isNotEmpty()) try {
            val (sel, selArgs) = CallLogSql.suffixSelection(CallLog.Calls.NUMBER, number)
            c.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.TYPE),
                sel,
                selArgs,
                CallLog.Calls.DATE + " DESC"
            )?.use {
                var seen = 0
                while (it.moveToNext() && seen++ < 3000) {
                    val n = it.getString(0) ?: continue
                    if (Norm.phoneKey(n) == key) {
                        count++
                        val type = it.getInt(3)
                        if (type == CallLog.Calls.MISSED_TYPE) missedCount++
                        if (last == 0L) {
                            last = it.getLong(1)
                            lastDurationSec = it.getLong(2).coerceAtLeast(0L)
                            lastType = type
                        }
                    }
                }
            }
        } catch (e: Exception) { }
        var note: String? = null; var starred = false
        try {
            c.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.STARRED), null, null, null)?.use {
                if (it.moveToFirst()) {
                    val id = it.getLong(0); starred = it.getInt(1) == 1
                    c.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.DATA1),
                        "${ContactsContract.Data.CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?",
                        arrayOf(id.toString(), ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE), null)?.use { n ->
                        while (n.moveToNext()) { val v = n.getString(0); if (!v.isNullOrBlank()) { note = v; break } }
                    }
                }
            }
        } catch (e: Exception) { }
        return CallerFacts(count, last, note, starred, lastDurationSec, lastType, missedCount)
    }
}

/** Cross-app Sahl Union read helpers (gracefully return null/empty when sibling app is absent). */
object Union {
    data class LastSms(val body: String, val dateMs: Long, val outgoing: Boolean)
    data class VipContact(val contactId: Long, val name: String, val number: String)

    fun lastSms(ctx: Context, number: String): LastSms? {
        if (number.isBlank()) return null
        return try {
            val uri = Uri.parse("content://com.sahl.messages.union/history/" + Uri.encode(number) + "?limit=1")
            ctx.contentResolver.query(uri, null, null, null, null)?.use { cur ->
                if (!cur.moveToFirst()) return null
                val bodyIdx = cur.getColumnIndex("body").takeIf { it >= 0 } ?: 0
                val dateIdx = cur.getColumnIndex("date").takeIf { it >= 0 } ?: 1
                val typeIdx = cur.getColumnIndex("type")
                val body = cur.getString(bodyIdx)?.trim().orEmpty()
                if (body.isEmpty()) return null
                val dateMs = if (dateIdx < cur.columnCount) cur.getLong(dateIdx) else 0L
                val outgoing = if (typeIdx >= 0) cur.getInt(typeIdx) == 2 else false
                LastSms(body = body, dateMs = dateMs, outgoing = outgoing)
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Queries Sahl Contacts Keep-in-Touch / VIP contacts when available. */
    fun contactsVips(ctx: Context): List<VipContact> = try {
        val out = ArrayList<VipContact>()
        ctx.contentResolver.query(Uri.parse("${Sahl.CONTACTS_UNION}/vips"), null, null, null, null)?.use { cur ->
            val idIdx = cur.getColumnIndex("id").takeIf { it >= 0 } ?: 0
            val nameIdx = cur.getColumnIndex("name").takeIf { it >= 0 } ?: 1
            val numIdx = cur.getColumnIndex("number").takeIf { it >= 0 } ?: 2
            while (cur.moveToNext()) {
                val id = if (idIdx < cur.columnCount) cur.getLong(idIdx) else 0L
                val num = if (numIdx < cur.columnCount) cur.getString(numIdx)?.trim().orEmpty() else ""
                if (num.isEmpty()) continue
                val name = (if (nameIdx < cur.columnCount) cur.getString(nameIdx)?.trim() else null).orEmpty().ifEmpty { num }
                out.add(VipContact(id, name, num))
            }
        }
        out
    } catch (_: Exception) {
        emptyList()
    }
}
