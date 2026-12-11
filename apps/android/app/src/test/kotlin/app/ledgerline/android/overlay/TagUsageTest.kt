package app.ledgerline.android.overlay

import app.ledgerline.android.mirror.MirrorDatabase
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.tagLink
import app.ledgerline.android.mirror.toRow
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.memoryDatabase
import app.ledgerline.android.outbox.outboxFor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How many entries carry each tag, as the server counts them (live entries, a transfer once), with the changes not yet
 * sent laid over the phone's copy: what the Tags screen shows and what its delete check reads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TagUsageTest {
    private lateinit var database: MirrorDatabase
    private lateinit var outbox: OutboxStore
    private lateinit var view: LedgerView
    private val ledger = "ledger-a"
    private val work = id(30)
    private val trip = id(31)
    private val old = id(32)

    @Before
    fun open() = runBlocking {
        database = memoryDatabase()
        outbox = outboxFor(database)
        view = LedgerView(database.reads(), database.dao(), database.outbox())
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(account(1, name = "Checking"), account(2, name = "Cash")),
                tags = listOf(tag(30, name = "work"), tag(31, name = "trip"), tag(32, name = "old").copy(archivedAt = Stamp), tag(34, name = "unused")),
                transactions = listOf(
                    entry(10, accountN = 1, amount = -1_000),
                    entry(11, accountN = 1, amount = -500),
                    // A deleted entry still has its links, and a deleted link is gone: neither counts.
                    entry(12, accountN = 1, amount = -300, deletedAt = Stamp),
                    entry(13, accountN = 1, amount = -200),
                    entry(14, accountN = 1, amount = -100),
                    // One transfer is two entries sharing a transfer id, and counts once.
                    entry(20, accountN = 1, amount = -700, kind = "transfer", payee = null).copy(transferId = "t1"),
                    entry(21, accountN = 2, amount = 700, kind = "transfer", payee = null).copy(transferId = "t1"),
                ),
                links = listOf(
                    tagLink(40, 10, 30),
                    tagLink(41, 11, 30), tagLink(42, 11, 31),
                    tagLink(43, 12, 30),
                    tagLink(44, 13, 30, deletedAt = Stamp),
                    tagLink(45, 14, 32),
                    tagLink(46, 20, 30), tagLink(47, 21, 30), tagLink(48, 20, 31), tagLink(49, 21, 31),
                ),
            ).toRows(ledger),
            "c", Stamp,
        )
    }

    @After
    fun close() = database.close()

    private suspend fun usage() = view.tagUsage(ledger).first()

    private fun ids(vararg tags: String) = JsonArray(tags.map { JsonPrimitive(it) })

    private fun newEntry(vararg tags: String) = buildJsonObject {
        put("accountId", id(1)); put("categoryId", null as String?); put("kind", "expense")
        put("date", "2026-10-21"); put("amount", buildJsonObject { put("amount", -250L); put("currency", "USD") }); put("payee", "Cafe")
        put("status", "cleared"); put("tagIds", ids(*tags))
    }

    private fun newTransfer(vararg tags: String) = buildJsonObject {
        put("fromAccountId", id(1)); put("toAccountId", id(2)); put("date", "2026-10-21")
        put("amount", buildJsonObject { put("amount", 400L); put("currency", "USD") }); put("tagIds", ids(*tags))
    }

    @Test
    fun theMirrorsLiveEntriesAreCountedAndATransferIsOne() = runBlocking {
        // work: entries 10 and 11 and the transfer. trip: entry 11 and the transfer. old: entry 14.
        assertEquals(mapOf(work to 3, trip to 2, old to 1), usage())
    }

    @Test
    fun aTagNoEntryHasIsNotInTheMap() = runBlocking {
        assertEquals(null, usage()[id(34)])
    }

    @Test
    fun theBaseCountReadsOnlyTheLedgerItIsAskedFor() = runBlocking {
        database.dao().putTransactions(listOf(entry(90, amount = -5).toRow("ledger-b")))
        database.dao().putTransactionTags(listOf(tagLink(91, 90, 30).toRow("ledger-b")))
        assertEquals(mapOf(work to 3, trip to 2, old to 1), usage())
        assertEquals(mapOf(work to 1), view.tagUsage("ledger-b").first())
    }

    @Test
    fun anUnsentNewEntryCounts() = runBlocking {
        outbox.createEntry(ledger, newEntry(work, id(34)))
        assertEquals(mapOf(work to 4, trip to 2, old to 1, id(34) to 1), usage())
    }

    @Test
    fun anUnsentEditThatChangesTheTagsMovesTheCounts() = runBlocking {
        outbox.updateEntry(ledger, id(10), buildJsonObject { put("tagIds", ids(trip)) })
        assertEquals(mapOf(work to 2, trip to 3, old to 1), usage())
    }

    @Test
    fun anUnsentEditThatLeavesTheTagsAloneChangesNothing() = runBlocking {
        outbox.updateEntry(ledger, id(10), buildJsonObject { put("payee", "Someone else") })
        assertEquals(mapOf(work to 3, trip to 2, old to 1), usage())
    }

    @Test
    fun anUnsentEditThatClearsTheTagsTakesThemAway() = runBlocking {
        outbox.updateEntry(ledger, id(11), buildJsonObject { put("tagIds", ids()) })
        assertEquals(mapOf(work to 2, trip to 1, old to 1), usage())
    }

    @Test
    fun anUnsentDeleteTakesTheEntryOutOfTheCounts() = runBlocking {
        outbox.deleteEntry(ledger, id(11))
        assertEquals(mapOf(work to 2, trip to 1, old to 1), usage())
    }

    @Test
    fun anUnsentNewTransferCountsOnce() = runBlocking {
        outbox.createTransfer(ledger, newTransfer(trip))
        assertEquals(mapOf(work to 3, trip to 3, old to 1), usage())
    }

    @Test
    fun anUnsentEditOfATransfersTagsMovesTheCountsOnce() = runBlocking {
        // The phone sends a transfer's whole body on an update.
        outbox.updateTransfer(ledger, "t1", newTransfer(old))
        assertEquals(mapOf(work to 2, trip to 1, old to 2), usage())
    }

    @Test
    fun aTransferTaggedOnOneLegOnlyIsStillOneEntryWhateverLegComesFirst() = runBlocking {
        // Two transfers whose tag link is on one leg: the first transfer's on its first leg, the second's on its second.
        database.dao().putTransactions(
            listOf(
                entry(22, accountN = 1, amount = -100, kind = "transfer", payee = null).copy(transferId = "t2").toRow(ledger),
                entry(23, accountN = 2, amount = 100, kind = "transfer", payee = null).copy(transferId = "t2").toRow(ledger),
                entry(24, accountN = 1, amount = -100, kind = "transfer", payee = null).copy(transferId = "t3").toRow(ledger),
                entry(25, accountN = 2, amount = 100, kind = "transfer", payee = null).copy(transferId = "t3").toRow(ledger),
            ),
        )
        database.dao().putTransactionTags(listOf(tagLink(50, 22, 31).toRow(ledger), tagLink(51, 25, 31).toRow(ledger)))
        assertEquals(4, usage()[trip])
        outbox.updateTransfer(ledger, "t2", newTransfer())
        outbox.updateTransfer(ledger, "t3", newTransfer())
        assertEquals(2, usage()[trip])
    }

    @Test
    fun anUnsentDeleteOfATransferTakesItOutOnce() = runBlocking {
        outbox.deleteTransfer(ledger, "t1")
        assertEquals(mapOf(work to 2, trip to 1, old to 1), usage())
    }

    @Test
    fun aTagThatLosesItsLastEntryLeavesTheMap() = runBlocking {
        outbox.updateEntry(ledger, id(14), buildJsonObject { put("tagIds", ids()) })
        assertEquals(null, usage()[old])
    }

    @Test
    fun severalUnsentChangesAddUp() = runBlocking {
        outbox.createEntry(ledger, newEntry(work))
        outbox.createEntry(ledger, newEntry(work))
        outbox.deleteEntry(ledger, id(10))
        assertEquals(mapOf(work to 4, trip to 2, old to 1), usage())
    }
}
