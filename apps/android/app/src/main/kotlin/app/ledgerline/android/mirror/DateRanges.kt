package app.ledgerline.android.mirror

import java.time.LocalDate
import java.time.YearMonth

/** The named ranges of the Transactions Date range, in the order the box lists them. [id] is the web's name for each (the parity fixture uses it). */
enum class DatePreset(val id: String) {
    ThisMonth("thisMonth"),
    PreviousMonth("previousMonth"),
    Last3Months("last3Months"),
    Last6Months("last6Months"),
    LastYear("lastYear"),
}

/** Two calendar days, "yyyy-MM-dd", both included: what the From and To filters hold. */
data class DateRange(val from: String, val to: String)

private fun wholeMonth(month: YearMonth) = DateRange(month.atDay(1).toString(), month.atEndOfMonth().toString())

/**
 * The dates a named range stands for on [today], the same rules as the web's `presetRange` (packages/shared/src/date-ranges.ts,
 * and `date-range-parity.json` holds its answers). [rolling] says how the three "Last" ranges count: true is a window that
 * ends today (a start day the earlier month does not have falls on its last day, then one day on), false is whole calendar
 * months before this one, and Last year is then the previous calendar year. This month and Previous month are the same either way.
 */
fun presetRange(preset: DatePreset, today: LocalDate, rolling: Boolean): DateRange {
    val thisMonth = YearMonth.from(today)
    if (preset == DatePreset.ThisMonth) return wholeMonth(thisMonth)
    if (preset == DatePreset.PreviousMonth) return wholeMonth(thisMonth.minusMonths(1))
    val months = when (preset) {
        DatePreset.Last3Months -> 3L
        DatePreset.Last6Months -> 6L
        else -> 12L
    }
    if (rolling) return DateRange(today.minusMonths(months).plusDays(1).toString(), today.toString())
    if (preset == DatePreset.LastYear) return DateRange(LocalDate.of(today.year - 1, 1, 1).toString(), LocalDate.of(today.year - 1, 12, 31).toString())
    return DateRange(thisMonth.minusMonths(months).atDay(1).toString(), thisMonth.minusMonths(1).atEndOfMonth().toString())
}

/** The named range these two dates are exactly, or null (one end, no ends, a backwards range or any other range). */
fun presetOf(from: String?, to: String?, today: LocalDate, rolling: Boolean): DatePreset? {
    if (from == null || to == null) return null
    return DatePreset.entries.firstOrNull { presetRange(it, today, rolling) == DateRange(from, to) }
}
