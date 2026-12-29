package app.ledgerline.android.ui.clients

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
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
import app.ledgerline.api.PaymentList
import app.ledgerline.api.Service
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
private const val Receivables = "/api/v1/ledgers/ledger-a/receivables"

/**
 * Duplicate on the real Clients screen (ADR 0058, part 4): the copy icons of an opened service and of its payment rows
 * over the real view models, the real mirror and a mock server. What each copy keeps is tested on its own; this proves
 * that each icon opens the right sheet, filled in from the row it sits on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ClientsDuplicateScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private val northwind = contact("Northwind Design", owed = 63_000, oldest = "2026-09-21", id = "northwind")
    private val logo = service("Logo refresh", 45_000, received = 20_000, id = "logo")
    private val print = service("Print layout", 18_000, received = 8_000, id = "print")

    private fun saved(service: Service, cents: Long, receipt: String? = null) = payment(service, cents, note = "first part").let {
        it.copy(receiptId = receipt, transaction = it.transaction.copy(accountId = id(1), categoryId = id(12)))
    }

    private val logoPayment = saved(logo, 20_000)
    private val printPayment = saved(print, 8_000, receipt = "r1")

    @Before
    fun open() {
        harness.open()
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(accounts = listOf(account(1, name = "Everyday checking")), categories = listOf(syncCategory(12, "Freelance", kind = "income"))).toRows(Ledger),
                "c0", Stamp,
            )
        }
        harness.route("$Contacts\\?.*") { harness.ok(ContactList.serializer(), ContactList(listOf(northwind), null)) }
        harness.route("$Contacts/northwind") { harness.json(200, ApiJson.encodeToString(Contact.serializer(), northwind)) }
        harness.route("$Receivables\\?.*") { harness.ok(ServiceList.serializer(), ServiceList(listOf(logo, print), null)) }
        harness.route("$Receivables/logo/payments\\?.*") { harness.ok(PaymentList.serializer(), PaymentList(listOf(logoPayment), null)) }
        harness.route("$Receivables/print/payments\\?.*") { harness.ok(PaymentList.serializer(), PaymentList(listOf(printPayment), null)) }
        harness.route("$Contacts/[a-z-]+/history\\?.*") { harness.ok(HistoryList.serializer(), HistoryList(emptyList(), null)) }
        harness.route(Receivables) { harness.json(201, ApiJson.encodeToString(Service.serializer(), logo)) }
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
        val payment = RecordPaymentViewModel(reads, PaymentWrites(writer), sync, store, RateReads(reader)).also { it.today = { "2026-11-09" } }
        val receipt = RecordReceiptViewModel(reads, ReceiptWrites(writer, reader), sync, store, RateReads(reader)).also { it.today = { "2026-11-09" } }
        val logService = LogServiceViewModel(reads, ServiceWrites(writer)).also { it.today = { "2026-11-09" } }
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
        compose.onNodeWithText("Northwind Design").performClick()
        // The client and its services are read separately; until the client is there, "Record payment" does nothing.
        waitFor("Logo refresh")
        waitFor("Log service")
    }

    @After
    fun close() = harness.close()

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForIcon(label: String) =
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun posts() = harness.recorded.filter { it.method == "POST" }

    @Test
    fun theServicesIconOpensLogServiceAsADuplicateFilledInFromIt() {
        compose.onNodeWithText("Logo refresh").performClick()
        waitFor("Duplicate service")
        compose.onNodeWithText("Duplicate service").performClick()
        waitFor("Save service")
        // The button behind the sheet and the sheet's title.
        compose.onAllNodesWithText("Duplicate service").assertCountEquals(2)
        compose.onNode(hasSetTextAction() and hasContentDescription("Description")).assertTextEquals("Logo refresh")
        assertTrue(posts().isEmpty())
    }

    @Test
    fun aDuplicatedServiceIsSavedAsANewOneForTheSameClient() {
        compose.onNodeWithText("Logo refresh").performClick()
        waitFor("Duplicate service")
        compose.onNodeWithText("Duplicate service").performClick()
        waitFor("Save service")
        // The text boxes in order: the description, then the amount.
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("450")
        compose.onNodeWithText("Save service").performScrollTo().performClick()
        compose.waitUntil(5_000) { posts().isNotEmpty() }
        val write = posts().single()
        assertEquals(Receivables, write.target)
        assertTrue(write.body.contains(""""contactId":"northwind""""))
        assertTrue(write.body.contains(""""description":"Logo refresh""""))
    }

    @Test
    fun aPaymentsIconOpensRecordPaymentAsADuplicateWithItsAccountAndCategory() {
        compose.onNodeWithText("Logo refresh").performClick()
        waitForIcon("Duplicate payment")
        compose.onNodeWithContentDescription("Duplicate payment").performClick()
        waitFor("Save payment")
        compose.onAllNodesWithText("Duplicate payment").assertCountEquals(1)
        compose.onNodeWithText("Everyday checking").assertExists()
        compose.onNodeWithText("Freelance").assertExists()
        // The service row behind the sheet and the sheet's own line.
        compose.onAllNodesWithText("Logo refresh").assertCountEquals(2)
        assertTrue(posts().isEmpty())
    }

    @Test
    fun aReceiptPaymentsIconOpensRecordPaymentAsADuplicateReceiptForTheClient() {
        compose.onNodeWithText("Print layout").performClick()
        waitForIcon("Duplicate receipt")
        compose.onNodeWithContentDescription("Duplicate receipt").performClick()
        waitFor("Save payment")
        compose.onAllNodesWithText("Duplicate receipt").assertCountEquals(1)
        compose.onNodeWithText("Everyday checking").assertExists()
        compose.onNodeWithText("Freelance").assertExists()
        assertTrue(posts().isEmpty())
    }

    @Test
    fun anOrdinaryRecordPaymentForAServiceIsNotTitledAsACopy() {
        compose.onNodeWithText("Logo refresh").performClick()
        waitForIcon("Duplicate payment")
        // The buttons in order: the balance card's (for the client), then the opened service's.
        compose.onAllNodesWithText("Record payment")[1].performClick()
        waitFor("Save payment")
        compose.onAllNodesWithText("Duplicate receipt").assertCountEquals(0)
        compose.onAllNodesWithText("Duplicate payment").assertCountEquals(0)
    }

    @Test
    fun anOrdinaryRecordPaymentForTheClientIsNotTitledAsACopy() {
        compose.onNodeWithText("Logo refresh").performClick()
        waitForIcon("Duplicate payment")
        compose.onAllNodesWithText("Record payment")[0].performClick()
        waitFor("Save payment")
        compose.onAllNodesWithText("Duplicate receipt").assertCountEquals(0)
        compose.onAllNodesWithText("Duplicate payment").assertCountEquals(0)
    }
}
