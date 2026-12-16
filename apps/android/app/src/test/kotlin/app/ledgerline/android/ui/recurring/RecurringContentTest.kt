package app.ledgerline.android.ui.recurring

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.privacy.AmountMask
import app.ledgerline.android.ui.privacy.LocalPrivacy
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RecurringRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The Recurring screen as plain data: what each state shows and what its controls report. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecurringContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 10, 25)
    private val log = mutableListOf<String>()
    private val rent = recurringRule()
    private val salary = recurringRule(id = "rule-2", title = "Salary", kind = "income", amount = 300_000, accountId = "acct-2", frequency = "week", interval = 2, nextDate = "2026-11-06")
    private val names = mapOf("acct-1" to "Everyday", "acct-2" to "Savings")

    private fun actions() = RecurringActions(
        onBack = { log += "back" },
        retry = { log += "retry" },
        open = { log += "open:${it.title}" },
        closeSheet = { log += "close" },
        togglePaused = { log += "toggle" },
        askDelete = { log += "askDelete" },
        dismissDelete = { log += "dismissDelete" },
        confirmDelete = { log += "confirmDelete" },
        skip = { log += "skip:${it.id}" },
        add = { log += "add" },
        edit = { log += "edit:${it.title}" },
    )

    private fun ready(vararg rules: RecurringRule, timeZone: String? = "America/Chicago", canWrite: Boolean = true) =
        Online.Ready(RecurringData(rules.toList(), timeZone, canWrite))

    private fun show(
        state: Online<RecurringData> = ready(rent, salary),
        sheet: RuleSheetUi? = null,
        runs: Online<List<RecurringRun>> = Online.Loading,
        privacy: Boolean = false,
    ) = compose.setContent {
        CompositionLocalProvider(LocalPrivacy provides privacy) {
            RecurringContent(state, names, sheet, runs, actions(), 0.dp, Modifier.requiredHeight(3000.dp), today)
        }
    }

    // ---- the list

    @Test
    fun whileItReadsSaysSo() {
        show(Online.Loading)
        compose.onNodeWithText("Loading your recurring transactions…").assertExists()
    }

    @Test
    fun noConnectionOffersTryAgain() {
        show(Online.Offline)
        compose.onNodeWithText("Recurring needs a connection.").assertExists()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("retry"), log)
    }

    @Test
    fun aServerErrorOffersTryAgain() {
        show(Online.Failed)
        compose.onNodeWithText("Couldn't load your recurring transactions.").assertExists()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("retry"), log)
    }

    @Test
    fun noRulesSaysNothingRecurringYet() {
        show(ready())
        compose.onNodeWithText("Nothing recurring yet.").assertExists()
    }

    @Test
    fun eachRuleShowsItsNameOneHintItsAmountWithoutASignAndItsAccount() {
        show()
        compose.onNodeWithText("Rent").assertExists()
        compose.onNodeWithText("Expense · Every month · Next Nov 1").assertExists()
        compose.onNodeWithText("$1,200.00").assertExists()
        compose.onNodeWithText("Everyday").assertExists()
        compose.onNodeWithText("Salary").assertExists()
        compose.onNodeWithText("Income · Every 2 weeks · Next Nov 6").assertExists()
        compose.onNode(hasText("3,000.00", substring = true)).assertExists()
        compose.onNodeWithText("Savings").assertExists()
    }

    @Test
    fun aRuleNextYearShowsTheYear() {
        show(ready(recurringRule(nextDate = "2027-01-01")))
        compose.onNodeWithText("Expense · Every month · Next Jan 1, 2027").assertExists()
    }

    @Test
    fun aTransferRuleSaysTransfer() {
        show(ready(recurringRule(kind = "transfer", amount = 5_000, title = "Save")))
        compose.onNodeWithText("Transfer · Every month · Next Nov 1").assertExists()
    }

    @Test
    fun everyDayWeekMonthAndYearReadInTheSingularAndThePlural() {
        show(
            ready(
                recurringRule(id = "a", title = "A", frequency = "day", interval = 1),
                recurringRule(id = "b", title = "B", frequency = "day", interval = 3),
                recurringRule(id = "c", title = "C", frequency = "week", interval = 1),
                recurringRule(id = "d", title = "D", frequency = "month", interval = 6),
                recurringRule(id = "e", title = "E", frequency = "year", interval = 1),
                recurringRule(id = "f", title = "F", frequency = "year", interval = 2),
            ),
        )
        listOf("Every day", "Every 3 days", "Every week", "Every 6 months", "Every year", "Every 2 years").forEach { phrase ->
            compose.onNode(hasText(phrase, substring = true)).assertExists()
        }
    }

    @Test
    fun aPausedAnEndedAndANoAccessRuleSayWhere() {
        show(
            ready(
                recurringRule(id = "a", title = "A", paused = true, pausedReason = "manual"),
                recurringRule(id = "b", title = "B", nextDate = null),
                recurringRule(id = "c", title = "C", paused = true, pausedReason = "access"),
            ),
        )
        compose.onNode(hasText("Expense · Every month · Paused")).assertExists()
        compose.onNode(hasText("Expense · Every month · Ended")).assertExists()
        compose.onNode(hasText("Expense · Every month · Paused, can't write")).assertExists()
    }

    @Test
    fun occurrencesThatNeedAttentionReplaceTheAccountNameAndReadInTheSingular() {
        show(ready(recurringRule(needsAttention = 1), recurringRule(id = "r2", title = "Gym", needsAttention = 3)))
        compose.onNodeWithText("1 needs attention").assertExists()
        compose.onNodeWithText("3 need attention").assertExists()
        compose.onNodeWithText("Everyday").assertDoesNotExist()
    }

    @Test
    fun aRowOpensItsSheet() {
        show()
        compose.onNodeWithText("Rent").performClick()
        assertEquals(listOf("open:Rent"), log)
    }

    @Test
    fun aViewersRowsOpenNothing() {
        show(ready(rent, canWrite = false))
        compose.onNodeWithText("Rent").assertExists()
        assertTrue(compose.onAllNodes(hasClickAction() and hasText("Rent")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aLedgerWithoutATimeZoneSaysToSetItFirst() {
        show(ready(timeZone = null))
        compose.onNodeWithText("Set your time zone first.").assertExists()
    }

    @Test
    fun aLedgerWithATimeZoneSaysNothingOfIt() {
        show()
        compose.onNodeWithText("Set your time zone first.").assertDoesNotExist()
    }

    @Test
    fun privacyModeMasksTheAmounts() {
        show(privacy = true)
        compose.onNode(hasText("1,200.00", substring = true)).assertDoesNotExist()
        compose.onAllNodesWithText(AmountMask, useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(2, it.size) }
    }

    // ---- adding

    @Test
    fun theTopBarHasAnAddRuleButtonThatReportsItsTap() {
        show()
        compose.onNodeWithContentDescription("Add rule").performClick()
        assertEquals(listOf("add"), log)
    }

    @Test
    fun aViewerHasNoAddButton() {
        show(ready(rent, canWrite = false))
        compose.onNodeWithContentDescription("Add rule").assertDoesNotExist()
    }

    @Test
    fun aLedgerWithoutATimeZoneHasNoAddButton() {
        show(ready(rent, timeZone = null))
        compose.onNodeWithContentDescription("Add rule").assertDoesNotExist()
    }

    @Test
    fun whileItReadsOrWithNoConnectionThereIsNoAddButton() {
        show(Online.Loading)
        compose.onNodeWithContentDescription("Add rule").assertDoesNotExist()
    }

    @Test
    fun anEmptyLedgerOffersToAddTheFirstRule() {
        show(ready())
        compose.onNodeWithText("Add your first rule").performClick()
        assertEquals(listOf("add"), log)
    }

    @Test
    fun aViewerIsNotOfferedTheFirstRule() {
        show(ready(canWrite = false))
        compose.onNodeWithText("Add your first rule").assertDoesNotExist()
    }

    @Test
    fun aLedgerWithNoTimeZoneIsNotOfferedTheFirstRule() {
        show(ready(timeZone = null))
        compose.onNodeWithText("Add your first rule").assertDoesNotExist()
    }

    @Test
    fun anOpenFormIsTheWholeScreen() {
        val form = RuleFormUi(
            RuleForm(accountId = "acct-1", startDate = "2026-10-25"), RuleForm(accountId = "acct-1", startDate = "2026-10-25"), null, today,
            listOf(recurringAccount("acct-1", "Everyday")), emptyList(), emptyList(), emptyList(),
        )
        compose.setContent {
            RecurringContent(
                ready(rent), names, null, Online.Loading, actions(), 0.dp, Modifier.requiredHeight(3000.dp), today,
                form = form,
                formActions = RuleFormActions({ log += "cancel" }, {}, {}, {}, {}, {}, {}),
            )
        }
        compose.onNodeWithText("New recurring transaction").assertExists()
        compose.onNodeWithText("Recurring").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add rule").assertDoesNotExist()
    }

    // ---- the sheet

    private val attentionRun = recurringRun(id = "run-1", date = "2026-09-01", status = "attention", reason = "No rate for that day")
    private val runs = Online.Ready(listOf(recurringRun(id = "run-2", date = "2026-10-01"), attentionRun, recurringRun(id = "run-0", date = "2026-08-01", status = "skipped")))

    @Test
    fun theSheetOfARunningRuleOffersPauseAndDelete() {
        show(sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("Delete rule").performClick()
        assertEquals(listOf("toggle", "askDelete"), log)
    }

    @Test
    fun theSheetOffersEditFirstAndReportsIt() {
        show(sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onNodeWithText("Edit").performClick()
        assertEquals(listOf("edit:Rent"), log)
    }

    @Test
    fun aTransferRuleHasEditToo() {
        show(ready(recurringRule(kind = "transfer", amount = 5_000)), sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onNodeWithText("Edit").performClick()
        assertEquals(listOf("edit:Rent"), log)
        compose.onNodeWithText("Pause").assertExists()
    }

    @Test
    fun editIsOffWhileAWriteIsOut() {
        show(sheet = RuleSheetUi("rule-1", busy = true), runs = runs)
        compose.onNodeWithText("Edit").assertIsNotEnabled()
    }

    @Test
    fun theSheetOfAPausedRuleOffersResume() {
        show(ready(recurringRule(paused = true, pausedReason = "manual")), sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithText("Pause").assertDoesNotExist()
        assertEquals(listOf("toggle"), log)
    }

    @Test
    fun theSheetNamesTheRuleWithItsHintAndClosesWithClose() {
        show(sheet = RuleSheetUi("rule-1"), runs = runs)
        // The row behind the sheet has the same hint, so there are two.
        assertEquals(2, compose.onAllNodesWithText("Expense · Every month · Next Nov 1").fetchSemanticsNodes().size)
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("close"), log)
    }

    @Test
    fun theRunsShowTheirDayHowTheyEndedAndTheReason() {
        show(sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onNodeWithText("What it has done".uppercase()).assertExists()
        compose.onNodeWithText("Oct 1").assertExists()
        compose.onNodeWithText("Created").assertExists()
        compose.onNodeWithText("Aug 1").assertExists()
        compose.onNodeWithText("Skipped").assertExists()
        compose.onNodeWithText("Needs attention · No rate for that day").assertExists()
    }

    @Test
    fun onlyTheOccurrenceThatNeedsAttentionCanBeSkipped() {
        show(sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onAllNodesWithText("Skip this one").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        compose.onNodeWithText("Skip this one").performScrollTo().performClick()
        assertEquals(listOf("skip:run-1"), log)
    }

    @Test
    fun aRuleWithNoRunsSaysNothingYet() {
        show(sheet = RuleSheetUi("rule-1"), runs = Online.Ready(emptyList()))
        compose.onNodeWithText("Nothing yet.").assertExists()
    }

    @Test
    fun theHistorySaysWhenItIsLoadingOfflineOrFailed() {
        show(sheet = RuleSheetUi("rule-1"), runs = Online.Loading)
        compose.onNodeWithText("Loading the history…").assertExists()
    }

    @Test
    fun theHistorySaysWhenThereIsNoConnection() {
        show(sheet = RuleSheetUi("rule-1"), runs = Online.Offline)
        compose.onNodeWithText("The history needs a connection.").assertExists()
    }

    @Test
    fun theHistorySaysWhenItCouldNotBeRead() {
        show(sheet = RuleSheetUi("rule-1"), runs = Online.Failed)
        compose.onNodeWithText("Couldn't load the history.").assertExists()
    }

    @Test
    fun whileAWriteIsOutTheSheetsButtonsAreOff() {
        show(sheet = RuleSheetUi("rule-1", busy = true), runs = runs)
        compose.onNodeWithText("Pause").assertIsNotEnabled()
        compose.onNodeWithText("Delete rule").assertIsNotEnabled()
        compose.onNodeWithText("Skip this one").assertIsNotEnabled()
    }

    @Test
    fun aRefusedWriteIsSaidInTheSheet() {
        show(sheet = RuleSheetUi("rule-1", error = WriteError.Rejected("This rule changed somewhere else.")), runs = runs)
        compose.onNodeWithText("This rule changed somewhere else.").assertExists()
    }

    @Test
    fun aViewerIsToldTheyCannotChangeRecurringTransactions() {
        show(sheet = RuleSheetUi("rule-1", error = WriteError.Forbidden), runs = runs)
        compose.onNodeWithText("Your account can't change recurring transactions in this ledger.").assertExists()
    }

    @Test
    fun noConnectionForAWriteSaysNeedsAConnection() {
        show(sheet = RuleSheetUi("rule-1", error = WriteError.Offline), runs = runs)
        compose.onNodeWithText("Needs a connection.").assertExists()
    }

    @Test
    fun theDeleteQuestionNamesTheRuleAndSaysTheEntriesStay() {
        show(sheet = RuleSheetUi("rule-1", askDelete = true), runs = runs)
        compose.onNodeWithText("Delete Rent?").assertExists()
        compose.onNodeWithText("Deleting the rule keeps the transactions it already made.").assertExists()
        compose.onNodeWithText("Delete", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("confirmDelete", "dismissDelete"), log)
    }

    @Test
    fun aSheetForARuleThatIsGoneIsNotShown() {
        show(ready(salary), sheet = RuleSheetUi("rule-1"), runs = runs)
        compose.onNodeWithText("Pause").assertDoesNotExist()
    }
}
