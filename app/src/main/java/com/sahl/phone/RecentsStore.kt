package com.sahl.phone

import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs

private const val CALL_TYPE_OUTGOING = 2
private const val CALL_TYPE_MISSED = 3
private const val CALL_TYPE_REJECTED = 5

data class RawCallRow(
    val id: Long,
    val number: String,
    val cachedName: String?,
    val type: Int,
    val date: Long,
    val duration: Long,
    val accountId: String?,
    val subIds: List<String> = emptyList(),
    val cachedNumberType: Int = 0,
    val cachedPhotoUri: String? = null
)

fun canGroupRecents(a: Recent, bNumber: String, bType: Int, bDuration: Long): Boolean {
    return Norm.phoneKey(a.number) == Norm.phoneKey(bNumber) &&
        a.type == bType &&
        (bType != CALL_TYPE_OUTGOING || (a.duration > 0L) == (bDuration > 0L))
}

fun groupCallLogRows(
    rows: Sequence<RawCallRow>,
    groupedLimit: Int,
    rawRowLimit: Int? = null
): List<Recent> {
    if (groupedLimit <= 0 || (rawRowLimit != null && rawRowLimit <= 0)) return emptyList()
    val out = ArrayList<Recent>()
    var rowsRead = 0
    for (row in rows) {
        if (rawRowLimit != null && rowsRead >= rawRowLimit) break
        rowsRead++
        val last = out.lastOrNull()
        if (last != null && canGroupRecents(last, row.number, row.type, row.duration)) {
            out[out.size - 1] = last.copy(
                ids = last.ids + row.id,
                count = last.count + 1,
                name = last.name ?: row.cachedName,
                photoUri = last.photoUri ?: row.cachedPhotoUri,
                numberType = if (last.numberType != 0) last.numberType else row.cachedNumberType
            )
        } else {
            if (out.size >= groupedLimit) break
            out.add(
                Recent(
                    ids = listOf(row.id),
                    number = row.number,
                    name = row.cachedName,
                    type = row.type,
                    date = row.date,
                    duration = row.duration,
                    count = 1,
                    accountId = row.accountId,
                    subIds = row.subIds,
                    numberType = row.cachedNumberType,
                    photoUri = row.cachedPhotoUri,
                    optimistic = false
                )
            )
        }
    }
    return out
}

class RecentsCacheState {
    private data class PendingOptimistic(val entry: Recent, val createdAtMs: Long)

    private var cached: List<Recent> = emptyList()
    private val pendingOptimistic = ArrayList<PendingOptimistic>()

    @Synchronized
    fun seedIfEmpty(items: List<Recent>): List<Recent> {
        if (cached.isEmpty() && items.isNotEmpty()) {
            cached = items.toList()
        }
        return cached
    }

    @Synchronized
    fun snapshot(): List<Recent> = cached

    @Synchronized
    fun prependOptimistic(entry: Recent, nowMs: Long = System.currentTimeMillis()): List<Recent> {
        val opt = entry.copy(optimistic = true)
        pendingOptimistic.add(0, PendingOptimistic(opt, nowMs))
        cached = mergeEntryAtTop(opt, cached)
        return cached
    }

    @Synchronized
    fun reconcileWithCallLog(
        callLogRows: List<Recent>,
        isFullSnapshot: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<Recent> {
        pendingOptimistic.removeAll { nowMs - it.createdAtMs > RecentsStore.OPTIMISTIC_TTL_MS }
        pendingOptimistic.removeAll { pending ->
            callLogRows.any { row -> matchesOptimistic(row, pending.entry) }
        }

        val combined = ArrayList<Recent>(callLogRows.size + pendingOptimistic.size)
        combined.addAll(callLogRows)

        if (!isFullSnapshot && callLogRows.isNotEmpty() && cached.isNotEmpty()) {
            val fastOldestDate = callLogRows.minOf { it.date }
            val seenIds = HashSet<Long>()
            for (r in callLogRows) seenIds.addAll(r.ids)
            for (old in cached) {
                if (old.optimistic) continue
                if (old.date < fastOldestDate && old.ids.none { it in seenIds }) {
                    combined.add(old)
                }
            }
        }

        var result: List<Recent> = combined
        for (i in pendingOptimistic.indices.reversed()) {
            result = mergeEntryAtTop(pendingOptimistic[i].entry, result)
        }
        cached = result
        return cached
    }

    @Synchronized
    fun remove(target: Recent): List<Recent> {
        pendingOptimistic.removeAll { sameEntry(it.entry, target) }
        cached = cached.filterNot { sameEntry(it, target) }
        return cached
    }

    @Synchronized
    fun clear() {
        cached = emptyList()
        pendingOptimistic.clear()
    }

    private fun mergeEntryAtTop(entry: Recent, base: List<Recent>): List<Recent> {
        val first = base.firstOrNull()
        return if (first != null && canGroupRecents(first, entry.number, entry.type, entry.duration)) {
            val merged = first.copy(
                name = entry.name ?: first.name,
                date = maxOf(first.date, entry.date),
                duration = if (entry.date >= first.date) entry.duration else first.duration,
                count = first.count + entry.count.coerceAtLeast(1),
                accountId = entry.accountId ?: first.accountId,
                photoUri = entry.photoUri ?: first.photoUri,
                optimistic = entry.optimistic || first.optimistic
            )
            listOf(merged) + base.drop(1)
        } else {
            listOf(entry) + base
        }
    }

    private fun matchesOptimistic(row: Recent, opt: Recent): Boolean {
        if (abs(row.date - opt.date) > RecentsStore.RECONCILE_TIME_WINDOW_MS) return false
        val rowKey = Norm.phoneKey(row.number)
        val optKey = Norm.phoneKey(opt.number)
        if (rowKey != optKey) return false
        if (row.type == opt.type) return true
        val missedTypes = setOf(CALL_TYPE_MISSED, CALL_TYPE_REJECTED)
        return row.type in missedTypes && opt.type in missedTypes
    }

    private fun sameEntry(a: Recent, b: Recent): Boolean {
        if (a.ids.isNotEmpty() && b.ids.isNotEmpty()) {
            return a.ids.any { it in b.ids }
        }
        return Norm.phoneKey(a.number) == Norm.phoneKey(b.number) &&
            a.date == b.date &&
            a.type == b.type
    }
}

object RecentsStore {
    const val FAST_RAW_LIMIT = 50
    const val FULL_GROUPED_LIMIT = 300
    const val OPTIMISTIC_TTL_MS = 15_000L
    const val RECONCILE_TIME_WINDOW_MS = 60_000L

    private val state = RecentsCacheState()
    val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun seedIfEmpty(items: List<Recent>): List<Recent> = state.seedIfEmpty(items)

    fun snapshot(): List<Recent> = state.snapshot()

    fun prependOptimistic(entry: Recent, nowMs: Long = System.currentTimeMillis()): List<Recent> {
        val updated = state.prependOptimistic(entry, nowMs)
        notifyListeners()
        return updated
    }

    fun reconcileWithCallLog(
        callLogRows: List<Recent>,
        isFullSnapshot: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<Recent> = state.reconcileWithCallLog(callLogRows, isFullSnapshot, nowMs)

    fun remove(target: Recent): List<Recent> {
        val updated = state.remove(target)
        notifyListeners()
        return updated
    }

    private fun notifyListeners() {
        for (l in listeners) l()
    }
}

class TopInsertionTapGuard(private val guardWindowMs: Long = 350L) {
    data class TopInsertionResult(val topInserted: Boolean, val insertedCount: Int)

    private var lastTopInsertionMs: Long = 0L

    fun onListUpdated(
        previous: List<Recent>,
        next: List<Recent>,
        listVisible: Boolean,
        nowMs: Long
    ): TopInsertionResult {
        if (previous.isEmpty() || next.isEmpty()) return TopInsertionResult(false, 0)
        val prevTop = previous[0]
        val prevIndexInNext = next.indexOfFirst { sameRecentRow(prevTop, it) }
        val insertedCount = when {
            prevIndexInNext > 0 -> prevIndexInNext
            prevIndexInNext == 0 -> 0
            next[0].date > prevTop.date && !canGroupRecents(prevTop, next[0].number, next[0].type, next[0].duration) -> 1
            else -> 0
        }
        if (insertedCount > 0 && listVisible) {
            lastTopInsertionMs = nowMs
        }
        return TopInsertionResult(insertedCount > 0, insertedCount)
    }

    fun shouldIgnoreDirectCallTap(nowMs: Long): Boolean {
        return lastTopInsertionMs > 0L && (nowMs - lastTopInsertionMs) in 0L until guardWindowMs
    }

    fun reset() {
        lastTopInsertionMs = 0L
    }

    private fun sameRecentRow(a: Recent, b: Recent): Boolean {
        if (a.ids.isNotEmpty() && b.ids.isNotEmpty()) {
            return a.ids.any { it in b.ids }
        }
        return Norm.phoneKey(a.number) == Norm.phoneKey(b.number) &&
            a.date == b.date &&
            a.type == b.type
    }
}
