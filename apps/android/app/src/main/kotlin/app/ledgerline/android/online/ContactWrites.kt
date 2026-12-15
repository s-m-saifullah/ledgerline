package app.ledgerline.android.online

import app.ledgerline.api.Contact
import app.ledgerline.api.CreateContact
import app.ledgerline.api.ExpectedVersion
import app.ledgerline.api.UpdateContact
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adding, editing, archiving, unarchiving and deleting a client (ADR 0043, accounts and clients, piece 3): one idempotent REST
 * call each with the caller's key. Clients are read online and never kept on the phone, and no money moves, so there is nothing
 * in the mirror to update; the screen reads the client again after a write.
 */
@Singleton
class ContactWrites @Inject constructor(private val writer: OnlineWriter) {
    suspend fun create(ledgerId: String, key: String, body: CreateContact): Written<Contact> =
        writer.write { createContact(ledgerId, key, body) }

    suspend fun update(ledgerId: String, contactId: String, key: String, body: UpdateContact): Written<Contact> =
        writer.write { updateContact(ledgerId, contactId, key, body) }

    suspend fun archive(ledgerId: String, contactId: String, key: String, version: Int): Written<Contact> =
        writer.write { archiveContact(ledgerId, contactId, key, ExpectedVersion(version)) }

    suspend fun unarchive(ledgerId: String, contactId: String, key: String, version: Int): Written<Contact> =
        writer.write { unarchiveContact(ledgerId, contactId, key, ExpectedVersion(version)) }

    /** Deletes the client at [version]; the server refuses while the client has services or a loan record. */
    suspend fun delete(ledgerId: String, contactId: String, key: String, version: Int): Written<Unit> =
        writer.write { deleteContact(ledgerId, contactId, key, ExpectedVersion(version)) }
}
