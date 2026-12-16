package app.ledgerline.android.ui.recurring

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** What the form's preview says, as the web's `schedule.test.ts` has it. */
class ScheduleTest {
    private fun monthly(start: String) = Schedule("month", 1, start)

    @Test
    fun knowsTheLedgersToday() {
        val instant = Instant.parse("2026-10-11T03:30:00Z")
        assertEquals(LocalDate.of(2026, 10, 10), ledgerToday("America/Chicago", instant))
        assertEquals(LocalDate.of(2026, 10, 11), ledgerToday("Asia/Dhaka", instant))
        assertEquals(LocalDate.of(2026, 10, 11), ledgerToday(null, instant))
    }

    @Test
    fun anUnknownTimeZoneReadsAsUtc() {
        assertEquals(LocalDate.of(2026, 10, 11), ledgerToday("Mars/Olympus", Instant.parse("2026-10-11T03:30:00Z")))
    }

    @Test
    fun previewsTheUpcomingDatesFromTheStartDayWithoutDrifting() {
        assertEquals(listOf("2026-02-28", "2026-03-31", "2026-04-30"), upcomingDates(monthly("2026-01-31"), null, "2026-02-01"))
    }

    @Test
    fun aRuleThatStartsLaterPreviewsFromItsStart() {
        assertEquals("2026-11-01", upcomingDates(monthly("2026-11-01"), null, "2026-10-11")[0])
    }

    @Test
    fun theEndDateStopsThePreview() {
        assertEquals(listOf("2026-11-01", "2026-12-01"), upcomingDates(monthly("2026-11-01"), "2026-12-15", "2026-10-11"))
    }

    @Test
    fun theCountCanBeAsked() {
        assertEquals(listOf("2026-11-01"), upcomingDates(monthly("2026-11-01"), null, "2026-10-11", count = 1))
    }

    @Test
    fun countsWhatIsAlreadyDueWhenSaving() {
        assertEquals(0, dueNow(monthly("2026-11-01"), null, "2026-10-11"))
        assertEquals(2, dueNow(monthly("2026-08-31"), null, "2026-10-11"))
        assertEquals(2, dueNow(monthly("2026-08-31"), "2026-09-30", "2026-10-11"))
        assertEquals(1, dueNow(monthly("2026-08-31"), "2026-08-31", "2026-10-11"))
    }

    @Test
    fun aRuleThatEndedBeforeItStartedHasNothingDue() {
        assertEquals(0, dueNow(monthly("2026-08-31"), "2026-08-01", "2026-10-11"))
    }

    @Test
    fun aRuleThatStartsTodayIsDueToday() {
        assertEquals(1, dueNow(monthly("2026-10-11"), null, "2026-10-11"))
    }
}
