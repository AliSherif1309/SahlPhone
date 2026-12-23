package com.sahl.phone

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * A single per-call note keyed by optional [callLogId] plus canonical [normalizedNumber]
 * and [callTimestamp] (epoch milliseconds, matching CallLog.Calls.DATE when available).
 */
data class CallNoteEntry(
    val callLogId: Long? = null,
    val normalizedNumber: String,
    val callTimestamp: Long,
    val text: String,
    val updatedAt: Long = callTimestamp
)

/** Lightweight representation of a single CallLog row or Recents row for note matching. */
data class CallNoteTarget(
    val callLogIds: List<Long>,
    val number: String,
    val callTimestamp: Long,
    /** Only allow backfilling [CallNoteEntry.callLogId] when this represents a single CallLog row. */
    val allowBackfill: Boolean = callLogIds.size == 1
) {
    val primaryId: Long? get() = callLogIds.firstOrNull()?.takeIf { it > 0L }
}

/**
 * Pure JVM storage, migration, matching, and backfill logic for per-call notes.
 *
 * Matching rules:
 * 1. Exact `callLogId` match first.
 * 2. Otherwise, for unlinked notes (`callLogId == null`), match by canonical [Norm.phoneKey]
 *    where `abs(entry.callTimestamp - target.callTimestamp) <= MATCH_WINDOW_MS` (±120 s).
 * 3. Notes already linked to a different `callLogId` never bleed onto unrelated calls.
 * 4. When resolving a batch of rows, unlinked notes are assigned 1-to-1 to the closest row
 *    by timestamp difference so rapid redials do not steal each other's notes.
 */
object CallNotesCodec {
    const val MATCH_WINDOW_MS: Long = 120_000L

    fun encodeEntries(entries: List<CallNoteEntry>): String {
        val arr = JSONArray()
        for (e in entries) {
            if (e.text.isBlank() || e.normalizedNumber.isBlank()) continue
            val obj = JSONObject()
            if (e.callLogId != null && e.callLogId > 0L) obj.put("id", e.callLogId)
            obj.put("num", e.normalizedNumber)
            obj.put("ts", e.callTimestamp)
            obj.put("text", e.text.trim())
            obj.put("upd", e.updatedAt)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeEntries(json: String?): List<CallNoteEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val out = ArrayList<CallNoteEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("text", "").trim()
                val rawNum = obj.optString("num", "")
                val norm = Norm.phoneKey(rawNum)
                if (text.isEmpty() || norm.isEmpty()) continue
                val id = if (obj.has("id") && !obj.isNull("id")) {
                    obj.optLong("id", 0L).takeIf { it > 0L }
                } else null
                val ts = obj.optLong("ts", 0L)
                val upd = obj.optLong("upd", ts)
                out.add(
                    CallNoteEntry(
                        callLogId = id,
                        normalizedNumber = norm,
                        callTimestamp = ts,
                        text = text,
                        updatedAt = upd
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Parses legacy v1 flat JSON map: `{"<phoneKey>@<epochSeconds>": "<note text>"}`.
     */
    fun decodeLegacyV1(json: String?): List<CallNoteEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val obj = JSONObject(json)
            val out = ArrayList<CallNoteEntry>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val text = obj.optString(k, "").trim()
                if (text.isEmpty()) continue
                val rawKey = k.substringBefore('@')
                val norm = Norm.phoneKey(rawKey)
                if (norm.isEmpty()) continue
                val sec = k.substringAfter('@', "0").toLongOrNull() ?: 0L
                val tsMs = if (sec > 10_000_000_000L) sec else sec * 1000L
                out.add(
                    CallNoteEntry(
                        callLogId = null,
                        normalizedNumber = norm,
                        callTimestamp = tsMs,
                        text = text,
                        updatedAt = tsMs
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Merges legacy entries into v2 entries without duplicating notes already present. */
    fun mergeLegacy(existing: List<CallNoteEntry>, legacy: List<CallNoteEntry>): Pair<List<CallNoteEntry>, Boolean> {
        if (legacy.isEmpty()) return existing to false
        val merged = existing.toMutableList()
        var changed = false
        for (leg in legacy) {
            val dup = merged.any { cur ->
                cur.normalizedNumber == leg.normalizedNumber &&
                    abs(cur.callTimestamp - leg.callTimestamp) <= 1_000L &&
                    cur.text == leg.text
            }
            if (!dup) {
                merged.add(leg)
                changed = true
            }
        }
        return merged to changed
    }
}

class CallNotesEngine(initialEntries: List<CallNoteEntry> = emptyList()) {
    private val entries = ArrayList<CallNoteEntry>(initialEntries)

    @Synchronized
    fun snapshot(): List<CallNoteEntry> = entries.toList()

    @Synchronized
    fun replaceAll(next: List<CallNoteEntry>) {
        entries.clear()
        entries.addAll(next)
    }

    /**
     * Inserts, updates, or deletes a single call note. Returns true if the store mutated.
     */
    @Synchronized
    fun upsert(
        number: String,
        callTimestamp: Long,
        text: String,
        callLogId: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        toleranceMs: Long = CallNotesCodec.MATCH_WINDOW_MS
    ): Boolean {
        val norm = Norm.phoneKey(number)
        if (norm.isEmpty()) return false
        val validId = callLogId?.takeIf { it > 0L }
        val clean = text.trim()

        // Find existing entry: exact callLogId first, else closest entry within ±toleranceMs
        // (strictly isolating notes bound to a different callLogId when validId != null).
        val matchIdx = findBestIndex(norm, callTimestamp, validId, toleranceMs, unlinkedOnlyForTimestamp = false)

        if (clean.isEmpty()) {
            var removed = false
            if (validId != null) {
                removed = entries.removeAll { it.callLogId == validId } || removed
            }
            if (!removed && matchIdx >= 0) {
                entries.removeAt(matchIdx)
                removed = true
            }
            return removed
        }

        if (matchIdx >= 0) {
            val old = entries[matchIdx]
            val updated = old.copy(
                callLogId = validId ?: old.callLogId,
                callTimestamp = if (validId != null) callTimestamp else old.callTimestamp,
                text = clean,
                updatedAt = nowMs
            )
            if (updated == old) return false
            entries[matchIdx] = updated
            return true
        }

        entries.add(
            CallNoteEntry(
                callLogId = validId,
                normalizedNumber = norm,
                callTimestamp = callTimestamp,
                text = clean,
                updatedAt = nowMs
            )
        )
        return true
    }

    /**
     * Finds the best matching note for one call, optionally backfilling [callLogId] onto an
     * unlinked note matched via normalized number + ±[toleranceMs].
     *
     * Returns `(entry, mutatedStore)`.
     */
    @Synchronized
    fun findForCall(
        number: String,
        callTimestamp: Long,
        callLogId: Long? = null,
        backfill: Boolean = false,
        toleranceMs: Long = CallNotesCodec.MATCH_WINDOW_MS
    ): Pair<CallNoteEntry?, Boolean> {
        val norm = Norm.phoneKey(number)
        val validId = callLogId?.takeIf { it > 0L }
        if (norm.isEmpty() && validId == null) return null to false

        val idx = findBestIndex(norm, callTimestamp, validId, toleranceMs, unlinkedOnlyForTimestamp = false)
        if (idx < 0) return null to false

        var entry = entries[idx]
        var mutated = false
        if (backfill && validId != null && entry.callLogId == null) {
            // Avoid stealing a callLogId that another entry already owns.
            if (entries.none { it.callLogId == validId }) {
                entry = entry.copy(callLogId = validId)
                entries[idx] = entry
                mutated = true
            }
        }
        return entry to mutated
    }

    /**
     * Resolves notes for a batch of targets (e.g. `CallDetailActivity` rows or `Recents` rows).
     *
     * Step 1: Match notes with an exact `callLogId` present in `target.callLogIds`.
     * Step 2: Assign remaining unlinked notes (`callLogId == null`) 1-to-1 to their closest
     * matching target by timestamp difference within ±[toleranceMs].
     * Step 3: If [backfill] is true and the matched target has `allowBackfill == true`,
     * persist `callLogId` onto that unlinked entry.
     *
     * Returns `(notesByTargetIndex, mutatedStore)`.
     */
    @Synchronized
    fun resolveForTargets(
        targets: List<CallNoteTarget>,
        backfill: Boolean = false,
        toleranceMs: Long = CallNotesCodec.MATCH_WINDOW_MS
    ): Pair<Map<Int, CallNoteEntry>, Boolean> {
        if (targets.isEmpty() || entries.isEmpty()) return emptyMap<Int, CallNoteEntry>() to false

        val result = HashMap<Int, CallNoteEntry>()
        val usedEntryIndices = HashSet<Int>()
        val claimedIds = entries.mapNotNullTo(HashSet()) { it.callLogId }
        val targetNorms = targets.map { Norm.phoneKey(it.number) }

        // Step 1: Exact callLogId match (a grouped Recent may contain several callLogIds; pick newest note).
        for (tIdx in targets.indices) {
            val idSet = targets[tIdx].callLogIds.filter { it > 0L }.toSet()
            if (idSet.isEmpty()) continue
            var bestEIdx = -1
            var bestEntry: CallNoteEntry? = null
            for (eIdx in entries.indices) {
                val e = entries[eIdx]
                if (e.callLogId == null || e.callLogId !in idSet) continue
                if (bestEntry == null ||
                    e.callTimestamp > bestEntry.callTimestamp ||
                    (e.callTimestamp == bestEntry.callTimestamp && e.updatedAt > bestEntry.updatedAt)
                ) {
                    bestEntry = e
                    bestEIdx = eIdx
                }
            }
            if (bestEntry != null) {
                result[tIdx] = bestEntry
                usedEntryIndices.add(bestEIdx)
            }
        }

        // Step 2: Closest-pair greedy assignment for unlinked notes (callLogId == null).
        data class Candidate(val eIdx: Int, val tIdx: Int, val deltaMs: Long, val updatedAt: Long)

        val candidates = ArrayList<Candidate>()
        for (eIdx in entries.indices) {
            if (eIdx in usedEntryIndices) continue
            val e = entries[eIdx]
            if (e.callLogId != null) continue
            for (tIdx in targets.indices) {
                if (tIdx in result) continue
                if (targetNorms[tIdx] != e.normalizedNumber) continue
                val delta = abs(e.callTimestamp - targets[tIdx].callTimestamp)
                if (delta <= toleranceMs) {
                    candidates.add(Candidate(eIdx, tIdx, delta, e.updatedAt))
                }
            }
        }
        candidates.sortWith(compareBy<Candidate>({ it.deltaMs }, { -it.updatedAt }))

        var mutated = false
        for (cand in candidates) {
            if (cand.eIdx in usedEntryIndices || cand.tIdx in result) continue
            var entry = entries[cand.eIdx]
            val target = targets[cand.tIdx]
            val targetId = target.primaryId
            if (backfill && target.allowBackfill && targetId != null && targetId !in claimedIds) {
                entry = entry.copy(callLogId = targetId)
                entries[cand.eIdx] = entry
                claimedIds.add(targetId)
                mutated = true
            }
            result[cand.tIdx] = entry
            usedEntryIndices.add(cand.eIdx)
        }

        return result to mutated
    }

    /**
     * Backfills [callLogId] onto the best matching unlinked note for `(number, callTimestamp)`
     * within ±[toleranceMs]. Useful right after CallLog commits a freshly ended call.
     */
    @Synchronized
    fun backfillCallLogId(
        number: String,
        callTimestamp: Long,
        callLogId: Long,
        toleranceMs: Long = CallNotesCodec.MATCH_WINDOW_MS
    ): Boolean {
        if (callLogId <= 0L) return false
        if (entries.any { it.callLogId == callLogId }) return false
        val norm = Norm.phoneKey(number)
        if (norm.isEmpty()) return false
        var bestIdx = -1
        var bestDelta = Long.MAX_VALUE
        var bestUpdated = Long.MIN_VALUE
        for (i in entries.indices) {
            val e = entries[i]
            if (e.callLogId != null || e.normalizedNumber != norm) continue
            val delta = abs(e.callTimestamp - callTimestamp)
            if (delta <= toleranceMs && (delta < bestDelta || (delta == bestDelta && e.updatedAt > bestUpdated))) {
                bestIdx = i
                bestDelta = delta
                bestUpdated = e.updatedAt
            }
        }
        if (bestIdx < 0) return false
        entries[bestIdx] = entries[bestIdx].copy(callLogId = callLogId)
        return true
    }

    @Synchronized
    fun latestForNumber(number: String): String? {
        val norm = Norm.phoneKey(number)
        if (norm.isEmpty()) return null
        return entries
            .asSequence()
            .filter { it.normalizedNumber == norm && it.text.isNotBlank() }
            .maxWithOrNull(compareBy<CallNoteEntry>({ it.callTimestamp }, { it.updatedAt }))
            ?.text
    }

    @Synchronized
    fun numbersMatching(query: String): Set<String> {
        val t = Norm.text(query).trim()
        if (t.length < 2) return emptySet()
        return entries
            .asSequence()
            .filter { Norm.text(it.text).contains(t) }
            .map { it.normalizedNumber }
            .toSet()
    }

    @Synchronized
    fun allKeys(): Set<String> = entries
        .asSequence()
        .filter { it.text.isNotBlank() }
        .map { it.normalizedNumber }
        .toSet()

    private fun findBestIndex(
        norm: String,
        callTimestamp: Long,
        validId: Long?,
        toleranceMs: Long,
        unlinkedOnlyForTimestamp: Boolean
    ): Int {
        // 1. Exact callLogId match.
        if (validId != null) {
            for (i in entries.indices) {
                if (entries[i].callLogId == validId) return i
            }
        }
        if (norm.isEmpty()) return -1

        // 2. Fallback to normalized number + timestamp within ±toleranceMs.
        var bestIdx = -1
        var bestDelta = Long.MAX_VALUE
        var bestUpdated = Long.MIN_VALUE
        for (i in entries.indices) {
            val e = entries[i]
            if (e.normalizedNumber != norm) continue
            // Never let a note bound to a different CallLog row attach to this call.
            if (validId != null && e.callLogId != null && e.callLogId != validId) continue
            if (unlinkedOnlyForTimestamp && validId == null && e.callLogId != null) continue
            val delta = abs(e.callTimestamp - callTimestamp)
            if (delta <= toleranceMs && (delta < bestDelta || (delta == bestDelta && e.updatedAt > bestUpdated))) {
                bestIdx = i
                bestDelta = delta
                bestUpdated = e.updatedAt
            }
        }
        return bestIdx
    }
}
