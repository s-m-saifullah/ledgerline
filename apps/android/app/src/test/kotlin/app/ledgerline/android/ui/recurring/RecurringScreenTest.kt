package app.ledgerline.android.ui.recurring

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.WallClock
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Money
import app.ledgerline.api.Category
import app.ledgerline.api.SyncResponse
import app.ledgerline.api.Tag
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
import java.time.Instant

private const val Base = "/api/v1/ledgers/ledger-a"

/** The real Recurring screen over the real view models, a mock server and the real mirror. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RecurringScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val harness = OnlineHarness()
    private lateinit var viewModel: RecurringViewModel
    private lateinit var formModel: RuleFormViewModel
    private var left = 0
    private val rent = recurringRule(accountId = id(1), categoryId = id(41), needsAttention = 0)
    private val saving = recurringRule(id = "rule-2", title = "Top up", kind = "transfer", amount = 5_000, accountId = id(2)).copy(toAccountId = id(1), version = 2)

    private fun writes() = harness.recorded.filter { it.method != "GET" }

    @Before
    fun open() {
        harness.open()
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                "ledger-a",
                changes(accounts = listOf(account(1, name = "Everyday"), account(2, name = "Savings")), categories = listOf(syncCategory(41, "Rent"), syncCategory(42, "Food"))).toRows("ledger-a"),
                "c0", Stamp,
            )
        }
        harness.pulled("2026-10-25T10:00:00.000Z")
        harness.recurringRoutes(rulesJson(rent, saving))
        harness.route("^$Base/recurring-rules/rule-1/runs$") {
            harness.json(200, runsJson(recurringRun(id = "run-2", date = "2026-10-01"), recurringRun(id = "run-1", date = "2026-09-01", status = "attention", reason = "No rate for that day")))
        }
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse = page()
        }
        val engine = SyncEngine(source, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice("ledger-a")
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outboxFor(harness.database), lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        val store = MirrorStore(harness.database)
        viewModel = RecurringViewModel(harness.reader(), harness.database.reads(), RecurringWrites(harness.writer()))
        formModel = RuleFormViewModel(
            harness.database.reads(), RecurringWrites(harness.writer()), CategoryWrites(harness.writer(), store), TagWrites(harness.writer(), store), sync,
            WallClock { Instant.parse("2026-10-25T10:00:00Z") }, SavedStateHandle(),
        )
        compose.setContent {
            Box(Modifier.requiredHeight(3000.dp)) {
                RecurringScreen(refreshing = false, onRefresh = {}, onBack = { left += 1 }, bottomSpace = 0.dp, viewModel = viewModel, formModel = formModel)
            }
        }
        waitFor("Rent")
    }

    @After
    fun close() = harness.close()

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun waitGone(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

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
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(rent.copy(paused = true, pausedReason = "manual", version = 5))) }
        compose.onNodeWithText("Rent").performClick()
        waitFor("Pause")
        harness.recurringRoutes(rulesJson(rent.copy(paused = true, pausedReason = "manual", version = 5)))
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

    // ---- adding and editing

    @Test
    fun addingARuleFromTheTopBarSendsItAndShowsItInTheList() {
        // The list and the new rule share one path: a POST is the new rule, a GET the list (which the test changes once it is made).
        val gym = recurringRule(id = "rule-2", title = "Gym", amount = -4_500, accountId = id(1), categoryId = id(42))
        var list = rulesJson(rent)
        harness.route("^$Base/recurring-rules$") { if (harness.recorded.last().method == "POST") harness.json(201, recurringRuleJson(gym)) else harness.json(200, list) }
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        box("Name").performTextReplacement("Gym")
        compose.onNode(hasTestTag("rule-amount")).performTextReplacement("45")
        compose.onNodeWithText("Category").performClick()
        waitFor("Food")
        compose.onNodeWithText("Food").performClick()
        list = rulesJson(rent, gym)
        compose.onNode(hasText("Add rule") and hasClickAction()).performClick()
        waitFor("Gym")
        waitGone("New recurring transaction")
        val sent = writes().single()
        assertEquals("POST", sent.method)
        assertTrue(sent.body.contains(""""title":"Gym","kind":"expense","accountId":"${id(1)}","toAccountId":null,"categoryId":"${id(42)}","amount":{"amount":-4500,"currency":"USD"}"""))
    }

    @Test
    fun theFormShowsWhatIsWrongOnlyAfterASave() {
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        compose.onNodeWithText("Give it a name, such as Rent.").assertDoesNotExist()
        compose.onNodeWithText("Add rule").performClick()
        waitFor("Give it a name, such as Rent.")
        assertTrue(writes().isEmpty())
    }

    @Test
    fun editingARuleFromItsSheetSendsTheWholeRuleWithItsVersion() {
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(rent.copy(title = "Flat rent", version = 5))) }
        compose.onNodeWithText("Rent").performClick()
        waitFor("Edit")
        compose.onNodeWithText("Edit").performClick()
        waitFor("Save")
        waitGone("New recurring transaction")
        box("Name").performTextReplacement("Flat rent")
        harness.recurringRoutes(rulesJson(rent.copy(title = "Flat rent", version = 5)))
        compose.onNodeWithText("Save").performClick()
        // The button reads Saving… as soon as it is tapped, so "Save" going away says nothing: wait for the request, then the list.
        compose.waitUntil(5_000) { writes().size == 1 }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Cancel").fetchSemanticsNodes().isEmpty() }
        val sent = writes().single()
        assertEquals("PATCH", sent.method)
        assertTrue(sent.body.startsWith("""{"title":"Flat rent","kind":"expense""""))
        assertTrue(sent.body.endsWith(""""expectedVersion":4}"""))
    }

    @Test
    fun aTransferRuleIsEditedFromItsSheetAndTheWholeRuleGoesWithItsTransferFields() {
        harness.route("^$Base/recurring-rules/rule-2$") { harness.json(200, recurringRuleJson(saving.copy(amount = Money(6_000, "USD"), version = 3))) }
        harness.route("^$Base/recurring-rules/rule-2/runs$") { harness.json(200, runsJson()) }
        compose.onNodeWithText("Top up").performClick()
        waitFor("Edit")
        compose.onNodeWithText("Edit").performClick()
        waitFor("Fee (optional)")
        compose.onNodeWithText("Savings").assertExists()
        compose.onNode(hasTestTag("rule-amount")).performTextReplacement("60")
        harness.recurringRoutes(rulesJson(rent, saving.copy(amount = Money(6_000, "USD"), version = 3)))
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { writes().size == 1 }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Cancel").fetchSemanticsNodes().isEmpty() }
        val sent = writes().single()
        assertEquals("PATCH", sent.method)
        assertTrue(sent.body.contains(""""kind":"transfer","accountId":"${id(2)}","toAccountId":"${id(1)}","categoryId":null,"amount":{"amount":6000,"currency":"USD"}"""))
        assertTrue(sent.body.endsWith(""""expectedVersion":2}"""))
    }

    @Test
    fun aNewTransferRuleIsMadeFromTheAddFormWithItsReceivingAccount() {
        harness.route("^$Base/recurring-rules$") { if (harness.recorded.last().method == "POST") harness.json(201, recurringRuleJson(saving)) else harness.json(200, rulesJson(rent, saving)) }
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        compose.onNodeWithText("Transfer").performClick()
        waitFor("Fee (optional)")
        box("Name").performTextReplacement("Save")
        compose.onNode(hasTestTag("rule-amount")).performTextReplacement("50")
        compose.onNodeWithText("To").performClick()
        waitFor("Savings")
        compose.onNodeWithText("Savings").performClick()
        compose.onNodeWithText("Add rule").performClick()
        compose.waitUntil(5_000) { writes().size == 1 }
        val sent = writes().single()
        assertEquals("POST", sent.method)
        assertTrue(sent.body.contains(""""kind":"transfer","accountId":"${id(1)}","toAccountId":"${id(2)}","categoryId":null,"amount":{"amount":5000,"currency":"USD"},"receivedAmount":null"""))
    }

    @Test
    fun aTransferWithNoReceivingAccountSaysSoAndSendsNothing() {
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        compose.onNodeWithText("Transfer").performClick()
        box("Name").performTextReplacement("Save")
        compose.onNode(hasTestTag("rule-amount")).performTextReplacement("50")
        compose.onNodeWithText("Add rule").performClick()
        waitFor("Choose the account the money goes to.")
        assertTrue(writes().isEmpty())
    }

    @Test
    fun backClosesTheFormFirstAndTheListIsStillThere() {
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        back()
        waitGone("New recurring transaction")
        assertEquals(0, left)
        compose.onNodeWithText("Rent").assertExists()
    }

    @Test
    fun cancelClosesTheFormToo() {
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        compose.onNodeWithText("Cancel").performClick()
        waitGone("New recurring transaction")
    }

    @Test
    fun editLeavesTheSheetClosedWhenTheFormIsCancelled() {
        compose.onNodeWithText("Rent").performClick()
        waitFor("Edit")
        compose.onNodeWithText("Edit").performClick()
        waitFor("Save")
        compose.onNodeWithText("Cancel").performClick()
        waitGone("Save")
        compose.onNodeWithText("Rent").assertExists()
        compose.onNodeWithText("Delete rule").assertDoesNotExist()
    }

    @Test
    fun aRuleThatChangedElsewhereIsReadAgainSoTheListShowsItWhenTheFormIsLeft() {
        harness.route("^$Base/recurring-rules/rule-1$") {
            harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"This rule changed somewhere else.","errors":[]}""")
        }
        compose.onNodeWithText("Rent").performClick()
        waitFor("Edit")
        compose.onNodeWithText("Edit").performClick()
        waitFor("Save")
        box("Name").performTextReplacement("Flat rent")
        harness.recurringRoutes(rulesJson(rent.copy(title = "Renamed elsewhere", version = 6)))
        compose.onNodeWithText("Save").performClick()
        waitFor("This rule changed somewhere else.")
        compose.onNodeWithText("Cancel").performClick()
        waitFor("Renamed elsewhere")
    }

    @Test
    fun aNewCategoryIsMadeFromTheFormsCategoryPickerAndChosen() {
        harness.route("^$Base/categories$") {
            harness.json(201, ApiJson.encodeToString(Category.serializer(), Category(id(50), "ledger-a", "Pets", "expense", null, null, null, 50, null, 1, Stamp, Stamp)))
        }
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        compose.onNodeWithText("Category").performClick()
        waitFor("New category")
        compose.onNodeWithText("New category").performClick()
        waitFor("Add category")
        box("New category name").performTextReplacement("Pets")
        compose.onNodeWithText("Add category").performClick()
        // The button reads Adding… at once, so wait for the request and then for the box to go.
        compose.waitUntil(5_000) { writes().size == 1 }
        waitGone("Adding…")
        assertEquals("""{"name":"Pets","kind":"expense"}""", writes().single().body)
    }

    @Test
    fun aNewTagIsMadeFromTheFormsTagPickerAndShownAsAChip() {
        harness.route("^$Base/tags$") { harness.json(201, ApiJson.encodeToString(Tag.serializer(), Tag(id(63), "ledger-a", "Trip", null, 0, 1, Stamp, Stamp))) }
        compose.onNodeWithContentDescription("Add rule").performClick()
        waitFor("New recurring transaction")
        compose.onNodeWithText("More").performClick()
        compose.onNodeWithText("+ Tag").performScrollTo().performClick()
        box("Search or add a tag").performTextReplacement("Trip")
        waitFor("Create tag “Trip”")
        compose.onNodeWithText("Create tag “Trip”").performClick()
        // "Trip" is already in the search box, so the chip is what says the tag was made.
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Remove tag Trip")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("""{"name":"Trip"}""", writes().single().body)
    }
}
