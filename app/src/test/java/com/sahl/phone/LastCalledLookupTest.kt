package com.sahl.phone

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastCalledLookupTest {

    private val utc = ZoneOffset.UTC

    private fun epochAtNoon(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(12, 0).toInstant(utc).toEpochMilli()

    @After
    fun tearDown() {
        ContactLastCalledCache.clear()
    }

    @Test
    fun singleNumberContact_returnsNullEvenWithMatchingCalls() {
        val calls = listOf(CallEntry("+974 5555 1234", 10_000L))
        assertNull(LastCalledLookup.findLastCalled(listOf("+974 5555 1234"), calls))
        assertFalse(LastCalledLookup.hasMultipleDistinctNumbers(listOf("+974 5555 1234")))
    }

    @Test
    fun duplicateNormalizedNumbers_treatedAsSingleNumber() {
        val numbers = listOf("+974 5555 1234", "0097455551234", "5555-1234")
        val calls = listOf(CallEntry("55551234", 50_000L))
        assertFalse(LastCalledLookup.hasMultipleDistinctNumbers(numbers))
        assertNull(LastCalledLookup.findLastCalled(numbers, calls))
    }

    @Test
    fun multiNumberContact_matchesNormalizedKeyAndSelectsMostRecent() {
        val numbers = listOf("+974 5555 1111", "+974 5555 2222", "+974 5555 3333")
        val calls = listOf(
            CallEntry("55551111", 100_000L),
            CallEntry("00974-5555-2222", 300_000L),
            CallEntry("٥٥٥٥١١١١", 200_000L),
            CallEntry("+974 9999 0000", 900_000L) // unrelated number
        )

        val match = LastCalledLookup.findLastCalled(numbers, calls)
        assertNotNull(match)
        assertEquals("+974 5555 2222", match!!.contactNumber)
        assertEquals("55552222", match.normalizedKey)
        assertEquals(300_000L, match.dateMs)
    }

    @Test
    fun multiNumberContact_withNoMatchingCalls_returnsNull() {
        val numbers = listOf("+974 5555 1111", "+974 5555 2222")
        val calls = listOf(CallEntry("+974 6666 7777", 100_000L))
        assertNull(LastCalledLookup.findLastCalled(numbers, calls))
    }

    @Test
    fun indexAndResolve_matchesFindLastCalled_andIgnoresInvalidEntries() {
        val numbers = listOf("+974 5555 1111", "+974 5555 2222")
        val calls = listOf(
            CallEntry("", 999_999L),
            CallEntry("+974 5555 1111", 0L),
            CallEntry("+974 5555 1111", 150_000L),
            CallEntry("0097455552222", 250_000L),
            CallEntry("55552222", 200_000L)
        )
        val index = LastCalledLookup.indexLatestCallDatesByKey(calls)
        val resolved = LastCalledLookup.resolveFromIndex(numbers, index)
        assertEquals(LastCalledLookup.findLastCalled(numbers, calls), resolved)
        assertEquals("+974 5555 2222", resolved?.contactNumber)
        assertEquals(250_000L, resolved?.dateMs)
    }

    @Test
    fun orderNumbersWithLastCalledFirst_promotesMatchAndPreservesRelativeOrder() {
        val numbers = listOf("+974 5555 1111", "+974 5555 2222", "+974 5555 3333")
        val match = LastCalledMatch("+974 5555 3333", "55553333", 500_000L)

        val ordered = LastCalledLookup.orderNumbersWithLastCalledFirst(numbers, match)
        assertEquals(listOf("+974 5555 3333", "+974 5555 1111", "+974 5555 2222"), ordered)
        assertTrue(LastCalledLookup.isLastCalledNumber("00974 5555 3333", match))
        assertFalse(LastCalledLookup.isLastCalledNumber("+974 5555 1111", match))

        assertEquals(numbers, LastCalledLookup.orderNumbersWithLastCalledFirst(numbers, null))
    }

    @Test
    fun formatRecency_englishAndArabicParity() {
        val now = epochAtNoon(2026, 12, 16)

        assertEquals("Today", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 16), now, arabic = false, zone = utc))
        assertEquals("اليوم", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 16), now, arabic = true, zone = utc))

        assertEquals("Yesterday", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 15), now, arabic = false, zone = utc))
        assertEquals("أمس", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 15), now, arabic = true, zone = utc))

        assertEquals("2d ago", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 14), now, arabic = false, zone = utc))
        assertEquals("منذ يومين", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 14), now, arabic = true, zone = utc))

        assertEquals("3d ago", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 13), now, arabic = false, zone = utc))
        assertEquals("منذ ٣ أيام", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 13), now, arabic = true, zone = utc))

        assertEquals("12d ago", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 4), now, arabic = false, zone = utc))
        assertEquals("منذ ١٢ يومًا", LastCalledLookup.formatRecency(epochAtNoon(2026, 12, 4), now, arabic = true, zone = utc))

        assertEquals("2mo ago", LastCalledLookup.formatRecency(epochAtNoon(2026, 10, 15), now, arabic = false, zone = utc))
        assertEquals("منذ شهرين", LastCalledLookup.formatRecency(epochAtNoon(2026, 10, 15), now, arabic = true, zone = utc))

        assertEquals("1y ago", LastCalledLookup.formatRecency(epochAtNoon(2025, 11, 1), now, arabic = false, zone = utc))
        assertEquals("منذ سنة", LastCalledLookup.formatRecency(epochAtNoon(2025, 11, 1), now, arabic = true, zone = utc))
    }

    @Test
    fun formatSubtitle_formatsEnglishAndArabicWithLtrIsolatedNumber() {
        val now = epochAtNoon(2026, 12, 16)
        val match = LastCalledMatch("+974 5555 1234", "55551234", epochAtNoon(2026, 12, 15))

        assertEquals(
            "Last: \u2066+974 5555 1234\u2069 · Yesterday",
            LastCalledLookup.formatSubtitle(match, now, arabic = false, zone = utc)
        )
        assertEquals(
            "آخر اتصال: \u2066+974 5555 1234\u2069 · أمس",
            LastCalledLookup.formatSubtitle(match, now, arabic = true, zone = utc)
        )
    }

    @Test
    fun contactLastCalledCache_mergesRecentsAndInvalidatesMemoWhenNewerCallArrives() {
        val numbers = listOf("+974 5555 1111", "+974 5555 2222")
        val initialRecents = listOf(
            Recent(ids = listOf(1L), number = "55551111", name = "Ali", type = 2, date = 100_000L, duration = 20L, count = 1)
        )
        assertTrue(ContactLastCalledCache.mergeRecents(initialRecents))

        val first = ContactLastCalledCache.lookupCached(42L, numbers)
        assertEquals("+974 5555 1111", first?.contactNumber)
        // Single-number contact stays clean
        assertNull(ContactLastCalledCache.lookupCached(99L, listOf("+974 5555 1111")))

        // Newer call on second number invalidates memo and updates match
        val newerRecents = listOf(
            Recent(ids = listOf(2L), number = "0097455552222", name = "Ali", type = 2, date = 200_000L, duration = 15L, count = 1)
        )
        assertTrue(ContactLastCalledCache.mergeRecents(newerRecents))
        val second = ContactLastCalledCache.lookupCached(42L, numbers)
        assertEquals("+974 5555 2222", second?.contactNumber)
        assertEquals(200_000L, second?.dateMs)
    }
}
