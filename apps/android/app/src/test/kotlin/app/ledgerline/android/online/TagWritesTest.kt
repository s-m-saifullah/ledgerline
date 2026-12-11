package app.ledgerline.android.online

import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.CreateTag
import app.ledgerline.api.Tag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Ledger = "ledger-a"

/** Making a tag: the server's tag goes into the mirror as a pull would put it, and an older copy never replaces a newer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TagWritesTest {
    private val harness = OnlineHarness()

    @Before
    fun open() = harness.open()

    @After
    fun close() = harness.close()

    private fun tag(version: Int, name: String) = Tag(id(40), Ledger, name, null, 0, version, Stamp, Stamp)

    private fun writes() = TagWrites(harness.writer(), MirrorStore(harness.database))

    @Test
    fun theTagTheServerMadeIsReturnedAndKept() = runBlocking {
        harness.route("/api/v1/ledgers/ledger-a/tags") { harness.json(201, ApiJson.encodeToString(Tag.serializer(), tag(1, "Holiday"))) }
        val result = writes().create(Ledger, "tag-key-0001", CreateTag("Holiday"))
        val row = (result as Written.Done).value
        assertEquals("Holiday", row.name)
        assertEquals(Ledger, row.ledgerId)
        assertEquals(id(40), row.id)
        assertEquals(1, row.version)
        assertEquals(null, row.archivedAt)
        assertEquals(null, row.deletedAt)
        assertEquals(Stamp, row.createdAt)
        assertEquals(listOf(row), harness.database.dao().allTags(Ledger))
    }

    @Test
    fun anOlderCopyNeverReplacesANewerOne() = runBlocking {
        val store = MirrorStore(harness.database)
        store.putTag(with(tag(3, "Holiday 3")) { app.ledgerline.android.mirror.TagRow(Ledger, id, version, createdAt, updatedAt, null, name, null) })
        store.putTag(app.ledgerline.android.mirror.TagRow(Ledger, id(40), 2, Stamp, Stamp, null, "Holiday 2", null))
        assertEquals(listOf("Holiday 3"), harness.database.dao().allTags(Ledger).map { it.name })
    }

    @Test
    fun aNewerCopyReplacesAnOlderOne() = runBlocking {
        val store = MirrorStore(harness.database)
        store.putTag(app.ledgerline.android.mirror.TagRow(Ledger, id(40), 1, Stamp, Stamp, null, "Holiday", null))
        store.putTag(app.ledgerline.android.mirror.TagRow(Ledger, id(40), 2, Stamp, Stamp, null, "Holiday 2", null))
        assertEquals(listOf("Holiday 2"), harness.database.dao().allTags(Ledger).map { it.name })
    }

    @Test
    fun whatWentWrongPassesThroughAndNothingIsKept() = runBlocking {
        harness.route("/api/v1/ledgers/ledger-a/tags") { harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"Taken.","errors":[]}""") }
        val result = writes().create(Ledger, "tag-key-0002", CreateTag("Holiday"))
        assertEquals(Written.Rejected(409, "Taken."), result)
        assertTrue(harness.database.dao().allTags(Ledger).isEmpty())
        val offline = TagWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database)).create(Ledger, "tag-key-0003", CreateTag("Holiday"))
        assertEquals(Written.Offline, offline)
        assertTrue(harness.database.dao().allTags(Ledger).isEmpty())
    }
}
