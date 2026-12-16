package app.ledgerline.android.ui.recurring

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.api.Money
import app.ledgerline.api.RuleBonus
import app.ledgerline.api.RuleFee
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The transfer part of the rule form's rules, as the web's `form.ts` has them (ADRs 0024 and 0025). */
class RuleFormTransferTest {
    private val today = LocalDate.of(2026, 10, 25)
    private val everyday = recurringAccount("acct-1", "Everyday")
    private val savings = recurringAccount("acct-2", "Savings")
    private val euro = recurringAccount("acct-3", "Euro jar", "EUR")
    private val accounts = listOf(everyday, savings, euro)

    /** A valid transfer rule: 100.00 from Everyday to Savings every month from the first of November. */
    private val move = RuleForm(
        kind = "transfer", title = "Move", accountId = "acct-1", toAccountId = "acct-2", amount = "100",
        frequency = "month", interval = "1", startDate = "2026-11-01",
    )
    private val cross = move.copy(toAccountId = "acct-3", receivedAmount = "92")

    private fun transferRule() = recurringRule(kind = "transfer", amount = 10_000).copy(
        toAccountId = "acct-3", receivedAmount = Money(9_200, "EUR"),
        bonus = RuleBonus(Money(150, "EUR"), "cat-b"), fee = RuleFee(categoryId = "cat-f", amount = Money(250, "USD")),
        tagIds = listOf("t1"),
    )

    private fun issues(form: RuleForm) = checkRuleForm(form, accounts)

    // ---- the form of an existing transfer rule

    @Test
    fun aTransferRulesFormHoldsItsReceivingAccountWhatArrivesItsFeeAndItsBonus() {
        val form = ruleFormFor(transferRule(), accounts, today)
        assertEquals("transfer", form.kind)
        assertEquals("acct-3", form.toAccountId)
        assertEquals("100.00", form.amount)
        assertEquals("92.00", form.receivedAmount)
        assertEquals("2.50", form.feeText)
        assertEquals("cat-f", form.feeCategoryId)
        assertTrue(form.bonusOn)
        assertEquals("1.50", form.bonusAmount)
        assertEquals("cat-b", form.bonusCategoryId)
        assertNull(form.categoryId)
        assertEquals(listOf("t1"), form.tagIds)
    }

    @Test
    fun aPercentageFeeIsShownAsItWouldBeTyped() {
        val rule = transferRule().copy(fee = RuleFee(categoryId = "cat-f", basisPoints = 150))
        assertEquals("1.5%", ruleFormFor(rule, accounts, today).feeText)
        assertEquals("2%", ruleFormFor(rule.copy(fee = RuleFee(categoryId = "cat-f", basisPoints = 200)), accounts, today).feeText)
    }

    @Test
    fun aTransferRuleWithNoFeeNoBonusOrReceivedAmountHasEmptyBoxesAndTheBonusOff() {
        val form = ruleFormFor(transferRule().copy(fee = null, bonus = null, receivedAmount = null), accounts, today)
        assertEquals(listOf("", "", false, "", null, null), listOf(form.feeText, form.receivedAmount, form.bonusOn, form.bonusAmount, form.feeCategoryId, form.bonusCategoryId))
    }

    @Test
    fun theReceivingAccountOfAnExistingRuleIsOfferedEvenArchived() {
        val old = recurringAccount("acct-3", "Old", archived = true)
        assertEquals(listOf("acct-1", "acct-3"), usableAccounts(listOf(everyday, old), transferRule()).map { it.id })
    }

    // ---- choosing the kind and the sending account

    @Test
    fun aNewRuleThatBecomesATransferStartsFromTheSendingAccountsUsualFee() {
        val account = everyday.copy(defaultFeeAmount = 200, defaultFeeCurrency = "USD", feeCategoryId = "cat-f")
        val form = move.copy(kind = "expense", toAccountId = null).withKind("transfer", account, prefillFee = true)
        assertEquals("2.00", form.feeText)
        assertEquals("cat-f", form.feeCategoryId)
    }

    @Test
    fun aUsualPercentageFeeIsTypedWithItsSign() {
        val account = everyday.copy(defaultFeeBps = 150, feeCategoryId = "cat-f")
        assertEquals("1.5%", move.copy(kind = "expense").withKind("transfer", account, prefillFee = true).feeText)
    }

    @Test
    fun anExistingRuleOrATypedFeeIsNeverOverwrittenByTheKind() {
        val account = everyday.copy(defaultFeeAmount = 200, defaultFeeCurrency = "USD", feeCategoryId = "cat-f")
        val expense = move.copy(kind = "expense", toAccountId = null)
        assertEquals("", expense.withKind("transfer", account, prefillFee = false).feeText)
        assertEquals("5", expense.copy(feeText = "5").withKind("transfer", account, prefillFee = true).feeText)
    }

    @Test
    fun theKindStillForgetsTheCategoryAndTheSameKindChangesNothing() {
        val expense = move.copy(kind = "expense", categoryId = "cat-1")
        assertNull(expense.withKind("transfer").categoryId)
        assertEquals(expense, expense.withKind("expense", everyday, prefillFee = true))
    }

    @Test
    fun goingBackToAnExpenseKeepsWhatWasTypedForTheTransfer() {
        val form = cross.copy(feeText = "2", feeCategoryId = "cat-f", bonusOn = true, bonusAmount = "1", bonusCategoryId = "cat-b").withKind("expense")
        assertEquals(listOf("acct-3", "92", "2", "cat-f", true, "1", "cat-b"), listOf(form.toAccountId, form.receivedAmount, form.feeText, form.feeCategoryId, form.bonusOn, form.bonusAmount, form.bonusCategoryId))
    }

    @Test
    fun anotherKindThanTransferNeverTakesTheUsualFee() {
        val account = everyday.copy(defaultFeeAmount = 200, defaultFeeCurrency = "USD", feeCategoryId = "cat-f")
        val form = move.copy(kind = "expense", toAccountId = null)
        assertEquals(Pair("", null), form.withKind("income", account, prefillFee = true).let { it.feeText to it.feeCategoryId })
    }

    @Test
    fun choosingTheSendingAccountOfANewRuleTakesItsUsualFeeAndCategory() {
        val account = savings.copy(defaultFeeBps = 100, feeCategoryId = "cat-f2")
        val form = move.copy(feeText = "9", feeCategoryId = "cat-f").withAccount(account, prefillFee = true)
        assertEquals(Triple("acct-2", "1%", "cat-f2"), Triple(form.accountId, form.feeText, form.feeCategoryId))
    }

    @Test
    fun anAccountWithNoUsualFeeClearsTheFeeOfANewRule() {
        val form = move.copy(feeText = "9", feeCategoryId = "cat-f").withAccount(everyday, prefillFee = true)
        assertEquals(Triple("acct-1", "", null), Triple(form.accountId, form.feeText, form.feeCategoryId))
    }

    @Test
    fun choosingTheAccountOfAnExistingRuleKeepsItsFee() {
        val account = savings.copy(defaultFeeBps = 100, feeCategoryId = "cat-f2")
        val form = move.copy(feeText = "9", feeCategoryId = "cat-f").withAccount(account, prefillFee = false)
        assertEquals(Triple("acct-2", "9", "cat-f"), Triple(form.accountId, form.feeText, form.feeCategoryId))
    }

    // ---- what is wrong

    @Test
    fun aValidTransferHasNothingWrong() {
        assertEquals(emptySet<RuleIssue>(), issues(move))
        assertEquals(emptySet<RuleIssue>(), issues(cross))
    }

    @Test
    fun aTransferNeedsAReceivingAccountThatIsThere() {
        assertEquals(setOf(RuleIssue.ToAccountMissing), issues(move.copy(toAccountId = null)))
        assertEquals(setOf(RuleIssue.ToAccountMissing), issues(move.copy(toAccountId = "acct-404")))
    }

    @Test
    fun theTwoAccountsMustDiffer() {
        assertEquals(setOf(RuleIssue.SameAccount), issues(move.copy(toAccountId = "acct-1")))
    }

    @Test
    fun aTransferHasNoCategoryAndNeedsNone() {
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(categoryId = null)))
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(categoryId = "cat-1")))
    }

    @Test
    fun anExpenseNeedsNoReceivingAccountAndIgnoresTheTransferFields() {
        val expense = RuleForm(kind = "expense", title = "Rent", accountId = "acct-1", categoryId = "cat-1", amount = "10", startDate = "2026-11-01", toAccountId = null, feeText = "abc", bonusOn = true)
        assertEquals(emptySet<RuleIssue>(), issues(expense))
    }

    @Test
    fun whatArrivesIsNeededOnlyBetweenTwoCurrenciesAndReadInTheReceivingCurrency() {
        assertEquals(setOf(RuleIssue.ReceivedMissing), issues(cross.copy(receivedAmount = "")))
        assertEquals(setOf(RuleIssue.ReceivedInvalid), issues(cross.copy(receivedAmount = "abc")))
        assertEquals(setOf(RuleIssue.ReceivedTooPrecise), issues(cross.copy(receivedAmount = "1.234")))
        assertEquals(setOf(RuleIssue.ReceivedZero), issues(cross.copy(receivedAmount = "0")))
        assertEquals(setOf(RuleIssue.ReceivedTooLarge), issues(cross.copy(receivedAmount = "99999999999999999")))
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(receivedAmount = "abc")))
    }

    @Test
    fun whatArrivesUsesTheReceivingAccountsDecimals() {
        val yen = recurringAccount("acct-5", "Yen", "JPY")
        val form = move.copy(toAccountId = "acct-5", receivedAmount = "1.5")
        assertEquals(setOf(RuleIssue.ReceivedTooPrecise), checkRuleForm(form, accounts + yen))
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(form.copy(receivedAmount = "150"), accounts + yen))
    }

    @Test
    fun aFeeIsAFixedAmountOrAPercentageWithACategory() {
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(feeText = "2", feeCategoryId = "cat-f")))
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(feeText = "2%", feeCategoryId = "cat-f")))
        assertEquals(setOf(RuleIssue.FeeInvalid), issues(move.copy(feeText = "abc", feeCategoryId = "cat-f")))
        assertEquals(setOf(RuleIssue.FeeInvalid), issues(move.copy(feeText = "101%", feeCategoryId = "cat-f")))
        assertEquals(setOf(RuleIssue.FeeCategoryMissing), issues(move.copy(feeText = "2")))
        assertEquals(setOf(RuleIssue.FeeCategoryMissing), issues(move.copy(feeText = "2%")))
    }

    @Test
    fun aPercentageThatComesToLessThanTheSmallestUnitIsRefused() {
        assertEquals(setOf(RuleIssue.FeeTooSmall), issues(move.copy(amount = "0.01", feeText = "1%", feeCategoryId = "cat-f")))
    }

    @Test
    fun noFeeTypedMeansNoFeeProblemEvenWithACategoryOrNone() {
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(feeText = "  ", feeCategoryId = null)))
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(feeText = "", feeCategoryId = "cat-f")))
    }

    @Test
    fun aBonusSwitchedOnNeedsAnAmountInTheReceivingCurrencyAndACategory() {
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(bonusOn = true, bonusAmount = "1.5", bonusCategoryId = "cat-b")))
        assertEquals(setOf(RuleIssue.BonusInvalid), issues(move.copy(bonusOn = true, bonusAmount = "", bonusCategoryId = "cat-b")))
        assertEquals(setOf(RuleIssue.BonusInvalid), issues(move.copy(bonusOn = true, bonusAmount = "0", bonusCategoryId = "cat-b")))
        assertEquals(setOf(RuleIssue.BonusCategoryMissing), issues(move.copy(bonusOn = true, bonusAmount = "1")))
        assertEquals(setOf(RuleIssue.BonusInvalid, RuleIssue.BonusCategoryMissing), issues(move.copy(bonusOn = true)))
    }

    @Test
    fun aBonusSwitchedOffIsNotChecked() {
        assertEquals(emptySet<RuleIssue>(), issues(move.copy(bonusOn = false, bonusAmount = "abc", bonusCategoryId = null)))
    }

    @Test
    fun theBonusIsReadInTheReceivingCurrency() {
        val yen = recurringAccount("acct-5", "Yen", "JPY")
        val form = move.copy(toAccountId = "acct-5", receivedAmount = "150", bonusOn = true, bonusAmount = "1.5", bonusCategoryId = "cat-b")
        assertEquals(setOf(RuleIssue.BonusInvalid), checkRuleForm(form, accounts + yen))
    }

    @Test
    fun theFeeIsReadInTheSendingCurrency() {
        val yen = recurringAccount("acct-5", "Yen", "JPY")
        val form = move.copy(accountId = "acct-5", toAccountId = "acct-1", receivedAmount = "1", amount = "150", feeText = "1.5", feeCategoryId = "cat-f")
        assertEquals(setOf(RuleIssue.FeeInvalid), checkRuleForm(form, accounts + yen))
    }

    // ---- the request

    @Test
    fun aTransferWithinOneCurrencyIsSentPositiveWithNoCategoryPayeeOrAmountReceived() {
        val body = move.copy(categoryId = "cat-1", payee = "Someone", note = " Save ", tagIds = listOf("t1")).request(accounts)!!
        assertEquals("transfer", body.kind)
        assertEquals("acct-2", body.toAccountId)
        assertNull(body.categoryId)
        assertNull(body.payee)
        assertEquals("Save", body.note)
        assertEquals(Money(10_000, "USD"), body.amount)
        assertNull(body.receivedAmount)
        assertNull(body.bonus)
        assertNull(body.fee)
        assertEquals(listOf("t1"), body.tagIds)
    }

    @Test
    fun aTransferBetweenTwoCurrenciesSendsWhatArrivesInTheReceivingCurrency() {
        val body = cross.request(accounts)!!
        assertEquals(Money(10_000, "USD"), body.amount)
        assertEquals(Money(9_200, "EUR"), body.receivedAmount)
    }

    @Test
    fun aFixedFeeIsSentInTheSendingCurrencyWithItsCategory() {
        val body = move.copy(feeText = "2.5", feeCategoryId = "cat-f").request(accounts)!!
        assertEquals(RuleFee(categoryId = "cat-f", amount = Money(250, "USD")), body.fee)
    }

    @Test
    fun aPercentageFeeIsSentAsBasisPoints() {
        val body = move.copy(feeText = "1.5%", feeCategoryId = "cat-f").request(accounts)!!
        assertEquals(RuleFee(categoryId = "cat-f", basisPoints = 150), body.fee)
    }

    @Test
    fun theFeeIsInTheSendingCurrencyEvenWhenTheOtherSideIsAnotherOne() {
        assertEquals(Money(200, "USD"), cross.copy(feeText = "2", feeCategoryId = "cat-f").request(accounts)!!.fee!!.amount)
    }

    @Test
    fun aBonusIsSentInTheReceivingCurrencyWithItsCategory() {
        val body = cross.copy(bonusOn = true, bonusAmount = "1.5", bonusCategoryId = "cat-b").request(accounts)!!
        assertEquals(RuleBonus(Money(150, "EUR"), "cat-b"), body.bonus)
    }

    @Test
    fun aBonusSwitchedOffIsNotSentWhateverIsTyped() {
        assertNull(move.copy(bonusOn = false, bonusAmount = "1", bonusCategoryId = "cat-b").request(accounts)!!.bonus)
    }

    @Test
    fun noFeeIsSentWhenTheBoxIsEmpty() {
        assertNull(move.copy(feeText = "", feeCategoryId = "cat-f").request(accounts)!!.fee)
    }

    @Test
    fun anExpenseAndAnIncomeLeaveTheTransferFieldsOut() {
        val typed = move.copy(kind = "expense", categoryId = "cat-1", feeText = "2", feeCategoryId = "cat-f", bonusOn = true, bonusAmount = "1", bonusCategoryId = "cat-b", receivedAmount = "9")
        val body = typed.request(accounts)!!
        assertEquals(listOf(null, null, null, null), listOf(body.toAccountId, body.receivedAmount, body.bonus, body.fee))
        assertEquals("cat-1", body.categoryId)
        assertEquals(Money(-10_000, "USD"), body.amount)
        assertEquals(Money(10_000, "USD"), typed.copy(kind = "income").request(accounts)!!.amount)
    }

    @Test
    fun noRequestWhileATransferIsIncomplete() {
        assertNull(move.copy(toAccountId = null).request(accounts))
        assertNull(move.copy(toAccountId = "acct-1").request(accounts))
        assertNull(cross.copy(receivedAmount = "").request(accounts))
        assertNull(move.copy(feeText = "2").request(accounts))
        assertNull(move.copy(bonusOn = true, bonusAmount = "1").request(accounts))
        assertNotNull(move.request(accounts))
    }

    // ---- what changed, and the fold

    @Test
    fun everyTransferFieldIsOneThatCanChange() {
        listOf(
            move.copy(toAccountId = "acct-3"), move.copy(receivedAmount = "1"), move.copy(feeText = "2"), move.copy(feeCategoryId = "c"),
            move.copy(bonusOn = true), move.copy(bonusAmount = "1"), move.copy(bonusCategoryId = "c"),
        ).forEach { assertTrue(it.toString(), it.fieldsChanged(move)) }
    }

    @Test
    fun theFeeAndBonusCategoriesAreNeededOnlyWhenTheirBoxesAreFilledAndTheyAreMissing() {
        assertFalse(move.categoriesNeeded(accounts))
        assertTrue(move.copy(feeText = "2").categoriesNeeded(accounts))
        assertTrue(move.copy(feeText = "2%").categoriesNeeded(accounts))
        assertFalse(move.copy(feeText = "2", feeCategoryId = "cat-f").categoriesNeeded(accounts))
        assertFalse(move.copy(feeText = "abc").categoriesNeeded(accounts))
        assertTrue(move.copy(bonusOn = true, feeText = "2", feeCategoryId = "cat-f").categoriesNeeded(accounts))
        assertFalse(move.copy(bonusOn = true, bonusCategoryId = "cat-b").categoriesNeeded(accounts))
        assertFalse(move.copy(bonusOn = false).categoriesNeeded(accounts))
    }

    @Test
    fun anExpenseNeedsNoTransferCategory() {
        assertFalse(move.copy(kind = "expense", feeText = "2", bonusOn = true).categoriesNeeded(accounts))
    }
}
