package app.ledgerline.android.ui.lock

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.RootState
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
import app.ledgerline.android.online.PaymentWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.ReceiptWrites
import app.ledgerline.android.online.ServiceWrites
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.session.SessionState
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
import app.ledgerline.android.ui.clients.service
import app.ledgerline.android.ui.correction.CorrectionViewModel
import app.ledgerline.android.ui.design.LocalLockHold
import app.ledgerline.android.ui.editor.EditorScreen
import app.ledgerline.android.ui.editor.EditorTarget
import app.ledgerline.android.ui.editor.EditorViewModel
import app.ledgerline.android.ui.editor.FakeFormMemory
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
import app.ledgerline.api.ContactList
import app.ledgerline.api.HistoryList
import app.ledgerline.api.PaymentList
import app.ledgerline.api.Service
import app.ledgerline.api.ServiceList
import app.ledgerline.api.SessionToken
import app.ledgerline.api.SyncResponse
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val Ledger = "ledger-a"
private const val Contacts = "/api/v1/ledgers/ledger-a/contacts"
private const val Receivables = "/api/v1/ledgers/ledger-a/receivables"

/**
 * The lock is not leaving: what is open when the app locks is there again after the unlock, over the real screens, view models,
 * mirror and session. A sign-out instead clears it, and nothing of it is drawn while locked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KeptThroughLockTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private val northwind = contact("Northwind Design", owed = 63_000, oldest = "2026-09-21", id = "northwind")
    private val logo = service("Logo refresh", 45_000, received = 20_000, id = "logo")
    private val token = SessionToken("tok")

    private lateinit var kept: KeptWork
    private lateinit var clients: ClientsViewModel
    private lateinit var payment: RecordPaymentViewModel
    private lateinit var receipt: RecordReceiptViewModel
    private lateinit var logService: LogServiceViewModel
    private lateinit var deleteService: DeleteServiceViewModel
    private lateinit var clientForm: ClientFormViewModel
    private lateinit var clientActions: ClientActionsViewModel
    private lateinit var editor: EditorViewModel
    private lateinit var accounts: AccountsViewModel
    private lateinit var correction: CorrectionViewModel

    @Before
    fun open() {
        harness.open()
        // Kept on the phone, so a lock returns to the lock screen instead of signing out.
        signIn()
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(accounts = listOf(account(1, name = "Everyday checking")), categories = listOf(syncCategory(12, "Freelance", kind = "income"))).toRows(Ledger),
                "c0", Stamp,
            )
        }
        harness.route("$Contacts\\?.*") { harness.ok(ContactList.serializer(), ContactList(listOf(northwind), null)) }
        harness.route("$Contacts/northwind") { harness.json(200, ApiJson.encodeToString(Contact.serializer(), northwind)) }
        harness.route("$Receivables\\?.*") { harness.ok(ServiceList.serializer(), ServiceList(listOf(logo), null)) }
        harness.route("$Receivables/logo/payments\\?.*") { harness.ok(PaymentList.serializer(), PaymentList(emptyList(), null)) }
        harness.route("$Contacts/[a-z-]+/history\\?.*") { harness.ok(HistoryList.serializer(), HistoryList(emptyList(), null)) }
        harness.route(Receivables) { harness.json(201, ApiJson.encodeToString(Service.serializer(), logo)) }

        val database = harness.database
        val reads = database.reads()
        val outbox = outboxFor(database)
        val view = LedgerView(reads, database.dao(), database.outbox())
        val lock = SyncLock()
        val engine = SyncEngine(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse = page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        val reader = harness.reader()
        val writer = harness.writer()
        val store = FakePaymentChoicesStore()
        val clock = FakeWallClock(Instant.parse("2026-11-09T15:00:00Z"))
        kept = KeptWork(harness.session)
        clients = ClientsViewModel(reader, reads).also { it.searchDelayMillis = 0 }
        payment = RecordPaymentViewModel(reads, PaymentWrites(writer), sync, store, RateReads(reader)).also { it.today = { "2026-11-09" } }
        receipt = RecordReceiptViewModel(reads, ReceiptWrites(writer, reader), sync, store, RateReads(reader)).also { it.today = { "2026-11-09" } }
        logService = LogServiceViewModel(reads, ServiceWrites(writer)).also { it.today = { "2026-11-09" } }
        deleteService = DeleteServiceViewModel(reads, ServiceWrites(writer))
        clientForm = ClientFormViewModel(reads, ContactWrites(writer), sync)
        clientActions = ClientActionsViewModel(reads, ContactWrites(writer))
        editor = EditorViewModel(
            reads, database.dao(), view, outbox, sync, FakeFormMemory(), clock,
            CategoryWrites(writer, MirrorStore(database)), TagWrites(writer, MirrorStore(database)), RateReads(reader),
        )
        accounts = AccountsViewModel(reads, view, AccountWrites(writer, MirrorStore(database)), sync)
        correction = CorrectionViewModel(reads, database.dao(), view, outbox, sync, clock)
    }

    @After
    fun close() = harness.close()

    // ---- the app around the screens, as MainActivity builds it ----

    @Composable
    private fun App(screens: @Composable () -> Unit) {
        val now by harness.session.state.collectAsState()
        val root = when (now) {
            SessionState.SignedOut -> RootState.SignIn("origin")
            SessionState.Locked -> RootState.Locked
            SessionState.Offer -> RootState.Offer
            SessionState.Unlocked -> RootState.SignedIn("origin")
        }
        CompositionLocalProvider(LocalLockHold provides kept) {
            KeptPlace(root) { current ->
                if (current is RootState.SignedIn) Box(Modifier.requiredHeight(3000.dp)) { screens() } else Text("Not signed in")
            }
        }
    }

    private fun signIn() {
        harness.session.signedIn(token)
        runBlocking { harness.session.protect() }
    }

    private fun lock() {
        compose.runOnIdle { harness.session.lock() }
        waitFor("Not signed in")
    }

    private fun unlock() {
        compose.runOnIdle { runBlocking { harness.session.unlock() } }
        compose.waitForIdle()
    }

    /** "Sign in again" on the lock screen, then a sign-in. */
    private fun signInAgain() {
        compose.runOnIdle { harness.session.endSession(null) }
        compose.waitForIdle()
        compose.runOnIdle { signIn() }
        compose.waitForIdle()
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    private fun firstBox() = compose.onAllNodes(hasSetTextAction())[0]

    // ---- the three the owner asked about ----

    private var tab by mutableStateOf("clients")

    @Composable
    private fun Clients() = ClientsScreen(
        refreshing = false, onRefresh = {}, onBack = {},
        model = clients, payment = payment, receipt = receipt, logService = logService, deleteService = deleteService,
        clientForm = clientForm, clientActions = clientActions,
    )

    private fun onTheClient() {
        compose.setContent { App { if (tab == "clients") Clients() else Text("Another tab") } }
        waitFor("Northwind Design")
        compose.onNodeWithText("Northwind Design").performClick()
        // The client and its services are read separately and either may answer first: "Log service" comes with the client.
        waitFor("Logo refresh")
        waitFor("Log service")
    }

    private fun typeAService() {
        compose.onNodeWithText("Log service").performClick()
        waitFor("Save service")
        box("Description").performTextReplacement("Half typed service")
    }

    private fun typeAPayment() {
        compose.onNodeWithText("Logo refresh").performClick()
        // The client's own "Record payment" comes first; the opened service's is the second.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Record payment").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithText("Record payment")[1].performClick()
        waitFor("Save payment")
        compose.runOnIdle { assertNotNull(payment.sheet.value) }
        firstBox().performTextReplacement("123.45")
    }

    @Composable
    private fun Editor() {
        // As SignedInScreen holds it: "<session>|<target>" kept in the saved state.
        var editing by rememberSaveable { mutableStateOf<String?>(null) }
        val opened = editing
        if (opened == null) {
            TextButton(onClick = { editing = "s1" }) { Text("Open editor") }
        } else {
            EditorScreen(EditorTarget.New(), opened, onClose = { editing = null }, onDuplicate = {}, viewModel = editor)
        }
    }

    private fun typeATransaction() {
        compose.setContent { App { Editor() } }
        compose.onNodeWithText("Open editor").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Amount")).fetchSemanticsNodes().isNotEmpty() }
        box("Amount").performTextReplacement("77.25")
    }

    @Test
    fun aHalfTypedTransactionIsThereAfterTheUnlock() {
        typeATransaction()
        lock()
        unlock()
        box("Amount").assertTextContains("77.25", substring = true)
    }

    @Test
    fun aHalfTypedServiceIsThereAfterTheUnlockOnTheSameClient() {
        onTheClient()
        typeAService()
        lock()
        unlock()
        waitFor("Save service")
        box("Description").assertTextContains("Half typed service")
    }

    @Test
    fun aHalfTypedPaymentIsThereAfterTheUnlockOnTheSameClient() {
        onTheClient()
        typeAPayment()
        lock()
        unlock()
        waitFor("Save payment")
        firstBox().assertTextContains("123.45", substring = true)
    }

    @Test
    fun aHalfTypedPaymentFromTheClientIsThereAfterTheUnlock() {
        onTheClient()
        compose.onNodeWithText("Record payment").performClick()
        waitFor("Save payment")
        compose.runOnIdle { assertNotNull(receipt.sheet.value) }
        firstBox().performTextReplacement("210.10")
        lock()
        unlock()
        waitFor("Save payment")
        firstBox().assertTextContains("210.10", substring = true)
    }

    // ---- what is not drawn, what is cleared, and what still discards ----

    @Test
    fun nothingOfAnOpenSheetIsDrawnWhileLocked() {
        onTheClient()
        typeAService()
        lock()
        assertEquals(false, shows("Half typed service"))
        assertEquals(false, shows("Save service"))
        assertEquals(false, shows("Northwind Design"))
        assertEquals(0, compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun signingInAgainFromTheLockScreenClearsTheSheetsAndTheClient() {
        onTheClient()
        typeAService()
        lock()
        signInAgain()
        waitFor("Northwind Design")
        assertEquals(false, shows("Save service"))
        compose.runOnIdle {
            assertNull(logService.sheet.value)
            assertNull(clients.selected.value)
        }
    }

    @Test
    fun aSessionNotKeptOnThePhoneEndsAtTheLockAndTakesTheSheetWithIt() {
        // "Not now" at sign-in: nothing is stored, so locking signs out.
        compose.runOnUiThread {
            harness.session.endSession(null)
            harness.session.signedIn(token)
            harness.session.skipProtect()
        }
        onTheClient()
        typeAService()
        lock()
        compose.runOnIdle {
            assertEquals(SessionState.SignedOut, harness.session.state.value)
            assertNull(logService.sheet.value)
            assertNull(clients.selected.value)
        }
    }

    @Test
    fun aSecondLockAfterAnUnlockStillKeepsTheSheet() {
        onTheClient()
        typeAService()
        repeat(2) {
            lock()
            unlock()
        }
        waitFor("Save service")
        box("Description").assertTextContains("Half typed service")
    }

    @Test
    fun changingTabsStillDiscardsAfterALockHasComeAndGone() {
        onTheClient()
        typeAService()
        lock()
        unlock()
        waitFor("Save service")
        compose.runOnIdle { tab = "other" }
        waitFor("Another tab")
        compose.runOnIdle {
            assertNull(logService.sheet.value)
            assertNull(clients.selected.value)
        }
    }

    @Test
    fun theEditorKeptThroughALockIsForgottenBySigningInAgain() {
        typeATransaction()
        lock()
        signInAgain()
        // The place is forgotten too: the editor is not open.
        waitFor("Open editor")
        assertEquals(false, shows("77.25"))
    }

    @Test
    fun thePlaceAndTheWordsSurviveTheActivityBeingRebuiltWhileLocked() {
        val restore = StateRestorationTester(compose)
        restore.setContent { App { Editor() } }
        compose.onNodeWithText("Open editor").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Amount")).fetchSemanticsNodes().isNotEmpty() }
        box("Amount").performTextReplacement("77.25")
        lock()
        restore.emulateSavedInstanceStateRestore()
        waitFor("Not signed in")
        unlock()
        box("Amount").assertTextContains("77.25", substring = true)
    }

    // ---- Accounts, opened from Home's "Add account" ----

    @Composable
    private fun Accounts() = AccountsScreen(
        refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, startWithAdd = true,
        viewModel = accounts, correctionViewModel = correction,
    )

    private fun typeAnAccount() {
        compose.setContent { App { Accounts() } }
        waitFor("Opening balance")
        box("Name").performTextReplacement("Half typed account")
    }

    @Test
    fun anAccountFormOpenedFromHomeIsNotBlankedByTheUnlock() {
        typeAnAccount()
        lock()
        unlock()
        waitFor("Opening balance")
        box("Name").assertTextContains("Half typed account")
    }

    @Test
    fun signingInAgainClearsAScreenThatOnlyKeepsItsFormInMemory() {
        typeAnAccount()
        lock()
        compose.runOnIdle { harness.session.endSession(null) }
        compose.waitForIdle()
        compose.runOnIdle { assertNull(accounts.view.value.form) }
    }
}
