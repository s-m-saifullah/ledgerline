package app.ledgerline.android.mirror

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the filtered Transactions add up to: the web's Total card, as the server's `/transactions/totals` answers it
 * (money in the positive amounts, money out the negative ones, the net and the count, one row per currency). The phone
 * adds up the same lines the list shows, so the figures are the ones on the screen.
 */
class EntryTotalsTest {
    private fun line(
        id: String,
        amount: Long,
        currency: String = "USD",
        kind: String = "expense",
        status: String = "cleared",
        transferId: String? = null,
        isSplit: Boolean = false,
    ) = EntryLine(id, "2026-10-22", null, kind, isSplit, status, amount, currency, null, "Checking", "Food", null, transferId, "2026-10-22T10:00:00Z")

    @Test
    fun moneyInIsThePositiveAmountsMoneyOutTheNegativeOnesAndTheNetTheirSum() {
        val totals = filteredTotals(
            listOf(line("a", -1_200), line("b", 5_000, kind = "income"), line("c", -300), line("d", 250, kind = "income")),
        )
        assertEquals(listOf(CurrencyTotal("USD", moneyIn = 5_250, moneyOut = -1_500, net = 3_750, count = 4)), totals)
    }

    @Test
    fun aBalanceCorrectionIsInTheTotalLikeAnyOtherLineTheListShows() {
        val totals = filteredTotals(listOf(line("a", -1_200), line("b", 4_250, kind = "adjustment"), line("c", -300, kind = "adjustment")))
        assertEquals(listOf(CurrencyTotal("USD", moneyIn = 4_250, moneyOut = -1_500, net = 2_750, count = 3)), totals)
    }

    @Test
    fun eachCurrencyHasItsOwnRowInCodeOrder() {
        val totals = filteredTotals(
            listOf(line("a", -100, "USD"), line("b", -700, "EUR"), line("c", 900, "BDT", kind = "income"), line("d", -50, "EUR")),
        )
        assertEquals(listOf("BDT", "EUR", "USD"), totals.map { it.currency })
        assertEquals(CurrencyTotal("EUR", moneyIn = 0, moneyOut = -750, net = -750, count = 2), totals[1])
    }

    @Test
    fun aCurrencyWithNoMatchingLinesHasNoRowAndNothingFoundIsNoRows() {
        assertEquals(emptyList<CurrencyTotal>(), filteredTotals(emptyList()))
        assertEquals(listOf("USD"), filteredTotals(listOf(line("a", -100, "USD"))).map { it.currency })
    }

    @Test
    fun pendingEntriesAreCountedAsTheListShowsThem() {
        val totals = filteredTotals(listOf(line("a", -400), line("b", -600, status = "pending")))
        assertEquals(CurrencyTotal("USD", moneyIn = 0, moneyOut = -1_000, net = -1_000, count = 2), totals.single())
    }

    @Test
    fun bothLegsOfATransferAreCounted() {
        val totals = filteredTotals(
            listOf(
                line("out", -4_800, kind = "transfer", transferId = "t1"),
                line("in", 4_800, kind = "transfer", transferId = "t1"),
            ),
        )
        assertEquals(CurrencyTotal("USD", moneyIn = 4_800, moneyOut = -4_800, net = 0, count = 2), totals.single())
    }

    @Test
    fun aSplitEntryCountsOnceByItsWholeAmount() {
        val totals = filteredTotals(listOf(line("split", -3_000, isSplit = true)))
        assertEquals(CurrencyTotal("USD", moneyIn = 0, moneyOut = -3_000, net = -3_000, count = 1), totals.single())
    }

    @Test
    fun aZeroAmountCountsButAddsNothingToInOrOut() {
        val totals = filteredTotals(listOf(line("a", 0), line("b", -100)))
        assertEquals(CurrencyTotal("USD", moneyIn = 0, moneyOut = -100, net = -100, count = 2), totals.single())
    }

    @Test
    fun theNetIsInMinusOutNotAnAbsoluteValue() {
        val total = filteredTotals(listOf(line("a", 100, kind = "income"), line("b", -900))).single()
        assertTrue(total.net < 0)
        assertEquals(total.moneyIn + total.moneyOut, total.net)
    }
}
