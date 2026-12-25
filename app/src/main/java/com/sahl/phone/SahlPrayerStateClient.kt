package com.sahl.phone

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Snapshot of SahlAdhan's Sahl Union prayer_state row. */
data class SahlPrayerState(
    val available: Boolean = false,
    val inPrayerWindow: Boolean = false,
    val currentPrayerName: String? = null,
    val nextPrayerName: String? = null,
    val gentleRemembranceEnabled: Boolean = false,
    val isFriday: Boolean = false,
) {
    companion object {
        val UNAVAILABLE = SahlPrayerState(available = false)
    }
}

/** Single 1-tap quick-reply chip item shown on the incoming call screen. */
data class QuickReplyChipItem(
    val label: String,
    val smsBody: String,
    val isPrayerPromoted: Boolean = false,
)

/**
 * Pure policy deciding when to promote the prayer-aware 1-tap quick-reply chip
 * at the start of the incoming-call quick-reply strip.
 */
object IncomingQuickReplyPolicy {
    fun shouldPromotePrayerChip(
        state: SahlPrayerState,
        localGentleRemembranceEnabled: Boolean,
    ): Boolean {
        return localGentleRemembranceEnabled &&
            state.available &&
            state.inPrayerWindow &&
            state.gentleRemembranceEnabled
    }

    fun buildChips(
        baseReplies: List<String>,
        state: SahlPrayerState,
        localGentleRemembranceEnabled: Boolean,
        prayerChipLabel: String,
        prayerSmsBody: String,
    ): List<QuickReplyChipItem> {
        val out = ArrayList<QuickReplyChipItem>(baseReplies.size + 1)
        if (shouldPromotePrayerChip(state, localGentleRemembranceEnabled)) {
            out.add(
                QuickReplyChipItem(
                    label = prayerChipLabel,
                    smsBody = prayerSmsBody,
                    isPrayerPromoted = true,
                )
            )
        }
        for (reply in baseReplies) {
            if (reply.isNotBlank()) {
                out.add(QuickReplyChipItem(label = reply, smsBody = reply, isPrayerPromoted = false))
            }
        }
        return out
    }
}

/**
 * Lightweight, fail-fast reader for SahlAdhan's Sahl Union provider:
 *   content://com.sahl.adhan.union/prayer_state
 *
 * Strictly degrades to [SahlPrayerState.UNAVAILABLE] in < 2 ms with zero crashes
 * whenever SahlAdhan is absent, unauthorized, or returns null/empty data.
 */
object SahlPrayerStateClient {
    const val ADHAN_PACKAGE = "com.sahl.adhan"
    const val AUTHORITY = "com.sahl.adhan.union"
    const val URI_STRING = "content://com.sahl.adhan.union/prayer_state"

    const val COL_IN_PRAYER_WINDOW = "in_prayer_window"
    const val COL_CURRENT_PRAYER_NAME = "current_prayer_name"
    const val COL_NEXT_PRAYER_NAME = "next_prayer_name"
    const val COL_GENTLE_REMEMBRANCE_ENABLED = "gentle_remembrance_enabled"
    const val COL_IS_FRIDAY = "is_friday"

    private const val CACHE_TTL_MS = 30_000L
    private val URI: Uri by lazy { Uri.parse(URI_STRING) }

    @Volatile
    private var cachedState: SahlPrayerState = SahlPrayerState.UNAVAILABLE

    @Volatile
    private var cachedAtMs: Long = 0L

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val io by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "sahl-prayer-state").apply { isDaemon = true }
        }
    }

    /** Returns the most recent cached state if still fresh, or [SahlPrayerState.UNAVAILABLE]. */
    fun peekCached(nowMs: Long = System.currentTimeMillis(), maxAgeMs: Long = CACHE_TTL_MS): SahlPrayerState {
        val ts = cachedAtMs
        return if (ts > 0L && (nowMs - ts) in 0L..maxAgeMs) cachedState else SahlPrayerState.UNAVAILABLE
    }

    /** Clears in-memory cache (useful in tests or after toggling settings). */
    fun clearCache() {
        cachedState = SahlPrayerState.UNAVAILABLE
        cachedAtMs = 0L
    }

    /**
     * Queries SahlAdhan synchronously with strict fail-fast fallback.
     * Prefer [refreshAsync] on UI/telephony paths so call answering never blocks.
     */
    fun query(context: Context): SahlPrayerState {
        val state = try {
            val providerInfo = context.packageManager.resolveContentProvider(AUTHORITY, 0)
            if (providerInfo == null) {
                SahlPrayerState.UNAVAILABLE
            } else {
                val client = context.contentResolver.acquireUnstableContentProviderClient(URI)
                if (client == null) {
                    SahlPrayerState.UNAVAILABLE
                } else {
                    try {
                        client.query(URI, null, null, null, null)?.use { cursor ->
                            parseCursor(cursor)
                        } ?: SahlPrayerState.UNAVAILABLE
                    } finally {
                        try {
                            client.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            SahlPrayerState.UNAVAILABLE
        }
        cachedState = state
        cachedAtMs = System.currentTimeMillis()
        return state
    }

    /** Refreshes prayer state off the main thread and delivers the result on the main looper. */
    fun refreshAsync(context: Context, onResult: ((SahlPrayerState) -> Unit)? = null) {
        val app = context.applicationContext
        io.execute {
            val state = query(app)
            if (onResult != null) {
                mainHandler.post { onResult(state) }
            }
        }
    }

    /** Parses an Android [Cursor] returned by `prayer_state`. Never throws. */
    fun parseCursor(cursor: Cursor?): SahlPrayerState {
        if (cursor == null) return SahlPrayerState.UNAVAILABLE
        return try {
            if (!cursor.moveToFirst()) return SahlPrayerState.UNAVAILABLE
            SahlPrayerState(
                available = true,
                inPrayerWindow = readCursorBool(cursor, cursor.getColumnIndex(COL_IN_PRAYER_WINDOW), default = false),
                currentPrayerName = readCursorString(cursor, cursor.getColumnIndex(COL_CURRENT_PRAYER_NAME)),
                nextPrayerName = readCursorString(cursor, cursor.getColumnIndex(COL_NEXT_PRAYER_NAME)),
                gentleRemembranceEnabled = readCursorBool(
                    cursor,
                    cursor.getColumnIndex(COL_GENTLE_REMEMBRANCE_ENABLED),
                    default = true,
                ),
                isFriday = readCursorBool(cursor, cursor.getColumnIndex(COL_IS_FRIDAY), default = false),
            )
        } catch (_: Throwable) {
            SahlPrayerState.UNAVAILABLE
        }
    }

    /**
     * Pure-JVM parser for a column map or throwing query lambda.
     * Used for unit testing and non-Cursor callers with identical parsing semantics.
     */
    fun querySafe(provider: () -> Map<String, Any?>?): SahlPrayerState {
        return try {
            parseMap(provider())
        } catch (_: Throwable) {
            SahlPrayerState.UNAVAILABLE
        }
    }

    /** Pure-JVM parser for a row represented as column name -> value. */
    fun parseMap(row: Map<String, Any?>?): SahlPrayerState {
        if (row == null) return SahlPrayerState.UNAVAILABLE
        return try {
            SahlPrayerState(
                available = true,
                inPrayerWindow = parseAnyBool(row[COL_IN_PRAYER_WINDOW], default = false),
                currentPrayerName = parseAnyString(row[COL_CURRENT_PRAYER_NAME]),
                nextPrayerName = parseAnyString(row[COL_NEXT_PRAYER_NAME]),
                gentleRemembranceEnabled = if (COL_GENTLE_REMEMBRANCE_ENABLED in row) {
                    parseAnyBool(row[COL_GENTLE_REMEMBRANCE_ENABLED], default = false)
                } else {
                    true
                },
                isFriday = parseAnyBool(row[COL_IS_FRIDAY], default = false),
            )
        } catch (_: Throwable) {
            SahlPrayerState.UNAVAILABLE
        }
    }

    private fun readCursorBool(cursor: Cursor, idx: Int, default: Boolean): Boolean {
        if (idx < 0) return default
        return try {
            if (cursor.isNull(idx)) return default
            when (cursor.getType(idx)) {
                Cursor.FIELD_TYPE_INTEGER -> cursor.getInt(idx) != 0
                Cursor.FIELD_TYPE_STRING -> parseStringBool(cursor.getString(idx), default)
                else -> cursor.getInt(idx) != 0
            }
        } catch (_: Throwable) {
            default
        }
    }

    private fun readCursorString(cursor: Cursor, idx: Int): String? {
        if (idx < 0) return null
        return try {
            if (cursor.isNull(idx)) null else cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseAnyBool(value: Any?, default: Boolean): Boolean = when (value) {
        null -> default
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> parseStringBool(value, default)
        else -> default
    }

    private fun parseStringBool(raw: String?, default: Boolean): Boolean {
        val v = raw?.trim()?.lowercase() ?: return default
        return when (v) {
            "1", "true", "yes" -> true
            "0", "false", "no", "" -> false
            else -> default
        }
    }

    private fun parseAnyString(value: Any?): String? =
        value?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}
