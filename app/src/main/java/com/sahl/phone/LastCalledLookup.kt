package com.sahl.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/** Lightweight call-log entry used for pure-JVM matching and unit tests. */
data class CallEntry(val number: String, val dateMs: Long)

/** Resolved most-recently-called number for a multi-number contact. */
data class LastCalledMatch(
    val contactNumber: String,
    val normalizedKey: String,
    val dateMs: Long
)

/**
 * Pure matching, ordering, and EN/AR recency formatting helpers for multi-number contacts.
 */
object LastCalledLookup {
    private const val LRI = "\u2066"
    private const val PDI = "\u2069"

    /**
     * Maps each distinct non-empty [Norm.phoneKey] to the first contact-formatted number carrying it.
     */
    fun distinctPhoneKeys(numbers: List<String>): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for (raw in numbers) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val key = Norm.phoneKey(trimmed)
            if (key.isEmpty()) continue
            if (key !in out) out[key] = trimmed
        }
        return out
    }

    /** True only when the contact has 2 or more distinct normalized phone numbers. */
    fun hasMultipleDistinctNumbers(numbers: List<String>): Boolean = distinctPhoneKeys(numbers).size >= 2

    /** Builds a lookup map of normalized phone key -> most recent call timestamp (epoch ms). */
    fun indexLatestCallDatesByKey(entries: Iterable<CallEntry>): Map<String, Long> {
        val latest = HashMap<String, Long>()
        for (entry in entries) {
            if (entry.dateMs <= 0L) continue
            val key = Norm.phoneKey(entry.number)
            if (key.isEmpty()) continue
            val prev = latest[key]
            if (prev == null || entry.dateMs > prev) latest[key] = entry.dateMs
        }
        return latest
    }

    /**
     * Resolves the most recently called number among [contactNumbers] from [callEntries].
     * Returns null for single-number contacts (< 2 distinct normalized keys) or when no call matches.
     */
    fun findLastCalled(contactNumbers: List<String>, callEntries: Iterable<CallEntry>): LastCalledMatch? {
        val keyToContact = distinctPhoneKeys(contactNumbers)
        if (keyToContact.size < 2) return null

        var bestKey: String? = null
        var bestDate = Long.MIN_VALUE
        for (entry in callEntries) {
            if (entry.dateMs <= 0L) continue
            val key = Norm.phoneKey(entry.number)
            if (key.isEmpty() || key !in keyToContact) continue
            if (entry.dateMs > bestDate) {
                bestDate = entry.dateMs
                bestKey = key
            }
        }
        val matchedKey = bestKey ?: return null
        return LastCalledMatch(
            contactNumber = keyToContact.getValue(matchedKey),
            normalizedKey = matchedKey,
            dateMs = bestDate
        )
    }

    /**
     * Fast O(k) resolution against a pre-indexed map of normalized phone key -> latest call date.
     * Returns null for single-number contacts (< 2 distinct normalized keys) or when no call matches.
     */
    fun resolveFromIndex(contactNumbers: List<String>, latestDateByKey: Map<String, Long>): LastCalledMatch? {
        if (latestDateByKey.isEmpty()) return null
        val keyToContact = distinctPhoneKeys(contactNumbers)
        if (keyToContact.size < 2) return null

        var bestKey: String? = null
        var bestDate = Long.MIN_VALUE
        for (key in keyToContact.keys) {
            val date = latestDateByKey[key] ?: continue
            if (date > 0L && date > bestDate) {
                bestDate = date
                bestKey = key
            }
        }
        val matchedKey = bestKey ?: return null
        return LastCalledMatch(
            contactNumber = keyToContact.getValue(matchedKey),
            normalizedKey = matchedKey,
            dateMs = bestDate
        )
    }

    /** True when [number] normalizes to the same phone key as [match]. */
    fun isLastCalledNumber(number: String, match: LastCalledMatch?): Boolean {
        if (match == null) return false
        val key = Norm.phoneKey(number)
        return key.isNotEmpty() && key == match.normalizedKey
    }

    /**
     * Places the last-called number first while preserving the relative order of all other numbers.
     */
    fun orderNumbersWithLastCalledFirst(numbers: List<String>, match: LastCalledMatch?): List<String> {
        if (match == null || numbers.size < 2) return numbers
        val idx = numbers.indexOfFirst { isLastCalledNumber(it, match) }
        if (idx <= 0) return numbers
        val out = ArrayList<String>(numbers.size)
        out.add(numbers[idx])
        for (i in numbers.indices) {
            if (i != idx) out.add(numbers[i])
        }
        return out
    }

    /** Converts ASCII digits in [value] to Arabic-Indic digits (٠١٢٣٤٥٦٧٨٩). */
    fun toArabicDigits(value: Long): String {
        val raw = value.toString()
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            sb.append(if (ch in '0'..'9') ('\u0660' + (ch - '0')) else ch)
        }
        return sb.toString()
    }

    /**
     * Formats relative recency in English or Arabic:
     * - Today / اليوم
     * - Yesterday / أمس
     * - 3d ago / منذ ٣ أيام (with Arabic dual/plural forms)
     * - 2mo ago / منذ شهرين, 1y ago / منذ سنة
     */
    fun formatRecency(
        dateMs: Long,
        nowMs: Long,
        arabic: Boolean,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val callDay = Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(callDay, today)
        if (days <= 0L) return if (arabic) "اليوم" else "Today"
        if (days == 1L) return if (arabic) "أمس" else "Yesterday"
        if (days < 30L) {
            return if (arabic) {
                when {
                    days == 2L -> "منذ يومين"
                    days in 3L..10L -> "منذ ${toArabicDigits(days)} أيام"
                    else -> "منذ ${toArabicDigits(days)} يومًا"
                }
            } else {
                "${days}d ago"
            }
        }
        if (days < 365L) {
            val months = (days / 30L).coerceAtLeast(1L)
            return if (arabic) {
                when {
                    months == 1L -> "منذ شهر"
                    months == 2L -> "منذ شهرين"
                    months in 3L..10L -> "منذ ${toArabicDigits(months)} أشهر"
                    else -> "منذ ${toArabicDigits(months)} شهرًا"
                }
            } else {
                "${months}mo ago"
            }
        }
        val years = (days / 365L).coerceAtLeast(1L)
        return if (arabic) {
            when {
                years == 1L -> "منذ سنة"
                years == 2L -> "منذ سنتين"
                years in 3L..10L -> "منذ ${toArabicDigits(years)} سنوات"
                else -> "منذ ${toArabicDigits(years)} سنة"
            }
        } else {
            "${years}y ago"
        }
    }

    /**
     * Wraps a phone number in Unicode Left-to-Right Isolate (LRI/PDI) so `+974 ...` renders cleanly
     * inside both RTL Arabic and LTR English subtitles.
     */
    fun isolateLtrNumber(number: String): String = "$LRI${number.trim()}$PDI"

    /** Formats the compact Contacts-row subtitle for a multi-number contact's last-called match. */
    fun formatSubtitle(
        match: LastCalledMatch,
        nowMs: Long,
        arabic: Boolean,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val num = isolateLtrNumber(match.contactNumber)
        val recency = formatRecency(match.dateMs, nowMs, arabic, zone)
        return if (arabic) "آخر اتصال: $num · $recency" else "Last: $num · $recency"
    }
}

/**
 * In-memory cache of the latest CallLog timestamp per normalized phone key, plus memoized
 * per-contact lookups so Contacts list scrolling performs zero ContentResolver queries.
 */
object ContactLastCalledCache {
    private object NoMatch

    @Volatile
    private var latestDateByKey: Map<String, Long> = emptyMap()

    private val contactMemo = ConcurrentHashMap<String, Any>()

    /**
     * Safely queries [CallLog.Calls] for the latest call timestamp per normalized phone key.
     * Guarded against missing `READ_CALL_LOG` permission and SecurityException.
     * Must be called off the UI thread.
     *
     * @return true if the cached index changed.
     */
    fun refresh(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return replaceIndex(emptyMap())
        }
        val fresh = HashMap<String, Long>()
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cur ->
                val numIdx = cur.getColumnIndex(CallLog.Calls.NUMBER)
                val dateIdx = cur.getColumnIndex(CallLog.Calls.DATE)
                if (numIdx >= 0 && dateIdx >= 0) {
                    while (cur.moveToNext()) {
                        val number = cur.getString(numIdx) ?: continue
                        val date = cur.getLong(dateIdx)
                        if (date <= 0L) continue
                        val key = Norm.phoneKey(number)
                        if (key.isEmpty()) continue
                        val prev = fresh[key]
                        if (prev == null || date > prev) fresh[key] = date
                    }
                }
            }
        } catch (_: SecurityException) {
            return replaceIndex(emptyMap())
        } catch (_: Exception) {
            return false
        }
        return replaceIndex(fresh)
    }

    /**
     * Merges in-memory [Recent] entries (e.g., cached recents on startup or optimistic outgoing calls)
     * so newly placed calls reflect immediately before the full CallLog scan finishes.
     *
     * @return true if any timestamp advanced.
     */
    fun mergeRecents(recents: List<Recent>): Boolean {
        if (recents.isEmpty()) return false
        val current = latestDateByKey
        var updated: HashMap<String, Long>? = null
        for (r in recents) {
            if (r.number.isBlank() || r.date <= 0L) continue
            val key = Norm.phoneKey(r.number)
            if (key.isEmpty()) continue
            val prev = (updated ?: current)[key]
            if (prev == null || r.date > prev) {
                if (updated == null) updated = HashMap(current)
                updated[key] = r.date
            }
        }
        if (updated == null) return false
        latestDateByKey = updated
        contactMemo.clear()
        return true
    }

    /** Pure in-memory O(1) lookup for [PeopleAdapter] rows and the number picker sheet. */
    fun lookupCached(contactId: Long, numbers: List<String>): LastCalledMatch? {
        if (numbers.size < 2) return null
        val index = latestDateByKey
        if (index.isEmpty()) return null
        val memoKey = buildMemoKey(contactId, numbers)
        val cached = contactMemo[memoKey]
        if (cached != null) return cached as? LastCalledMatch
        val resolved = LastCalledLookup.resolveFromIndex(numbers, index)
        contactMemo[memoKey] = resolved ?: NoMatch
        return resolved
    }

    /** Clears all cached call-log data (useful in tests or when permission is revoked). */
    fun clear() {
        latestDateByKey = emptyMap()
        contactMemo.clear()
    }

    private fun replaceIndex(next: Map<String, Long>): Boolean {
        if (next == latestDateByKey) return false
        latestDateByKey = next
        contactMemo.clear()
        return true
    }

    private fun buildMemoKey(contactId: Long, numbers: List<String>): String {
        val sb = StringBuilder(32)
        sb.append(contactId)
        for (n in numbers) {
            sb.append('|').append(n)
        }
        return sb.toString()
    }
}
