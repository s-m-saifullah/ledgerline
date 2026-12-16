package app.ledgerline.android.ui.recurring

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.testing.OnlineHarness
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Base = "/api/v1/ledgers/ledger-a"

/** The real Recurring screen over the real view model, a mock server and the real mirror. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RecurringScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val harness = OnlineHarness()
    private lateinit var viewModel: RecurringViewModel
    private var left = 0
    private val rent = recurringRule(needsAttention = 0)

    private fun writes() = harness.recorded.filter { it.method != "GET" }

    @Before
    fun open() {
        harness.open()
        runBlocking { MirrorStore(harness.database).putAccount(AccountRow("ledger-a", "acct-1", 1, Stamp, Stamp, null, "Everyday", "bank", "USD", 0, "USD", null, null, null, null, null, null, null, null)) }
        harness.pulled("2026-10-25T10:00:00.000Z")
        harness.recurringRoutes(rulesJson(rent))
        harness.route("^$Base/recurring-rules/rule-1/runs$") {
            harness.json(200, runsJson(recurringRun(id = "run-2", date = "2026-10-01"), recurringRun(id = "run-1", date = "2026-09-01", status = "attention", reason = "No rate for that day")))
        }
        viewModel = RecurringViewModel(harness.reader(), harness.database.reads(), RecurringWrites(harness.writer()))
        compose.setContent {
            Box(Modifier.requiredHeight(3000.dp)) { RecurringScreen(refreshing = false, onRefresh = {}, onBack = { left += 1 }, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        waitFor("Rent")
    }

    @After
    fun close() = harness.close()

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun waitGone(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun theListShowsTheRuleWithItsAccountFromThePhonesCopy() {
        compose.onNodeWithText("Everyday").assertExists()
    }

    @Test
    fun tappingARuleOpensItsSheetWithItsHistory() {
        compose.onNodeWithText("Rent").performClick()
        waitFor("Oct 1")
        compose.onNodeWithText("Pause").assertExists()
        compose.onNodeWithText("Skip this one").assertExists()
    }

    @Test
    fun pausingFromTheSheetSendsItAndTheRowSaysPaused() {
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, pausedReason = "manual", version = 5))) }
        compose.onNodeWithText("Rent").performClick()
        waitFor("Pause")
        harness.recurringRoutes(rulesJson(recurringRule(paused = true, pausedReason = "manual", version = 5)))
        compose.onNodeWithText("Pause").performClick()
        waitFor("Expense · Every month · Paused")
        waitGone("Skip this one")
        assertEquals("""{"expectedVersion":4}""", writes().single().body)
    }

    @Test
    fun deletingAsksFirstThenRemovesTheRow() {
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(204, "") }
        compose.onNodeWithText("Rent").performClick()
        waitFor("Delete rule")
        compose.onNodeWithText("Delete rule").performClick()
        waitFor("Delete Rent?")
        assertTrue(writes().isEmpty())
        harness.recurringRoutes(rulesJson())
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        waitFor("Nothing recurring yet.")
        assertEquals("DELETE", writes().single().method)
    }

    @Test
    fun skippingAnOccurrenceThatNeedsAttentionSendsItsVersion() {
        harness.route("^$Base/recurring-runs/run-1/skip$") { harness.json(200, recurringRunJson(recurringRun(id = "run-1", status = "skipped", version = 2))) }
        compose.onNodeWithText("Rent").performClick()
        waitFor("Skip this one")
        harness.route("^$Base/recurring-rules/rule-1/runs$") { harness.json(200, runsJson(recurringRun(id = "run-1", date = "2026-09-01", status = "skipped", version = 2))) }
        compose.onNodeWithText("Skip this one").performScrollTo().performClick()
        waitGone("Skip this one")
        waitFor("Skipped")
        assertEquals("$Base/recurring-runs/run-1/skip", writes().single().target)
    }

    @Test
    fun backLeavesWhenTheRuleOfTheOpenSheetIsGone() {
        compose.onNodeWithText("Rent").performClick()
        waitFor("Delete rule")
        // Deleted somewhere else: the next read has no such rule, and the sheet goes with it.
        harness.recurringRoutes(rulesJson())
        viewModel.retry()
        waitFor("Nothing recurring yet.")
        waitGone("Delete rule")
        back()
        compose.waitUntil(5_000) { left == 1 }
    }

    @Test
    fun backClosesTheDeleteQuestionThenTheSheetThenLeaves() {
        compose.onNodeWithText("Rent").performClick()
        waitFor("Delete rule")
        compose.onNodeWithText("Delete rule").performClick()
        waitFor("Delete Rent?")
        back()
        waitGone("Delete Rent?")
        compose.onNodeWithText("Delete rule").assertExists()
        assertEquals(0, left)
        back()
        waitGone("Delete rule")
        assertEquals(0, left)
        back()
        compose.waitUntil(5_000) { left == 1 }
    }
}
