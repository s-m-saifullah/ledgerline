package app.ledgerline.android.ui.editor

import app.ledgerline.android.overlay.ShownEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the form holds for an expense or income, ready to send. [amount] is signed (expenses negative). */
data class EntryValues(
    val kind: String,
    val accountId: String,
    val categoryId: String?,
    val date: String,
    val amount: Long,
    val currency: String,
    val payee: String?,
    val note: String?,
    val tagIds: List<String>,
    /** "HH:mm" on [date], or null when the time is not known (the web's "Time (optional)"). */
    val time: String? = null,
    /** "cleared", or "pending" for an entry that does not change the posted balance yet (the web's Status). */
    val status: String = "cleared",
    /** The lines of a split entry (then [categoryId] is null), or null for an entry with one category. */
    val splits: List<SplitValues>? = null,
)

/** What the form holds for a transfer. [amount] is the positive amount moved. */
data class TransferValues(
    val fromAccountId: String,
    val toAccountId: String,
    val amount: Long,
    val currency: String,
    val date: String,
    val time: String?,
    val note: String?,
    val tagIds: List<String> = emptyList(),
    /** When the accounts differ in currency: what arrives, in the receiving account's currency. */
    val receivedAmount: Long? = null,
    val receivedCurrency: String? = null,
    /** A rate typed by hand, as the API stores it; only when neither account is in the base currency. */
    val fxRate: String? = null,
    /** A new transfer's bonus and fee (the server makes one entry of each); never part of an edit. */
    val bonus: BonusValues? = null,
    val fee: FeeValues? = null,
)

private fun money(amount: Long, currency: String) = buildJsonObject {
    put("amount", amount)
    put("currency", currency)
}

private fun ids(values: List<String>) = JsonArray(values.map { JsonPrimitive(it) })

private fun text(value: String?) = value?.let { JsonPrimitive(it) } ?: JsonNull

/** The lines as the API takes them. A saved line keeps its id when [withIds] (a new entry's lines have none). */
private fun splitLines(lines: List<SplitValues>, currency: String, withIds: Boolean) = JsonArray(
    lines.map { line ->
        buildJsonObject {
            if (withIds && line.id != null) put("id", line.id)
            put("categoryId", line.categoryId)
            put("amount", money(line.amount, currency))
            put("note", text(line.note))
        }
    },
)

/** The body of `POST /transactions` for a new entry. */
fun entryCreateBody(values: EntryValues): JsonObject = buildJsonObject {
    put("accountId", values.accountId)
    // A split entry has no category of its own.
    put("categoryId", text(values.categoryId.takeIf { values.splits == null }))
    put("kind", values.kind)
    put("date", values.date)
    put("time", text(values.time))
    put("amount", money(values.amount, values.currency))
    put("status", values.status)
    put("payee", text(values.payee))
    put("note", text(values.note))
    put("tagIds", ids(values.tagIds))
    values.splits?.let { put("splits", splitLines(it, values.currency, withIds = false)) }
}

/** Only the fields that differ from [before], for `PATCH /transactions/{id}`; empty when nothing changed. */
fun entryChanges(before: ShownEntry, values: EntryValues): JsonObject = buildJsonObject {
    if (values.accountId != before.accountId) put("accountId", values.accountId)
    if (values.categoryId != before.categoryId) put("categoryId", text(values.categoryId))
    if (values.kind != before.kind) put("kind", values.kind)
    if (values.date != before.date) put("date", values.date)
    if (values.time != before.time) put("time", text(values.time))
    if (values.amount != before.amount || values.currency != before.currency) put("amount", money(values.amount, values.currency))
    if (values.status != before.status) put("status", values.status)
    if (values.payee != before.payee) put("payee", text(values.payee))
    if (values.note != before.note) put("note", text(values.note))
    if (values.tagIds.toSet() != before.tagIds.toSet()) put("tagIds", ids(values.tagIds))
    val lines = values.splits
    if (lines != null) {
        // The server checks the lines against the whole entry, so any change to them goes as the full list; saved lines keep their ids.
        val saved = before.splits.map { SplitValues(it.id, it.categoryId, it.amount, it.note) }
        if (lines != saved) put("splits", splitLines(lines, values.currency, withIds = true))
    } else if (before.isSplit) {
        put("splits", JsonNull)
    }
}

/**
 * The body of `POST /transfers`, and of `PATCH /transfers/{id}`, which replaces the whole transfer. The tags go in when
 * [includeTags] says so: a create sends them when it has some, an update only when they changed (the server keeps the
 * tags of an update that leaves them out, and an empty list clears them).
 */
fun transferBody(values: TransferValues, includeTags: Boolean = values.tagIds.isNotEmpty()): JsonObject = buildJsonObject {
    put("fromAccountId", values.fromAccountId)
    put("toAccountId", values.toAccountId)
    put("amount", money(values.amount, values.currency))
    if (values.receivedAmount != null && values.receivedCurrency != null) put("receivedAmount", money(values.receivedAmount, values.receivedCurrency))
    values.fxRate?.let { put("fxRate", it) }
    values.bonus?.let { bonus ->
        put("bonus", buildJsonObject { put("amount", money(bonus.amount, bonus.currency)); put("categoryId", bonus.categoryId) })
    }
    values.fee?.let { fee ->
        put(
            "fee",
            buildJsonObject {
                if (fee.amount != null) put("amount", money(fee.amount, fee.currency)) else put("basisPoints", fee.basisPoints!!)
                put("categoryId", fee.categoryId)
            },
        )
    }
    put("date", values.date)
    put("time", text(values.time))
    put("note", text(values.note))
    if (includeTags) put("tagIds", ids(values.tagIds))
}

/** The body of `DELETE /transfers/{id}` through the push: the bonus and the fee go with it only when asked. */
fun transferDeleteBody(deleteBonus: Boolean, deleteFee: Boolean): JsonObject = buildJsonObject {
    if (deleteBonus) put("deleteBonus", true)
    if (deleteFee) put("deleteFee", true)
}
