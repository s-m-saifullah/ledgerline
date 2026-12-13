package app.ledgerline.android.online

import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.mirror.toRow
import app.ledgerline.api.CreateTag
import app.ledgerline.api.ExpectedVersion
import app.ledgerline.api.UpdateTag
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Making, renaming, archiving and deleting a tag (ADR 0043, tags PRs). Each is one idempotent REST call with the caller's key; the tag the server returns goes
 * straight into the mirror, so every picker shows it at once, and the next pull brings the same version and changes nothing.
 */
@Singleton
class TagWrites @Inject constructor(private val writer: OnlineWriter, private val store: MirrorStore) {
    suspend fun create(ledgerId: String, key: String, body: CreateTag): Written<TagRow> =
        keep(writer.write { createTag(ledgerId, key, body) })

    suspend fun update(ledgerId: String, tagId: String, key: String, body: UpdateTag): Written<TagRow> =
        keep(writer.write { updateTag(ledgerId, tagId, key, body) })

    suspend fun archive(ledgerId: String, tagId: String, key: String, expectedVersion: Int): Written<TagRow> =
        keep(writer.write { archiveTag(ledgerId, tagId, key, ExpectedVersion(expectedVersion)) })

    suspend fun unarchive(ledgerId: String, tagId: String, key: String, expectedVersion: Int): Written<TagRow> =
        keep(writer.write { unarchiveTag(ledgerId, tagId, key, ExpectedVersion(expectedVersion)) })

    /** Deletes a tag the phone holds at [row]'s version; once the server accepts, it is a tombstone in the mirror too. */
    suspend fun delete(ledgerId: String, row: TagRow, key: String): Written<Unit> {
        val result = writer.write { deleteTag(ledgerId, row.id, key, ExpectedVersion(row.version)) }
        if (result is Written.Done) store.deleteTag(row, java.time.Instant.now().toString())
        return result
    }

    private suspend fun keep(result: Written<app.ledgerline.api.Tag>): Written<TagRow> = when (result) {
        is Written.Done -> {
            val row = result.value.toRow()
            store.putTag(row)
            Written.Done(row)
        }
        Written.Offline -> Written.Offline
        is Written.Rejected -> result
        Written.Forbidden -> Written.Forbidden
        Written.Failed -> Written.Failed
    }
}
