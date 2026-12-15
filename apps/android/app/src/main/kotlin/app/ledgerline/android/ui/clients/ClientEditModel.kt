package app.ledgerline.android.ui.clients

import app.ledgerline.api.Contact
import app.ledgerline.api.CreateContact
import app.ledgerline.api.UpdateContact
import kotlinx.serialization.Serializable

/*
 * What the Add and Edit client sheet decides, as plain functions of plain data (ADR 0046): the form, what is wrong with it and
 * the bodies it sends. The sheet only draws the answers. The rules are the web's (`createContactSchema`): a name of 1 to 100
 * characters, a phone up to 100, an email the server accepts (up to 254), a note up to 2,000; an empty detail is nothing.
 */

const val MaxClientName = 100
const val MaxClientPhone = 100
const val MaxClientEmail = 254
const val MaxClientNote = 2_000

/** The client being edited, as the phone held it, so an edit can tell what changed and which version it is based on. */
@Serializable
data class EditingClient(val id: String, val version: Int, val name: String, val email: String?, val phone: String?, val note: String?)

/** The Add or Edit client form: what is typed, and for an edit the client it started from. */
@Serializable
data class ClientForm(
    val name: String = "",
    val email: String = "",
    val phone: String = "",
    val note: String = "",
    val editing: EditingClient? = null,
)

/** A new form, or [client] as the phone holds it now. */
fun clientFormFor(client: Contact?): ClientForm = if (client == null) {
    ClientForm()
} else {
    ClientForm(
        name = client.name, email = client.email.orEmpty(), phone = client.phone.orEmpty(), note = client.note.orEmpty(),
        editing = EditingClient(client.id, client.version, client.name, client.email, client.phone, client.note),
    )
}

/** The name, phone and note stop at what the server keeps; the email does not, because a cut address would be another address. */
fun ClientForm.withName(text: String): ClientForm = copy(name = text.take(MaxClientName))

fun ClientForm.withEmail(text: String): ClientForm = copy(email = text)

fun ClientForm.withPhone(text: String): ClientForm = copy(phone = text.take(MaxClientPhone))

fun ClientForm.withNote(text: String): ClientForm = copy(note = text.take(MaxClientNote))

enum class ClientProblem { NameMissing, EmailInvalid }

// The pattern of zod 4's `z.email()`, which the server uses, so the phone refuses and accepts the same addresses.
private val EmailPattern = Regex("^(?:[A-Za-z0-9_'+\\-]+\\.)*[A-Za-z0-9_'+\\-]*[A-Za-z0-9_+-]@(?:[A-Za-z0-9][A-Za-z0-9\\-]*\\.)+[A-Za-z]{2,}$")

/** Whether [text] is an address the server accepts (`z.email()` of zod 4, and at most 254 characters). */
fun isEmail(text: String): Boolean = text.length <= MaxClientEmail && EmailPattern.matches(text)

/** A detail as the server keeps it: trimmed, and nothing when empty. */
private fun String.detail(): String? = trim().ifEmpty { null }

/** What is wrong with the form; empty when it can be sent. */
fun ClientForm.problems(): Set<ClientProblem> = buildSet {
    if (name.isBlank()) add(ClientProblem.NameMissing)
    email.detail()?.let { if (!isEmail(it)) add(ClientProblem.EmailInvalid) }
}

/** An add needs only a valid form; an edit needs something different from the client as the phone holds it. */
fun ClientForm.changed(): Boolean {
    val was = editing ?: return true
    return name.trim() != was.name || email.detail() != was.email?.detail() || phone.detail() != was.phone?.detail() || note.detail() != was.note?.detail()
}

/** The body of a new client; null while the form has a problem. */
fun ClientForm.createBody(): CreateContact? =
    if (problems().isEmpty()) CreateContact(name.trim(), phone = phone.detail(), email = email.detail(), note = note.detail()) else null

/** The body of an edit (every detail, and the version the phone held); null while the form has a problem, for an add and when nothing changed. */
fun ClientForm.updateBody(): UpdateContact? {
    val was = editing ?: return null
    if (problems().isNotEmpty() || !changed()) return null
    return UpdateContact(name.trim(), phone.detail(), email.detail(), note.detail(), was.version)
}
