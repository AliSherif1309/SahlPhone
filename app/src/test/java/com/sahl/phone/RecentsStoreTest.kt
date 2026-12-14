package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsStoreTest {

    private fun rawRow(
        id: Long,
        number: String,
        type: Int = 1,
        date: Long = 1_000_000L - id * 1000L,
        duration: Long = 30L,
        cachedName: String? = null,
        cachedNumberType: Int = 2,
        cachedPhotoUri: String? = null,
        accountId: String? = "sim1",
        subIds: List<String> = emptyList()
    ) = RawCallRow(
        id = id,
        number = number,
        cachedName = cachedName,
        type = type,
        date = date,
        duration = duration,
        accountId = accountId,
        subIds = subIds,
        cachedNumberType = cachedNumberType,
        cachedPhotoUri = cachedPhotoUri
    )

    @Test
    fun groupCallLogRows_respectsRawRowLimit50_andPreservesCachedFields() {
        val rows = (1L..120L).asSequence().map { i ->
            rawRow(
                id = i,
                number = "+97455550%03d".format(i),
                type = 1,
                date = 2_000_000L - i * 1_000L,
                cachedName = "Contact $i",
                cachedNumberType = 7,
                cachedPhotoUri = "content://photo/$i",
                accountId = "acc-$i",
                subIds = listOf("sub-$i")
            )
        }

        val result = groupCallLogRows(rows, groupedLimit = 300, rawRowLimit = 50)

        assertEquals(50, result.size)
        assertEquals("Contact 1", result.first().name)
        assertEquals(7, result.first().numberType)
        assertEquals("content://photo/1", result.first().photoUri)
        assertEquals("acc-1", result.first().accountId)
        assertEquals(listOf("sub-1"), result.first().subIds)
        assertEquals("Contact 50", result.last().name)
    }

    @Test
    fun groupCallLogRows_respectsGroupedLimit_andGroupsSameTypeAndOutcome() {
        val rows = sequenceOf(
            rawRow(id = 1, number = "+97455551111", type = 2, duration = 45L, date = 5000L, cachedName = "Ali"),
            rawRow(id = 2, number = "55551111", type = 2, duration = 12L, date = 4000L, cachedName = null),
            // Unanswered outgoing (duration == 0) must NOT merge with answered outgoing
            rawRow(id = 3, number = "55551111", type = 2, duration = 0L, date = 3000L, cachedName = "Ali"),
            rawRow(id = 4, number = "55552222", type = 3, duration = 0L, date = 2000L, cachedName = "Sara"),
            rawRow(id = 5, number = "55553333", type = 1, duration = 10L, date = 1000L, cachedName = "Omar")
        )

        val result = groupCallLogRows(rows, groupedLimit = 3, rawRowLimit = null)

        assertEquals(3, result.size)
        assertEquals(listOf(1L, 2L), result[0].ids)
        assertEquals(2, result[0].count)
        assertEquals(listOf(3L), result[1].ids)
        assertEquals(1, result[1].count)
        assertEquals(listOf(4L), result[2].ids)
    }

    @Test
    fun optimisticPrepend_survivesStaleReload_andReconcilesCleanlyWhenCallLogArrives() {
        val cache = RecentsCacheState()
        val existing = Recent(
            ids = listOf(10L),
            number = "55550001",
            name = "Existing",
            type = 1,
            date = 100_000L,
            duration = 20L,
            count = 1
        )
        cache.reconcileWithCallLog(listOf(existing), isFullSnapshot = true, nowMs = 100_000L)

        // Call disconnects -> optimistic entry prepended immediately at index 0
        val optimistic = Recent(
            ids = emptyList(),
            number = "+97455559999",
            name = "New Caller",
            type = 2,
            date = 105_000L,
            duration = 15L,
            count = 1,
            optimistic = true
        )
        val afterPrepend = cache.prependOptimistic(optimistic, nowMs = 105_000L)
        assertEquals(2, afterPrepend.size)
        assertEquals("+97455559999", afterPrepend[0].number)
        assertTrue(afterPrepend[0].optimistic)

        // Stale CallLog read before system write lands still keeps optimistic entry at index 0
        val afterStaleRead = cache.reconcileWithCallLog(listOf(existing), isFullSnapshot = false, nowMs = 105_200L)
        assertEquals(2, afterStaleRead.size)
        assertEquals("+97455559999", afterStaleRead[0].number)
        assertTrue(afterStaleRead[0].optimistic)

        // System CallLog write lands -> optimistic entry is replaced cleanly with no duplicate
        val realCallLogRow = Recent(
            ids = listOf(11L),
            number = "55559999",
            name = "New Caller",
            type = 2,
            date = 105_500L,
            duration = 15L,
            count = 1
        )
        val reconciled = cache.reconcileWithCallLog(
            listOf(realCallLogRow, existing),
            isFullSnapshot = true,
            nowMs = 105_800L
        )
        assertEquals(2, reconciled.size)
        assertEquals(listOf(11L), reconciled[0].ids)
        assertFalse(reconciled[0].optimistic)
        assertEquals(listOf(10L), reconciled[1].ids)
    }

    @Test
    fun optimisticPrepend_groupsWithMatchingTopRow_andExpiresAfterTtl() {
        val cache = RecentsCacheState()
        val top = Recent(listOf(1L), "55551234", "Nadia", 2, 100_000L, 10L, 1)
        cache.reconcileWithCallLog(listOf(top), isFullSnapshot = true, nowMs = 100_000L)

        val opt = Recent(emptyList(), "+97455551234", "Nadia", 2, 102_000L, 25L, 1, optimistic = true)
        val merged = cache.prependOptimistic(opt, nowMs = 102_000L)
        assertEquals(1, merged.size)
        assertEquals(2, merged[0].count)
        assertTrue(merged[0].optimistic)

        // After TTL (>15s), stale un-landed optimistic entry is purged
        val expired = cache.reconcileWithCallLog(listOf(top), isFullSnapshot = true, nowMs = 120_000L)
        assertEquals(1, expired.size)
        assertEquals(1, expired[0].count)
        assertFalse(expired[0].optimistic)
    }

    @Test
    fun stage1FastPage_preservesOlderCachedTailWithoutTruncating() {
        val cache = RecentsCacheState()
        val older = Recent(listOf(1L), "55550001", "Old", 1, 50_000L, 10L, 1)
        val mid = Recent(listOf(2L), "55550002", "Mid", 1, 80_000L, 10L, 1)
        cache.reconcileWithCallLog(listOf(mid, older), isFullSnapshot = true, nowMs = 90_000L)

        val newerFast = Recent(listOf(3L), "55550003", "New", 1, 95_000L, 10L, 1)
        val stage1 = cache.reconcileWithCallLog(listOf(newerFast, mid), isFullSnapshot = false, nowMs = 95_100L)

        assertEquals(listOf(listOf(3L), listOf(2L), listOf(1L)), stage1.map { it.ids })
    }

    @Test
    fun topInsertionTapGuard_blocksTapFor350msOnlyWhenVisibleAndShifted() {
        val guard = TopInsertionTapGuard(guardWindowMs = 350L)
        val r1 = Recent(listOf(1L), "55550001", "First", 1, 10_000L, 10L, 1)
        val r2 = Recent(listOf(2L), "55550002", "Second", 1, 9_000L, 10L, 1)
        val r0 = Recent(listOf(3L), "55550003", "Inserted", 1, 11_000L, 10L, 1)

        // Invisible list does not arm guard
        val hiddenRes = guard.onListUpdated(listOf(r1, r2), listOf(r0, r1, r2), listVisible = false, nowMs = 1_000L)
        assertTrue(hiddenRes.topInserted)
        assertEquals(1, hiddenRes.insertedCount)
        assertFalse(guard.shouldIgnoreDirectCallTap(1_050L))

        // Visible top insertion arms 350ms guard
        val visibleRes = guard.onListUpdated(listOf(r1, r2), listOf(r0, r1, r2), listVisible = true, nowMs = 2_000L)
        assertTrue(visibleRes.topInserted)
        assertEquals(1, visibleRes.insertedCount)
        assertTrue(guard.shouldIgnoreDirectCallTap(2_000L))
        assertTrue(guard.shouldIgnoreDirectCallTap(2_100L))
        assertTrue(guard.shouldIgnoreDirectCallTap(2_349L))
        assertFalse(guard.shouldIgnoreDirectCallTap(2_350L))
        assertFalse(guard.shouldIgnoreDirectCallTap(2_500L))
    }

    @Test
    fun topInsertionTapGuard_ignoresInPlaceUpdatesAndBottomAppends() {
        val guard = TopInsertionTapGuard(guardWindowMs = 350L)
        val r1 = Recent(listOf(1L), "55550001", null, 1, 10_000L, 10L, 1)
        val r1Enriched = r1.copy(name = "Enriched Name", count = 2)
        val r2 = Recent(listOf(2L), "55550002", "Older", 1, 5_000L, 10L, 1)

        val inPlace = guard.onListUpdated(listOf(r1), listOf(r1Enriched, r2), listVisible = true, nowMs = 3_000L)
        assertFalse(inPlace.topInserted)
        assertEquals(0, inPlace.insertedCount)
        assertFalse(guard.shouldIgnoreDirectCallTap(3_050L))
    }
}
