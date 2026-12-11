package app.ledgerline.android.online

import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.mirror.toRow
import app.ledgerline.api.CreateTag
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Making a tag (ADR 0043, tags PRs). One idempotent REST call with the caller's key; the tag the server returns goes
 * straight into the mirror, so every picker shows it at once, and the next pull brings the same version and changes nothing.
 */
@Singleton
class TagWrites @Inject constructor(private val writer: OnlineWriter, private val store: MirrorStore) {
    suspend fun create(ledgerId: String, key: String, body: CreateTag): Written<TagRow> = when (val result = writer.write { createTag(ledgerId, key, body) }) {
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
