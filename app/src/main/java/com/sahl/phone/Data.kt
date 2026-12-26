package com.sahl.phone

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.BlockedNumberContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Groups

data class Entry(val contactId: Long, val name: String, val number: String, val photo: String?, val starred: Boolean,
                 val key: String, val t9: String, val digits: String)

data class Person(
    val id: Long, val lookup: String, val name: String, val photo: String?,
    val starred: Boolean, val numbers: List<String>,
    val key: String, val section: String, val digits: String,
    val company: String? = null, val title: String? = null, val note: String? = null,
    val email: String? = null, val nickname: String? = null, val searchBlob: String = ""
) {
    fun matchReason(words: List<String>, c: Context): String? {
        if (words.isEmpty() || words.all { key.contains(it) }) return null
        val fields = listOf(
            R.string.match_company to company,
            R.string.match_title to title,
            R.string.match_nick to nickname,
            R.string.match_email to email,
            R.string.match_note to note
        )
        for ((lbl, raw) in fields) {
            if (raw.isNullOrBlank()) continue
            val norm = Norm.text(raw)
            if (words.all { norm.contains(it) }) return "${c.getString(lbl)}: ${raw.trim().replace('\n', ' ')}"
        }
        return null
    }
}

data class Recent(
    val ids: List<Long>, val number: String, val name: String?, val type: Int, val date: Long,
    val duration: Long, val count: Int, val accountId: String? = null, val subIds: List<String> = emptyList(),
    val numberType: Int = 0, val photoUri: String? = null, val optimistic: Boolean = false
)

object CallLogSql {
    const val MAX_IN_CLAUSE = 500

    /** Splits a list of CallLog IDs into chunks safe for SQLite IN (...) limits. */
    fun chunkIds(ids: List<Long>, chunkSize: Int = MAX_IN_CLAUSE): List<List<Long>> {
        if (ids.isEmpty()) return emptyList()
        val size = chunkSize.coerceAtLeast(1)
        return ids.chunked(size)
    }

    /** Returns (selection, selectionArgs) filtering rows whose phone suffix matches the last 8 digits. */
    fun suffixSelection(column: String, number: String): Pair<String?, Array<String>?> {
        val key = Norm.phoneKey(number)
        if (key.length < 4) return null to null
        return "$column LIKE ?" to arrayOf("%$key")
    }
}

object Data {
    private const val T9 = "22233344455566677778889999"

    /** Maps both Latin and normalized Arabic letters to standard dialpad digits (2..9). */
    fun t9Char(ch: Char): Char = when (ch) {
        in 'a'..'z' -> T9[ch - 'a']
        // Standard Arabic ITU-T E.161-inspired dialpad mapping (after Norm.text normalization)
        'ا', 'ب', 'ت', 'ث', 'ء' -> '2'
        'ج', 'ح', 'خ' -> '3'
        'د', 'ذ', 'ر', 'ز' -> '4'
        'س', 'ش', 'ص', 'ض' -> '5'
        'ط', 'ظ', 'ع', 'غ' -> '6'
        'ف', 'ق', 'ك', 'ل' -> '7'
        'م', 'ن', 'ه' -> '8'
        'و', 'ي' -> '9'
        ' ' -> ' '
        else -> ch
    }

    fun t9(s: String): String {
        val norm = Norm.text(s)
        val sb = StringBuilder(norm.length)
        for (ch in norm) sb.append(t9Char(ch))
        return sb.toString()
    }

    /** One row per (contact, number). */
    fun contacts(c: Context): List<Entry> {
        val out = ArrayList<Entry>()
        val seen = HashSet<String>()
        c.contentResolver.query(Phone.CONTENT_URI,
            arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.PHOTO_THUMBNAIL_URI, Phone.STARRED),
            null, null, null)?.use {
            while (it.moveToNext()) {
                val num = it.getString(2) ?: continue
                val id = it.getLong(0)
                if (!seen.add("$id:" + Norm.phoneKey(num))) continue
                val name = it.getString(1)?.takeIf { s -> s.isNotBlank() } ?: num
                out.add(Entry(id, name, num, it.getString(3), it.getInt(4) == 1, Norm.text(name), t9(name), Norm.digits(num)))
            }
        }
        out.sortWith(compareBy<Entry>({ Norm.group(Norm.section(it.name)) }, { it.key }))
        return out
    }

    /** One row per contact — mirrors Sahl Contacts Repo.list() criteria. */
    fun people(c: Context): List<Person> {
        val cr = c.contentResolver
        val nums = HashMap<Long, MutableList<String>>()
        cr.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.NUMBER), null, null, null)?.use {
            while (it.moveToNext()) {
                val n = it.getString(1) ?: continue
                val l = nums.getOrPut(it.getLong(0)) { mutableListOf() }
                if (l.none { x -> Norm.phoneKey(x) == Norm.phoneKey(n) }) l.add(n)
            }
        }
        val companies = HashMap<Long, String>()
        val titles = HashMap<Long, String>()
        val notes = HashMap<Long, String>()
        val emails = HashMap<Long, String>()
        val nicks = HashMap<Long, String>()
        cr.query(ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1, ContactsContract.Data.DATA4),
            "${ContactsContract.Data.MIMETYPE} IN (?,?,?,?)",
            arrayOf(Organization.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE), null)?.use {
            while (it.moveToNext()) {
                val cid = it.getLong(0)
                val v1 = it.getString(2)?.takeIf { s -> s.isNotBlank() }
                when (it.getString(1)) {
                    Organization.CONTENT_ITEM_TYPE -> {
                        if (v1 != null && cid !in companies) companies[cid] = v1
                        it.getString(3)?.takeIf { s -> s.isNotBlank() }?.let { t -> if (cid !in titles) titles[cid] = t }
                    }
                    Note.CONTENT_ITEM_TYPE -> if (v1 != null && cid !in notes) notes[cid] = v1
                    Email.CONTENT_ITEM_TYPE -> if (v1 != null) emails[cid] = emails[cid]?.let { prev -> "$prev, $v1" } ?: v1
                    Nickname.CONTENT_ITEM_TYPE -> if (v1 != null && cid !in nicks) nicks[cid] = v1
                }
            }
        }
        val out = ArrayList<Person>()
        cr.query(Contacts.CONTENT_URI,
            arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.PHOTO_THUMBNAIL_URI, Contacts.STARRED),
            null, null, null)?.use {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                val n = nums[id] ?: emptyList()
                val name = it.getString(2)?.takeIf { s -> s.isNotBlank() } ?: n.firstOrNull() ?: continue
                val sec = Norm.section(name)
                val dig = n.joinToString(" ") { x -> Norm.digits(x) + " " + Norm.phoneKey(x) }
                val comp = companies[id]; val tit = titles[id]; val nt = notes[id]; val em = emails[id]; val nk = nicks[id]
                val blob = Norm.text(listOfNotNull(comp, tit, nt, em, nk).joinToString(" "))
                out.add(Person(id, it.getString(1) ?: "", name, it.getString(3), it.getInt(4) == 1, n,
                    Norm.text(name), sec, dig, comp, tit, nt, em, nk, blob))
            }
        }
        out.sortWith(compareBy<Person>({ Norm.group(it.section) }, { it.key }))
        return out
    }

    fun groups(c: Context): Map<String, Set<Long>> {
        val byTitle = LinkedHashMap<String, MutableSet<Long>>()
        c.contentResolver.query(Groups.CONTENT_URI, arrayOf(Groups._ID, Groups.TITLE),
            "${Groups.DELETED}=0", null, Groups.TITLE)?.use {
            while (it.moveToNext()) {
                val t = it.getString(1)?.trim() ?: continue
                if (t.isEmpty() || t.startsWith("System Group") || t.startsWith("Starred in") || t == "My Contacts") continue
                if (t.startsWith("Restored from") || t.startsWith("تمت الاستعادة")) continue
                byTitle.getOrPut(t) { mutableSetOf() }.add(it.getLong(0))
            }
        }
        return byTitle
    }

    fun members(c: Context): Map<Long, Set<Long>> {
        val m = HashMap<Long, MutableSet<Long>>()
        c.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID, GroupMembership.GROUP_ROW_ID),
            "${ContactsContract.Data.MIMETYPE}=?", arrayOf(GroupMembership.CONTENT_ITEM_TYPE), null)?.use {
            while (it.moveToNext()) m.getOrPut(it.getLong(1)) { mutableSetOf() }.add(it.getLong(0))
        }
        return m
    }

    fun birthdaysThisMonth(c: Context): Set<Long> {
        val m = "%02d".format(java.time.LocalDate.now().monthValue)
        val out = HashSet<Long>()
        c.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID, Event.START_DATE),
            "${ContactsContract.Data.MIMETYPE}=? AND ${Event.TYPE}=?", arrayOf(Event.CONTENT_ITEM_TYPE, Event.TYPE_BIRTHDAY.toString()), null)?.use {
            while (it.moveToNext()) {
                val d = (it.getString(1) ?: continue).trim()
                val mm = if (d.startsWith("--")) d.drop(2).take(2) else d.drop(5).take(2)
                if (mm == m) out.add(it.getLong(0))
            }
        }
        return out
    }

    fun hiddenLookups(c: Context): Set<String> = try {
        val out = HashSet<String>()
        c.contentResolver.query(Uri.parse("${Sahl.CONTACTS_UNION}/hidden"), null, null, null, null)?.use {
            while (it.moveToNext()) it.getString(0)?.let { k -> out.add(k) }
        }
        out
    } catch (e: Exception) { emptySet() }

    fun setStar(c: Context, id: Long, on: Boolean): Boolean = try {
        c.contentResolver.update(
            Uri.parse("${Sahl.CONTACTS_UNION}/star/$id"),
            ContentValues().apply { put("starred", if (on) 1 else 0) },
            null, null
        ) > 0
    } catch (e: Exception) { false }

    fun contactForNumber(c: Context, number: String): Pair<Long, String>? {
        if (number.isBlank()) return null
        return try {
            c.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.CONTACT_ID, ContactsContract.PhoneLookup.LOOKUP_KEY),
                null, null, null
            )?.use {
                if (it.moveToFirst()) it.getLong(0) to (it.getString(1) ?: "") else null
            }
        } catch (e: Exception) { null }
    }

    private val STANDARD_RECENTS_PROJECTION = arrayOf(
        CallLog.Calls._ID,
        CallLog.Calls.NUMBER,
        CallLog.Calls.CACHED_NAME,
        CallLog.Calls.CACHED_NUMBER_TYPE,
        CallLog.Calls.CACHED_PHOTO_URI,
        CallLog.Calls.TYPE,
        CallLog.Calls.DATE,
        CallLog.Calls.DURATION,
        CallLog.Calls.PHONE_ACCOUNT_ID
    )
    private val OEM_SIM_COLUMNS = arrayOf("subscription_id", "sub_id", "simid")

    private fun queryRecentsCursor(c: Context, rawRowLimit: Int?): android.database.Cursor? {
        val cr = c.contentResolver
        if (Build.VERSION.SDK_INT >= 30 && rawRowLimit != null) {
            val args = Bundle().apply {
                putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(CallLog.Calls.DATE))
                putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                putInt(ContentResolver.QUERY_ARG_LIMIT, rawRowLimit)
            }
            try {
                return cr.query(CallLog.Calls.CONTENT_URI, null, args, null)
            } catch (_: IllegalArgumentException) {
                try {
                    return cr.query(CallLog.Calls.CONTENT_URI, STANDARD_RECENTS_PROJECTION, args, null)
                } catch (_: IllegalArgumentException) {
                } catch (_: UnsupportedOperationException) {
                }
            } catch (_: UnsupportedOperationException) {
            }
        }
        val sort = CallLog.Calls.DATE + " DESC"
        return try {
            cr.query(CallLog.Calls.CONTENT_URI, null, null, null, sort)
        } catch (_: IllegalArgumentException) {
            cr.query(CallLog.Calls.CONTENT_URI, STANDARD_RECENTS_PROJECTION, null, null, sort)
        }
    }

    fun recents(c: Context, limit: Int = RecentsStore.FULL_GROUPED_LIMIT, rawRowLimit: Int? = null): List<Recent> {
        val cursor = queryRecentsCursor(c, rawRowLimit) ?: return emptyList()
        return cursor.use { cur ->
            val idIdx = cur.getColumnIndex(CallLog.Calls._ID)
            val numIdx = cur.getColumnIndex(CallLog.Calls.NUMBER)
            val nameIdx = cur.getColumnIndex(CallLog.Calls.CACHED_NAME)
            val numTypeIdx = cur.getColumnIndex(CallLog.Calls.CACHED_NUMBER_TYPE)
            val photoUriIdx = cur.getColumnIndex(CallLog.Calls.CACHED_PHOTO_URI)
            val typeIdx = cur.getColumnIndex(CallLog.Calls.TYPE)
            val dateIdx = cur.getColumnIndex(CallLog.Calls.DATE)
            val durIdx = cur.getColumnIndex(CallLog.Calls.DURATION)
            val accIdx = cur.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)
            val oemIndices = OEM_SIM_COLUMNS.map { cur.getColumnIndex(it) }.filter { it >= 0 }

            val rows = sequence {
                while (cur.moveToNext()) {
                    val id = if (idIdx >= 0) cur.getLong(idIdx) else 0L
                    val num = if (numIdx >= 0) cur.getString(numIdx) ?: "" else ""
                    val cachedName = if (nameIdx >= 0) cur.getString(nameIdx)?.takeIf { s -> s.isNotBlank() } else null
                    val cachedNumType = if (numTypeIdx >= 0 && !cur.isNull(numTypeIdx)) cur.getInt(numTypeIdx) else 0
                    val cachedPhotoUri = if (photoUriIdx >= 0 && !cur.isNull(photoUriIdx)) {
                        cur.getString(photoUriIdx)?.takeIf { s -> s.isNotBlank() }
                    } else null
                    val type = if (typeIdx >= 0) cur.getInt(typeIdx) else 0
                    val date = if (dateIdx >= 0) cur.getLong(dateIdx) else 0L
                    val dur = if (durIdx >= 0) cur.getLong(durIdx) else 0L
                    val accId = if (accIdx >= 0 && !cur.isNull(accIdx)) cur.getString(accIdx) else null
                    val extraSubIds = if (oemIndices.isEmpty()) emptyList() else {
                        val seen = ArrayList<String>(oemIndices.size)
                        val accTrim = accId?.trim()
                        for (idx in oemIndices) {
                            val v = try {
                                if (!cur.isNull(idx)) cur.getString(idx)?.trim() else null
                            } catch (_: Exception) {
                                null
                            }
                            if (!v.isNullOrEmpty() && v != accTrim && v !in seen) seen.add(v)
                        }
                        seen
                    }
                    yield(
                        RawCallRow(
                            id = id,
                            number = num,
                            cachedName = cachedName,
                            type = type,
                            date = date,
                            duration = dur,
                            accountId = accId,
                            subIds = extraSubIds,
                            cachedNumberType = cachedNumType,
                            cachedPhotoUri = cachedPhotoUri
                        )
                    )
                }
            }
            groupCallLogRows(rows, groupedLimit = limit, rawRowLimit = rawRowLimit)
        }
    }

    fun deleteRecent(c: Context, r: Recent) {
        if (r.ids.isEmpty()) return   // list still loading from cache
        c.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} IN (${r.ids.joinToString(",")})", null)
    }

    fun block(c: Context, number: String): Boolean = try {
        if (!BlockedNumberContract.canCurrentUserBlockNumbers(c)) false
        else {
            c.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) })
            true
        }
    } catch (e: Exception) { false }
}
