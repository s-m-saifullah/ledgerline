package app.ledgerline.android.mirror

import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.memoryDatabase
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.ui.editor.EntryValues
import app.ledgerline.android.ui.editor.entryCreateBody
import app.ledgerline.api.Money
import app.ledgerline.api.SyncSplit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Min amount and Max amount: the size of an entry whatever its direction, in the entry's own currency, both ends included,
 * over the mirror and the changes not yet sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AmountFiltersTest {
    private lateinit var database: MirrorDatabase
    private lateinit var outbox: OutboxStore
    private val ledger = "ledger-a"
    private val view get() = LedgerView(database.reads(), database.dao(), database.outbox())

    private fun made(n: Int, minor: Long, currency: String = "USD", kind: String = "expense") =
        entry(n, kind = kind).copy(amount = Money(minor, currency), baseAmount = Money(minor, "USD"), date = "2026-10-%02d".format(n))

    // 1: -12.50 expense, 2: +100.00 income, 3: -500 yen, 4: -1.234 dinar, 5 and 6: a 50.00 transfer, 7: a -75.00 split,
    // 8: a -0.50 balance correction, 9: -500.00.
    @Before
    fun open() = runBlocking {
        database = memoryDatabase()
        outbox = outboxFor(database)
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(account(1, name = "Checking"), account(2, name = "Cash")),
                transactions = listOf(
                    made(1, -1_250),
                    made(2, 10_000, kind = "income"),
                    made(3, -500, "JPY"),
                    made(4, -1_234, "KWD"),
                    made(5, -5_000, kind = "transfer").copy(transferId = "t1"),
                    made(6, 5_000, kind = "transfer").copy(transferId = "t1", accountId = id(2)),
                    made(7, -7_500).copy(isSplit = true),
                    made(8, -50, kind = "adjustment"),
                    made(9, -50_000),
                ),
            ).copy(
                transactionSplits = listOf(
                    SyncSplit(id(60), Stamp, Stamp, null, 1, id(7), id(30), "expense", Money(-7_000, "USD"), Money(-7_000, "USD"), null, 0),
                    SyncSplit(id(61), Stamp, Stamp, null, 1, id(7), id(31), "expense", Money(-500, "USD"), Money(-500, "USD"), null, 1),
                ),
            ).toRows(ledger),
            "c",
            Stamp,
        )
    }

    @After
    fun close() = database.close()

    private fun amounts(min: String = "", max: String = "") = EntryFilters(minAmount = min, maxAmount = max)

    private suspend fun ids(filters: EntryFilters, limit: Int = 100): Set<Int> =
        view.entries(ledger, limit, filters).first().map { shown -> (1..9).first { id(it) == shown.line.id } }.toSet()

    private val all = (1..9).toSet()

    @Test
    fun aMinimumFindsMoneyInAndMoneyOutBySize() = runBlocking {
        // 100.00 in, the 500 yen, both legs of the transfer, the split by its whole 75.00, and the 500.00 out.
        assertEquals(setOf(2, 3, 5, 6, 7, 9), ids(amounts(min = "50")))
    }

    @Test
    fun aMaximumFindsTheSmallOnes() = runBlocking {
        assertEquals(setOf(1, 4, 8), ids(amounts(max = "20")))
    }

    @Test
    fun bothEndsAreIncluded() = runBlocking {
        assertEquals(setOf(1), ids(amounts(min = "12.50", max = "12.50")))
        assertEquals(setOf(2, 5, 6, 7), ids(amounts(min = "50", max = "100")))
    }

    @Test
    fun eachCurrencyIsReadWithItsOwnDecimals() = runBlocking {
        // 500 is 500 yen and 500.00 dollars.
        assertEquals(setOf(3, 9), ids(amounts(min = "500", max = "500")))
        assertEquals(setOf(4), ids(amounts(min = "1.234", max = "1.234")))
    }

    @Test
    fun aBoundFinerThanTheCurrencyIsNotRoundedIntoIt() = runBlocking {
        assertFalse(1 in ids(amounts(min = "12.501")))
        assertTrue(1 in ids(amounts(max = "12.509")))
        assertTrue(1 in ids(amounts(min = "12.499")))
        assertFalse(1 in ids(amounts(max = "12.499")))
        assertTrue(3 in ids(amounts(min = "499.5")))
        assertFalse(3 in ids(amounts(max = "499.5")))
    }

    @Test
    fun whatIsTypedIsReadAsMeant() = runBlocking {
        assertEquals(setOf(8), ids(amounts(max = ".8")))
        assertEquals(ids(amounts(max = "8")), ids(amounts(max = "8.")))
        assertEquals(ids(amounts(min = "12.5")), ids(amounts(min = "12,5")))
        // Nothing to read is no filter.
        for (text in listOf("", "  ", ".", ",", "abc", "1.2.3", "-5")) {
            assertEquals(text, all, ids(amounts(min = text, max = text)))
            assertFalse(text, amounts(min = text).applied)
        }
        assertEquals(emptySet<Int>(), ids(amounts(max = "0")))
        assertEquals(all, ids(amounts(min = "0")))
    }

    @Test
    fun aBoundPastWhatCanBeStoredDoesNotWrapAround() = runBlocking {
        val huge = "9".repeat(30)
        assertEquals(emptySet<Int>(), ids(amounts(min = huge)))
        assertEquals(all, ids(amounts(max = huge)))
    }

    @Test
    fun theLimitAppliesAfterTheAmounts() = runBlocking {
        // Newest first, the two newest of 9, 7, 6, 5, 3, 2.
        assertEquals(setOf(9, 7), ids(amounts(min = "50"), limit = 2))
    }

    @Test
    fun entriesNotYetSentAreJudgedByTheirAmounts() = runBlocking {
        outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), null, "2026-10-28", -20_000, "USD", "Big", null, emptyList())))
        outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), null, "2026-10-29", -200, "USD", "Small", null, emptyList())))
        val shown = view.entries(ledger, 100, amounts(min = "150", max = "300")).first()
        assertEquals(listOf("Big"), shown.map { it.line.payee })
    }

    @Test
    fun anUnsentEditTakesAnEntryInOrOutOfTheRange() = runBlocking {
        outbox.updateEntry(ledger, id(9), buildJsonObject { putJsonObject("amount") { put("amount", -100); put("currency", "USD") } })
        assertFalse(9 in ids(amounts(min = "400")))
        assertTrue(9 in ids(amounts(max = "1")))
    }

    @Test
    fun theTotalAddsUpOnlyWhatTheAmountsFind() = runBlocking {
        val total = view.total(ledger, amounts(min = "50", max = "100")).first().single()
        assertEquals("USD", total.currency)
        assertEquals(15_000L, total.moneyIn)
        assertEquals(-12_500L, total.moneyOut)
        assertEquals(4, total.count)
    }

    @Test
    fun theRangeCountsAsOneFilterAndABackwardsOneIsInvalid() {
        assertEquals(1, amounts(min = "1", max = "2").count)
        assertEquals(1, amounts(max = "2").sheetCount)
        assertTrue(amounts(min = "1").applied)
        // Compared as numbers, not as text.
        assertFalse(amounts(min = "9", max = "10").rangeInvalid)
        assertTrue(amounts(min = "10", max = "9").rangeInvalid)
        assertFalse(amounts(min = "5", max = "5.00").rangeInvalid)
        assertFalse(amounts(min = "10").rangeInvalid)
        assertFalse(amounts(min = "10", max = ".").rangeInvalid)
        assertTrue(amounts(min = "10", max = "9").amountsInvalid)
        assertFalse(EntryFilters(from = "2026-10-31", to = "2026-10-01").amountsInvalid)
    }
}
