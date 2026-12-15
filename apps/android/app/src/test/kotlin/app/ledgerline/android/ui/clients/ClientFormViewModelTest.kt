package app.ledgerline.android.ui.clients

import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
import app.ledgerline.api.SyncResponse
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

private const val Ledger = "ledger-a"
private const val ContactsPath = "/api/v1/ledgers/ledger-a/contacts"
private val KeyPattern = Regex("^cli-[A-Za-z0-9._:-]{4,124}$")

/** The Add and Edit client sheet's logic: the real mirror and clients against a mock server, and the real write path. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClientFormViewModelTest {
    private val harness = OnlineHarness()
    private val pulls = AtomicInteger()
    private lateinit var viewModel: ClientFormViewModel
    private val handle = SavedStateHandle()

    private val ana = contact("Ana", phone = "555", email = "ana@example.com", note = "Hi", id = "ana", version = 4)
    private val anaPath = "$ContactsPath/ana"

    private fun answer(status: Int, value: Contact) = harness.json(status, ApiJson.encodeToString(Contact.serializer(), value))

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    private fun syncStub(): SyncCoordinator {
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse {
                pulls.incrementAndGet()
                return page()
            }
        }
        val engine = SyncEngine(source, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val outbox = outboxFor(harness.database)
        return SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
    }

    private fun model(saved: SavedStateHandle = handle, origin: String? = null): ClientFormViewModel {
        val writer = if (origin == null) harness.writer() else harness.writer(origin)
        return ClientFormViewModel(harness.database.reads(), ContactWrites(writer), syncStub(), saved)
    }

    /** What Android brings back after the process died: the same saved values in a new handle. */
    private fun restarted() = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })

    @Before
    fun open() {
        harness.open()
        runBlocking { MirrorStore(harness.database).replaceAll(Ledger, changes().toRows(Ledger), "c0", Stamp) }
        harness.route(ContactsPath) { answer(201, contact("Ana", id = "new-ana")) }
        harness.route(anaPath) { answer(200, ana.copy(version = 5)) }
        viewModel = model()
    }

    @After
    fun close() = harness.close()

    private fun ui() = viewModel.sheet.value!!

    private fun openAdd() {
        viewModel.openAdd()
        harness.until { viewModel.sheet.value != null }
    }

    private fun openEdit(client: Contact = ana) {
        viewModel.openEdit(client)
        harness.until { viewModel.sheet.value != null }
    }

    private fun saved() {
        viewModel.save()
        harness.until { viewModel.sheet.value?.saving != true }
    }

    private fun writes() = harness.recorded.filter { it.method == "POST" || it.method == "PATCH" }

    // ---- opening

    @Test
    fun addOpensAnEmptySheetAndSendsNothing() {
        openAdd()
        assertEquals(ClientFormUi(ClientForm()), ui())
        assertTrue(harness.quiet())
        assertTrue(writes().isEmpty())
    }

    @Test
    fun editOpensTheSheetWithTheClientAsThePhoneHoldsIt() {
        openEdit()
        assertEquals(ClientFormUi(clientFormFor(ana)), ui())
        assertTrue(writes().isEmpty())
    }

    @Test
    fun openingAgainStartsOverAndForgetsTheLastKeys() {
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        viewModel.close()
        openAdd()
        assertEquals(ClientFormUi(ClientForm()), ui())
    }

    // ---- typing

    @Test
    fun aChangeIsTakenAndClearsTheLastError() {
        harness.route(ContactsPath) { problem(422, "Not allowed.") }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        assertNotEquals(null, ui().error)
        viewModel.edit { it.withNote("x") }
        assertEquals(ClientForm(name = "Ana", note = "x"), ui().form)
        assertNull(ui().error)
    }

    @Test
    fun theProblemsStayShownWhileTheFormIsFixed() {
        openAdd()
        viewModel.save()
        assertTrue(ui().showProblems)
        viewModel.edit { it.withName("A") }
        assertTrue(ui().showProblems)
    }

    @Test
    fun nothingIsChangedWhileAClientIsBeingSent() {
        harness.route(ContactsPath) { Thread.sleep(300); answer(201, contact("Ana", id = "new-ana")) }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        viewModel.save()
        harness.until { ui().saving }
        viewModel.edit { it.withName("Bo") }
        assertEquals("Ana", ui().form.name)
        harness.until { viewModel.sheet.value == null }
    }

    // ---- saving an add

    @Test
    fun aFormWithProblemsSendsNothingAndSaysWhatIsWrong() {
        openAdd()
        viewModel.save()
        assertTrue(ui().showProblems)
        assertFalse(ui().saving)
        assertTrue(harness.quiet())
        assertTrue(writes().isEmpty())
    }

    @Test
    fun noProblemIsSaidUntilASaveHasBeenTried() {
        openAdd()
        viewModel.edit { it.withEmail("x") }
        assertFalse(ui().showProblems)
    }

    @Test
    fun anAddSendsOneWriteWithItsDetailsAndAKey() {
        openAdd()
        viewModel.edit { it.withName(" Ana ").withEmail("ana@example.com") }
        saved()
        val sent = writes().single()
        assertEquals("POST", sent.method)
        assertEquals(ContactsPath, sent.target)
        assertEquals("""{"name":"Ana","email":"ana@example.com"}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
    }

    @Test
    fun anAddedClientClosesTheSheetAndAsksTheScreenToOpenIt() {
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        harness.until { viewModel.sheet.value == null }
        assertEquals("new-ana", viewModel.went.value)
        assertEquals(1, viewModel.reread.value)
    }

    @Test
    fun theScreenHavingOpenedTheClientClearsTheRequest() {
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        harness.until { viewModel.went.value != null }
        viewModel.wentHandled()
        assertNull(viewModel.went.value)
    }

    @Test
    fun anAddIsNotAPullBecauseNothingOnThePhoneChanged() {
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        harness.until { viewModel.sheet.value == null }
        Thread.sleep(300)
        assertEquals(0, pulls.get())
    }

    // ---- saving an edit

    @Test
    fun anEditSendsEveryDetailAndTheVersionThePhoneHeld() {
        openEdit()
        viewModel.edit { it.withPhone("556") }
        saved()
        val sent = writes().single()
        assertEquals("PATCH", sent.method)
        assertEquals(anaPath, sent.target)
        assertEquals("""{"name":"Ana","phone":"556","email":"ana@example.com","note":"Hi","expectedVersion":4}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
    }

    @Test
    fun aSavedEditClosesTheSheetAndReadsAgainButDoesNotOpenAnything() {
        openEdit()
        viewModel.edit { it.withPhone("556") }
        saved()
        harness.until { viewModel.sheet.value == null }
        assertNull(viewModel.went.value)
        assertEquals(1, viewModel.reread.value)
    }

    @Test
    fun anEditThatChangesNothingSendsNothingAndTheSheetStays() {
        openEdit()
        viewModel.save()
        assertTrue(harness.quiet())
        assertTrue(writes().isEmpty())
        assertNotEquals(null, viewModel.sheet.value)
    }

    @Test
    fun aRenameStartsASyncBecauseTheServerRenamesTheClientsBalanceAccounts() {
        openEdit()
        viewModel.edit { it.withName("Anna") }
        saved()
        harness.until { viewModel.sheet.value == null }
        harness.until { pulls.get() >= 1 }
        assertTrue(pulls.get() >= 1)
    }

    @Test
    fun anEditThatKeepsTheNameStartsNoSync() {
        openEdit()
        viewModel.edit { it.withNote("Bye") }
        saved()
        harness.until { viewModel.sheet.value == null }
        Thread.sleep(300)
        assertEquals(0, pulls.get())
    }

    // ---- what goes wrong

    @Test
    fun aRefusalShowsTheServersSentenceAndKeepsTheSheetAndWhatWasTyped() {
        harness.route(ContactsPath) { problem(422, "Name is not allowed.") }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        assertEquals(WriteError.Rejected("Name is not allowed."), ui().error)
        assertEquals("Ana", ui().form.name)
        assertFalse(ui().saving)
        assertEquals(0, viewModel.reread.value)
    }

    @Test
    fun aStaleAnswerAlsoReadsAgain() {
        harness.route(anaPath) { problem(409, "This client changed.") }
        openEdit()
        viewModel.edit { it.withNote("Bye") }
        saved()
        assertEquals(WriteError.Rejected("This client changed."), ui().error)
        assertEquals(1, viewModel.reread.value)
        harness.route(anaPath) { problem(404, "Client not found.") }
    }

    @Test
    fun withoutAConnectionItSaysSoAndKeepsTheSheet() {
        viewModel = model(origin = "http://127.0.0.1:1/")
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        assertEquals(WriteError.Offline, ui().error)
        assertEquals("Ana", ui().form.name)
    }

    // ---- the keys

    @Test
    fun aRetryOfTheSameFormKeepsItsKeyAndAChangedFormGetsAnother() {
        harness.route(ContactsPath) { harness.json(500, "{}") }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        viewModel.save()
        harness.until { writes().size == 2 && viewModel.sheet.value?.saving != true }
        viewModel.edit { it.withName("Anna") }
        viewModel.save()
        harness.until { writes().size == 3 && viewModel.sheet.value?.saving != true }
        val keys = writes().map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun anEditAndAnAddOfTheSameTextDoNotShareAKey() {
        harness.route(ContactsPath) { harness.json(500, "{}") }
        harness.route(anaPath) { harness.json(500, "{}") }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        viewModel.close()
        openEdit()
        viewModel.edit { it.withName("Ana").withNote("Bye") }
        saved()
        val keys = writes().map { it.idempotencyKey }
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun theSameChangeToAnotherClientDoesNotShareAKey() {
        harness.route(anaPath) { harness.json(500, "{}") }
        harness.route("$ContactsPath/bo") { harness.json(500, "{}") }
        openEdit()
        viewModel.edit { it.withNote("Bye") }
        saved()
        viewModel.close()
        val bo = contact("Ana", phone = "555", email = "ana@example.com", note = "Hi", id = "bo", version = 4)
        openEdit(bo)
        viewModel.edit { it.withNote("Bye") }
        saved()
        val keys = writes().map { it.idempotencyKey }
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun aSavedClientForgetsItsKey() {
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        harness.until { viewModel.sheet.value == null }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        harness.until { writes().size == 2 && viewModel.sheet.value == null }
        val keys = writes().map { it.idempotencyKey }
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun theSheetCannotBeClosedWhileAClientIsBeingSent() {
        harness.route(ContactsPath) { Thread.sleep(300); answer(201, contact("Ana", id = "new-ana")) }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        viewModel.save()
        harness.until { ui().saving }
        viewModel.close()
        assertNotEquals(null, viewModel.sheet.value)
        harness.until { viewModel.sheet.value == null }
    }

    @Test
    fun aSecondSaveWhileSendingSendsNothingMore() {
        harness.route(ContactsPath) { Thread.sleep(300); answer(201, contact("Ana", id = "new-ana")) }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        viewModel.save()
        harness.until { ui().saving }
        viewModel.save()
        harness.until { viewModel.sheet.value == null }
        assertEquals(1, writes().size)
    }

    // ---- surviving Android ending the app

    @Test
    fun whatWasTypedComesBackAfterTheAppWasEnded() {
        openAdd()
        viewModel.edit { it.withName("Ana").withNote("Hi") }
        val back = model(restarted())
        harness.until { back.sheet.value != null }
        assertEquals(ClientForm(name = "Ana", note = "Hi"), back.sheet.value!!.form)
    }

    @Test
    fun anEditComesBackAsAnEditWithItsVersion() {
        openEdit()
        viewModel.edit { it.withNote("Bye") }
        val back = model(restarted())
        harness.until { back.sheet.value != null }
        assertEquals(4, back.sheet.value!!.form.editing!!.version)
        assertEquals("Bye", back.sheet.value!!.form.note)
    }

    @Test
    fun theRetryKeyComesBackToo() {
        harness.route(ContactsPath) { harness.json(500, "{}") }
        openAdd()
        viewModel.edit { it.withName("Ana") }
        saved()
        val back = model(restarted())
        harness.until { back.sheet.value != null }
        back.save()
        harness.until { writes().size == 2 }
        assertEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aDraftOfAnotherLedgerIsNeverShownAndItsKeysAreForgotten() {
        val other = SavedStateHandle(mapOf("client" to """{"ledgerId":"ledger-z","form":{"name":"Ana"}}""", "keys" to """{"abc":"cli-old-key-0001"}"""))
        val back = model(other)
        Thread.sleep(500)
        assertNull(back.sheet.value)
        assertNull(other.get<String>("keys"))
    }

    @Test
    fun aClosedSheetLeavesNothingToBringBack() {
        openAdd()
        viewModel.edit { it.withName("Ana") }
        viewModel.close()
        val back = model(restarted())
        Thread.sleep(300)
        assertNull(back.sheet.value)
    }
}
