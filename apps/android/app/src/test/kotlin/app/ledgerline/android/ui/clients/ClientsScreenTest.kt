package app.ledgerline.android.ui.clients

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.PaymentWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.ReceiptWrites
import app.ledgerline.android.online.ServiceWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakePaymentChoicesStore
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
import app.ledgerline.api.ContactList
import app.ledgerline.api.HistoryList
import app.ledgerline.api.ServiceList
import app.ledgerline.api.SyncResponse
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

private const val Ledger = "ledger-a"
private const val Contacts = "/api/v1/ledgers/ledger-a/contacts"

/** The real Clients screen over the real view models, a mock server and the real mirror: adding, editing, archiving and deleting a client. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ClientsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private val northwind = contact("Northwind Design", owed = 63_000, oldest = "2026-09-21", id = "northwind", phone = "555", version = 3)
    private var shown = listOf(northwind)

    private fun answer(status: Int, value: Contact) = harness.json(status, ApiJson.encodeToString(Contact.serializer(), value))

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    @Before
    fun open() {
        harness.open()
        runBlocking { MirrorStore(harness.database).replaceAll(Ledger, changes().toRows(Ledger), "c0", Stamp) }
        harness.route("$Contacts\\?.*") { harness.ok(ContactList.serializer(), ContactList(shown, null)) }
        harness.route("$Contacts/northwind") { answer(200, northwind) }
        harness.route("$Contacts/new-ana") { answer(200, contact("Ana", id = "new-ana")) }
        harness.route("/api/v1/ledgers/ledger-a/receivables\\?.*") { harness.ok(ServiceList.serializer(), ServiceList(emptyList(), null)) }
        harness.route("$Contacts/[a-z-]+/history\\?.*") { harness.ok(HistoryList.serializer(), HistoryList(emptyList(), null)) }
        val database = harness.database
        val lock = SyncLock()
        val engine = SyncEngine(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse = page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outboxFor(database), lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        val reader = harness.reader()
        val writer = harness.writer()
        val reads = database.reads()
        val store = FakePaymentChoicesStore()
        // The view models are made here, not inside the composition (lint: ViewModelConstructorInComposable).
        val clients = ClientsViewModel(reader, reads).also { it.searchDelayMillis = 0 }
        val payment = RecordPaymentViewModel(reads, PaymentWrites(writer), sync, store, RateReads(reader))
        val receipt = RecordReceiptViewModel(reads, ReceiptWrites(writer, reader), sync, store, RateReads(reader))
        val logService = LogServiceViewModel(reads, ServiceWrites(writer))
        val deleteService = DeleteServiceViewModel(reads, ServiceWrites(writer))
        val clientForm = ClientFormViewModel(reads, ContactWrites(writer), sync)
        val clientActions = ClientActionsViewModel(reads, ContactWrites(writer))
        compose.setContent {
            Box(Modifier.requiredHeight(3000.dp)) {
                ClientsScreen(
                    refreshing = false, onRefresh = {}, onBack = {},
                    model = clients, payment = payment, receipt = receipt, logService = logService, deleteService = deleteService,
                    clientForm = clientForm, clientActions = clientActions,
                )
            }
        }
        waitFor("Northwind Design")
    }

    @After
    fun close() = harness.close()

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    private fun writes() = harness.recorded.filter { it.method != "GET" }

    private fun openClient() {
        compose.onNodeWithText("Northwind Design").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Client actions").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.onAllNodesWithContentDescription(text: String) =
        onAllNodes(hasContentDescription(text))

    @Test
    fun addingAClientFromTheTopBarOpensTheNewClient() {
        harness.route(Contacts) { answer(201, contact("Ana", id = "new-ana")) }
        compose.onNodeWithContentDescription("Add client").performClick()
        waitFor("Email")
        box("Name").performTextReplacement("Ana")
        compose.onNode(hasText("Add client") and hasClickAction()).performClick()
        // The new client's own screen: it has the actions button, and the sheet is gone.
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Client actions")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Email").assertCountEquals(0)
        assertEquals("""{"name":"Ana"}""", writes().single().body)
    }

    @Test
    fun anAddThatBreaksTheRulesSaysWhatIsWrongAndSendsNothing() {
        compose.onNodeWithContentDescription("Add client").performClick()
        waitFor("Email")
        compose.onNode(hasText("Add client") and hasClickAction()).performClick()
        waitFor("Give this client a name.")
        assertTrue(writes().isEmpty())
    }

    @Test
    fun editingAClientThroughItsActionsSendsEveryDetailAndReadsItAgain() {
        harness.route("$Contacts/northwind") { answer(200, northwind) }
        openClient()
        compose.onNodeWithContentDescription("Client actions").performClick()
        compose.onNodeWithText("Edit client").performClick()
        waitFor("Phone")
        // The actions sheet gave way to the form.
        compose.onAllNodesWithText("Archive client").assertCountEquals(0)
        val reads = { harness.recorded.count { it.method == "GET" && it.target == "$Contacts/northwind" } }
        val before = reads()
        box("Phone").performTextReplacement("556")
        compose.onNode(hasText("Save") and hasClickAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Phone").fetchSemanticsNodes().isEmpty() }
        // The client is read again after the write.
        harness.until { reads() > before }
        assertEquals(
            """{"name":"Northwind Design","phone":"556","email":null,"note":null,"expectedVersion":3}""",
            writes().single().body,
        )
    }

    @Test
    fun archivingAsksFirstAndThenSendsTheVersion() {
        harness.route("$Contacts/northwind/archive") { answer(200, northwind.copy(archivedAt = Stamp, version = 4)) }
        openClient()
        compose.onNodeWithContentDescription("Client actions").performClick()
        compose.onNodeWithText("Archive client").performClick()
        waitFor("Archive this client?")
        assertTrue(writes().isEmpty())
        val before = harness.recorded.count { it.method == "GET" && it.target == "$Contacts/northwind" }
        compose.onNode(hasText("Archive") and hasClickAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Archive this client?").fetchSemanticsNodes().isEmpty() }
        assertEquals("""{"expectedVersion":3}""", writes().single().body)
        harness.until { harness.recorded.count { it.method == "GET" && it.target == "$Contacts/northwind" } > before }
    }

    @Test
    fun deletingAClientAsksFirstAndThenLeavesItsScreen() {
        harness.route("$Contacts/northwind") { if (harness.recorded.last().method == "DELETE") harness.json(204, "") else answer(200, northwind) }
        openClient()
        compose.onNodeWithContentDescription("Client actions").performClick()
        compose.onNodeWithText("Delete client").performClick()
        waitFor("Delete this client?")
        assertTrue(writes().isEmpty())
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        // Back on the list: the clients' own top bar has the Add button again.
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Add client")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("DELETE", writes().single().method)
        assertEquals("""{"expectedVersion":3}""", writes().single().body)
    }

    @Test
    fun aDeleteTheServerRefusesShowsItsSentenceAndStaysOnTheClient() {
        harness.route("$Contacts/northwind") {
            if (harness.recorded.last().method == "DELETE") problem(409, "Delete connected services first, or archive this client to keep their history.") else answer(200, northwind)
        }
        openClient()
        compose.onNodeWithContentDescription("Client actions").performClick()
        compose.onNodeWithText("Delete client").performClick()
        waitFor("Delete this client?")
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        waitFor("Delete connected services first, or archive this client to keep their history.")
        compose.onNodeWithText("Delete this client?").assertExists()
    }
}
