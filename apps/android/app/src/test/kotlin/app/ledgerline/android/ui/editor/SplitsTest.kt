package app.ledgerline.android.ui.editor

import app.ledgerline.android.overlay.ShownSplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The web's split rules (`packages/shared/src/transactions.ts`) as the phone's form applies them. */
class SplitsTest {
    private fun line(category: String? = "c1", amount: String = "", note: String = "", id: String? = null) = SplitLine(id, category, amount, note)

    private val total = 10_000L

    private fun check(vararg lines: SplitLine, kind: String = "expense", currency: String = "USD", of: Long? = total) =
        checkSplits(lines.toList(), of, currency, kind)

    @Test
    fun linesThatAddUpExactlyAreSentWithTheEntrysSign() {
        val check = check(line("c1", "60.00"), line("c2", "40.00", note = "  rent  "))
        assertTrue(check.ok)
        assertEquals(0L, check.left)
        assertTrue(check.issues.all { it.none })
        assertEquals(listOf(SplitValues(null, "c1", -6_000, null), SplitValues(null, "c2", -4_000, "rent")), check.values)
    }

    @Test
    fun anIncomesLinesArePositive() {
        val check = check(line("c1", "60.00"), line("c2", "40.00"), kind = "income")
        assertEquals(listOf(6_000L, 4_000L), check.values!!.map { it.amount })
    }

    @Test
    fun aSavedLinesIdIsKeptSoAnEditKeepsTheLine() {
        val check = check(line("c1", "60.00", id = "s1"), line("c2", "40.00"))
        assertEquals(listOf("s1", null), check.values!!.map { it.id })
    }

    @Test
    fun twoToFiftyLinesAreAllowed() {
        assertFalse(check(line("c1", "100.00")).ok)
        assertFalse(check().ok)
        val fifty = List(50) { line("c1", "2.00") }
        assertTrue(checkSplits(fifty, 10_000, "USD", "expense").ok)
        assertFalse(checkSplits(fifty + line("c1", "2.00"), 10_200, "USD", "expense").ok)
    }

    @Test
    fun aLineNeedsACategory() {
        val check = check(line(null, "60.00"), line("c2", "40.00"))
        assertFalse(check.ok)
        assertNull(check.values)
        assertEquals(listOf(true, false), check.issues.map { it.categoryMissing })
    }

    @Test
    fun aLinesAmountHasTheSameRulesAsTheAmountField() {
        val check = check(line(amount = ""), line(amount = "abc"), line(amount = "1.005"), line(amount = "0"), line(amount = "99999999999999999"))
        assertEquals(
            listOf(AmountInput.Missing, AmountInput.Invalid, AmountInput.TooPrecise, AmountInput.Zero, AmountInput.TooLarge),
            check.issues.map { it.amount },
        )
        assertFalse(check.ok)
    }

    @Test
    fun aTypedDecimalWithoutALeadingZeroCounts() {
        val check = check(line(amount = ".5"), line(amount = "0.3"), of = 80)
        assertTrue(check.ok)
        assertEquals(listOf(-50L, -30L), check.values!!.map { it.amount })
    }

    @Test
    fun theLinesMustTotalTheAmountExactly() {
        val short = check(line(amount = "60.00"), line(amount = "30.00"))
        assertFalse(short.ok)
        assertEquals(1_000L, short.left)
        assertNull(short.values)
        val over = check(line(amount = "60.00"), line(amount = "50.00"))
        assertFalse(over.ok)
        assertEquals(-1_000L, over.left)
    }

    @Test
    fun aLineThatCannotBeReadCountsForNothingInWhatIsLeft() {
        assertEquals(4_000L, check(line(amount = "60.00"), line(amount = "x")).left)
        assertEquals(10_000L, check(line(amount = ""), line(amount = "")).left)
    }

    @Test
    fun withoutATotalNothingIsLeftToWorkOutAndNothingCanBeSent() {
        val check = check(line("c1", "60.00"), line("c2", "40.00"), of = null)
        assertNull(check.left)
        assertFalse(check.ok)
        assertNull(amountLeft(listOf(line(amount = "1.00")), null, "USD"))
    }

    @Test
    fun aCurrencyWithoutDecimalsWorksInWholeUnits() {
        val check = check(line("c1", "60"), line("c2", "40"), currency = "JPY", of = 100)
        assertTrue(check.ok)
        assertEquals(listOf(-60L, -40L), check.values!!.map { it.amount })
        assertFalse(check(line("c1", "60.5"), line("c2", "39.5"), currency = "JPY", of = 100).ok)
    }

    @Test
    fun theLeftOverMatchesTheCheck() {
        val lines = listOf(line(amount = "25.50"), line(amount = "10.00"))
        assertEquals(6_450L, amountLeft(lines, total, "USD"))
        assertEquals(checkSplits(lines, total, "USD", "expense").left, amountLeft(lines, total, "USD"))
    }

    @Test
    fun fillTheRestPutsWhatIsLeftInTheLine() {
        val lines = listOf(line("c1", "60.00", note = "a", id = "s1"), line("c2", "", note = "b"))
        val filled = fillTheRest(lines, 1, total, "USD")
        assertEquals("40.00", filled[1].amount)
        // Nothing else of any line changes.
        assertEquals(lines[0], filled[0])
        assertEquals(lines[1].copy(amount = "40.00"), filled[1])
    }

    @Test
    fun aLineKeepsWhatItHoldsWhenItTakesTheRest() {
        val filled = fillTheRest(listOf(line(amount = "60.00"), line(amount = "30.00")), 0, total, "USD")
        assertEquals("70.00", filled[0].amount)
        // Over-assigned: the line takes back what the others leave room for.
        assertEquals("20.00", fillTheRest(listOf(line(amount = "80.00"), line(amount = "50.00")), 1, total, "USD")[1].amount)
    }

    @Test
    fun aLineThatCannotBeReadHoldsNothingWhenItTakesTheRest() {
        assertEquals("40.00", fillTheRest(listOf(line(amount = "60.00"), line(amount = "x")), 1, total, "USD")[1].amount)
    }

    @Test
    fun fillTheRestChangesNothingWhenNothingIsLeftOrTheTotalIsUnknown() {
        val full = listOf(line(amount = "100.00"), line(amount = ""), line(amount = ""))
        assertEquals(full, fillTheRest(full, 2, total, "USD"))
        assertEquals(full, fillTheRest(full, 1, null, "USD"))
        // Taking the rest would leave the line at zero or less.
        val over = listOf(line(amount = "120.00"), line(amount = "5.00"))
        assertEquals(over, fillTheRest(over, 1, total, "USD"))
    }

    @Test
    fun fillTheRestIgnoresALineThatIsNotThere() {
        val lines = listOf(line(amount = "60.00"), line(amount = ""))
        assertEquals(lines, fillTheRest(lines, 2, total, "USD"))
        assertEquals(lines, fillTheRest(lines, -1, total, "USD"))
    }

    @Test
    fun fillTheRestUsesTheCurrencysDecimals() {
        assertEquals("70", fillTheRest(listOf(line(amount = "30"), line(amount = "")), 1, 100, "JPY")[1].amount)
    }

    @Test
    fun savedLinesBecomeFormLinesWithPositiveAmountsAndTheirNotes() {
        assertEquals(
            listOf(SplitLine("s1", "c1", "12.50", "lunch"), SplitLine(null, "c2", "7.50", "")),
            splitLinesOf(listOf(ShownSplit("s1", "c1", -1_250, "lunch"), ShownSplit(null, "c2", -750, null)), "USD"),
        )
        assertEquals("1500", splitLinesOf(listOf(ShownSplit("s", "c", 1_500, null)), "JPY").single().amount)
    }
}
