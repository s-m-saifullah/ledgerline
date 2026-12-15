package app.ledgerline.android.ui.editor

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.overlay.bonusFromBps
import app.ledgerline.android.overlay.feeFromBps
import app.ledgerline.android.ui.accounts.FeeInput
import app.ledgerline.android.ui.accounts.FeeIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fee and the bonus of a new transfer: the web's rules (`transfer-form.tsx`, `transfer/schema.ts`, `transfer/build-body.ts`, `lib/fee.ts`). */
class TransferExtrasTest {
    private fun account(
        id: String,
        currency: String = "USD",
        name: String = id,
        bonusBps: Long? = null,
        bonusCategory: String? = null,
        feeCategory: String? = null,
        feeAmount: Long? = null,
        feeBps: Long? = null,
    ) = AccountRow(
        "l", id, 1, "", "", null, name, "bank", currency, 0, currency, bonusBps, bonusCategory, feeCategory,
        feeAmount, currency.takeIf { feeAmount != null }, feeBps, null, null,
    )

    private fun form(from: String? = "a", to: String? = "b", amount: String = "100", received: String = "", mode: EntryMode = EntryMode.Transfer) =
        EditorForm(mode, amount, from, to, null, "2026-10-22", "", "", emptyList(), received = received)

    private val plain = account("a")
    private val target = account("b")

    // The two roundings, in whole integers.
    @Test
    fun aBonusIsTheRateOfWhatArrivesRoundedHalfUp() {
        assertEquals(250L, bonusFromBps(10_000, 250))
        assertEquals(3L, bonusFromBps(101, 250)) // 2.525 -> 3
        assertEquals(2L, bonusFromBps(99, 250)) // 2.475 -> 2
        assertEquals(0L, bonusFromBps(1, 250))
        assertEquals(10_000L, bonusFromBps(10_000, 10_000))
    }

    @Test
    fun aFeeIsThePercentOfWhatIsSentAndTheRoundingStaysInIntegers() {
        assertEquals(150L, feeFromBps(10_000, 150))
        assertEquals(2L, feeFromBps(125, 150)) // 1.875 -> 2
        assertEquals(0L, feeFromBps(10, 150)) // 0.15 -> 0
        assertEquals(-2L, feeFromBps(-125, 150)) // away from zero, as the web
        assertEquals(Long.MAX_VALUE / 2, feeFromBps(Long.MAX_VALUE / 2, 10_000))
    }

    // The fee is filled in from the sending account until the owner types one.
    @Test
    fun theSendingAccountsFixedFeeAndItsCategoryFillTheFee() {
        val from = account("a", feeAmount = 200, feeCategory = "fees")
        val filled = form().withTransferExtras(from, target)
        assertEquals("2.00", filled.feeText)
        assertEquals("fees", filled.feeCategoryId)
        assertEquals("a", filled.feeFor)
    }

    @Test
    fun aPercentageFeeFillsAsTheWebTypesIt() {
        assertEquals("1.5%", form().withTransferExtras(account("a", feeBps = 150), target).feeText)
        assertEquals("2%", form().withTransferExtras(account("a", feeBps = 200), target).feeText)
    }

    @Test
    fun anAccountWithNoFeeFillsNothing() {
        val filled = form().withTransferExtras(plain, target)
        assertEquals("", filled.feeText)
        assertNull(filled.feeCategoryId)
        assertEquals("a", filled.feeFor)
    }

    @Test
    fun aTypedFeeStaysWhileTheSendingAccountStaysAndAnotherAccountRefillsIt() {
        val from = account("a", feeAmount = 200, feeCategory = "fees")
        val typed = form().withTransferExtras(from, target).copy(feeText = "5", feeCategoryId = "other")
        assertEquals("5", typed.withTransferExtras(from, target).feeText)
        val other = account("c", feeBps = 100, feeCategory = "fees2")
        val refilled = typed.copy(accountId = "c").withTransferExtras(other, target)
        assertEquals("1%", refilled.feeText)
        assertEquals("fees2", refilled.feeCategoryId)
        assertEquals("c", refilled.feeFor)
    }

    // The bonus follows the receiving account's rate.
    @Test
    fun aReceivingAccountWithARateSwitchesTheBonusOnWithItsCategoryAndWhatItComesTo() {
        val to = account("b", bonusBps = 250, bonusCategory = "bonus")
        val filled = form(amount = "100").withTransferExtras(plain, to)
        assertTrue(filled.bonusOn)
        assertEquals("2.50", filled.bonusAmount)
        assertEquals("bonus", filled.bonusCategoryId)
        assertEquals("b", filled.bonusFor)
    }

    @Test
    fun aReceivingAccountWithNoRateLeavesTheBonusOffAndEmpty() {
        val filled = form().withTransferExtras(plain, target)
        assertFalse(filled.bonusOn)
        assertEquals("", filled.bonusAmount)
        assertEquals("b", filled.bonusFor)
    }

    @Test
    fun theBonusIsWorkedOutFromWhatArrivesNotWhatIsSentWhenTheCurrenciesDiffer() {
        val to = account("b", currency = "EUR", bonusBps = 1_000, bonusCategory = "bonus")
        val filled = form(amount = "100", received = "89.15").withTransferExtras(plain, to)
        assertEquals("8.92", filled.bonusAmount) // 8915 * 10% = 891.5 -> 892
    }

    @Test
    fun theBonusFollowsTheAmountUntilTheOwnerTypesOneAndAnotherToAccountStartsItAfresh() {
        val to = account("b", bonusBps = 250, bonusCategory = "bonus")
        val first = form(amount = "100").withTransferExtras(plain, to)
        assertEquals("5.00", first.copy(amount = "200").withTransferExtras(plain, to).bonusAmount)
        val typed = first.copy(bonusAmount = "9", bonusEdited = true, amount = "200").withTransferExtras(plain, to)
        assertEquals("9", typed.bonusAmount)
        val another = account("c", bonusBps = 100, bonusCategory = "other")
        val reset = typed.copy(toAccountId = "c").withTransferExtras(plain, another)
        assertEquals("2.00", reset.bonusAmount)
        assertFalse(reset.bonusEdited)
        assertEquals("other", reset.bonusCategoryId)
        assertTrue(reset.bonusOn)
        val none = reset.copy(toAccountId = "d").withTransferExtras(plain, account("d"))
        assertFalse(none.bonusOn)
        assertEquals("", none.bonusAmount)
    }

    @Test
    fun theBonusIsReadAndWrittenInTheReceivingCurrencysOwnDecimals() {
        val yen = account("b", currency = "JPY", bonusBps = 1_000, bonusCategory = "bonus")
        val filled = form(amount = "10.00", received = "1500").withTransferExtras(plain, yen)
        assertEquals("150", filled.bonusAmount) // 10% of 1500 yen
    }

    @Test
    fun anAmountNotYetTypedLeavesTheBonusEmpty() {
        val to = account("b", bonusBps = 250, bonusCategory = "bonus")
        assertEquals("", form(amount = "").withTransferExtras(plain, to).bonusAmount)
        assertEquals("", form(amount = "abc").withTransferExtras(plain, to).bonusAmount)
    }

    @Test
    fun aBonusTheOwnerSwitchedOffStaysOffWhenTheAmountChanges() {
        val to = account("b", bonusBps = 250, bonusCategory = "bonus")
        val off = form(amount = "100").withTransferExtras(plain, to).copy(bonusOn = false)
        assertFalse(off.copy(amount = "300").withTransferExtras(plain, to).bonusOn)
    }

    @Test
    fun onlyATransferIsFilledIn() {
        val to = account("b", bonusBps = 250, bonusCategory = "bonus")
        val from = account("a", feeAmount = 200, feeCategory = "fees")
        val expense = form(mode = EntryMode.Expense)
        assertEquals(expense, expense.withTransferExtras(from, to))
    }

    @Test
    fun noAccountYetFillsNothing() {
        val blank = form(from = null, to = null)
        assertEquals(blank, blank.withTransferExtras(null, null))
    }

    // What is shown, and what is wrong.
    private fun extras(f: EditorForm, from: AccountRow? = plain, to: AccountRow? = target) = TransferExtras(f, from, to)

    @Test
    fun theFeeBoxShowsOnceThereIsASendingAccountAndTheBonusSwitchOnceThereIsAReceivingOne() {
        assertTrue(extras(form()).showFee)
        assertTrue(extras(form()).showBonus)
        assertFalse(extras(form(from = null), from = null).showFee)
        assertFalse(extras(form(to = null), to = null).showBonus)
    }

    @Test
    fun theFeeIsReadInTheSendingCurrency() {
        val euros = account("a", currency = "EUR")
        assertEquals(FeeInput.Fixed(150), extras(form().copy(feeText = "1.50"), from = euros).fee)
        assertEquals(FeeInput.Percent(150), extras(form().copy(feeText = "1.5%")).fee)
        assertEquals(FeeInput.None, extras(form().copy(feeText = "  ")).fee)
        assertEquals(FeeInput.Fixed(2), extras(form().copy(feeText = "2"), from = account("a", currency = "JPY")).fee)
    }

    @Test
    fun theAmountSentIsReadInTheSendingCurrencysOwnDecimals() {
        val yen = account("a", currency = "JPY")
        assertEquals(1500L, extras(form(amount = "1500").copy(feeText = "2%"), from = yen).sentMinor)
        assertEquals(30L, extras(form(amount = "1500").copy(feeText = "2%"), from = yen).feeCost)
        assertNull(extras(form(amount = "15.5"), from = yen).sentMinor)
    }

    @Test
    fun theFeeCostIsTheFixedAmountOrThePercentOfWhatIsSentOnceThatIsKnown() {
        assertEquals(150L, extras(form().copy(feeText = "1.50")).feeCost)
        assertEquals(200L, extras(form(amount = "100").copy(feeText = "2%")).feeCost)
        assertNull(extras(form(amount = "").copy(feeText = "2%")).feeCost)
        assertNull(extras(form().copy(feeText = "")).feeCost)
        assertEquals(10_000L, extras(form(amount = "100").copy(feeText = "2%")).sentMinor)
    }

    @Test
    fun aFeeThatIsNeitherAnAmountNorAPercentageSaysWhatIsWrong() {
        assertEquals(FeeIssue.Amount, extras(form().copy(feeText = "abc")).feeIssue)
        assertEquals(FeeIssue.Amount, extras(form().copy(feeText = "0")).feeIssue)
        assertEquals(FeeIssue.Percent, extras(form().copy(feeText = "0%")).feeIssue)
        assertEquals(FeeIssue.Percent, extras(form().copy(feeText = "101%")).feeIssue)
        assertEquals(FeeIssue.Percent, extras(form().copy(feeText = "1.234%")).feeIssue)
        assertEquals(FeeIssue.TooLarge, extras(form().copy(feeText = "99999999999999999")).feeIssue)
        assertNull(extras(form().copy(feeText = "2%")).feeIssue)
        assertNull(extras(form().copy(feeText = "")).feeIssue)
    }

    @Test
    fun aPercentageThatComesToLessThanTheSmallestUnitIsTooSmall() {
        assertTrue(extras(form(amount = "0.10").copy(feeText = "1%")).feeTooSmall) // 10 * 100 bps = 0.1 -> 0
        assertFalse(extras(form(amount = "0.10").copy(feeText = "5%")).feeTooSmall) // 0.5 -> 1
        assertFalse(extras(form(amount = "").copy(feeText = "1%")).feeTooSmall)
        assertFalse(extras(form(amount = "0.10").copy(feeText = "1")).feeTooSmall)
    }

    @Test
    fun aFeeNeedsACategoryOnlyWhenThereIsAFee() {
        assertTrue(extras(form().copy(feeText = "2")).feeCategoryMissing)
        assertTrue(extras(form().copy(feeText = "2%")).feeCategoryMissing)
        assertFalse(extras(form().copy(feeText = "2", feeCategoryId = "fees")).feeCategoryMissing)
        assertFalse(extras(form().copy(feeText = "")).feeCategoryMissing)
        assertFalse(extras(form().copy(feeText = "abc")).feeCategoryMissing)
    }

    @Test
    fun aSwitchedOnBonusNeedsAnAmountAndACategoryAndAnOffOneNeedsNothing() {
        val on = form().copy(bonusOn = true)
        assertTrue(extras(on).bonusInvalid)
        assertTrue(extras(on).bonusCategoryMissing)
        assertTrue(extras(on.copy(bonusAmount = "0")).bonusInvalid)
        assertTrue(extras(on.copy(bonusAmount = "1.005")).bonusInvalid)
        val ok = on.copy(bonusAmount = "2.5", bonusCategoryId = "bonus")
        assertFalse(extras(ok).bonusInvalid)
        assertFalse(extras(ok).bonusCategoryMissing)
        val off = form().copy(bonusOn = false)
        assertFalse(extras(off).bonusInvalid)
        assertFalse(extras(off).bonusCategoryMissing)
        assertFalse(extras(off).bonusOn)
    }

    @Test
    fun theBonusIsReadInTheReceivingCurrency() {
        val yen = account("b", currency = "JPY")
        val on = form().copy(bonusOn = true, bonusAmount = "5", bonusCategoryId = "bonus")
        assertFalse(extras(on, to = yen).bonusInvalid)
        assertTrue(extras(on.copy(bonusAmount = "5.5"), to = yen).bonusInvalid)
    }

    @Test
    fun aBonusSwitchedOnWithNoReceivingAccountIsNotOn() {
        assertFalse(extras(form(to = null).copy(bonusOn = true), to = null).bonusOn)
    }

    @Test
    fun theProblemsAreWhatASaveCannotGoPast() {
        assertEquals(emptySet<FormError>(), extras(form()).problems)
        assertEquals(setOf(FormError.FeeInvalid), extras(form().copy(feeText = "abc")).problems)
        assertEquals(setOf(FormError.FeeCategoryMissing), extras(form().copy(feeText = "2")).problems)
        assertEquals(setOf(FormError.FeeTooSmall, FormError.FeeCategoryMissing), extras(form(amount = "0.10").copy(feeText = "1%")).problems)
        assertEquals(
            setOf(FormError.BonusInvalid, FormError.BonusCategoryMissing),
            extras(form().copy(bonusOn = true)).problems,
        )
    }

    @Test
    fun aMissingCategoryIsWhatOpensTheFold() {
        assertFalse(extras(form()).needsCategory)
        assertTrue(extras(form().copy(feeText = "2")).needsCategory)
        assertTrue(extras(form().copy(bonusOn = true)).needsCategory)
        assertFalse(extras(form().copy(feeText = "2", feeCategoryId = "fees")).needsCategory)
        assertFalse(extras(form().copy(feeText = "abc")).needsCategory)
    }

    @Test
    fun theFoldOpensByItselfWhenACategoryIsNeededAndStaysOpen() {
        val filled = form().withTransferExtras(plain, target)
        val needed = filled.copy(feeText = "2").withTransferExtras(plain, target)
        assertTrue(needed.extrasOpen)
        assertTrue(needed.copy(feeCategoryId = "fees").withTransferExtras(plain, target).extrasOpen)
        assertFalse(filled.extrasOpen)
    }

    // What would be sent.
    @Test
    fun aFixedFeeIsSentAsAnAmountInTheSendingCurrencyAndAPercentageAsBasisPoints() {
        val euros = account("a", currency = "EUR")
        assertEquals(FeeValues(150, null, "EUR", "fees"), extras(form().copy(feeText = "1.50", feeCategoryId = "fees"), from = euros).feeValues())
        assertEquals(FeeValues(null, 150, "USD", "fees"), extras(form().copy(feeText = "1.5%", feeCategoryId = "fees")).feeValues())
        assertNull(extras(form().copy(feeText = "")).feeValues())
        assertNull(extras(form().copy(feeText = "abc", feeCategoryId = "fees")).feeValues())
        assertNull(extras(form().copy(feeText = "2")).feeValues())
    }

    @Test
    fun aBonusIsSentInTheReceivingCurrencyOnlyWhileItIsOnAndComplete() {
        val euros = account("b", currency = "EUR")
        val on = form().copy(bonusOn = true, bonusAmount = "2.50", bonusCategoryId = "bonus")
        assertEquals(BonusValues(250, "EUR", "bonus"), extras(on, to = euros).bonusValues())
        assertNull(extras(on.copy(bonusOn = false), to = euros).bonusValues())
        assertNull(extras(on.copy(bonusAmount = ""), to = euros).bonusValues())
        assertNull(extras(on.copy(bonusCategoryId = null), to = euros).bonusValues())
    }
}
