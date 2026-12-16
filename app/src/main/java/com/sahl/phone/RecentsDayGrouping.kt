package com.sahl.phone

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.chrono.HijrahChronology
import java.time.chrono.HijrahDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import java.util.Locale

object RecentsHijriFormatter {
    private val EN_MONTHS = arrayOf(
        "Muharram", "Safar", "Rabi' al-Awwal", "Rabi' al-Thani",
        "Jumada al-Ula", "Jumada al-Akhirah", "Rajab", "Sha'ban",
        "Ramadan", "Shawwal", "Dhu al-Qi'dah", "Dhu al-Hijjah"
    )

    private val AR_MONTHS = arrayOf(
        "محرم", "صفر", "ربيع الأول", "ربيع الآخر",
        "جمادى الأولى", "جمادى الآخرة", "رجب", "شعبان",
        "رمضان", "شوال", "ذو القعدة", "ذو الحجة"
    )

    fun toArabicDigits(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            sb.append(if (ch in '0'..'9') ('٠' + (ch - '0')) else ch)
        }
        return sb.toString()
    }

    fun toHijrahDate(date: LocalDate): HijrahDate =
        HijrahChronology.INSTANCE.date(date)

    /**
     * Formats a compact Hijri date (e.g. "7 Rajab 1448" or "٧ رجب ١٤٤٨")
     * without repeating the weekday name.
     */
    fun formatCompactHijri(date: LocalDate, arabic: Boolean): String {
        val hd = toHijrahDate(date)
        val day = hd.get(ChronoField.DAY_OF_MONTH)
        val month = hd.get(ChronoField.MONTH_OF_YEAR)
        val year = hd.get(ChronoField.YEAR)
        return if (arabic) {
            "${toArabicDigits(day.toString())} ${AR_MONTHS[month - 1]} ${toArabicDigits(year.toString())}"
        } else {
            "$day ${EN_MONTHS[month - 1]} $year"
        }
    }

    /**
     * Formats the Hijri month span for a Gregorian calendar month header
     * (e.g. "Jumada al-Akhirah – Rajab 1448" or "Rajab 1448").
     */
    fun formatHijriMonthSpan(month: YearMonth, arabic: Boolean): String {
        val start = toHijrahDate(month.atDay(1))
        val end = toHijrahDate(month.atEndOfMonth())
        val m1 = start.get(ChronoField.MONTH_OF_YEAR)
        val y1 = start.get(ChronoField.YEAR)
        val m2 = end.get(ChronoField.MONTH_OF_YEAR)
        val y2 = end.get(ChronoField.YEAR)
        val names = if (arabic) AR_MONTHS else EN_MONTHS
        val y1Str = if (arabic) toArabicDigits(y1.toString()) else y1.toString()
        val y2Str = if (arabic) toArabicDigits(y2.toString()) else y2.toString()
        return when {
            m1 == m2 && y1 == y2 -> "${names[m1 - 1]} $y1Str"
            y1 == y2 -> "${names[m1 - 1]} – ${names[m2 - 1]} $y1Str"
            else -> "${names[m1 - 1]} $y1Str – ${names[m2 - 1]} $y2Str"
        }
    }

    fun formatGregorianDayHeader(
        date: LocalDate,
        today: LocalDate,
        locale: Locale,
        todayLabel: String,
        yesterdayLabel: String
    ): String {
        return when (date) {
            today -> "$todayLabel · ${date.format(DateTimeFormatter.ofPattern("EEE, d MMM", locale))}"
            today.minusDays(1) -> "$yesterdayLabel · ${date.format(DateTimeFormatter.ofPattern("EEE, d MMM", locale))}"
            else -> {
                val pattern = if (date.year == today.year) "EEEE, d MMM" else "EEEE, d MMM yyyy"
                date.format(DateTimeFormatter.ofPattern(pattern, locale))
            }
        }
    }

    fun formatGregorianSelectedDay(date: LocalDate, locale: Locale): String =
        date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", locale))
}

data class DayRowPosition(
    val day: LocalDate,
    val isFirstInDay: Boolean,
    val isLastInDay: Boolean
)

object RecentsDayGrouper {
    fun dayOf(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    fun groupPosition(
        list: List<Recent>,
        index: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): DayRowPosition {
        val day = dayOf(list[index].date, zone)
        val isFirst = index == 0 || dayOf(list[index - 1].date, zone) != day
        val isLast = index == list.lastIndex || dayOf(list[index + 1].date, zone) != day
        return DayRowPosition(day = day, isFirstInDay = isFirst, isLastInDay = isLast)
    }

    fun callCountByDay(
        recents: List<Recent>,
        zone: ZoneId = ZoneId.systemDefault()
    ): Map<LocalDate, Int> {
        val counts = LinkedHashMap<LocalDate, Int>()
        for (r in recents) {
            val d = dayOf(r.date, zone)
            counts[d] = (counts[d] ?: 0) + r.count.coerceAtLeast(1)
        }
        return counts
    }

    fun daysWithCalls(
        recents: List<Recent>,
        zone: ZoneId = ZoneId.systemDefault()
    ): Set<LocalDate> = callCountByDay(recents, zone).keys

    fun findFirstIndexForDay(
        recents: List<Recent>,
        targetDay: LocalDate,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int {
        for (i in recents.indices) {
            if (dayOf(recents[i].date, zone) == targetDay) return i
        }
        return -1
    }
}

data class CalendarCell(
    val date: LocalDate?,
    val isToday: Boolean,
    val hasCalls: Boolean,
    val callCount: Int,
    val isFuture: Boolean
)

object RecentsCalendarGrid {
    fun buildMonthGrid(
        month: YearMonth,
        today: LocalDate,
        callCounts: Map<LocalDate, Int>,
        firstDayOfWeek: DayOfWeek
    ): List<CalendarCell> {
        val firstOfMonth = month.atDay(1)
        val leadingEmpty = ((firstOfMonth.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7
        val daysInMonth = month.lengthOfMonth()
        val totalRaw = leadingEmpty + daysInMonth
        val trailingEmpty = (7 - (totalRaw % 7)) % 7
        val cells = ArrayList<CalendarCell>(totalRaw + trailingEmpty)

        repeat(leadingEmpty) {
            cells.add(CalendarCell(date = null, isToday = false, hasCalls = false, callCount = 0, isFuture = false))
        }
        for (dayNum in 1..daysInMonth) {
            val d = month.atDay(dayNum)
            val count = callCounts[d] ?: 0
            cells.add(
                CalendarCell(
                    date = d,
                    isToday = d == today,
                    hasCalls = count > 0,
                    callCount = count,
                    isFuture = d.isAfter(today)
                )
            )
        }
        repeat(trailingEmpty) {
            cells.add(CalendarCell(date = null, isToday = false, hasCalls = false, callCount = 0, isFuture = false))
        }
        return cells
    }
}
