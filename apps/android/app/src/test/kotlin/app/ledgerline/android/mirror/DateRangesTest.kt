package app.ledgerline.android.mirror

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The Transactions Date range: the Kotlin rules against the web's own. The fixture `date-range-parity.json` is generated
 * from `packages/shared/src/date-ranges.ts` (`presetRange`, `presetOf`), so a difference in a month end, a leap day or the
 * way a range is named fails here before it shows on a screen. A few days are also worked out by hand below.
 */
class DateRangesTest {
    private val fixture = Json.parseToJsonElement(javaClass.getResource("/date-range-parity.json")!!.readText()).jsonObject

    private fun preset(id: String) = DatePreset.entries.single { it.id == id }

    @Test
    fun theFixtureIsThere() {
        assertTrue(fixture["ranges"]!!.jsonArray.size >= 300)
        assertTrue(fixture["names"]!!.jsonArray.size >= 800)
    }

    @Test
    fun everyNamedRangeIsTheDatesTheWebGives() {
        fixture["ranges"]!!.jsonArray.forEach { case ->
            val c = case.jsonObject
            val today = LocalDate.parse(c["today"]!!.jsonPrimitive.content)
            val rolling = c["rolling"]!!.jsonPrimitive.content.toBoolean()
            val id = c["preset"]!!.jsonPrimitive.content
            assertEquals(
                "$id on $today (rolling=$rolling)",
                DateRange(c["from"]!!.jsonPrimitive.content, c["to"]!!.jsonPrimitive.content),
                presetRange(preset(id), today, rolling),
            )
        }
    }

    @Test
    fun everyPairOfDatesIsNamedAsTheWebNamesIt() {
        val names = fixture["names"]!!.jsonArray
        names.forEach { case ->
            val c = case.jsonObject
            val today = LocalDate.parse(c["today"]!!.jsonPrimitive.content)
            val rolling = c["rolling"]!!.jsonPrimitive.content.toBoolean()
            val from = c["from"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val to = c["to"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val expected = c["preset"]!!.let { if (it is JsonNull) null else preset(it.jsonPrimitive.content) }
            assertEquals("$from to $to on $today (rolling=$rolling)", expected, presetOf(from, to, today, rolling))
        }
        assertTrue(names.any { it.jsonObject["preset"] is JsonNull })
        assertTrue(names.any { it.jsonObject["preset"] !is JsonNull })
    }

    private val today = LocalDate.of(2026, 11, 29)

    @Test
    fun theFiveRangesCountingBackFromToday() {
        assertEquals(DateRange("2026-11-01", "2026-11-30"), presetRange(DatePreset.ThisMonth, today, true))
        assertEquals(DateRange("2026-10-01", "2026-10-31"), presetRange(DatePreset.PreviousMonth, today, true))
        assertEquals(DateRange("2026-08-30", "2026-11-29"), presetRange(DatePreset.Last3Months, today, true))
        assertEquals(DateRange("2026-05-30", "2026-11-29"), presetRange(DatePreset.Last6Months, today, true))
        assertEquals(DateRange("2025-11-30", "2026-11-29"), presetRange(DatePreset.LastYear, today, true))
    }

    @Test
    fun theLastRangesAsWholeCalendarMonths() {
        assertEquals(DateRange("2026-11-01", "2026-11-30"), presetRange(DatePreset.ThisMonth, today, false))
        assertEquals(DateRange("2026-10-01", "2026-10-31"), presetRange(DatePreset.PreviousMonth, today, false))
        assertEquals(DateRange("2026-08-01", "2026-10-31"), presetRange(DatePreset.Last3Months, today, false))
        assertEquals(DateRange("2026-05-01", "2026-10-31"), presetRange(DatePreset.Last6Months, today, false))
        assertEquals(DateRange("2025-01-01", "2025-12-31"), presetRange(DatePreset.LastYear, today, false))
    }

    @Test
    fun aStartDayThatDoesNotExistFallsOnTheLastDayOfThatMonth() {
        assertEquals("2026-03-01", presetRange(DatePreset.Last3Months, LocalDate.of(2026, 5, 31), true).from)
        assertEquals("2027-10-01", presetRange(DatePreset.Last6Months, LocalDate.of(2028, 3, 31), true).from)
        assertEquals("2027-03-01", presetRange(DatePreset.LastYear, LocalDate.of(2028, 2, 29), true).from)
    }

    @Test
    fun aCenturyYearIsLeapOnlyWhenFourHundredDividesIt() {
        assertEquals("2100-02-28", presetRange(DatePreset.ThisMonth, LocalDate.of(2100, 2, 10), true).to)
        assertEquals("2000-02-29", presetRange(DatePreset.ThisMonth, LocalDate.of(2000, 2, 10), true).to)
    }

    @Test
    fun aRangeIsNamedOnlyWhenItIsExactlyOneOfThem() {
        assertEquals(DatePreset.ThisMonth, presetOf("2026-11-01", "2026-11-30", today, true))
        assertNull(presetOf("2026-11-01", "2026-11-29", today, true))
        assertNull(presetOf("2026-11-02", "2026-11-30", today, true))
        assertNull(presetOf("2026-11-01", null, today, true))
        assertNull(presetOf(null, "2026-11-30", today, true))
        assertNull(presetOf(null, null, today, true))
        assertNull(presetOf("2026-11-30", "2026-11-01", today, true))
    }

    @Test
    fun aRangeIsNamedInTheModeThatIsOnAndNotInTheOther() {
        assertEquals(DatePreset.Last3Months, presetOf("2026-08-01", "2026-10-31", today, false))
        assertNull(presetOf("2026-08-01", "2026-10-31", today, true))
        assertEquals(DatePreset.Last3Months, presetOf("2026-08-30", "2026-11-29", today, true))
        assertNull(presetOf("2026-08-30", "2026-11-29", today, false))
    }

    @Test
    fun theRangesFollowTheDay() {
        assertEquals(DatePreset.PreviousMonth, presetOf("2026-11-01", "2026-11-30", LocalDate.of(2026, 12, 5), true))
        assertEquals(DatePreset.ThisMonth, presetOf("2026-11-01", "2026-11-30", LocalDate.of(2026, 11, 5), true))
    }

    @Test
    fun theRangesComeInTheOrderTheDropdownShowsThem() {
        assertEquals(
            listOf("thisMonth", "previousMonth", "last3Months", "last6Months", "lastYear"),
            DatePreset.entries.map { it.id },
        )
    }
}
