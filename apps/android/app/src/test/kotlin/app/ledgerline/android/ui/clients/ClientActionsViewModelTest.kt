package app.ledgerline.android.ui.clients

import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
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

private const val Ledger = "ledger-a"
private const val Base = "/api/v1/ledgers/ledger-a/contacts/ana"
private val KeyPattern = Regex("^cliact-[A-Za-z0-9._:-]{4,124}$")

/** The client's actions menu and its three questions: the real mirror and clients against a mock server, and the real write path. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClientActionsViewModelTest {
    private val harness = OnlineHarness()
    private lateinit var viewModel: ClientActionsViewModel
    private val handle = SavedStateHandle()
    private val ana = contact("Ana", id = "ana", version = 4)

    private fun answer(value: Contact) = harness.json(200, ApiJson.encodeToString(Contact.serializer(), value))

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    private fun model(saved: SavedStateHandle = handle, origin: String? = null): ClientActionsViewModel {
        val writer = if (origin == null) harness.writer() else harness.writer(origin)
        return ClientActionsViewModel(harness.database.reads(), ContactWrites(writer), saved)
    }

    @Before
    fun open() {
        harness.open()
        runBlocking { MirrorStore(harness.database).replaceAll(Ledger, changes().toRows(Ledger), "c0", Stamp) }
        harness.route("$Base/archive") { answer(ana.copy(version = 5, archived = true)) }
        harness.route("$Base/unarchive") { answer(ana.copy(version = 6)) }
        harness.route(Base) { harness.json(204, "") }
        viewModel = model()
    }

    @After
    fun close() = harness.close()

    private fun Contact.copy(version: Int, archived: Boolean = false) = contact(name, id = id, version = version, archived = archived)

    private fun ask(action: ClientAction, client: Contact = ana): ClientAsk {
        viewModel.openMenu(client)
        viewModel.ask(action)
        harness.until { viewModel.question.value != null }
        return viewModel.question.value!!
    }

    private fun confirmed() {
        viewModel.confirm()
        harness.until { viewModel.question.value?.saving != true }
    }

    private fun writes() = harness.recorded

    // ---- the menu

    @Test
    fun aClientsMenuOpensAndCloses() {
        viewModel.openMenu(ana)
        assertEquals(ana, viewModel.menu.value)
        viewModel.closeMenu()
        assertNull(viewModel.menu.value)
        assertTrue(writes().isEmpty())
    }

    // ---- asking

    @Test
    fun askingClosesTheMenuShowsTheQuestionAndSendsNothing() {
        val asked = ask(ClientAction.Archive)
        assertEquals(ClientAsk(ClientAction.Archive, "ana", "Ana", 4), asked)
        assertNull(viewModel.menu.value)
        assertTrue(harness.quiet())
        assertTrue(writes().isEmpty())
    }

    @Test
    fun askingWithoutAMenuAsksNothing() {
        viewModel.ask(ClientAction.Delete)
        assertNull(viewModel.question.value)
    }

    @Test
    fun saidNoSendsNothingAndClosesTheQuestion() {
        ask(ClientAction.Delete)
        viewModel.dismiss()
        assertNull(viewModel.question.value)
        assertTrue(harness.quiet())
        assertTrue(writes().isEmpty())
        assertEquals(0, viewModel.reread.value)
    }

    @Test
    fun confirmingWithoutBeingAskedSendsNothing() {
        viewModel.confirm()
        assertTrue(harness.quiet())
        assertTrue(writes().isEmpty())
    }

    // ---- the three answers

    @Test
    fun archivingSendsTheVersionAndTheKeyAndReadsAgain() {
        ask(ClientAction.Archive)
        confirmed()
        harness.until { viewModel.question.value == null }
        val sent = writes().single()
        assertEquals("POST", sent.method)
        assertEquals("$Base/archive", sent.target)
        assertEquals("""{"expectedVersion":4}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals(1, viewModel.reread.value)
        assertNull(viewModel.deleted.value)
    }

    @Test
    fun unarchivingSendsTheVersionAndReadsAgain() {
        ask(ClientAction.Unarchive, contact("Ana", id = "ana", version = 5, archived = true))
        confirmed()
        harness.until { viewModel.question.value == null }
        val sent = writes().single()
        assertEquals("POST", sent.method)
        assertEquals("$Base/unarchive", sent.target)
        assertEquals("""{"expectedVersion":5}""", sent.body)
        assertEquals(1, viewModel.reread.value)
        assertNull(viewModel.deleted.value)
    }

    @Test
    fun deletingSendsTheVersionReadsAgainAndTellsTheScreenTheClientIsGone() {
        ask(ClientAction.Delete)
        confirmed()
        harness.until { viewModel.question.value == null }
        val sent = writes().single()
        assertEquals("DELETE", sent.method)
        assertEquals(Base, sent.target)
        assertEquals("""{"expectedVersion":4}""", sent.body)
        assertEquals(1, viewModel.reread.value)
        assertEquals("ana", viewModel.deleted.value)
    }

    @Test
    fun theScreenHavingLeftTheClientClearsTheRequest() {
        ask(ClientAction.Delete)
        confirmed()
        harness.until { viewModel.deleted.value != null }
        viewModel.deletedHandled()
        assertNull(viewModel.deleted.value)
    }

    // ---- what goes wrong

    @Test
    fun aDeleteTheServerRefusesShowsItsSentenceAndTheQuestionStays() {
        harness.route(Base) { problem(409, "Delete connected services first, or archive this client to keep their history.") }
        ask(ClientAction.Delete)
        confirmed()
        val shown = viewModel.question.value!!
        assertEquals(WriteError.Rejected("Delete connected services first, or archive this client to keep their history."), shown.error)
        assertFalse(shown.saving)
        assertNull(viewModel.deleted.value)
    }

    @Test
    fun aClientWithALoanRecordIsRefusedWithItsOwnSentence() {
        harness.route(Base) { problem(409, "This client has a loan record. Archive the client instead.") }
        ask(ClientAction.Delete)
        confirmed()
        assertEquals(WriteError.Rejected("This client has a loan record. Archive the client instead."), viewModel.question.value!!.error)
    }

    @Test
    fun aStaleAnswerShowsTheSentenceAndTheScreenReadsAgain() {
        harness.route("$Base/archive") { problem(409, "This client already has that archive state.") }
        ask(ClientAction.Archive)
        confirmed()
        assertEquals(WriteError.Rejected("This client already has that archive state."), viewModel.question.value!!.error)
        assertEquals(1, viewModel.reread.value)
    }

    @Test
    fun aRefusalThatIsNotStaleDoesNotReadAgain() {
        harness.route("$Base/archive") { problem(422, "Not allowed.") }
        ask(ClientAction.Archive)
        confirmed()
        assertEquals(WriteError.Rejected("Not allowed."), viewModel.question.value!!.error)
        assertEquals(0, viewModel.reread.value)
    }

    @Test
    fun withoutAConnectionItSaysSoAndTheQuestionStays() {
        viewModel = model(origin = "http://127.0.0.1:1/")
        ask(ClientAction.Archive)
        confirmed()
        assertEquals(WriteError.Offline, viewModel.question.value!!.error)
    }

    // ---- the keys

    // The keys are compared without dismissing in between, so only what the key is made of can tell them apart.
    private fun askAgain(action: ClientAction, client: Contact) {
        viewModel.openMenu(client)
        viewModel.ask(action)
    }

    @Test
    fun aRetryKeepsItsKey() {
        harness.route("$Base/archive") { harness.json(500, "{}") }
        ask(ClientAction.Archive)
        confirmed()
        confirmed()
        val keys = writes().map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertEquals(keys[0], keys[1])
    }

    @Test
    fun anotherVersionGetsAnotherKey() {
        harness.route("$Base/archive") { harness.json(500, "{}") }
        ask(ClientAction.Archive)
        confirmed()
        askAgain(ClientAction.Archive, contact("Ana", id = "ana", version = 9))
        confirmed()
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun archiveAndUnarchiveOfTheSameVersionDoNotShareAKey() {
        harness.route("$Base/archive") { harness.json(500, "{}") }
        harness.route("$Base/unarchive") { harness.json(500, "{}") }
        ask(ClientAction.Archive)
        confirmed()
        askAgain(ClientAction.Unarchive, ana)
        confirmed()
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun theSameActionOnAnotherClientDoesNotShareAKey() {
        harness.route("$Base/archive") { harness.json(500, "{}") }
        harness.route("/api/v1/ledgers/ledger-a/contacts/bo/archive") { harness.json(500, "{}") }
        ask(ClientAction.Archive)
        confirmed()
        askAgain(ClientAction.Archive, contact("Bo", id = "bo", version = 4))
        confirmed()
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aDoneWriteForgetsItsKey() {
        ask(ClientAction.Archive)
        confirmed()
        harness.until { viewModel.question.value == null }
        askAgain(ClientAction.Archive, ana)
        confirmed()
        harness.until { writes().size == 2 && viewModel.question.value == null }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aMenuDoesNotOpenWhileAWriteIsOnItsWay() {
        harness.route(Base) { Thread.sleep(300); harness.json(204, "") }
        ask(ClientAction.Delete)
        viewModel.confirm()
        harness.until { viewModel.question.value?.saving == true }
        viewModel.openMenu(contact("Bo", id = "bo"))
        assertNull(viewModel.menu.value)
        harness.until { viewModel.question.value == null }
    }

    @Test
    fun aDismissedQuestionForgetsItsKey() {
        harness.route("$Base/archive") { harness.json(500, "{}") }
        ask(ClientAction.Archive)
        confirmed()
        viewModel.dismiss()
        ask(ClientAction.Archive)
        confirmed()
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun theRetryKeyComesBackAfterTheAppWasEnded() {
        harness.route("$Base/archive") { harness.json(500, "{}") }
        ask(ClientAction.Archive)
        confirmed()
        val back = model(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }))
        back.openMenu(ana)
        back.ask(ClientAction.Archive)
        harness.until { back.question.value != null }
        back.confirm()
        harness.until { writes().size == 2 }
        assertEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aSecondConfirmWhileSendingSendsNothingMore() {
        harness.route(Base) { Thread.sleep(300); harness.json(204, "") }
        ask(ClientAction.Delete)
        viewModel.confirm()
        harness.until { viewModel.question.value?.saving == true }
        viewModel.confirm()
        harness.until { viewModel.question.value == null }
        assertEquals(1, writes().size)
    }

    @Test
    fun theQuestionCannotBeDismissedWhileSending() {
        harness.route(Base) { Thread.sleep(300); harness.json(204, "") }
        ask(ClientAction.Delete)
        viewModel.confirm()
        harness.until { viewModel.question.value?.saving == true }
        viewModel.dismiss()
        assertNotEquals(null, viewModel.question.value)
        harness.until { viewModel.question.value == null }
    }
}
