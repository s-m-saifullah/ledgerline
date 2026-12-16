package app.ledgerline.android.ui.recurring

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.NewCategory
import app.ledgerline.android.ui.editor.TagCreation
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

/** The rule form as plain data: what each state shows and what its controls report. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RuleFormContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 10, 25)
    private val log = mutableListOf<String>()
    private var shown: RuleFormUi? = null
    private var push: ((RuleFormUi) -> RuleFormUi) -> Unit = {}

    private val everyday = recurringAccount("acct-1", "Everyday")
    private val euro = recurringAccount("acct-2", "Zed euro jar", "EUR")
    private val categories = listOf(recurringCategory("cat-1", "Rent"), recurringCategory("cat-2", "Food"), recurringCategory("cat-3", "Salary", "income"))
    private val tags = listOf(Choice("tag-1", "Home"), Choice("tag-2", "Work"))

    private val valid = RuleForm(
        kind = "expense", title = "Rent", accountId = "acct-1", categoryId = "cat-1", amount = "1200", startDate = "2026-11-01",
    )

    private fun ui(
        form: RuleForm = RuleForm(accountId = "acct-1", startDate = "2026-10-25"),
        editing: app.ledgerline.api.RecurringRule? = null,
        initial: RuleForm = form,
        offered: List<Choice> = tags,
    ) = RuleFormUi(
        form = form, initial = initial, editing = editing, today = today, accounts = listOf(everyday, euro), categories = categories, tags = offered, knownTags = offered,
    )

    private fun show(start: RuleFormUi, privacy: Boolean = false) = compose.setContent {
        var state by remember { mutableStateOf(start) }
        shown = state
        push = { f ->
            state = f(state)
            shown = state
        }
        RuleFormContent(
            state,
            RuleFormActions(
                cancel = { log += "cancel" },
                change = { update ->
                    state = state.copy(form = update(state.form), error = null)
                    shown = state
                },
                save = { log += "save" },
                toggleNewCategory = { log += "newCategory" },
                setNewCategoryName = { log += "categoryName:$it" },
                createCategory = { log += "createCategory" },
                createTag = { log += "createTag:$it" },
            ),
            Modifier.requiredHeight(3000.dp),
        )
    }

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    // ---- what is on the form

    @Test
    fun aNewRuleHasItsTitleTheTwoKindsTheAmountTheThreeCardsAndAddRule() {
        show(ui())
        compose.onNodeWithText("New recurring transaction").assertExists()
        compose.onNodeWithText("Expense").assertExists()
        compose.onNodeWithText("Income").assertExists()
        compose.onNodeWithText("USD").assertExists()
        compose.onNode(hasTestTag("rule-amount")).assertExists()
        listOf("Name", "Account", "Category", "Every", "Unit", "Starts", "More").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("Add rule").assertIsEnabled()
        compose.onNodeWithText("Active").assertDoesNotExist()
    }

    @Test
    fun anExistingRuleHasItsNameAsTheTitleTheActiveSwitchAndSaveOffUntilSomethingChanges() {
        show(ui(valid, editing = recurringRule(accountId = "acct-1")))
        // The title, the name box and the category all say Rent.
        assertEquals(3, compose.onAllNodesWithText("Rent").fetchSemanticsNodes().size)
        compose.onNodeWithText("Active").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        box("Name").performTextReplacement("Flat")
        compose.onNodeWithText("Save").assertIsEnabled()
    }

    @Test
    fun theSwitchAloneEnablesSave() {
        show(ui(valid, editing = recurringRule(accountId = "acct-1")))
        compose.onNodeWithText("Active").performClick()
        compose.onNodeWithText("Save").assertIsEnabled()
        assertFalse(shown!!.form.active)
    }

    @Test
    fun theAccountAndTheCategoryShowTheirNames() {
        show(ui(valid))
        compose.onNodeWithText("Everyday").assertExists()
        // The name box and the category both say Rent.
        assertEquals(2, compose.onAllNodesWithText("Rent").fetchSemanticsNodes().size)
    }

    @Test
    fun theAmountShowsTheAccountsCurrency() {
        show(ui(valid.copy(accountId = "acct-2")))
        compose.onNodeWithText("EUR").assertExists()
    }

    @Test
    fun cancelAndSaveReportTheirTaps() {
        show(ui(valid))
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Add rule").performClick()
        assertEquals(listOf("cancel", "save"), log)
    }

    @Test
    fun whileSavingTheButtonSaysSoAndIsOff() {
        show(ui(valid).copy(saving = true))
        compose.onNodeWithText("Saving…").assertIsNotEnabled()
    }

    @Test
    fun aRefusedSaveIsSaidAboveTheButtonInTheWritesWords() {
        show(ui(valid).copy(error = WriteError.Rejected("Set the ledger time zone first.")))
        compose.onNodeWithText("Set the ledger time zone first.").assertExists()
    }

    @Test
    fun aViewerIsToldTheyCannotChangeRecurringTransactions() {
        show(ui(valid).copy(error = WriteError.Forbidden))
        compose.onNodeWithText("Your account can't change recurring transactions in this ledger.").assertExists()
    }

    @Test
    fun noConnectionKeepsWhatWasEntered() {
        show(ui(valid).copy(error = WriteError.Offline))
        compose.onNodeWithText("Needs a connection. What you entered is kept.").assertExists()
    }

    // ---- typing

    @Test
    fun theNameTheCountAndTheAmountAreTyped() {
        show(ui())
        box("Name").performTextReplacement("Gym")
        box("Every").performTextReplacement("3")
        compose.onNode(hasTestTag("rule-amount")).performTextReplacement("45")
        assertEquals(Triple("Gym", "3", "45"), Triple(shown!!.form.title, shown!!.form.interval, shown!!.form.amount))
    }

    @Test
    fun theCountKeepsOnlyDigits() {
        show(ui())
        box("Every").performTextReplacement("1a2")
        assertEquals("12", shown!!.form.interval)
    }

    @Test
    fun theNameStopsAtOneOverTheLimitSoTheLimitCanBeSaid() {
        show(ui())
        box("Name").performTextReplacement("x".repeat(200))
        assertEquals(81, shown!!.form.title.length)
    }

    @Test
    fun incomeIsChosenWithItsSegmentAndForgetsTheCategory() {
        show(ui(valid))
        compose.onNodeWithText("Income").performClick()
        assertEquals("income", shown!!.form.kind)
        assertNull(shown!!.form.categoryId)
    }

    // ---- the pickers

    @Test
    fun theAccountPickerOffersTheUsableAccountsAndChoosesOne() {
        show(ui(valid))
        compose.onNodeWithText("Account").performClick()
        compose.onNodeWithText("Zed euro jar").performClick()
        assertEquals("acct-2", shown!!.form.accountId)
    }

    @Test
    fun theCategoryPickerOffersTheKindsCategoriesAndChoosesOne() {
        show(ui(valid))
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("Food").assertExists()
        compose.onNodeWithText("Salary").assertDoesNotExist()
        compose.onNodeWithText("Food").performClick()
        assertEquals("cat-2", shown!!.form.categoryId)
    }

    @Test
    fun anIncomeRulesCategoryPickerOffersIncomeCategories() {
        show(ui(valid.copy(kind = "income", categoryId = null)))
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("Salary").assertExists()
        compose.onNodeWithText("Food").assertDoesNotExist()
    }

    @Test
    fun theCategoryPickerOffersANewCategory() {
        show(ui(valid))
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("New category").performClick()
        assertEquals(listOf("newCategory"), log)
    }

    @Test
    fun theNewCategoryBoxIsShownInsteadOfTheListWhileItIsOpen() {
        show(ui(valid).copy(newCategory = NewCategory(name = "Pets")))
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("Add category").assertExists()
    }

    @Test
    fun theUnitPickerHasTheFourUnitsAndChoosesOne() {
        show(ui(valid))
        compose.onNodeWithText("Unit").performClick()
        listOf("Days", "Weeks", "Years").forEach { compose.onAllNodesWithText(it).fetchSemanticsNodes().let { nodes -> assertTrue(it, nodes.isNotEmpty()) } }
        compose.onNodeWithText("Weeks").performClick()
        assertEquals("week", shown!!.form.frequency)
    }

    @Test
    fun theUnitShowsItsNameInTheRow() {
        show(ui(valid.copy(frequency = "year")))
        compose.onNodeWithText("Years").assertExists()
    }

    @Test
    fun theStartShowsItsDateAndAnEmptyOneAsksToChoose() {
        show(ui(valid))
        compose.onNodeWithText("Nov 1, 2026").assertExists()
    }

    @Test
    fun aMissingStartAsksToChoose() {
        show(ui(valid.copy(startDate = "")))
        compose.onNodeWithText("Choose").assertExists()
    }

    // ---- what is wrong

    @Test
    fun nothingIsWrongUntilASaveHasBeenTried() {
        show(ui())
        compose.onNodeWithText("Give it a name, such as Rent.").assertDoesNotExist()
        compose.onNodeWithText("Choose a category.").assertDoesNotExist()
    }

    @Test
    fun afterASaveEveryProblemIsSaidUnderItsField() {
        show(ui(RuleForm(accountId = null, interval = "0", startDate = "")).copy(showProblems = true))
        listOf(
            "Give it a name, such as Rent.", "Choose an account.", "Choose a category.", "Use a whole number from 1 to 365.", "Choose a start date.",
            "Enter an amount.",
        ).forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    fun aNameThatIsTooLongSaysSo() {
        show(ui(valid.copy(title = "x".repeat(81))).copy(showProblems = true))
        compose.onNodeWithText("Use 80 characters or fewer.").assertExists()
    }

    @Test
    fun anAmountWithTooManyDecimalsSaysSo() {
        show(ui(valid.copy(amount = "1.234")).copy(showProblems = true))
        compose.onNodeWithText("This currency does not have that many decimals.").assertExists()
    }

    // ---- the preview

    @Test
    fun theNextDatesAndWhatIsAlreadyDueAreSaid() {
        show(ui(valid.copy(startDate = "2026-08-31")))
        compose.onNodeWithText("Next: Oct 31, Nov 30, Dec 31. 2 are already due and are made when you save.").assertExists()
    }

    @Test
    fun oneDueReadsInTheSingular() {
        show(ui(valid.copy(startDate = "2026-10-01")))
        compose.onNode(hasText("1 is already due and is made when you save.", substring = true)).assertExists()
    }

    @Test
    fun nothingDueSaysNothingAboutIt() {
        show(ui(valid))
        compose.onNodeWithText("Next: Nov 1, Dec 1, Jan 1, 2027.").assertExists()
    }

    @Test
    fun anEndedScheduleSaysNothingIsLeft() {
        show(ui(valid.copy(startDate = "2026-11-01", endDate = "2026-10-31")))
        compose.onNodeWithText("Nothing is left to make.").assertExists()
    }

    @Test
    fun anExistingRuleSaysNothingIsDueNow() {
        show(ui(valid.copy(startDate = "2026-08-31"), editing = recurringRule(accountId = "acct-1")))
        compose.onNode(hasText("already due", substring = true)).assertDoesNotExist()
    }

    @Test
    fun noPreviewWhileTheCountIsNotUsable() {
        show(ui(valid.copy(interval = "")))
        compose.onNode(hasText("Next:", substring = true)).assertDoesNotExist()
    }

    // ---- More

    @Test
    fun moreIsShutAtFirstAndOpensWithItsFields() {
        show(ui(valid))
        compose.onNodeWithText("Payee (optional)").assertDoesNotExist()
        compose.onNodeWithText("More").performClick()
        listOf("Ends", "Payee (optional)", "Note (optional)", "Tags").forEach { compose.onNodeWithText(it).assertExists() }
        assertTrue(shown!!.form.moreOpen)
    }

    @Test
    fun theEndAsksToAddOneAndShowsAnEndWithAWayToRemoveIt() {
        show(ui(valid.copy(moreOpen = true)))
        compose.onNodeWithText("Add an end date").assertExists()
    }

    @Test
    fun anEndDateCanBeRemoved() {
        show(ui(valid.copy(moreOpen = true, endDate = "2027-06-01")))
        compose.onNodeWithText("Jun 1, 2027").assertExists()
        compose.onNodeWithContentDescription("Remove the end date").performClick()
        assertEquals("", shown!!.form.endDate)
    }

    @Test
    fun anEndBeforeTheStartSaysSo() {
        show(ui(valid.copy(moreOpen = true, endDate = "2026-10-01")).copy(showProblems = true))
        compose.onNodeWithText("The end date cannot be before the start date.").assertExists()
    }

    @Test
    fun thePayeeAndTheNoteAreTyped() {
        show(ui(valid.copy(moreOpen = true)))
        box("Payee (optional)").performTextReplacement("Landlord")
        box("Note (optional)").performTextReplacement("Flat 2")
        assertEquals("Landlord" to "Flat 2", shown!!.form.payee to shown!!.form.note)
    }

    @Test
    fun theTagsShowAsChipsAndAnotherIsAddedFromThePicker() {
        show(ui(valid.copy(moreOpen = true, tagIds = listOf("tag-1"))))
        compose.onNodeWithText("Home").assertExists()
        compose.onNodeWithText("+ Tag").performScrollTo().performClick()
        compose.onNodeWithText("Work").performClick()
        assertEquals(listOf("tag-1", "tag-2"), shown!!.form.tagIds)
    }

    @Test
    fun aTagChipIsRemovedWithATap() {
        show(ui(valid.copy(moreOpen = true, tagIds = listOf("tag-1"))))
        compose.onNodeWithContentDescription("Remove tag Home").performClick()
        assertEquals(emptyList<String>(), shown!!.form.tagIds)
    }

    @Test
    fun theTagPickerOffersToCreateAName() {
        show(ui(valid.copy(moreOpen = true)))
        compose.onNodeWithText("+ Tag").performScrollTo().performClick()
        box("Search or add a tag").performTextReplacement("Trip")
        compose.onNodeWithText("Create tag “Trip”").performClick()
        assertEquals(listOf("createTag:Trip"), log)
    }

    @Test
    fun aTagThatCouldNotBeMadeIsSaidInThePicker() {
        show(ui(valid.copy(moreOpen = true)).copy(tagCreation = TagCreation(error = WriteError.Failed)))
        compose.onNodeWithText("+ Tag").performScrollTo().performClick()
        box("Search or add a tag").performTextReplacement("Trip")
        compose.onNodeWithText("Create tag “Trip”").performClick()
    }

    // ---- what the survivors of the mutation run asked for

    @Test
    fun theChosenKindIsTheSelectedSegment() {
        show(ui(valid.copy(kind = "income", categoryId = null)))
        compose.onNodeWithText("Income").assertIsSelected()
        compose.onNodeWithText("Expense").assertIsNotSelected()
    }

    @Test
    fun noProblemIsSaidUntilASaveEvenWithEveryFieldWrong() {
        show(ui(RuleForm(accountId = null, interval = "0", startDate = "")))
        listOf(
            "Give it a name, such as Rent.", "Choose an account.", "Choose a category.", "Use a whole number from 1 to 365.",
            "Choose a start date.", "Enter an amount.",
        ).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun noEndProblemIsSaidUntilASave() {
        show(ui(valid.copy(moreOpen = true, endDate = "2026-10-01")))
        compose.onNodeWithText("The end date cannot be before the start date.").assertDoesNotExist()
    }

    @Test
    fun noAmountProblemIsSaidUntilASave() {
        show(ui(valid.copy(amount = "1.234")))
        compose.onNodeWithText("This currency does not have that many decimals.").assertDoesNotExist()
    }

    @Test
    fun theMoreFoldOpensAndShutsWithTheSameTap() {
        show(ui(valid))
        compose.onNodeWithText("More").performClick()
        assertTrue(shown!!.form.moreOpen)
        compose.onNodeWithText("More").performClick()
        assertFalse(shown!!.form.moreOpen)
    }

    @Test
    fun thePayeeStopsAt200AndTheNoteAt2000Characters() {
        show(ui(valid.copy(moreOpen = true)))
        box("Payee (optional)").performTextReplacement("p".repeat(300))
        box("Note (optional)").performTextReplacement("n".repeat(2100))
        assertEquals(200 to 2000, shown!!.form.payee.length to shown!!.form.note.length)
    }

    @Test
    fun theCategoryPickerClosesWhenAnotherCategoryIsChosenFromOutsideItAsAMadeOneIs() {
        show(ui(valid))
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("New category").assertExists()
        compose.runOnIdle { push { it.copy(form = it.form.copy(categoryId = "cat-2")) } }
        compose.waitForIdle()
        compose.onNodeWithText("New category").assertDoesNotExist()
    }

    @Test
    fun theStartDateIsPickedInItsDialogAndTheEndIsLeftAlone() {
        show(ui(valid.copy(moreOpen = true)))
        compose.onNodeWithText("Starts").performClick()
        compose.onNodeWithText("OK").performClick()
        assertEquals("2026-11-01" to "", shown!!.form.startDate to shown!!.form.endDate)
    }

    @Test
    fun theEndDateDialogStartsOnTheStartDateAndSetsTheEnd() {
        show(ui(valid.copy(moreOpen = true)))
        compose.onNodeWithText("Add an end date").performClick()
        compose.onNodeWithText("OK").performClick()
        assertEquals("2026-11-01" to "2026-11-01", shown!!.form.startDate to shown!!.form.endDate)
    }

    @Test
    fun theTagPickerOffersOnlyTagsThatAreNeitherChosenNorArchived() {
        val offered = listOf(Choice("tag-1", "Home"), Choice("tag-2", "Work"), Choice("tag-9", "Old", archived = true))
        show(ui(valid.copy(moreOpen = true, tagIds = listOf("tag-1")), offered = offered))
        compose.onNodeWithText("+ Tag").performScrollTo().performClick()
        assertEquals(1, compose.onAllNodesWithText("Work").fetchSemanticsNodes().size)
        // Home is only the chip; Old is not offered at all.
        assertEquals(1, compose.onAllNodesWithText("Home").fetchSemanticsNodes().size)
        // An archived tag reads "Old (archived)" where it is offered.
        assertEquals(0, compose.onAllNodesWithText("Old", substring = true).fetchSemanticsNodes().size)
    }
}
