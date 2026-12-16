package com.sahl.phone

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsDayGroupingTest {
    private val utc = ZoneId.of("UTC")

    private fun recentAt(date: LocalDate, hour: Int, id: Long, count: Int = 1): Recent {
        val ms = date.atTime(hour, 0).atZone(utc).toInstant().toEpochMilli()
        return Recent(
            ids = listOf(id),
            number = "+9745555000$id",
            name = "Caller $id",
            type = 1,
            date = ms,
            duration = 30L,
            count = count
        )
    }

    @Test
    fun groupPosition_handlesSingleAndMultiCallDays() {
        val d1 = LocalDate.of(2026, 12, 16)
        val d2 = LocalDate.of(2026, 12, 15)
        val d3 = LocalDate.of(2026, 12, 14)

        val list = listOf(
            recentAt(d1, 14, 1),
            recentAt(d1, 12, 2),
            recentAt(d1, 9, 3),
            recentAt(d2, 18, 4),
            recentAt(d3, 15, 5),
            recentAt(d3, 10, 6)
        )

        val p0 = RecentsDayGrouper.groupPosition(list, 0, utc)
        assertEquals(d1, p0.day)
        assertTrue(p0.isFirstInDay)
        assertFalse(p0.isLastInDay)

        val p1 = RecentsDayGrouper.groupPosition(list, 1, utc)
        assertEquals(d1, p1.day)
        assertFalse(p1.isFirstInDay)
        assertFalse(p1.isLastInDay)

        val p2 = RecentsDayGrouper.groupPosition(list, 2, utc)
        assertEquals(d1, p2.day)
        assertFalse(p2.isFirstInDay)
        assertTrue(p2.isLastInDay)

        val p3 = RecentsDayGrouper.groupPosition(list, 3, utc)
        assertEquals(d2, p3.day)
        assertTrue(p3.isFirstInDay)
        assertTrue(p3.isLastInDay)

        val p4 = RecentsDayGrouper.groupPosition(list, 4, utc)
        assertEquals(d3, p4.day)
        assertTrue(p4.isFirstInDay)
        assertFalse(p4.isLastInDay)

        val p5 = RecentsDayGrouper.groupPosition(list, 5, utc)
        assertEquals(d3, p5.day)
        assertFalse(p5.isFirstInDay)
        assertTrue(p5.isLastInDay)
    }

    @Test
    fun callCountByDay_and_findFirstIndexForDay() {
        val d1 = LocalDate.of(2026, 12, 16)
        val d2 = LocalDate.of(2026, 12, 15)
        val d3 = LocalDate.of(2026, 12, 10)

        val list = listOf(
            recentAt(d1, 14, 1, count = 2),
            recentAt(d1, 11, 2, count = 1),
            recentAt(d2, 16, 3, count = 4)
        )

        val counts = RecentsDayGrouper.callCountByDay(list, utc)
        assertEquals(3, counts[d1])
        assertEquals(4, counts[d2])
        assertEquals(setOf(d1, d2), RecentsDayGrouper.daysWithCalls(list, utc))

        assertEquals(0, RecentsDayGrouper.findFirstIndexForDay(list, d1, utc))
        assertEquals(2, RecentsDayGrouper.findFirstIndexForDay(list, d2, utc))
        assertEquals(-1, RecentsDayGrouper.findFirstIndexForDay(list, d3, utc))
        assertEquals(-1, RecentsDayGrouper.findFirstIndexForDay(emptyList(), d1, utc))
    }

    @Test
    fun hijriCompactFormat_usesHijrahChronologyAndNeverRepeatsWeekday() {
        val date = LocalDate.of(2026, 12, 16)
        val en = RecentsHijriFormatter.formatCompactHijri(date, arabic = false)
        val ar = RecentsHijriFormatter.formatCompactHijri(date, arabic = true)

        assertEquals("7 Rajab 1448", en)
        assertEquals("٧ رجب ١٤٤٨", ar)

        val enWeekdays = listOf(
            "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday",
            "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"
        )
        val arWeekdays = listOf(
            "الإثنين", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد"
        )
        for (w in enWeekdays) {
            assertFalse("English Hijri must not contain weekday '$w': $en", en.contains(w, ignoreCase = true))
        }
        for (w in arWeekdays) {
            assertFalse("Arabic Hijri must not contain weekday '$w': $ar", ar.contains(w))
        }
    }

    @Test
    fun gregorianDayHeader_formatsTodayYesterdayAndWeekdayDate() {
        val today = LocalDate.of(2026, 12, 16)
        val yesterday = LocalDate.of(2026, 12, 15)
        val earlier = LocalDate.of(2026, 12, 14)

        assertEquals(
            "Today · Wed, 16 Dec",
            RecentsHijriFormatter.formatGregorianDayHeader(today, today, Locale.ENGLISH, "Today", "Yesterday")
        )
        assertEquals(
            "Yesterday · Tue, 15 Dec",
            RecentsHijriFormatter.formatGregorianDayHeader(yesterday, today, Locale.ENGLISH, "Today", "Yesterday")
        )
        assertEquals(
            "Monday, 14 Dec",
            RecentsHijriFormatter.formatGregorianDayHeader(earlier, today, Locale.ENGLISH, "Today", "Yesterday")
        )
    }

    @Test
    fun calendarGrid_marksCallDaysTodayAndFutureCorrectly() {
        val month = YearMonth.of(2026, 12)
        val today = LocalDate.of(2026, 12, 16)
        val callDay = LocalDate.of(2026, 12, 14)
        val callCounts = mapOf(today to 2, callDay to 5)

        val grid = RecentsCalendarGrid.buildMonthGrid(month, today, callCounts, DayOfWeek.SUNDAY)
        assertEquals(0, grid.size % 7)
        assertTrue(grid.size in 28..42)

        val todayCell = grid.first { it.date == today }
        assertTrue(todayCell.isToday)
        assertTrue(todayCell.hasCalls)
        assertEquals(2, todayCell.callCount)
        assertFalse(todayCell.isFuture)

        val pastCallCell = grid.first { it.date == callDay }
        assertFalse(pastCallCell.isToday)
        assertTrue(pastCallCell.hasCalls)
        assertEquals(5, pastCallCell.callCount)
        assertFalse(pastCallCell.isFuture)

        val emptyPastCell = grid.first { it.date == LocalDate.of(2026, 12, 1) }
        assertFalse(emptyPastCell.hasCalls)
        assertEquals(0, emptyPastCell.callCount)
        assertFalse(emptyPastCell.isFuture)

        val futureCell = grid.first { it.date == LocalDate.of(2026, 12, 20) }
        assertTrue(futureCell.isFuture)
        assertFalse(futureCell.hasCalls)
    }
}
