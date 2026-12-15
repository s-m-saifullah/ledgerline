package app.ledgerline.android.ui.editor

import app.ledgerline.android.ui.clients.StoredRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of a transfer between two currencies, which are the web's (`transfer/schema.ts`, `transfer-rate.tsx`). */
class TransferCrossTest {
    private fun cross(from: String = "USD", to: String = "EUR", sent: String = "100.00", received: String = "89.15", typed: String = "", stored: StoredRate = StoredRate.Looking, saved: String? = null) =
        TransferCross(from, to, sent, received, typed, stored, saved)

    // The amounts, each in its own currency's decimals.
    @Test
    fun theAmountsAreReadInTheirOwnCurrencysDecimals() {
        val yen = cross(from = "USD", to = "JPY", sent = "10.00", received = "1500")
        assertEquals(1_000L, yen.sentMinor)
        assertEquals(1_500L, yen.receivedMinor)
        assertEquals(8_915L, cross().receivedMinor)
    }

    @Test
    fun aReceivedAmountThatIsMissingInvalidTooPreciseZeroOrTooLargeSaysWhich() {
        assertEquals(AmountIssue.Missing, cross(received = "").receivedIssue)
        assertEquals(AmountIssue.Invalid, cross(received = "abc").receivedIssue)
        assertEquals(AmountIssue.TooPrecise, cross(received = "1.005").receivedIssue)
        assertEquals(AmountIssue.Zero, cross(received = "0").receivedIssue)
        assertEquals(AmountIssue.TooLarge, cross(received = "99999999999999999").receivedIssue)
        assertNull(cross().receivedIssue)
        assertNull(cross(received = "").receivedMinor)
    }

    @Test
    fun theSentAmountIsNullWhileItIsNotAValidAmount() {
        assertNull(cross(sent = "").sentMinor)
        assertNull(cross(sent = "x").sentMinor)
    }

    // When a rate is needed: neither side is the base currency.
    @Test
    fun aRateIsNeededOnlyWhenNeitherSideIsDollars() {
        assertFalse(cross(from = "USD", to = "EUR").needsRate)
        assertFalse(cross(from = "EUR", to = "USD").needsRate)
        assertTrue(cross(from = "EUR", to = "GBP").needsRate)
        assertFalse(cross(from = "EUR", to = "EUR").needsRate)
    }

    @Test
    fun theRateIsForTheSentCurrency() {
        assertEquals("EUR", cross(from = "EUR", to = "GBP").rateCurrency)
    }

    @Test
    fun aTypedRateIsReadBaseCurrencyFirstAndStoredAsTheInverse() {
        val typed = cross(from = "EUR", to = "GBP", typed = "0.9")
        assertEquals("1.1111111111", typed.manualRate)
        assertFalse(typed.rateTypedIssue)
    }

    @Test
    fun aTypedRateThatCannotBeStoredIsAnIssueAndABlankOneIsNot() {
        assertTrue(cross(from = "EUR", to = "GBP", typed = "abc").rateTypedIssue)
        assertTrue(cross(from = "EUR", to = "GBP", typed = "0").rateTypedIssue)
        assertFalse(cross(from = "EUR", to = "GBP", typed = "").rateTypedIssue)
        assertFalse(cross(from = "EUR", to = "GBP", typed = "   ").rateTypedIssue)
    }

    @Test
    fun aRateTypedWhereNoneIsNeededIsNeitherUsedNorAnIssue() {
        val dollars = cross(from = "USD", to = "EUR", typed = "abc")
        assertNull(dollars.manualRate)
        assertFalse(dollars.rateTypedIssue)
        assertNull(dollars.rateInUse)
    }

    @Test
    fun theRateInUseIsTheTypedOneThenTheStoredOneThenNone() {
        val found = StoredRate.Found("1.2", "2026-10-20")
        assertEquals("1.1111111111", cross(from = "EUR", to = "GBP", typed = "0.9", stored = found).rateInUse)
        assertEquals("1.2", cross(from = "EUR", to = "GBP", stored = found).rateInUse)
        assertNull(cross(from = "EUR", to = "GBP", stored = StoredRate.Missing).rateInUse)
        assertNull(cross(from = "EUR", to = "GBP", stored = StoredRate.Looking).rateInUse)
        assertNull(cross(from = "EUR", to = "GBP", stored = StoredRate.Unavailable).rateInUse)
    }

    @Test
    fun noRateIsInUseWhereNoneIsNeededWhateverTheLedgerHolds() {
        assertNull(cross(from = "USD", to = "EUR", stored = StoredRate.Found("1.2", "2026-10-20")).rateInUse)
    }

    // An edit of a saved transfer: the server keeps the rate it was saved with, so it is never a missing rate.
    @Test
    fun theStoredRateIsShownBeforeTheSavedOneAsOnTheWeb() {
        val both = cross(from = "EUR", to = "GBP", stored = StoredRate.Found("1.2", "2026-10-20"), saved = "1.08")
        assertEquals("1.2", both.rateInUse)
        assertFalse(both.usingSaved)
    }

    @Test
    fun withNoStoredRateTheSavedOneIsShownAndIsNotAMissingRate() {
        for (none in listOf(StoredRate.Missing, StoredRate.Unavailable, StoredRate.Looking)) {
            val edit = cross(from = "EUR", to = "GBP", stored = none, saved = "1.08")
            assertEquals("1.08", edit.rateInUse)
            assertTrue(edit.usingSaved)
            assertFalse(edit.rateMissing)
        }
        assertEquals(10_800L, cross(from = "EUR", to = "GBP", sent = "100.00", stored = StoredRate.Missing, saved = "1.08").baseValue())
    }

    @Test
    fun aTypedRateBeatsTheSavedOneAndIsNotMarkedSaved() {
        val typed = cross(from = "EUR", to = "GBP", typed = "0.9", stored = StoredRate.Missing, saved = "1.08")
        assertEquals("1.1111111111", typed.rateInUse)
        assertFalse(typed.usingSaved)
    }

    @Test
    fun noSavedRateMeansTheOldRules() {
        val none = cross(from = "EUR", to = "GBP", stored = StoredRate.Missing)
        assertTrue(none.rateMissing)
        assertFalse(none.usingSaved)
    }

    @Test
    fun aSavedRateWhereNoneIsNeededIsNotUsed() {
        val dollars = cross(from = "USD", to = "EUR", stored = StoredRate.Missing, saved = "1.08")
        assertNull(dollars.rateInUse)
        assertFalse(dollars.usingSaved)
    }

    @Test
    fun theRateIsMissingOnlyWhenTheLedgerHasNoneAndNoneWasTyped() {
        assertTrue(cross(from = "EUR", to = "GBP", stored = StoredRate.Missing).rateMissing)
        assertFalse(cross(from = "EUR", to = "GBP", typed = "0.9", stored = StoredRate.Missing).rateMissing)
        assertFalse(cross(from = "EUR", to = "GBP", stored = StoredRate.Unavailable).rateMissing)
        assertFalse(cross(from = "EUR", to = "GBP", stored = StoredRate.Looking).rateMissing)
        assertFalse(cross(from = "EUR", to = "GBP", stored = StoredRate.Found("1.2", null)).rateMissing)
        assertFalse(cross(from = "USD", to = "EUR", stored = StoredRate.Missing).rateMissing)
    }

    @Test
    fun theSentAmountIsWorthItsValueInDollarsAtTheRateInUse() {
        val found = StoredRate.Found("1.08", "2026-10-20")
        assertEquals(10_800L, cross(from = "EUR", to = "GBP", sent = "100.00", stored = found).baseValue())
        assertNull(cross(from = "EUR", to = "GBP", sent = "100.00", stored = StoredRate.Missing).baseValue())
        assertNull(cross(from = "EUR", to = "GBP", sent = "", stored = found).baseValue())
    }

    // The rate two amounts fix when one side is dollars: shown so a typo in the received amount stands out.
    @Test
    fun whenTheSenderIsInDollarsTheTwoAmountsFixTheRate() {
        assertEquals("1 USD = 0.8915 EUR", cross(from = "USD", to = "EUR", sent = "100.00", received = "89.15").rate()!!.sentence)
    }

    @Test
    fun whenTheReceiverIsInDollarsTheTwoAmountsFixTheRateOfTheSentCurrency() {
        assertEquals("1 USD = 0.8915 EUR", cross(from = "EUR", to = "USD", sent = "89.15", received = "100.00").rate()!!.sentence)
    }

    @Test
    fun noRateIsShownForTwoAccountsInDollars() {
        assertNull(cross(from = "USD", to = "USD", sent = "100.00", received = "100.00").rate())
    }

    @Test
    fun noRateIsShownFromAmountsWhenNeitherSideIsDollarsOrAnAmountIsNotValid() {
        assertNull(cross(from = "EUR", to = "GBP").rate())
        assertNull(cross(received = "").rate())
        assertNull(cross(sent = "").rate())
        assertNull(cross(received = "0").rate())
    }

    @Test
    fun theCrossBlockProblemOfAnIssueIsTheReceivedOne() {
        assertEquals(FormError.ReceivedMissing, AmountIssue.Missing.receivedProblem())
        assertEquals(FormError.ReceivedInvalid, AmountIssue.Invalid.receivedProblem())
        assertEquals(FormError.ReceivedTooPrecise, AmountIssue.TooPrecise.receivedProblem())
        assertEquals(FormError.ReceivedZero, AmountIssue.Zero.receivedProblem())
        assertEquals(FormError.ReceivedTooLarge, AmountIssue.TooLarge.receivedProblem())
    }
}
