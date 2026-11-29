package app.ledgerline.android.overlay

import app.ledgerline.android.mirror.CurrencyTotal
import app.ledgerline.android.mirror.EntryFilters
import app.ledgerline.android.mirror.MirrorDatabase
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.filteredTotals
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.tagLink
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.json
import app.ledgerline.android.outbox.memoryDatabase
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.api.Money
import app.ledgerline.api.SyncPushResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The lists and balances the screens show, with changes not yet sent laid over the real Room mirror. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LedgerViewTest {
    private lateinit var database: MirrorDatabase
    private lateinit var outbox: OutboxStore
    private lateinit var view: LedgerView
    private val ledger = "ledger-a"

    @Before
    fun open() = runBlocking {
        database = memoryDatabase()
        outbox = outboxFor(database)
        view = LedgerView(database.reads(), database.dao(), database.outbox())
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(account(1, name = "Checking", openingAmount = 10_000), account(2, name = "Cash")),
                tags = listOf(tag(30, name = "work")),
                transactions = listOf(
                    entry(10, accountN = 1, amount = -1_000, payee = "Grocer").copy(date = "2026-10-20"),
                    entry(11, accountN = 1, amount = -500, payee = "Cinema").copy(date = "2026-10-19"),
                ),
                links = listOf(tagLink(40, 10, 30)),
            ).toRows(ledger),
            "c",
            Stamp,
        )
    }

    @After
    fun close() = database.close()

    private suspend fun balances() = view.accounts(ledger).first().associate { it.name to it.balance }

    private fun newEntry(account: Int, amount: Long, payee: String, date: String = "2026-10-21", status: String = "cleared") = buildJsonObject {
        put("accountId", id(account)); put("categoryId", null as String?); put("kind", if (amount < 0) "expense" else "income")
        put("date", date); put("amount", buildJsonObject { put("amount", amount); put("currency", "USD") }); put("payee", payee)
        put("status", status); put("tagIds", JsonArray(listOf(JsonPrimitive(id(30)))))
    }

    @Test
    fun withNothingUnsentTheMirrorIsShownAsItIs() = runBlocking {
        assertEquals(mapOf("Checking" to 8_500L, "Cash" to 0L), balances())
        val lines = view.entries(ledger, 10).first()
        assertEquals(listOf(id(10), id(11)), lines.map { it.line.id })
        assertTrue(lines.none { it.unsent })
    }

    @Test
    fun anUnsentEntryIsListedMarkedWithItsNamesAndCountsInTheBalance() = runBlocking {
        val created = outbox.createEntry(ledger, newEntry(2, -250, "Cafe"))
        outbox.createEntry(ledger, newEntry(2, -999, "Not yet cleared", date = "2026-10-18", status = "pending"))
        assertEquals(mapOf("Checking" to 8_500L, "Cash" to -250L), balances())
        val lines = view.entries(ledger, 10).first()
        val cafe = lines.single { it.line.id == created }
        assertTrue(cafe.unsent)
        assertEquals("Cash", cafe.line.accountName)
        assertEquals("work", cafe.line.tagNames)
        assertEquals(created, lines.first().line.id)
    }

    @Test
    fun anUnsentEditOrDeleteReplacesTheMirroredLineAndItsBalance() = runBlocking {
        outbox.updateEntry(ledger, id(10), json("payee" to "Baker", "accountId" to id(2)))
        outbox.deleteEntry(ledger, id(11))
        assertEquals(mapOf("Checking" to 10_000L, "Cash" to -1_000L), balances())
        val lines = view.entries(ledger, 10).first()
        assertEquals(listOf(id(10)), lines.map { it.line.id })
        assertEquals("Baker", lines.single().line.payee)
        assertEquals("Cash", lines.single().line.accountName)
        assertEquals("work", lines.single().line.tagNames)
        assertTrue(lines.single().unsent)
    }

    @Test
    fun theListKeepsItsLimitWithUnsentEntriesMixedIn() = runBlocking {
        outbox.createEntry(ledger, newEntry(1, -1, "Newest", date = "2026-10-25"))
        outbox.deleteEntry(ledger, id(10))
        assertEquals(listOf("Newest", "Cinema"), view.entries(ledger, 2).first().map { it.line.payee })
        assertEquals(listOf("Newest"), view.entries(ledger, 1).first().map { it.line.payee })
    }

    @Test
    fun onceTheServerHasTheChangeTheMirrorAloneShowsIt() = runBlocking {
        val created = outbox.createEntry(ledger, newEntry(2, -250, "Cafe"))
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(SyncPushResult(created, "applied", listOf(entry(50, accountN = 2, amount = -250, payee = "Cafe").copy(id = created)))))
        val cafe = view.entries(ledger, 10).first().single { it.line.id == created }
        assertFalse(cafe.unsent)
        assertEquals(mapOf("Checking" to 8_500L, "Cash" to -250L), balances())
    }

    @Test
    fun aChangeThatNeedsTheOwnerIsNotShownAsIfItHadHappened() = runBlocking {
        outbox.updateEntry(ledger, id(10), json("payee" to "Mine"))
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(app.ledgerline.android.outbox.superseded(batch.single().id, listOf(entry(10, accountN = 1, amount = -1_000, payee = "Theirs", version = 2)))))
        val grocer = view.entries(ledger, 10).first().single { it.line.id == id(10) }
        assertEquals("Theirs", grocer.line.payee)
        assertFalse(grocer.unsent)
    }

    private suspend fun payees(filters: EntryFilters, limit: Int = 10) = view.entries(ledger, limit, filters).first().map { it.line.payee }

    @Test
    fun anUnsentEntryShowsOnlyUnderTheFiltersItMatches() = runBlocking {
        val created = outbox.createEntry(ledger, newEntry(2, -250, "Cafe latte"))
        outbox.createEntry(ledger, newEntry(2, -999, "Waiting", date = "2026-10-18", status = "pending"))
        assertEquals(listOf("Cafe latte"), payees(EntryFilters(text = "LATTE")))
        assertEquals(listOf("Cafe latte", "Waiting"), payees(EntryFilters(accountId = id(2))))
        assertEquals(listOf("Cafe latte", "Grocer", "Waiting"), payees(EntryFilters(tagId = id(30))))
        assertEquals(listOf("Waiting"), payees(EntryFilters(status = "pending")))
        assertEquals(listOf("Cafe latte", "Grocer", "Cinema"), payees(EntryFilters(status = "cleared")))
        assertEquals(emptyList<String?>(), payees(EntryFilters(text = "zzz")))
        // And it is marked as not sent.
        assertTrue(view.entries(ledger, 10, EntryFilters(text = "latte")).first().single { it.line.id == created }.unsent)
    }

    @Test
    fun anEditThatMovesAnEntryOutOfOrIntoAFilterShowsAtOnce() = runBlocking {
        outbox.updateEntry(ledger, id(10), json("payee" to "Baker"))
        // The mirror still says Grocer; the unsent edit is what counts.
        assertEquals(emptyList<String?>(), payees(EntryFilters(text = "grocer")))
        assertEquals(listOf("Baker"), payees(EntryFilters(text = "baker")))
        assertTrue(view.entries(ledger, 10, EntryFilters(text = "baker")).first().single().unsent)
    }

    @Test
    fun anEditToAnotherAccountMovesTheEntryBetweenAccountFilters() = runBlocking {
        outbox.updateEntry(ledger, id(10), json("accountId" to id(2)))
        assertEquals(listOf("Cinema"), payees(EntryFilters(accountId = id(1))))
        assertEquals(listOf("Grocer"), payees(EntryFilters(accountId = id(2))))
    }

    @Test
    fun anUnsentDeleteRemovesTheEntryFromAFilteredList() = runBlocking {
        outbox.deleteEntry(ledger, id(11))
        assertEquals(emptyList<String?>(), payees(EntryFilters(text = "cinema")))
        assertEquals(listOf("Grocer"), payees(EntryFilters(accountId = id(1))))
    }

    @Test
    fun aFilteredListKeepsItsLimitWithUnsentEntriesMixedIn() = runBlocking {
        outbox.createEntry(ledger, newEntry(1, -1, "Newest", date = "2026-10-25"))
        outbox.deleteEntry(ledger, id(10))
        val account = EntryFilters(accountId = id(1))
        assertEquals(listOf("Newest", "Cinema"), payees(account, limit = 2))
        assertEquals(listOf("Newest"), payees(account, limit = 1))
    }

    private suspend fun total(filters: EntryFilters) = view.total(ledger, filters).first()

    private fun usd(moneyIn: Long, moneyOut: Long, count: Int) =
        listOf(CurrencyTotal("USD", moneyIn, moneyOut, moneyIn + moneyOut, count))

    @Test
    fun theTotalAddsUpEveryEntryTheFiltersFindNotOnlyAPage() = runBlocking {
        assertEquals(usd(0, -1_500, 2), total(EntryFilters(accountId = id(1))))
        assertEquals(usd(0, -500, 1), total(EntryFilters(text = "CINEMA")))
        assertEquals(usd(0, -1_000, 1), total(EntryFilters(tagId = id(30))))
        assertEquals(emptyList<CurrencyTotal>(), total(EntryFilters(text = "zzz")))
    }

    @Test
    fun anUnsentEntryCountsInTheTotalWhenItMatchesTheFilters() = runBlocking {
        outbox.createEntry(ledger, newEntry(2, 400, "Refund"))
        outbox.createEntry(ledger, newEntry(2, -999, "Waiting", date = "2026-10-18", status = "pending"))
        assertEquals(usd(400, -999, 2), total(EntryFilters(accountId = id(2))))
        assertEquals(usd(0, -999, 1), total(EntryFilters(status = "pending")))
        // Not matching the account filter: not counted.
        assertEquals(usd(0, -1_500, 2), total(EntryFilters(accountId = id(1))))
    }

    @Test
    fun anUnsentEditOrDeleteChangesTheTotalAtOnce() = runBlocking {
        outbox.updateEntry(ledger, id(10), json("accountId" to id(2)))
        assertEquals(usd(0, -500, 1), total(EntryFilters(accountId = id(1))))
        assertEquals(usd(0, -1_000, 1), total(EntryFilters(accountId = id(2))))
        outbox.deleteEntry(ledger, id(11))
        assertEquals(emptyList<CurrencyTotal>(), total(EntryFilters(accountId = id(1))))
    }

    @Test
    fun theTotalIsTheSumOfTheListWhenEveryPageIsShown() = runBlocking {
        outbox.createEntry(ledger, newEntry(2, 400, "Refund"))
        val filters = EntryFilters(accountId = id(2))
        assertEquals(filteredTotals(view.entries(ledger, 1_000, filters).first().map { it.line }), total(filters))
    }

    /**
     * The same rules as the server's `/transactions/totals` (docs/api-changes.md 0.1.58): money in the positive amounts,
     * money out the negative ones, one row per currency in code order, pending entries and both legs of a transfer
     * counted, a deleted entry never. The figures are worked out by hand from this ledger, as the API's own totals test does.
     */
    @Test
    fun aLedgerOfEveryKindAddsUpAsTheServerDoes() = runBlocking {
        val mixed = "ledger-mixed"
        fun eur(n: Int, amount: Long) = entry(n, accountN = 2, amount = amount).copy(amount = Money(amount, "EUR"), baseAmount = Money(amount, "EUR"))
        MirrorStore(database).replaceAll(
            mixed,
            changes(
                accounts = listOf(account(1, name = "Checking"), account(2, name = "Euro", currency = "EUR")),
                transactions = listOf(
                    entry(10, amount = -1_000),
                    entry(11, amount = -300),
                    entry(12, amount = 5_000, kind = "income"),
                    entry(13, amount = -700).copy(status = "pending"),
                    eur(14, -250),
                    eur(15, 400),
                    entry(20, accountN = 1, amount = -4_800, kind = "transfer").copy(transferId = "t1"),
                    entry(21, accountN = 2, amount = 4_800, kind = "transfer").copy(transferId = "t1"),
                    entry(30, amount = -9_999, deletedAt = Stamp),
                ),
            ).toRows(mixed),
            "c",
            Stamp,
        )
        suspend fun of(filters: EntryFilters) = view.total(mixed, filters).first()
        assertEquals(
            listOf(CurrencyTotal("EUR", 400, -250, 150, 2), CurrencyTotal("USD", 9_800, -6_800, 3_000, 6)),
            of(EntryFilters()),
        )
        assertEquals(listOf(CurrencyTotal("USD", 4_800, -4_800, 0, 2)), of(EntryFilters(kind = "transfer")))
        assertEquals(listOf(CurrencyTotal("USD", 0, -700, -700, 1)), of(EntryFilters(status = "pending")))
        assertEquals(
            listOf(CurrencyTotal("EUR", 400, -250, 150, 2), CurrencyTotal("USD", 4_800, 0, 4_800, 1)),
            of(EntryFilters(accountId = id(2))),
        )
    }
}
