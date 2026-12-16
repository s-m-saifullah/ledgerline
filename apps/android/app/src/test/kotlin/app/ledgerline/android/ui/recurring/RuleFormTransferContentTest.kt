package app.ledgerline.android.ui.recurring

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.api.Money
import app.ledgerline.api.RuleBonus
import app.ledgerline.api.RuleFee
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** A transfer rule's fields on the rule form: what shows, what the controls report, and what a Save says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RuleFormTransferContentTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown: RuleFormUi? = null

    private val usual = recurringAccount("acct-1", "Everyday").copy(defaultFeeAmount = 200, defaultFeeCurrency = "USD", feeCategoryId = "cat-fee")
    private val savings = recurringAccount("acct-2", "Savings")
    private val euro = recurringAccount("acct-3", "Zed euro jar", "EUR")
    private val categories = listOf(
        recurringCategory("cat-1", "Rent"), recurringCategory("cat-fee", "Bank fees"), recurringCategory("cat-sal", "Salary", "income"),
        recurringCategory("cat-bonus", "Sign-up bonus", "income"),
    )

    private val move = RuleForm(
        kind = "transfer", title = "Move", accountId = "acct-1", toAccountId = "acct-2", amount = "100", startDate = "2026-11-01",
    )
    private val cross = move.copy(toAccountId = "acct-3", receivedAmount = "92")

    private fun ui(form: RuleForm, editing: app.ledgerline.api.RecurringRule? = null, initial: RuleForm = form) = RuleFormUi(
        form = form, initial = initial, editing = editing, today = LocalDate.of(2026, 10, 25), accounts = listOf(usual, savings, euro),
        categories = categories, tags = emptyList(), knownTags = emptyList(),
    )

    private fun show(start: RuleFormUi) = compose.setContent {
        var state by remember { mutableStateOf(start) }
        shown = state
        RuleFormContent(
            state,
            RuleFormActions(
                cancel = {}, change = { update -> state = state.copy(form = update(state.form), error = null); shown = state }, save = {},
                toggleNewCategory = {}, setNewCategoryName = {}, createCategory = {}, createTag = {},
            ),
            Modifier.requiredHeight(3000.dp),
        )
    }

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    private fun said(text: String) = compose.onNodeWithText(text).assertExists()

    private fun notSaid(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    // ---- the kind

    @Test
    fun theKindControlHasATransferSegmentThatIsSelectedForATransfer() {
        show(ui(move))
        compose.onNodeWithText("Transfer").assertIsSelected()
        compose.onNodeWithText("Expense").assertExists()
        compose.onNodeWithText("Income").assertExists()
    }

    @Test
    fun choosingTransferOnANewRuleForgetsTheCategoryAndTakesTheSendingAccountsUsualFee() {
        show(ui(RuleForm(accountId = "acct-1", categoryId = "cat-1", amount = "5", startDate = "2026-10-25")))
        compose.onNodeWithText("Transfer").performClick()
        assertEquals("transfer", shown!!.form.kind)
        assertNull(shown!!.form.categoryId)
        assertEquals("2.00", shown!!.form.feeText)
        assertEquals("cat-fee", shown!!.form.feeCategoryId)
    }

    @Test
    fun choosingTransferOnAnExistingRuleLeavesItsFeeAlone() {
        val rule = recurringRule(accountId = "acct-1")
        val form = RuleForm(accountId = "acct-1", categoryId = "cat-1", amount = "5", startDate = "2026-10-25")
        show(ui(form, editing = rule))
        compose.onNodeWithText("Transfer").performClick()
        assertEquals("", shown!!.form.feeText)
    }

    @Test
    fun choosingExpenseAgainKeepsWhatWasTypedForTheTransfer() {
        show(ui(cross.copy(feeText = "2", feeCategoryId = "cat-fee")))
        compose.onNodeWithText("Expense").performClick()
        assertEquals(listOf("acct-3", "92", "2"), listOf(shown!!.form.toAccountId, shown!!.form.receivedAmount, shown!!.form.feeText))
    }

    // ---- the accounts and what arrives

    @Test
    fun aTransferHasFromAndToAndNoCategory() {
        show(ui(move))
        said("From")
        said("To")
        notSaid("Account")
        notSaid("Category")
        said("Savings")
    }

    @Test
    fun anExpenseHasNoToAndNoTransferFields() {
        show(ui(move.copy(kind = "expense", categoryId = "cat-1")))
        notSaid("To")
        notSaid("Fee (optional)")
        notSaid("Add a bonus")
        said("Category")
    }

    @Test
    fun theToPickerOffersEveryUsableAccountButTheSendingOne() {
        show(ui(move.copy(toAccountId = null)))
        compose.onNodeWithText("To").performClick()
        assertEquals(1, compose.onAllNodesWithText("Everyday").fetchSemanticsNodes().size)
        said("Zed euro jar")
        compose.onNodeWithText("Savings").performClick()
        assertEquals("acct-2", shown!!.form.toAccountId)
    }

    @Test
    fun theFromPickerOffersEveryUsableAccountAndAnotherSendingAccountOfANewRuleTakesItsUsualFee() {
        show(ui(move.copy(feeText = "9", feeCategoryId = null, accountId = "acct-2", toAccountId = "acct-3")))
        compose.onNodeWithText("From").performClick()
        compose.onNodeWithText("Everyday").performClick()
        assertEquals(Triple("acct-1", "2.00", "cat-fee"), Triple(shown!!.form.accountId, shown!!.form.feeText, shown!!.form.feeCategoryId))
    }

    @Test
    fun anotherSendingAccountOfAnExistingRuleKeepsItsFee() {
        show(ui(move.copy(feeText = "9", feeCategoryId = "cat-fee", accountId = "acct-2", toAccountId = "acct-3"), editing = recurringRule(kind = "transfer")))
        compose.onNodeWithText("From").performClick()
        compose.onNodeWithText("Everyday").performClick()
        assertEquals(Pair("9", "cat-fee"), Pair(shown!!.form.feeText, shown!!.form.feeCategoryId))
    }

    @Test
    fun whatArrivesIsAskedOnlyBetweenTwoCurrenciesInTheReceivingCurrency() {
        show(ui(cross))
        said("Amount received (EUR)")
    }

    @Test
    fun noAmountReceivedWithinOneCurrencyOrBeforeTheReceivingAccountIsChosen() {
        show(ui(move))
        notSaid("Amount received (USD)")
        notSaid("Amount received (EUR)")
    }

    @Test
    fun noAmountReceivedForAnExpenseWhateverWasTyped() {
        show(ui(cross.copy(kind = "expense", categoryId = "cat-1")))
        notSaid("Amount received (EUR)")
    }

    @Test
    fun theAmountReceivedIsTyped() {
        show(ui(cross.copy(receivedAmount = "")))
        compose.onNode(hasSetTextAction() and hasText("Amount received (EUR)")).performTextReplacement("93")
        assertEquals("93", shown!!.form.receivedAmount)
    }

    // ---- the fee and the bonus

    @Test
    fun theFeeBoxTakesAFixedAmountOrAPercentageAndSaysWhatToType() {
        show(ui(move))
        said("Fee (optional)")
        said("A fixed amount, or a % of what you send.")
        box("Fee (optional)").performTextReplacement("1.5%")
        assertEquals("1.5%", shown!!.form.feeText)
    }

    @Test
    fun aFeeThatReadsShowsWhatItComesToAndWhatLeavesTheAccount() {
        show(ui(move.copy(feeText = "2", feeCategoryId = "cat-fee")))
        said("Fee \$2.00 · \$102.00 leaves Everyday")
    }

    @Test
    fun aPercentageFeeIsWorkedOutFromTheAmount() {
        show(ui(move.copy(feeText = "2%", feeCategoryId = "cat-fee")))
        said("Fee \$2.00 · \$102.00 leaves Everyday")
    }

    @Test
    fun theFeeIsInTheSendingCurrencyEvenWhenTheOtherSideIsAnotherOne() {
        show(ui(cross.copy(feeText = "2", feeCategoryId = "cat-fee")))
        said("Fee \$2.00 · \$102.00 leaves Everyday")
    }

    @Test
    fun theBonusSwitchIsOffUntilTurnedOnAndThenAsksForAnAmountInTheReceivingCurrency() {
        show(ui(cross))
        compose.onNodeWithText("Add a bonus").assertIsOff()
        notSaid("Bonus (EUR)")
        compose.onNodeWithText("Add a bonus").performClick()
        assertTrue(shown!!.form.bonusOn)
        said("Bonus (EUR)")
    }

    @Test
    fun theBonusSwitchTurnsTheBonusOffAgain() {
        show(ui(cross.copy(bonusOn = true, bonusAmount = "1", bonusCategoryId = "cat-bonus")))
        compose.onNodeWithText("Add a bonus").assertIsOn()
        compose.onNodeWithText("Add a bonus").performClick()
        assertFalse(shown!!.form.bonusOn)
        notSaid("Bonus (EUR)")
    }

    @Test
    fun theBonusAmountIsTyped() {
        show(ui(cross.copy(bonusOn = true, bonusCategoryId = "cat-bonus")))
        compose.onNode(hasSetTextAction() and hasText("Bonus (EUR)")).performTextReplacement("1.5")
        assertEquals("1.5", shown!!.form.bonusAmount)
    }

    @Test
    fun theBonusIsNeverSwitchedOnByTheAccountsRate() {
        val rated = euro.copy(inboundBonusBps = 250, bonusCategoryId = "cat-bonus")
        compose.setContent {
            RuleFormContent(
                ui(cross).copy(accounts = listOf(usual, savings, rated)),
                RuleFormActions({}, { }, {}, {}, {}, {}, {}),
                Modifier.requiredHeight(3000.dp),
            )
        }
        compose.onNodeWithText("Add a bonus").assertIsOff()
    }

    // ---- the More fold

    @Test
    fun theFeeAndBonusCategoriesAreInTheMoreFoldAndTheBonusOneOnlyWithTheBonusOn() {
        show(ui(move.copy(moreOpen = true)))
        said("Fee category")
        notSaid("Bonus category")
        notSaid("Payee (optional)")
        said("Note (optional)")
        said("Ends")
    }

    @Test
    fun aBonusSwitchedOnAddsItsCategoryToTheFold() {
        show(ui(cross.copy(moreOpen = true, bonusOn = true)))
        said("Bonus category")
    }

    @Test
    fun theFeeCategoryPickerOffersExpenseCategoriesAndChoosesOne() {
        show(ui(move.copy(moreOpen = true)))
        compose.onNodeWithText("Fee category").performClick()
        said("Rent")
        notSaid("Salary")
        compose.onNodeWithText("Bank fees").performClick()
        assertEquals("cat-fee", shown!!.form.feeCategoryId)
    }

    @Test
    fun theBonusCategoryPickerOffersIncomeCategoriesAndChoosesOne() {
        show(ui(cross.copy(moreOpen = true, bonusOn = true)))
        compose.onNodeWithText("Bonus category").performClick()
        said("Salary")
        notSaid("Rent")
        compose.onNodeWithText("Sign-up bonus").performClick()
        assertEquals("cat-bonus", shown!!.form.bonusCategoryId)
    }

    @Test
    fun theChosenFeeCategoryShowsItsName() {
        show(ui(move.copy(moreOpen = true, feeCategoryId = "cat-fee")))
        said("Bank fees")
    }

    @Test
    fun aTransferHasNoPayeeButKeepsTheNoteTheEndAndTheTags() {
        show(ui(move.copy(moreOpen = true)))
        listOf("Ends", "Note (optional)", "Tags").forEach { said(it) }
        notSaid("Payee (optional)")
    }

    // ---- what a Save says

    private fun afterSave(form: RuleForm) = show(ui(form.copy(moreOpen = true)).copy(showProblems = true))

    @Test
    fun noProblemIsSaidBeforeASave() {
        show(ui(move.copy(toAccountId = null, feeText = "abc", bonusOn = true, moreOpen = true)))
        listOf("Choose the account the money goes to.", "Choose a category for the fee.", "Choose a category for the bonus.", "Enter the bonus in USD, or switch it off.").forEach { notSaid(it) }
        notSaid("Enter a fee as an amount like 2 or 1.50, or a percentage like 2%.")
    }

    @Test
    fun noReceivedBonusOrFeeCategoryProblemIsSaidBeforeASave() {
        show(ui(cross.copy(receivedAmount = "", feeText = "2", bonusOn = true, moreOpen = true)))
        listOf("Enter an amount.", "Choose a category for the fee.", "Choose a category for the bonus.", "Enter the bonus in EUR, or switch it off.").forEach { notSaid(it) }
    }

    @Test
    fun aMissingReceivingAccountIsSaid() {
        afterSave(move.copy(toAccountId = null))
        said("Choose the account the money goes to.")
    }

    @Test
    fun theSameAccountTwiceIsSaid() {
        afterSave(move.copy(toAccountId = "acct-1"))
        said("Choose two different accounts.")
    }

    @Test
    fun aMissingAmountReceivedIsSaid() {
        afterSave(cross.copy(receivedAmount = ""))
        said("Enter an amount.")
    }

    @Test
    fun anAmountReceivedWithTooManyDecimalsIsSaid() {
        afterSave(cross.copy(receivedAmount = "1.234"))
        said("This currency does not have that many decimals.")
    }

    @Test
    fun aFeeThatIsNotAnAmountOrAPercentageIsSaid() {
        afterSave(move.copy(feeText = "abc", feeCategoryId = "cat-fee"))
        said("Enter a fee as an amount like 2 or 1.50, or a percentage like 2%.")
    }

    @Test
    fun aFeeThatComesToLessThanTheSmallestUnitIsSaid() {
        afterSave(move.copy(amount = "0.01", feeText = "1%", feeCategoryId = "cat-fee"))
        said("That fee comes to less than the smallest unit.")
    }

    @Test
    fun aFeeWithNoCategoryIsSaidInTheFold() {
        afterSave(move.copy(feeText = "2"))
        said("Choose a category for the fee.")
    }

    @Test
    fun aBonusWithNoAmountIsSaidInTheReceivingCurrency() {
        afterSave(cross.copy(bonusOn = true, bonusCategoryId = "cat-bonus"))
        said("Enter the bonus in EUR, or switch it off.")
    }

    @Test
    fun aBonusWithNoCategoryIsSaidInTheFold() {
        afterSave(cross.copy(bonusOn = true, bonusAmount = "1"))
        said("Choose a category for the bonus.")
    }

    @Test
    fun aValidTransferSaysNothingAfterASave() {
        afterSave(cross.copy(feeText = "2", feeCategoryId = "cat-fee", bonusOn = true, bonusAmount = "1", bonusCategoryId = "cat-bonus"))
        listOf(
            "Choose the account the money goes to.", "Choose two different accounts.", "Enter an amount.", "Choose a category for the fee.",
            "Choose a category for the bonus.", "Enter the bonus in EUR, or switch it off.",
        ).forEach { notSaid(it) }
    }

    // ---- an existing transfer rule

    @Test
    fun anExistingTransferRuleOpensWithItsFieldsAndSaveOffUntilSomethingChanges() {
        val rule = recurringRule(kind = "transfer", accountId = "acct-1", amount = 10_000).copy(
            toAccountId = "acct-3", receivedAmount = Money(9_200, "EUR"), bonus = RuleBonus(Money(150, "EUR"), "cat-bonus"),
            fee = RuleFee(categoryId = "cat-fee", amount = Money(200, "USD")),
        )
        val form = ruleFormFor(rule, listOf(usual, savings, euro), LocalDate.of(2026, 10, 25)).copy(moreOpen = true)
        show(ui(form, editing = rule, initial = form))
        compose.onNodeWithText("Transfer").assertIsSelected()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Add a bonus").assertIsOn()
        said("Bank fees")
        said("Sign-up bonus")
        said("Zed euro jar")
        box("Fee (optional)").performTextReplacement("3")
        compose.onNodeWithText("Save").assertIsEnabled()
    }
}
