package app.ledgerline.android.ui.loans

import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.LoanWrites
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
import app.ledgerline.android.ui.clients.contact
import app.ledgerline.android.ui.clients.loan
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
import app.ledgerline.api.SyncResponse
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Ledger = "ledger-a"
private const val Sam = "/api/v1/ledgers/ledger-a/contacts/sam"

/** Rename, archive, unarchive and deleting a loan (the web's `PersonDialog` and `RemoveLoanDialog`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LoanPersonViewModelTest {
    private val harness = OnlineHarness()
    private val pulls = AtomicInteger()
    private lateinit var viewModel: LoanPersonViewModel

    private val sam = contact("Sam Rivera", id = "sam", origin = "loan", phone = "555", email = "you@example.com", note = "Friend", version = 4)
    private val usd = loan("USD", 2_500, 2_500).copy(accountId = id(5), version = 7)

    private fun model(saved: SavedStateHandle = SavedStateHandle()): LoanPersonViewModel {
        val database = harness.database
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse {
                pulls.incrementAndGet()
                return page()
            }
        }
        val engine = SyncEngine(source, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val runner = SyncRunner(engine, PushEngine(FakeServer(), outboxFor(database), lock), FakeLookup(), choice, harness.session)
        val sync = SyncCoordinator(harness.session, runner, engine, FakeScheduler(), choice, FakeClock())
        val writer = harness.writer()
        return LoanPersonViewModel(database.reads(), ContactWrites(writer), LoanWrites(writer), sync, saved)
    }

    private fun seed(entries: Int = 0) = runBlocking {
        MirrorStore(harness.database).replaceAll(
            Ledger,
            changes(
                accounts = listOf(account(5, name = "Sam balance", contactId = "sam")),
                transactions = (1..entries).map { entry(it, accountN = 5, kind = "transfer") },
            ).toRows(Ledger),
            "c0", Stamp,
        )
    }

    private fun answer() = harness.json(200, ApiJson.encodeToString(Contact.serializer(), sam))

    @Before
    fun open() {
        harness.open()
        seed()
        viewModel = model()
    }

    @After
    fun close() = harness.close()

    private fun ask(task: PersonTask, on: LoanPersonViewModel = viewModel): PersonUi {
        on.open(task, sam, usd.takeIf { task == PersonTask.Delete })
        harness.until { on.sheet.value != null && (task != PersonTask.Delete || on.sheet.value!!.ask.dates != null) }
        return on.sheet.value!!
    }

    private fun writes() = harness.recorded.filter { it.method != "GET" }

    private fun confirmed() {
        viewModel.confirm()
        harness.until { viewModel.sheet.value?.saving != true }
    }

    @Test
    fun aRenameKeepsTheOtherDetailsAndSendsTheVersion() {
        harness.route(Sam) { answer() }
        assertEquals("Sam Rivera", ask(PersonTask.Rename).ask.typed)
        viewModel.type("  Sam R  ")
        confirmed()
        harness.until { viewModel.sheet.value == null }
        val write = writes().single()
        assertEquals("PATCH", write.method)
        assertEquals("""{"name":"Sam R","phone":"555","email":"you@example.com","note":"Friend","expectedVersion":4}""", write.body)
        assertEquals(1, viewModel.reread.value)
        harness.until { pulls.get() >= 1 }
    }

    @Test
    fun anEmptyNameIsSaidAndNothingIsSent() {
        ask(PersonTask.Rename)
        viewModel.type("   ")
        viewModel.confirm()
        assertTrue(viewModel.sheet.value!!.nameMissing)
        Thread.sleep(300)
        assertTrue(writes().isEmpty())
    }

    @Test
    fun archivingAndUnarchivingSendTheVersion() {
        harness.route("$Sam/archive") { answer() }
        ask(PersonTask.Archive)
        confirmed()
        harness.until { viewModel.sheet.value == null }
        harness.route("$Sam/unarchive") { answer() }
        ask(PersonTask.Unarchive)
        confirmed()
        harness.until { viewModel.sheet.value == null }
        assertEquals(listOf("$Sam/archive", "$Sam/unarchive"), writes().map { it.target })
        assertEquals(listOf("""{"expectedVersion":4}""", """{"expectedVersion":4}"""), writes().map { it.body })
        assertEquals(2, viewModel.reread.value)
    }

    @Test
    fun deletingALoanWithNoEntriesSendsItsVersion() {
        harness.route("$Sam/loans/${id(5)}") { harness.json(204, "") }
        assertEquals(emptyList<String>(), ask(PersonTask.Delete).ask.dates)
        confirmed()
        harness.until { viewModel.sheet.value == null }
        assertEquals("DELETE", writes().single().method)
        assertEquals("""{"expectedVersion":7}""", writes().single().body)
        assertEquals(1, viewModel.reread.value)
    }

    @Test
    fun aLoanThatEntriesStillUseListsTheirDatesAndSendsNothing() {
        seed(entries = 2)
        val asked = ask(PersonTask.Delete).ask
        assertEquals(listOf("2026-10-20", "2026-10-20"), asked.dates)
        assertEquals(false, asked.more)
        viewModel.confirm()
        Thread.sleep(300)
        assertTrue(writes().isEmpty())
    }

    @Test
    fun onlyFiftyDatesAreListed() {
        seed(entries = 51)
        val asked = ask(PersonTask.Delete).ask
        assertEquals(50, asked.dates!!.size)
        assertEquals(true, asked.more)
    }

    @Test
    fun aRefusalKeepsTheQuestionWithTheServersSentenceAndAStaleOneReadsAgain() {
        harness.route("$Sam/loans/${id(5)}") {
            harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"A recurring rule uses it.","errors":[]}""")
        }
        ask(PersonTask.Delete)
        confirmed()
        assertEquals(WriteError.Rejected("A recurring rule uses it."), viewModel.sheet.value!!.error)
        assertEquals(1, viewModel.reread.value)
    }

    @Test
    fun aRetryCarriesTheSameKeyAndANewQuestionDoesNot() {
        harness.route("$Sam/archive") { harness.json(500) }
        ask(PersonTask.Archive)
        confirmed()
        confirmed()
        harness.until { writes().size == 2 }
        assertEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
        viewModel.dismiss()
        assertNull(viewModel.sheet.value)
        ask(PersonTask.Archive)
        confirmed()
        harness.until { writes().size == 3 }
        assertNotEquals(writes()[0].idempotencyKey, writes()[2].idempotencyKey)
    }

    @Test
    fun aQuestionThatWasDismissedLeavesNothingBehind() {
        harness.route("$Sam/archive") { harness.json(500) }
        val handle = SavedStateHandle()
        viewModel = model(handle)
        ask(PersonTask.Archive)
        confirmed()
        viewModel.dismiss()
        assertEquals(emptySet<String>(), handle.keys())
    }

    @Test
    fun aTypedNameComesBackAfterTheAppIsEnded() {
        val handle = SavedStateHandle()
        val first = model(handle)
        ask(PersonTask.Rename, first)
        first.type("Sammy")
        val back = model(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }))
        harness.until { back.sheet.value != null }
        assertEquals("Sammy", back.sheet.value!!.ask.typed)
    }
}
