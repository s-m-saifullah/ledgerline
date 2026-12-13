package app.ledgerline.android.online

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.toRow
import app.ledgerline.api.CreateAccount
import app.ledgerline.api.ExpectedVersion
import app.ledgerline.api.UpdateAccount
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adding, editing, archiving and deleting an account (ADR 0043, accounts PRs). Each is one idempotent REST call with the
 * caller's key; the account the server returns goes straight into the mirror, so Home and every picker show it at once,
 * and the next pull brings the same version and changes nothing.
 */
@Singleton
class AccountWrites @Inject constructor(private val writer: OnlineWriter, private val store: MirrorStore) {
    suspend fun create(ledgerId: String, key: String, body: CreateAccount): Written<AccountRow> =
        keep(writer.write { createAccount(ledgerId, key, body) })

    suspend fun update(ledgerId: String, accountId: String, key: String, body: UpdateAccount): Written<AccountRow> =
        keep(writer.write { updateAccount(ledgerId, accountId, key, body) })

    suspend fun archive(ledgerId: String, accountId: String, key: String, expectedVersion: Int): Written<AccountRow> =
        keep(writer.write { archiveAccount(ledgerId, accountId, key, ExpectedVersion(expectedVersion)) })

    suspend fun unarchive(ledgerId: String, accountId: String, key: String, expectedVersion: Int): Written<AccountRow> =
        keep(writer.write { unarchiveAccount(ledgerId, accountId, key, ExpectedVersion(expectedVersion)) })

    /** Deletes an account the phone holds at [row]'s version; once the server accepts, it is a tombstone in the mirror too. */
    suspend fun delete(ledgerId: String, row: AccountRow, key: String): Written<Unit> {
        val result = writer.write { deleteAccount(ledgerId, row.id, key, ExpectedVersion(row.version)) }
        if (result is Written.Done) store.deleteAccount(row, java.time.Instant.now().toString())
        return result
    }

    private suspend fun keep(result: Written<app.ledgerline.api.Account>): Written<AccountRow> = when (result) {
        is Written.Done -> {
            val row = result.value.toRow()
            store.putAccount(row)
            Written.Done(row)
        }
        Written.Offline -> Written.Offline
        is Written.Rejected -> result
        Written.Forbidden -> Written.Forbidden
        Written.Failed -> Written.Failed
    }
}
