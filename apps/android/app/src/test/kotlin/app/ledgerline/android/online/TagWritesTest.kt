package app.ledgerline.android.online

import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.CreateTag
import app.ledgerline.api.UpdateTag
import kotlinx.coroutines.flow.first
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

    // Rename, archive, unarchive and delete.

    private fun row(version: Int = 3, name: String = "Holiday", archived: Boolean = false) =
        app.ledgerline.android.mirror.TagRow(Ledger, id(40), version, Stamp, Stamp, null, name, if (archived) Stamp else null)

    private fun tagJson(version: Int, name: String, archived: Boolean = false) =
        ApiJson.encodeToString(Tag.serializer(), Tag(id(40), Ledger, name, if (archived) Stamp else null, 0, version, Stamp, Stamp))

    private val tagRoute = "/api/v1/ledgers/ledger-a/tags/${id(40)}"

    private suspend fun stored() = harness.database.dao().allTags(Ledger).single()

    @Test
    fun aRenameSendsTheNameAndTheVersionAndTheMirrorTakesTheNewRow() = runBlocking {
        MirrorStore(harness.database).putTag(row())
        harness.route(tagRoute) { harness.json(200, tagJson(4, "Trip")) }
        val result = writes().update(Ledger, id(40), "tag-key-0010", UpdateTag("Trip", 3))
        assertEquals("Trip", (result as Written.Done).value.name)
        val sent = harness.recorded.single()
        assertEquals("PATCH", sent.method)
        assertEquals(tagRoute, sent.target)
        assertEquals("""{"name":"Trip","expectedVersion":3}""", sent.body)
        assertEquals("tag-key-0010", sent.idempotencyKey)
        assertEquals(4, stored().version)
        assertEquals("Trip", stored().name)
    }

    @Test
    fun archivingSendsTheVersionAndTheMirrorShowsTheTagArchived() = runBlocking {
        MirrorStore(harness.database).putTag(row())
        harness.route("$tagRoute/archive") { harness.json(200, tagJson(4, "Holiday", archived = true)) }
        val result = writes().archive(Ledger, id(40), "tag-key-0011", 3)
        assertEquals(Stamp, (result as Written.Done).value.archivedAt)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$tagRoute/archive", sent.target)
        assertEquals("""{"expectedVersion":3}""", sent.body)
        assertEquals(Stamp, stored().archivedAt)
        assertEquals(4, stored().version)
    }

    @Test
    fun unarchivingSendsTheVersionAndTheMirrorShowsTheTagActive() = runBlocking {
        MirrorStore(harness.database).putTag(row(version = 3, archived = true))
        harness.route("$tagRoute/unarchive") { harness.json(200, tagJson(4, "Holiday")) }
        val result = writes().unarchive(Ledger, id(40), "tag-key-0012", 3)
        assertEquals(null, (result as Written.Done).value.archivedAt)
        val sent = harness.recorded.single()
        assertEquals("$tagRoute/unarchive", sent.target)
        assertEquals("""{"expectedVersion":3}""", sent.body)
        assertEquals(null, stored().archivedAt)
    }

    @Test
    fun deletingSendsTheVersionAndLeavesATombstoneInTheMirror() = runBlocking {
        MirrorStore(harness.database).putTag(row())
        harness.route(tagRoute) { harness.json(204, "") }
        val result = writes().delete(Ledger, row(), "tag-key-0013")
        assertEquals(Written.Done(Unit), result)
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals(tagRoute, sent.target)
        assertEquals("""{"expectedVersion":3}""", sent.body)
        val tombstone = stored()
        assertEquals(4, tombstone.version)
        assertTrue(tombstone.deletedAt != null)
        assertTrue(harness.database.reads().liveTags(Ledger).first().isEmpty())
    }

    @Test
    fun aRefusedDeleteLeavesTheTagAlone() = runBlocking {
        MirrorStore(harness.database).putTag(row())
        harness.route(tagRoute) { harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"Remove this tag from its entries first.","errors":[]}""") }
        assertEquals(Written.Rejected(409, "Remove this tag from its entries first."), writes().delete(Ledger, row(), "tag-key-0014"))
        assertEquals(3, stored().version)
        assertEquals(null, stored().deletedAt)
    }

    @Test
    fun everyWriteTellsWhatWentWrongAndChangesNothing() = runBlocking {
        MirrorStore(harness.database).putTag(row())
        val problem = harness.json(409, """{"type":"about:blank","title":"x","status":409,"detail":"Taken.","errors":[]}""")
        harness.route(".*") { problem }
        assertEquals(Written.Rejected(409, "Taken."), writes().update(Ledger, id(40), "tag-key-0015", UpdateTag("Trip", 3)))
        assertEquals(Written.Rejected(409, "Taken."), writes().archive(Ledger, id(40), "tag-key-0016", 3))
        assertEquals(Written.Rejected(409, "Taken."), writes().unarchive(Ledger, id(40), "tag-key-0017", 3))
        val offline = TagWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database))
        assertEquals(Written.Offline, offline.update(Ledger, id(40), "tag-key-0018", UpdateTag("Trip", 3)))
        assertEquals(Written.Offline, offline.archive(Ledger, id(40), "tag-key-0019", 3))
        assertEquals(Written.Offline, offline.unarchive(Ledger, id(40), "tag-key-0020", 3))
        assertEquals(Written.Offline, offline.delete(Ledger, row(), "tag-key-0021"))
        assertEquals(row(), stored())
    }
}
