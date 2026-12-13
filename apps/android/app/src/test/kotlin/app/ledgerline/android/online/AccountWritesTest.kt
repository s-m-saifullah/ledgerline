package app.ledgerline.android.online

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.toRow
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.Account
import app.ledgerline.api.ApiJson
import app.ledgerline.api.CreateAccount
import app.ledgerline.api.DefaultFee
import app.ledgerline.api.Money
import app.ledgerline.api.UpdateAccount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Ledger = "ledger-a"

/** Making, editing, archiving and deleting an account: the server's account goes into the mirror as a pull would put it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountWritesTest {
    private val harness = OnlineHarness()

    @Before
    fun open() = harness.open()

    @After
    fun close() = harness.close()

    private fun account(
        version: Int = 1,
        name: String = "Everyday",
        type: String = "bank",
        archived: Boolean = false,
        opening: Long = 2_500,
        bonusBps: Long? = null,
        bonusCategory: String? = null,
        feeCategory: String? = null,
        fee: DefaultFee? = null,
        contactId: String? = null,
    ) = Account(
        id(60), Ledger, name, type, "USD", Money(opening, "USD"), bonusBps, bonusCategory, feeCategory, fee, contactId,
        Money(opening, "USD"), if (archived) Stamp else null, version, Stamp, Stamp,
    )

    private fun accountJson(value: Account) = ApiJson.encodeToString(Account.serializer(), value)

    private fun row(version: Int = 3, name: String = "Everyday", archived: Boolean = false) =
        AccountRow(Ledger, id(60), version, Stamp, Stamp, null, name, "bank", "USD", 2_500, "USD", null, null, null, null, null, null, null, if (archived) Stamp else null)

    private fun writes() = AccountWrites(harness.writer(), MirrorStore(harness.database))

    private val accountsRoute = "/api/v1/ledgers/ledger-a/accounts"
    private val accountRoute = "$accountsRoute/${id(60)}"

    private suspend fun stored() = harness.database.dao().allAccounts(Ledger).single()

    // The reply as a mirror row.

    @Test
    fun theReplyBecomesAMirrorRowWithTheSameFields() {
        val row = account(version = 2, name = "Savings", type = "savings", archived = true, opening = -400).toRow()
        assertEquals(AccountRow(Ledger, id(60), 2, Stamp, Stamp, null, "Savings", "savings", "USD", -400, "USD", null, null, null, null, null, null, null, Stamp), row)
    }

    @Test
    fun theBonusAndTheFeeAreKeptAsThePullCarriesThem() {
        val fixed = account(bonusBps = 250, bonusCategory = id(7), feeCategory = id(8), fee = DefaultFee(amount = Money(200, "USD"))).toRow()
        assertEquals(250L, fixed.inboundBonusBps)
        assertEquals(id(7), fixed.bonusCategoryId)
        assertEquals(id(8), fixed.feeCategoryId)
        assertEquals(200L, fixed.defaultFeeAmount)
        assertEquals("USD", fixed.defaultFeeCurrency)
        assertNull(fixed.defaultFeeBps)
        val percent = account(fee = DefaultFee(basisPoints = 150)).toRow()
        assertEquals(150L, percent.defaultFeeBps)
        assertNull(percent.defaultFeeAmount)
        assertNull(percent.defaultFeeCurrency)
        val none = account().toRow()
        assertNull(none.defaultFeeAmount)
        assertNull(none.defaultFeeBps)
    }

    @Test
    fun aClientsBalanceAccountKeepsItsContact() {
        assertEquals(id(9), account(contactId = id(9)).toRow().contactId)
    }

    // Making one.

    @Test
    fun theAccountTheServerMadeIsReturnedAndKept() = runBlocking {
        harness.route(accountsRoute) { harness.json(201, accountJson(account())) }
        val result = writes().create(Ledger, "acct-key-0001", CreateAccount("Everyday", "bank", Money(2_500, "USD")))
        val row = (result as Written.Done).value
        assertEquals(account().toRow(), row)
        assertEquals(listOf(row), harness.database.dao().allAccounts(Ledger))
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals(accountsRoute, sent.target)
        assertEquals("""{"name":"Everyday","type":"bank","openingBalance":{"amount":2500,"currency":"USD"}}""", sent.body)
        assertEquals("acct-key-0001", sent.idempotencyKey)
    }

    @Test
    fun anOlderCopyNeverReplacesANewerOne() = runBlocking {
        val store = MirrorStore(harness.database)
        store.putAccount(row(version = 3, name = "Three"))
        store.putAccount(row(version = 2, name = "Two"))
        assertEquals(listOf("Three"), harness.database.dao().allAccounts(Ledger).map { it.name })
    }

    @Test
    fun aNewerCopyReplacesAnOlderOne() = runBlocking {
        val store = MirrorStore(harness.database)
        store.putAccount(row(version = 1, name = "One"))
        store.putAccount(row(version = 2, name = "Two"))
        assertEquals(listOf("Two"), harness.database.dao().allAccounts(Ledger).map { it.name })
    }

    @Test
    fun whatWentWrongPassesThroughAndNothingIsKept() = runBlocking {
        harness.route(accountsRoute) { harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"Choose an active account.","errors":[]}""") }
        val body = CreateAccount("Everyday", "bank", Money(0, "USD"))
        assertEquals(Written.Rejected(409, "Choose an active account."), writes().create(Ledger, "acct-key-0002", body))
        assertTrue(harness.database.dao().allAccounts(Ledger).isEmpty())
        val offline = AccountWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database)).create(Ledger, "acct-key-0003", body)
        assertEquals(Written.Offline, offline)
        assertTrue(harness.database.dao().allAccounts(Ledger).isEmpty())
    }

    // Edit, archive, unarchive and delete.

    @Test
    fun anEditSendsOnlyWhatChangedAndTheVersionAndTheMirrorTakesTheNewRow() = runBlocking {
        MirrorStore(harness.database).putAccount(row())
        harness.route(accountRoute) { harness.json(200, accountJson(account(version = 4, name = "Cash"))) }
        val result = writes().update(Ledger, id(60), "acct-key-0010", UpdateAccount(3, name = "Cash"))
        assertEquals("Cash", (result as Written.Done).value.name)
        val sent = harness.recorded.single()
        assertEquals("PATCH", sent.method)
        assertEquals(accountRoute, sent.target)
        assertEquals("""{"expectedVersion":3,"name":"Cash"}""", sent.body)
        assertEquals("acct-key-0010", sent.idempotencyKey)
        assertEquals(4, stored().version)
        assertEquals("Cash", stored().name)
    }

    @Test
    fun archivingSendsTheVersionAndTheMirrorShowsTheAccountArchived() = runBlocking {
        MirrorStore(harness.database).putAccount(row())
        harness.route("$accountRoute/archive") { harness.json(200, accountJson(account(version = 4, archived = true))) }
        val result = writes().archive(Ledger, id(60), "acct-key-0011", 3)
        assertEquals(Stamp, (result as Written.Done).value.archivedAt)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$accountRoute/archive", sent.target)
        assertEquals("""{"expectedVersion":3}""", sent.body)
        assertEquals(Stamp, stored().archivedAt)
        assertEquals(4, stored().version)
    }

    @Test
    fun unarchivingSendsTheVersionAndTheMirrorShowsTheAccountActive() = runBlocking {
        MirrorStore(harness.database).putAccount(row(archived = true))
        harness.route("$accountRoute/unarchive") { harness.json(200, accountJson(account(version = 4))) }
        val result = writes().unarchive(Ledger, id(60), "acct-key-0012", 3)
        assertNull((result as Written.Done).value.archivedAt)
        val sent = harness.recorded.single()
        assertEquals("$accountRoute/unarchive", sent.target)
        assertEquals("""{"expectedVersion":3}""", sent.body)
        assertNull(stored().archivedAt)
    }

    @Test
    fun deletingSendsTheVersionAndLeavesATombstoneInTheMirror() = runBlocking {
        MirrorStore(harness.database).putAccount(row())
        harness.route(accountRoute) { harness.json(204, "") }
        val result = writes().delete(Ledger, row(), "acct-key-0013")
        assertEquals(Written.Done(Unit), result)
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals(accountRoute, sent.target)
        assertEquals("""{"expectedVersion":3}""", sent.body)
        val tombstone = stored()
        assertEquals(4, tombstone.version)
        assertTrue(tombstone.deletedAt != null)
        assertTrue(harness.database.reads().liveAccounts(Ledger).first().isEmpty())
    }

    @Test
    fun aRefusedDeleteLeavesTheAccountAlone() = runBlocking {
        MirrorStore(harness.database).putAccount(row())
        harness.route(accountRoute) { harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"This account still has transactions.","errors":[]}""") }
        assertEquals(Written.Rejected(409, "This account still has transactions."), writes().delete(Ledger, row(), "acct-key-0014"))
        assertEquals(3, stored().version)
        assertNull(stored().deletedAt)
    }

    @Test
    fun everyWriteTellsWhatWentWrongAndChangesNothing() = runBlocking {
        MirrorStore(harness.database).putAccount(row())
        val problem = harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"Changed.","errors":[]}""")
        harness.route(".*") { problem }
        assertEquals(Written.Rejected(409, "Changed."), writes().update(Ledger, id(60), "acct-key-0015", UpdateAccount(3, name = "Cash")))
        assertEquals(Written.Rejected(409, "Changed."), writes().archive(Ledger, id(60), "acct-key-0016", 3))
        assertEquals(Written.Rejected(409, "Changed."), writes().unarchive(Ledger, id(60), "acct-key-0017", 3))
        val offline = AccountWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database))
        assertEquals(Written.Offline, offline.update(Ledger, id(60), "acct-key-0018", UpdateAccount(3, name = "Cash")))
        assertEquals(Written.Offline, offline.archive(Ledger, id(60), "acct-key-0019", 3))
        assertEquals(Written.Offline, offline.unarchive(Ledger, id(60), "acct-key-0020", 3))
        assertEquals(Written.Offline, offline.delete(Ledger, row(), "acct-key-0021"))
        assertEquals(row(), stored())
    }
}
