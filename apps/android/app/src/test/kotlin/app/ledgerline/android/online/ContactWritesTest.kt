package app.ledgerline.android.online

import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Contact
import app.ledgerline.api.CreateContact
import app.ledgerline.api.Money
import app.ledgerline.api.PaidThisMonth
import app.ledgerline.api.UpdateContact
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Ledger = "ledger-a"

/** Adding, editing, archiving, unarchiving and deleting a client: one idempotent call each, nothing kept on the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContactWritesTest {
    private val harness = OnlineHarness()

    @Before
    fun open() = harness.open()

    @After
    fun close() = harness.close()

    private fun contact(version: Int = 1, name: String = "Ana", archived: Boolean = false) = Contact(
        name, null, null, null, Stamp, Stamp, "client", id(60), Ledger, version, if (archived) Stamp else null,
        Money(0, "USD"), emptyList(), emptyList(), null, PaidThisMonth(Money(0, "USD"), emptyList()),
    )

    private fun json(value: Contact) = ApiJson.encodeToString(Contact.serializer(), value)

    private fun writes() = ContactWrites(harness.writer())

    private val contactsRoute = "/api/v1/ledgers/ledger-a/contacts"
    private val contactRoute = "$contactsRoute/${id(60)}"

    @Test
    fun addingAClientSendsItsDetailsWithTheKeyAndReturnsTheClientTheServerMade() = runBlocking {
        harness.route(contactsRoute) { harness.json(201, json(contact())) }
        val result = writes().create(Ledger, "cli-key-0001", CreateContact("Ana", email = "ana@example.com"))
        assertEquals(contact(), (result as Written.Done).value)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals(contactsRoute, sent.target)
        assertEquals("""{"name":"Ana","email":"ana@example.com"}""", sent.body)
        assertEquals("cli-key-0001", sent.idempotencyKey)
    }

    @Test
    fun anEditSendsEveryDetailAndTheVersion() = runBlocking {
        harness.route(contactRoute) { harness.json(200, json(contact(version = 5, name = "Anna"))) }
        val result = writes().update(Ledger, id(60), "cli-key-0002", UpdateContact("Anna", null, null, "Note", 4))
        assertEquals("Anna", (result as Written.Done).value.name)
        val sent = harness.recorded.single()
        assertEquals("PATCH", sent.method)
        assertEquals(contactRoute, sent.target)
        assertEquals("""{"name":"Anna","phone":null,"email":null,"note":"Note","expectedVersion":4}""", sent.body)
        assertEquals("cli-key-0002", sent.idempotencyKey)
    }

    @Test
    fun archivingAndUnarchivingSendTheVersion() = runBlocking {
        harness.route("$contactRoute/archive") { harness.json(200, json(contact(version = 5, archived = true))) }
        harness.route("$contactRoute/unarchive") { harness.json(200, json(contact(version = 6))) }
        assertEquals(Stamp, (writes().archive(Ledger, id(60), "cli-key-0003", 4) as Written.Done).value.archivedAt)
        assertEquals(null, (writes().unarchive(Ledger, id(60), "cli-key-0004", 5) as Written.Done).value.archivedAt)
        val (archive, unarchive) = harness.recorded
        assertEquals("POST", archive.method)
        assertEquals("$contactRoute/archive", archive.target)
        assertEquals("""{"expectedVersion":4}""", archive.body)
        assertEquals("cli-key-0003", archive.idempotencyKey)
        assertEquals("$contactRoute/unarchive", unarchive.target)
        assertEquals("""{"expectedVersion":5}""", unarchive.body)
        assertEquals("cli-key-0004", unarchive.idempotencyKey)
    }

    @Test
    fun deletingSendsTheVersionAndTheServerAnswersWithNothing() = runBlocking {
        harness.route(contactRoute) { harness.json(204, "") }
        assertEquals(Written.Done(Unit), writes().delete(Ledger, id(60), "cli-key-0005", 4))
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals(contactRoute, sent.target)
        assertEquals("""{"expectedVersion":4}""", sent.body)
        assertEquals("cli-key-0005", sent.idempotencyKey)
    }

    @Test
    fun theServersSentenceIsPassedOnForEveryWrite() = runBlocking {
        harness.route(".*") { harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"This client has a loan record. Archive the client instead.","errors":[]}""") }
        val refused = Written.Rejected(409, "This client has a loan record. Archive the client instead.")
        assertEquals(refused, writes().create(Ledger, "cli-key-0006", CreateContact("Ana")))
        assertEquals(refused, writes().update(Ledger, id(60), "cli-key-0007", UpdateContact("Ana", null, null, null, 1)))
        assertEquals(refused, writes().archive(Ledger, id(60), "cli-key-0008", 1))
        assertEquals(refused, writes().unarchive(Ledger, id(60), "cli-key-0009", 1))
        assertEquals(refused, writes().delete(Ledger, id(60), "cli-key-0010", 1))
    }

    @Test
    fun withoutAConnectionEveryWriteSaysOffline() = runBlocking {
        val offline = ContactWrites(harness.writer(harness.closedOrigin()))
        assertEquals(Written.Offline, offline.create(Ledger, "cli-key-0011", CreateContact("Ana")))
        assertEquals(Written.Offline, offline.update(Ledger, id(60), "cli-key-0012", UpdateContact("Ana", null, null, null, 1)))
        assertEquals(Written.Offline, offline.archive(Ledger, id(60), "cli-key-0013", 1))
        assertEquals(Written.Offline, offline.unarchive(Ledger, id(60), "cli-key-0014", 1))
        assertEquals(Written.Offline, offline.delete(Ledger, id(60), "cli-key-0015", 1))
    }
}
