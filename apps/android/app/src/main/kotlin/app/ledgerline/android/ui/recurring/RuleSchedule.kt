package app.ledgerline.android.ui.recurring

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/*
 * The recurring schedule's calendar arithmetic, a port of `packages/shared/src/recurring.ts` (ADR 0024) that the phone needs for
 * the form's preview: the server decides what is created, the form only says what it will do. `ScheduleParityTest` runs it
 * against cases built from the shared code. A schedule works on calendar dates only, so time zones and daylight saving never enter.
 */

/** A schedule: every [interval] days, weeks, months or years (`day`, `week`, `month`, `year`) from [startDate] (the web's `Schedule`). */
data class Schedule(val frequency: String, val interval: Int, val startDate: String)

/** The first occurrence on or after a date, with its index. */
data class Found(val index: Int, val date: String)

/** The last year a date can have (the contract's dates are four digits). */
private const val LastYear = 9999

private fun parts(date: String): Triple<Int, Int, Int> {
    val (year, month, day) = date.split("-").map { it.toInt() }
    return Triple(year, month, day)
}

private fun format(year: Int, month: Int, day: Int) = "%04d-%02d-%02d".format(year, month, day)

private fun epochDay(date: String): Long = parts(date).let { (y, m, d) -> LocalDate.of(y, m, d).toEpochDay() }

/**
 * The nth occurrence (0 is the start date), always calculated from the start date and never from the previous occurrence, so a
 * rule starting on the 31st gives Jan 31, Feb 28, Mar 31 without drifting. A day a month does not have clamps to the month's last
 * day. Null past year 9999.
 */
fun occurrence(schedule: Schedule, n: Int): String? {
    val (year, month, day) = parts(schedule.startDate)
    val step = n.toLong() * schedule.interval
    if (schedule.frequency == "day" || schedule.frequency == "week") {
        val moved = LocalDate.of(year, month, day).plusDays(step * if (schedule.frequency == "week") 7 else 1)
        return if (moved.year > LastYear) null else format(moved.year, moved.monthValue, moved.dayOfMonth)
    }
    val months = if (schedule.frequency == "month") step else step * 12
    val index = year * 12L + (month - 1) + months
    // Dates start in year 1, so the month index is never negative and plain division is the calendar's.
    val resultYear = index / 12L
    if (resultYear > LastYear) return null
    val resultMonth = (index % 12L).toInt() + 1
    return format(resultYear.toInt(), resultMonth, minOf(day, YearMonth.of(resultYear.toInt(), resultMonth).lengthOfMonth()))
}

/** The first occurrence on or after [date], with its index; null past year 9999. */
fun firstOccurrenceOnOrAfter(schedule: Schedule, date: String): Found? {
    val (startYear, startMonth, _) = parts(schedule.startDate)
    val (year, month, _) = parts(date)
    val estimate = if (schedule.frequency == "day" || schedule.frequency == "week") {
        val gap = epochDay(date) - epochDay(schedule.startDate)
        Math.floorDiv(gap, schedule.interval.toLong() * if (schedule.frequency == "week") 7 else 1)
    } else {
        val gap = ((year - startYear) * 12 + (month - startMonth)).toLong()
        Math.floorDiv(gap, schedule.interval.toLong() * if (schedule.frequency == "month") 1 else 12)
    }
    // The estimate never overshoots (a clamped day only makes an occurrence earlier in its month than the date), so it is the first to try.
    var index = maxOf(0L, estimate).toInt()
    while (true) {
        val found = occurrence(schedule, index) ?: return null
        if (found >= date) return Found(index, found)
        index++
    }
}

/** Occurrences from [from] through [to] (inclusive), at most [limit]. */
fun occurrencesBetween(schedule: Schedule, from: String, to: String, limit: Int = 1000): List<String> {
    val first = firstOccurrenceOnOrAfter(schedule, from) ?: return emptyList()
    val found = mutableListOf<String>()
    var index = first.index
    while (found.size < limit) {
        val date = occurrence(schedule, index) ?: break
        if (date > to) break
        found += date
        index++
    }
    return found
}

/** The next few dates on or after [from], honoring [endDate]. */
fun upcomingDates(schedule: Schedule, endDate: String?, from: String, count: Int = 3): List<String> =
    occurrencesBetween(schedule, from, endDate ?: "9999-12-31", count)

/** How many occurrences are already due when the rule is saved (the server makes them at once). */
fun dueNow(schedule: Schedule, endDate: String?, today: String): Int {
    val last = if (endDate != null && endDate < today) endDate else today
    return occurrencesBetween(schedule, schedule.startDate, last, 1000).size
}

/** Today in the ledger's time zone, as the server decides what is due; a ledger with no time zone (or one this phone does not know) reads as UTC. */
fun ledgerToday(timeZone: String?, now: Instant = Instant.now()): LocalDate {
    val zone = timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
    return now.atZone(zone).toLocalDate()
}
