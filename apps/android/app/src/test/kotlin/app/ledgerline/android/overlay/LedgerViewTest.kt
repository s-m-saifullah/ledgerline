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
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.syncSplit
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
import org.junit.Assert.assertNull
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

    @Test
    fun aMirroredTransferCarriesItsSavedRateOnTheSendingLegOnly() = runBlocking {
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(account(1, name = "Euros", currency = "EUR"), account(2, name = "Pounds", currency = "GBP")),
                transactions = listOf(
                    entry(60, accountN = 1, amount = -10_000, kind = "transfer", payee = null)
                        .copy(transferId = "t9", amount = Money(-10_000, "EUR"), fxRate = "1.08"),
                    entry(61, accountN = 2, amount = 8_600, kind = "transfer", payee = null)
                        .copy(transferId = "t9", amount = Money(8_600, "GBP"), fxRate = "1.25"),
                ),
            ).toRows(ledger),
            "c2", Stamp,
        )
        val legs = view.current(ledger, transferIds = listOf("t9")).values.filterNotNull()
        assertEquals("1.08", legs.single { it.amount < 0 }.fxRate)
        assertEquals(null, legs.single { it.amount > 0 }.fxRate)
    }

    @Test
    fun anExpenseCarriesNoSavedRate() = runBlocking {
        assertEquals(null, view.current(ledger, entryIds = listOf(id(10)))[id(10)]!!.fxRate)
    }

    private suspend fun balances() = view.accounts(ledger).first().associate { it.name to it.balance }

    private fun newEntry(account: Int, amount: Long, payee: String, date: String = "2026-10-21", status: String = "cleared") = buildJsonObject {
        put("accountId", id(account)); put("categoryId", null as String?); put("kind", if (amount < 0) "expense" else "income")
        put("date", date); put("amount", buildJsonObject { put("amount", amount); put("currency", "USD") }); put("payee", payee)
        put("status", status); put("tagIds", JsonArray(listOf(JsonPrimitive(id(30)))))
    }

    /** Entry 12 is a split of 700 in Food (20) and 300 in Fun (21), the lines stored out of order, one deleted. */
    private suspend fun seedSplit() {
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(account(1, name = "Checking", openingAmount = 10_000)),
                transactions = listOf(entry(12, amount = -1_000, payee = "Market").copy(isSplit = true, date = "2026-10-20")),
                categories = listOf(syncCategory(20, "Food"), syncCategory(21, "Fun"), syncCategory(22, "Gas")),
            ).copy(
                transactionSplits = listOf(
                    syncSplit(51, 12, 21, -300, position = 1),
                    syncSplit(50, 12, 20, -700, note = "lunch", position = 0),
                    syncSplit(52, 12, 22, -50, position = 2, deletedAt = Stamp),
                ),
            ).toRows(ledger),
            "c",
            Stamp,
        )
    }

    private suspend fun found(filters: EntryFilters) = view.entries(ledger, 10, filters).first().map { it.line.id }

    @Test
    fun aMirroredSplitEntryComesWithItsLiveLinesInTheirOrder() = runBlocking {
        seedSplit()
        val entry = view.current(ledger, entryIds = listOf(id(12))).getValue(id(12))!!
        assertTrue(entry.isSplit)
        assertEquals(
            listOf(ShownSplit(id(50), id(20), -700, "lunch"), ShownSplit(id(51), id(21), -300, null)),
            entry.splits,
        )
    }

    @Test
    fun anEntryWithOneCategoryHasNoLines() = runBlocking {
        assertEquals(emptyList<ShownSplit>(), view.current(ledger, entryIds = listOf(id(10))).getValue(id(10))!!.splits)
    }

    @Test
    fun anUnsentEditOfAMirroredSplitKeepsItsLinesAndItsPlaceInACategoryFilter() = runBlocking {
        seedSplit()
        outbox.updateEntry(ledger, id(12), json("payee" to "Bakery"))
        assertEquals(2, view.current(ledger, entryIds = listOf(id(12))).getValue(id(12))!!.splits.size)
        assertEquals(listOf(id(12)), found(EntryFilters(categoryId = id(21))))
        assertEquals(listOf(id(12)), found(EntryFilters(categoryId = id(20))))
        assertEquals(emptyList<String>(), found(EntryFilters(categoryId = id(22))))
        assertEquals("Bakery", view.entries(ledger, 10).first().single().line.payee)
    }

    @Test
    fun anUnsentSplitEntryIsListedAsASplitAndFoundByAnyLinesCategory() = runBlocking {
        seedSplit()
        val body = buildJsonObject {
            put("accountId", id(1)); put("categoryId", null as String?); put("kind", "expense"); put("date", "2026-10-21")
            put("amount", buildJsonObject { put("amount", -900L); put("currency", "USD") })
            put(
                "splits",
                JsonArray(
                    listOf(
                        buildJsonObject { put("categoryId", id(22)); put("amount", buildJsonObject { put("amount", -600L); put("currency", "USD") }); put("note", null as String?) },
                        buildJsonObject { put("categoryId", id(21)); put("amount", buildJsonObject { put("amount", -300L); put("currency", "USD") }); put("note", "x") },
                    ),
                ),
            )
        }
        val created = outbox.createEntry(ledger, body)
        val listed = view.entries(ledger, 10).first().single { it.line.id == created }
        assertTrue(listed.line.isSplit)
        assertTrue(listed.unsent)
        assertEquals(listOf(created, id(12)), found(EntryFilters(categoryId = id(21))))
        assertEquals(listOf(created), found(EntryFilters(categoryId = id(22))))
    }

    @Test
    fun unsplittingAMirroredSplitMovesItToItsNewCategoryInAFilter() = runBlocking {
        seedSplit()
        outbox.updateEntry(ledger, id(12), buildJsonObject { put("categoryId", id(22)); put("splits", kotlinx.serialization.json.JsonNull) })
        assertEquals(emptyList<String>(), found(EntryFilters(categoryId = id(21))))
        assertEquals(listOf(id(12)), found(EntryFilters(categoryId = id(22))))
        assertFalse(view.entries(ledger, 10).first().single().line.isSplit)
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
    fun anUnsentBalanceCorrectionIsListedAsOneAndMovesTheBalanceBothWays() = runBlocking {
        val form = app.ledgerline.android.ui.correction.CorrectionForm("USD", "50.00", false, "2026-10-21", "found")
        val up = outbox.createEntry(ledger, app.ledgerline.android.ui.correction.updateBalanceBody(id(2), form, -2_000)!!)
        val down = outbox.createEntry(ledger, app.ledgerline.android.ui.correction.updateBalanceBody(id(1), form.copy(amount = "10.00", note = ""), 9_000)!!)
        assertEquals(mapOf("Checking" to 500L, "Cash" to 7_000L), balances())
        val lines = view.entries(ledger, 10).first()
        val raised = lines.single { it.line.id == up }
        assertEquals("adjustment", raised.line.kind)
        assertEquals(7_000L, raised.line.amount)
        assertEquals("Cash", raised.line.accountName)
        assertNull(raised.line.categoryName)
        assertNull(raised.line.payee)
        assertTrue(raised.unsent)
        assertEquals(-8_000L, lines.single { it.line.id == down }.line.amount)
        // it is found by the kind filter, and by no other
        assertEquals(setOf(up, down), found(EntryFilters(kind = "adjustment")).toSet())
        assertEquals(emptyList<String>(), found(EntryFilters(kind = "income")).filter { it in setOf(up, down) })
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
