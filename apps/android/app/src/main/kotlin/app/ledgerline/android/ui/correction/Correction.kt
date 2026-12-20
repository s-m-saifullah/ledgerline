package app.ledgerline.android.ui.correction

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.EntryLine
import app.ledgerline.android.overlay.AttentionItem
import app.ledgerline.android.overlay.ShownEntry
import app.ledgerline.android.ui.editor.AmountInput
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.android.ui.editor.MaxMinor
import app.ledgerline.android.ui.editor.amountText
import app.ledgerline.android.ui.editor.issue
import app.ledgerline.android.ui.editor.parseAmount
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Balance corrections on the phone (ADR 0059). One small form serves both screens: Update balance, where the typed amount is
 * the balance the account really has and the correction saved is the difference, and the editor of a saved correction, where
 * the typed amount is the difference itself. [negative] is the direction: Overdrawn, Owed or Money taken off.
 */
@Serializable
data class CorrectionForm(
    val currency: String,
    /** The amount as typed, without a sign. */
    val amount: String = "",
    val negative: Boolean = false,
    val date: String,
    val note: String = "",
)

/** Why a correction cannot be made or changed here. */
enum class Refusal { Gone, Archived, Client }

/** What the typed amount is as signed minor units (the direction decides the sign), or null while it is not one amount. */
fun CorrectionForm.signed(): Long? = when (val typed = parseAmount(amount, currency)) {
    is AmountInput.Valid -> if (negative) -typed.minor else typed.minor
    AmountInput.Zero -> 0L
    else -> null
}

/** What is wrong with the typed amount; a typed zero is a fine balance for Update balance but never a correction. */
fun CorrectionForm.issue(zeroAllowed: Boolean): AmountIssue? {
    val typed = parseAmount(amount, currency)
    return if (typed == AmountInput.Zero && zeroAllowed) null else typed.issue()
}

/** What the correction would be for the balance typed: the real balance minus the one Ledgerline holds; null while it cannot be told. */
fun CorrectionForm.difference(balance: Long): Long? {
    val real = signed() ?: return null
    val gap = real - balance
    // The server keeps an amount exactly only up to 2^53 - 1.
    return gap.takeIf { abs(it) <= MaxMinor }
}

/** A new Update balance form: the direction starts where the balance is, the date on [today]. */
fun updateBalanceForm(balance: Long, currency: String, today: String): CorrectionForm =
    CorrectionForm(currency, amount = "", negative = balance < 0, date = today, note = "")

/** The body of `POST /transactions` that closes the gap, or null when there is none to close. */
fun updateBalanceBody(accountId: String, form: CorrectionForm, balance: Long): JsonObject? {
    val gap = form.difference(balance)?.takeIf { it != 0L } ?: return null
    return createBody(accountId, form, gap)
}

/** The body of `POST /transactions` for a correction whose amount is the typed one itself (a rejected one, corrected); null while it is not an amount. */
fun correctionBody(accountId: String, form: CorrectionForm): JsonObject? {
    val amount = form.signed()?.takeIf { it != 0L } ?: return null
    return createBody(accountId, form, amount)
}

private fun createBody(accountId: String, form: CorrectionForm, amount: Long) = buildJsonObject {
    put("accountId", accountId)
    put("categoryId", JsonNull)
    put("kind", "adjustment")
    put("date", form.date)
    put("amount", money(amount, form.currency))
    put("note", form.note.trim().ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull)
}

/** The edit form of a saved correction: its amount as a direction and a number. */
fun editForm(entry: ShownEntry): CorrectionForm =
    CorrectionForm(entry.currency, amountText(entry.amount, entry.currency), entry.amount < 0, entry.date, entry.note.orEmpty())

/** Only what the edit changes, for `PATCH /transactions/{id}`; null when the amount is not one (a correction is never zero). */
fun correctionChanges(before: ShownEntry, form: CorrectionForm): JsonObject? {
    val amount = form.signed()?.takeIf { it != 0L } ?: return null
    val note = form.note.trim().ifEmpty { null }
    return buildJsonObject {
        if (amount != before.amount) put("amount", money(amount, before.currency))
        if (form.date != before.date) put("date", form.date)
        if (note != before.note?.trim()?.ifEmpty { null }) put("note", note?.let(::JsonPrimitive) ?: JsonNull)
    }
}

/** Why [account] cannot take a correction, or null. A client's balance comes from its services and payments. */
fun refusalFor(account: AccountRow?): Refusal? = when {
    account == null || account.deletedAt != null -> Refusal.Gone
    account.archivedAt != null -> Refusal.Archived
    account.contactId != null -> Refusal.Client
    else -> null
}

private fun money(amount: Long, currency: String) = buildJsonObject {
    put("amount", amount)
    put("currency", currency)
}

/** What a tap on a row of the Transactions list opens when the row is a balance correction; null for any other row. */
fun EntryLine.correctionTarget(): CorrectionTarget? = if (kind == "adjustment") CorrectionTarget.Change(id) else null

/** What Edit opens on a rejected change in Needs your attention when it is about a balance correction; null for any other. */
fun AttentionItem.fixTarget(): CorrectionTarget? = if (correction) CorrectionTarget.Fix(id) else null
