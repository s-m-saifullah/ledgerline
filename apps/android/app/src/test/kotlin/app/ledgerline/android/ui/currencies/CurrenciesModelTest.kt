package app.ledgerline.android.ui.currencies

import app.ledgerline.android.mirror.CurrencyRow
import app.ledgerline.android.mirror.RateRow
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.ui.editor.invertRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun currency(n: Int, code: String) = CurrencyRow("ledger-a", id(n), 1, Stamp, Stamp, null, code)

private fun rate(n: Int, code: String, date: String, value: String, source: String = "api") =
    RateRow("ledger-a", id(n), 1, Stamp, Stamp, null, code, date, value, source)

class CurrenciesModelTest {
    @Test
    fun currenciesAreListedByCodeEachWithItsNewestRate() {
        val items = currencyItems(
            listOf(currency(2, "GBP"), currency(1, "EUR")),
            listOf(rate(11, "GBP", "2026-11-10", "1.2658"), rate(10, "EUR", "2026-11-09", "1.1217")),
        )
        assertEquals(listOf("EUR", "GBP"), items.map { it.code })
        assertEquals(listOf("1.1217", "1.2658"), items.map { it.latest?.rate })
    }

    @Test
    fun aCurrencyWithNoStoredRateHasNone() {
        val items = currencyItems(listOf(currency(1, "EUR"), currency(2, "GBP")), listOf(rate(10, "GBP", "2026-11-10", "1.2658")))
        assertNull(items.single { it.code == "EUR" }.latest)
        assertEquals("1.2658", items.single { it.code == "GBP" }.latest?.rate)
    }

    @Test
    fun aRateOfACurrencyTheLedgerNoLongerHoldsIsNotListed() {
        val items = currencyItems(listOf(currency(1, "EUR")), listOf(rate(10, "JPY", "2026-11-10", "0.0067")))
        assertEquals(listOf("EUR"), items.map { it.code })
        assertNull(items.single().latest)
    }

    @Test
    fun noCurrenciesIsAnEmptyList() {
        assertEquals(emptyList<CurrencyItem>(), currencyItems(emptyList(), listOf(rate(10, "EUR", "2026-11-10", "1.1"))))
    }

    @Test
    fun aCurrencyIsNamedInEnglishAndAnUnknownCodeIsItself() {
        assertEquals("Euro", currencyName("EUR"))
        assertEquals("British Pound", currencyName("GBP"))
        assertEquals("ZZZ", currencyName("ZZZ"))
    }

    @Test
    fun theRateReadsBaseFirstAndNullWithoutOne() {
        val item = CurrencyItem(currency(1, "EUR"), rate(10, "EUR", "2026-11-10", "0.5"))
        assertEquals("1 USD = 2 EUR", rateLine(item, "USD"))
        val odd = CurrencyItem(currency(1, "EUR"), rate(10, "EUR", "2026-11-10", "1.1217"))
        assertEquals("1 USD = ${invertRate("1.1217")} EUR", rateLine(odd, "USD"))
        assertNull(rateLine(CurrencyItem(currency(1, "EUR"), null), "USD"))
    }

    @Test
    fun theRateFigureIsTheNewestRateReadBaseFirstAndNullWithoutOne() {
        assertEquals("2", rateFigure(CurrencyItem(currency(1, "EUR"), rate(10, "EUR", "2026-11-10", "0.5"))))
        assertEquals(invertRate("1.1217"), rateFigure(CurrencyItem(currency(1, "EUR"), rate(10, "EUR", "2026-11-10", "1.1217"))))
        assertNull(rateFigure(CurrencyItem(currency(1, "EUR"), null)))
    }

    @Test
    fun theAddableListHasNamesAndLeavesOutWhatIsTaken() {
        val all = addableCurrencies(listOf("USD", "EUR"))
        val codes = all.map { it.id }
        assertFalse("USD" in codes)
        assertFalse("EUR" in codes)
        assertTrue("GBP" in codes)
        assertEquals("British Pound (GBP)", all.single { it.id == "GBP" }.label)
        assertEquals("Japanese Yen (JPY)", all.single { it.id == "JPY" }.label)
    }

    @Test
    fun thePseudoCurrenciesAreNotOffered() {
        val codes = addableCurrencies(emptyList()).map { it.id }
        for (code in listOf("XXX", "XTS", "XAU", "XAG", "XDR")) assertFalse(code, code in codes)
        assertTrue("EUR" in codes && "USD" in codes)
    }

    @Test
    fun theAddableListIsByNameNotByCode() {
        val names = addableCurrencies(emptyList()).map { it.label.substringBefore(" (") }
        assertEquals(names.sortedWith(String.CASE_INSENSITIVE_ORDER), names)
        assertEquals(addableCurrencies(emptyList()).size, addableCurrencies(emptyList()).map { it.id }.toSet().size)
    }
}
