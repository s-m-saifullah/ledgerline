package app.ledgerline.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.R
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
import app.ledgerline.android.online.AccountWrites
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.LoanWrites
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.PaymentWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.ReceiptWrites
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.online.ServiceWrites
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakePaymentChoicesStore
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.android.ui.accounts.AccountsScreen
import app.ledgerline.android.ui.accounts.AccountsViewModel
import app.ledgerline.android.ui.clients.ClientActionsViewModel
import app.ledgerline.android.ui.clients.ClientFormViewModel
import app.ledgerline.android.ui.clients.ClientsScreen
import app.ledgerline.android.ui.clients.ClientsViewModel
import app.ledgerline.android.ui.clients.DeleteServiceViewModel
import app.ledgerline.android.ui.clients.LogServiceViewModel
import app.ledgerline.android.ui.clients.RecordPaymentViewModel
import app.ledgerline.android.ui.clients.RecordReceiptViewModel
import app.ledgerline.android.ui.clients.contact
import app.ledgerline.android.ui.clients.loan
import app.ledgerline.android.ui.clients.person
import app.ledgerline.android.ui.correction.CorrectionViewModel
import app.ledgerline.android.ui.home.homeSummary
import app.ledgerline.android.ui.loans.LoanPersonViewModel
import app.ledgerline.android.ui.loans.LoansScreen
import app.ledgerline.android.ui.loans.LoansViewModel
import app.ledgerline.android.ui.loans.RecordLoanViewModel
import app.ledgerline.android.ui.recurring.RecurringScreen
import app.ledgerline.android.ui.recurring.RecurringViewModel
import app.ledgerline.android.ui.recurring.RuleFormViewModel
import app.ledgerline.android.ui.recurring.recurringRoutes
import app.ledgerline.android.ui.recurring.recurringRule
import app.ledgerline.android.ui.recurring.rulesJson
import app.ledgerline.android.ui.recurring.runsJson
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
import app.ledgerline.api.ContactList
import app.ledgerline.api.HistoryList
import app.ledgerline.api.HomeSummary
import app.ledgerline.api.LoanList
import app.ledgerline.api.LoanPersonList
import app.ledgerline.api.ServiceList
import app.ledgerline.api.SyncResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val Ledger = "ledger-a"
private const val Base = "/api/v1/ledgers/ledger-a"

private fun two(n: Int) = n.toString().padStart(2, '0')

/**
 * The lists under More keep their place through what covers them: a form or Update balance on Accounts, a rule's form on
 * Recurring, and a person's screen on Clients and Loans.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w360dp-h500dp")
class ScrollKeptUnderMoreTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val harness = OnlineHarness()

    /** The view models' own time, moved by hand: reading stops five seconds after a list leaves the screen. */
    private val time = TestCoroutineScheduler()

    @Before
    fun open() {
        harness.open()
        Dispatchers.setMain(UnconfinedTestDispatcher(time))
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(accounts = (1..30).map { account(it, name = "Account ${two(it)}") }, categories = listOf(syncCategory(41, "Rent"))).toRows(Ledger),
                "c0", Stamp,
            )
        }
        harness.pulled("2026-10-25T10:00:00.000Z")
    }

    @After
    fun close() = harness.close()

    private fun sync(): SyncCoordinator {
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse = page()
        }
        val engine = SyncEngine(source, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice(Ledger)
        return SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outboxFor(harness.database), lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
    }

    // ---- what the tests do ----

    private fun text(id: Int) = compose.activity.getString(id)

    private fun says(words: String) = hasText(words, substring = true) or hasContentDescription(words, substring = true)

    private fun waitFor(words: String) = compose.waitUntil(10_000) { compose.onAllNodes(says(words)).fetchSemanticsNodes().isNotEmpty() }

    /** The list is really off the screen: going back before the other screen is drawn would prove nothing. */
    private fun waitGone(words: String) = compose.waitUntil(10_000) { compose.onAllNodes(says(words)).fetchSemanticsNodes().isEmpty() }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun tap(words: String) {
        waitFor(words)
        compose.onNode(hasText(words) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun top(words: String): Dp = compose.onNode(says(words)).getUnclippedBoundsInRoot().top

    private fun scrollDownTo(target: String): Dp {
        compose.onNode(says(target)).assertIsNotDisplayed()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(says(target))
        compose.onNode(says(target)).performScrollTo()
        compose.waitForIdle()
        return top(target)
    }

    private fun stillAt(target: String, where: Dp) {
        waitFor(target)
        compose.onNode(says(target)).assertIsDisplayed()
        assertEquals(where.value, top(target).value, 1f)
    }

    // ---- Accounts ----

    private fun accounts() {
        val reads = harness.database.reads()
        val view = LedgerView(reads, harness.database.dao(), harness.database.outbox())
        val sync = sync()
        val model = AccountsViewModel(reads, view, AccountWrites(harness.writer(), MirrorStore(harness.database)), sync)
        val correction = CorrectionViewModel(reads, harness.database.dao(), view, outboxFor(harness.database), sync, FakeWallClock(Instant.parse("2026-10-25T10:00:00Z")))
        compose.setContent {
            AccountsScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = model, correctionViewModel = correction)
        }
        waitFor("Account 01")
    }

    private fun actionOnAnAccount(action: Int, opened: Int) {
        accounts()
        val at = scrollDownTo("Account 20")
        compose.onNode(says("Account 20")).performClick()
        tap(text(action))
        waitFor(text(opened))
        waitGone("Account 19")
        back()
        stillAt("Account 20", at)
    }

    @Test
    fun accountsKeepsItsPlaceThroughTheAccountForm() = actionOnAnAccount(R.string.account_edit, R.string.account_form_edit_title)

    @Test
    fun accountsKeepsItsPlaceThroughUpdateBalance() = actionOnAnAccount(R.string.account_update_balance, R.string.correction_title_update)

    // ---- Recurring ----

    @Test
    fun recurringKeepsItsPlaceThroughTheRuleForm() {
        val rules = (1..30).map { recurringRule(id = "rule-$it", title = "Rule ${two(it)}", accountId = id(1), categoryId = id(41), needsAttention = 0) }
        harness.recurringRoutes(rulesJson(*rules.toTypedArray()))
        harness.route("^$Base/recurring-rules/rule-20/runs$") { harness.json(200, runsJson()) }
        val store = MirrorStore(harness.database)
        val model = RecurringViewModel(harness.reader(), harness.database.reads(), RecurringWrites(harness.writer()))
        val form = RuleFormViewModel(
            harness.database.reads(), RecurringWrites(harness.writer()), CategoryWrites(harness.writer(), store), TagWrites(harness.writer(), store), sync(),
            FakeWallClock(Instant.parse("2026-10-25T10:00:00Z")), SavedStateHandle(),
        )
        compose.setContent {
            RecurringScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = model, formModel = form)
        }
        waitFor("Rule 01")
        val at = scrollDownTo("Rule 20")
        compose.onNode(says("Rule 20")).performClick()
        tap(text(R.string.recurring_edit))
        waitFor(text(R.string.recurring_every))
        waitGone("Rule 19")
        back()
        stillAt("Rule 20", at)
    }

    // ---- Clients ----

    @Test
    fun clientsKeepsItsPlaceThroughAClient() {
        val clients = (1..30).map { contact("Client ${two(it)}", owed = 1_000, oldest = "2026-09-21", id = "client-$it") }
        harness.route("$Base/contacts\\?.*") { harness.ok(ContactList.serializer(), ContactList(clients, null)) }
        harness.route("$Base/contacts/client-20") { harness.json(200, ApiJson.encodeToString(Contact.serializer(), clients[19])) }
        harness.route("$Base/contacts/client-20/history\\?.*") { harness.ok(HistoryList.serializer(), HistoryList(emptyList(), null)) }
        harness.route("$Base/receivables\\?.*") { harness.ok(ServiceList.serializer(), ServiceList(emptyList(), null)) }
        val reads = harness.database.reads()
        val reader = harness.reader()
        val writer = harness.writer()
        val sync = sync()
        val choices = FakePaymentChoicesStore()
        val model = ClientsViewModel(reader, reads)
        val payment = RecordPaymentViewModel(reads, PaymentWrites(writer), sync, choices, RateReads(reader))
        val receipt = RecordReceiptViewModel(reads, ReceiptWrites(writer, reader), sync, choices, RateReads(reader))
        val log = LogServiceViewModel(reads, ServiceWrites(writer))
        val delete = DeleteServiceViewModel(reads, ServiceWrites(writer))
        val form = ClientFormViewModel(reads, ContactWrites(writer), sync)
        val actions = ClientActionsViewModel(reads, ContactWrites(writer))
        compose.setContent {
            ClientsScreen(
                refreshing = false, onRefresh = {}, onBack = {},
                model = model, payment = payment, receipt = receipt, logService = log, deleteService = delete, clientForm = form, clientActions = actions,
            )
        }
        waitFor("Client 01")
        val at = scrollDownTo("Client 20")
        compose.onNode(says("Client 20")).performClick()
        waitGone("Client 19")
        // Long enough away that the list is read again when it comes back.
        compose.runOnUiThread {
            time.advanceTimeBy(6_000)
            time.runCurrent()
        }
        back()
        compose.waitUntil(10_000) { harness.targets.count { it.startsWith("$Base/contacts?") } == 2 }
        compose.waitForIdle()
        stillAt("Client 20", at)
    }

    // ---- Loans ----

    @Test
    fun loansKeepsItsPlaceThroughAPerson() {
        val people = (1..30).map { person("Person ${two(it)}", "USD" to 1_000L, id = "person-$it") }
        harness.route("$Base/loans\\?.*") { harness.ok(LoanPersonList.serializer(), LoanPersonList(people, null)) }
        harness.route("$Base/home\\?.*") { harness.ok(HomeSummary.serializer(), homeSummary()) }
        harness.route("$Base/contacts/person-20") { harness.ok(Contact.serializer(), contact("Person 20", id = "person-20", origin = "loan")) }
        harness.route("$Base/contacts/person-20/loans") { harness.ok(LoanList.serializer(), LoanList(listOf(loan("USD", 1_000)))) }
        val reads = harness.database.reads()
        val writer = harness.writer()
        val sync = sync()
        val model = LoansViewModel(harness.reader(), reads)
        val move = RecordLoanViewModel(reads, LoanWrites(writer), ContactWrites(writer), CategoryWrites(writer, MirrorStore(harness.database)), sync, FakePaymentChoicesStore())
        val tasks = LoanPersonViewModel(reads, ContactWrites(writer), LoanWrites(writer), sync)
        compose.setContent {
            LoansScreen(refreshing = false, onRefresh = {}, onBack = {}, model = model, move = move, tasks = tasks)
        }
        waitFor("Person 01")
        // The totals above the people are read apart from them; they must be in before a place is taken.
        compose.waitUntil(10_000) { model.totals.value is Online.Ready }
        compose.waitForIdle()
        val at = scrollDownTo("Person 20")
        compose.onNode(says("Person 20")).performClick()
        waitGone("Person 19")
        back()
        stillAt("Person 20", at)
    }
}
