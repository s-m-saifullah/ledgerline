package app.ledgerline.android.overlay

import app.ledgerline.android.mirror.TransactionRow
import app.ledgerline.android.outbox.OutboxRow
import app.ledgerline.api.ApiJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One line of a split entry as the phone knows it. [id] is null for a line not sent yet; [amount] is signed like the entry's. */
data class ShownSplit(val id: String?, val categoryId: String, val amount: Long, val note: String?)

/** An entry as the owner should see it: the mirror's row with the changes not yet sent laid over it. */
data class ShownEntry(
    val id: String,
    val accountId: String,
    val categoryId: String?,
    val kind: String,
    val isSplit: Boolean,
    val date: String,
    val time: String?,
    val amount: Long,
    val currency: String,
    val payee: String?,
    val note: String?,
    val status: String,
    val tagIds: List<String>,
    val createdAt: String,
    val transferId: String?,
    /** True when a change to it is still waiting to be sent. */
    val unsent: Boolean,
    /** Set on mirrored rows: the parts the phone cannot edit (fees, bonuses, client payments, imports). */
    val linked: Boolean = false,
    /** The lines of a split entry in order (empty for any other entry). */
    val splits: List<ShownSplit> = emptyList(),
    /**
     * A transfer's sending leg: the rate its value in the base currency was worked out at (the saved one on a mirrored row,
     * or the one typed in a change not yet sent). Null for anything else.
     */
    val fxRate: String? = null,
)

fun TransactionRow.shown(tagIds: List<String>, splits: List<ShownSplit> = emptyList()) = ShownEntry(
    id = id,
    accountId = accountId,
    categoryId = categoryId,
    kind = kind,
    isSplit = isSplit,
    date = date,
    time = time,
    amount = amount,
    currency = currency,
    payee = payee,
    note = note,
    status = status,
    tagIds = tagIds,
    createdAt = createdAt,
    transferId = transferId,
    unsent = false,
    linked = relatedTransferId != null || feeTransferId != null || tipPaymentId != null ||
        receivablePaymentId != null || receivableId != null,
    splits = splits,
    // Only the sending leg of a transfer holds the rate (the receiving leg's own is derived from it).
    fxRate = fxRate.takeIf { kind == "transfer" && amount < 0 },
)

/** The id a leg of a transfer made on the phone has until the server gives it one. */
fun unsentLegId(transferId: String, leg: String) = "$transferId:$leg"

/**
 * Lays the pending changes of the outbox over the mirror (ADR 0043, slice 4). Pure: [mirror] holds the live mirrored
 * entries the changes touch (a transfer's two legs included), [changes] the pending outbox rows in the order they were
 * made. The result has one value per entry the changes touch: the entry as it will be once sent, or null when it is
 * being deleted. Superseded and rejected changes are not in [changes]: the server's version is shown for those.
 */
object Overlay {
    fun apply(mirror: List<ShownEntry>, changes: List<OutboxRow>): Map<String, ShownEntry?> {
        val shown = LinkedHashMap<String, ShownEntry?>()
        mirror.forEach { shown[it.id] = it }
        for (change in changes) {
            val body = ApiJson.parseToJsonElement(change.body).jsonObject
            when (change.type) {
                "transaction.create" -> shown[change.entityId] = newEntry(change, body)
                "transaction.update" -> shown[change.entityId]?.let { shown[change.entityId] = edited(it, body) }
                "transaction.delete" -> if (change.entityId in shown) shown[change.entityId] = null
                "transfer.create" -> newLegs(change, body).forEach { shown[it.id] = it }
                "transfer.update" -> legsOf(shown, change.entityId).forEach { leg -> shown[leg.id] = editedLeg(leg, body) }
                "transfer.delete" -> legsOf(shown, change.entityId).forEach { leg -> shown[leg.id] = null }
            }
        }
        return shown
    }

    private fun legsOf(shown: Map<String, ShownEntry?>, transferId: String) =
        shown.values.filterNotNull().filter { it.transferId == transferId && it.kind == "transfer" }

    private fun newEntry(change: OutboxRow, body: JsonObject): ShownEntry {
        val money = body.getValue("amount").jsonObject
        return ShownEntry(
            id = change.entityId,
            accountId = body.text("accountId")!!,
            categoryId = body.text("categoryId"),
            kind = body.text("kind")!!,
            isSplit = body.splitLines().orEmpty().isNotEmpty(),
            date = body.text("date")!!,
            time = body.text("time"),
            amount = money.getValue("amount").jsonPrimitive.long,
            currency = money.text("currency")!!,
            payee = body.text("payee"),
            note = body.text("note"),
            status = body.text("status") ?: "cleared",
            tagIds = body.ids("tagIds").orEmpty(),
            createdAt = change.editedAt,
            transferId = null,
            unsent = true,
            splits = body.splitLines().orEmpty(),
        )
    }

    /** An entry update carries only the fields it changes. */
    private fun edited(entry: ShownEntry, body: JsonObject): ShownEntry {
        val money = body["amount"]?.takeIf { it != JsonNull }?.jsonObject
        // Lines sent replace the entry's; a null un-splits it; leaving them out keeps them.
        val lines = if ("splits" in body) body.splitLines().orEmpty() else entry.splits
        return entry.copy(
            accountId = body.text("accountId") ?: entry.accountId,
            categoryId = if ("categoryId" in body) body.text("categoryId") else entry.categoryId,
            kind = body.text("kind") ?: entry.kind,
            date = body.text("date") ?: entry.date,
            time = if ("time" in body) body.text("time") else entry.time,
            amount = money?.getValue("amount")?.jsonPrimitive?.long ?: entry.amount,
            currency = money?.text("currency") ?: entry.currency,
            payee = if ("payee" in body) body.text("payee") else entry.payee,
            note = if ("note" in body) body.text("note") else entry.note,
            status = body.text("status") ?: entry.status,
            tagIds = body.ids("tagIds") ?: entry.tagIds,
            unsent = true,
            isSplit = lines.isNotEmpty(),
            splits = lines,
        )
    }

    private fun newLegs(change: OutboxRow, body: JsonObject): List<ShownEntry> {
        val money = body.getValue("amount").jsonObject
        val amount = money.getValue("amount").jsonPrimitive.long
        val leg = ShownEntry(
            id = "",
            accountId = "",
            categoryId = null,
            kind = "transfer",
            isSplit = false,
            date = body.text("date")!!,
            time = body.text("time"),
            amount = 0,
            currency = money.text("currency")!!,
            payee = null,
            note = body.text("note"),
            status = "cleared",
            tagIds = body.ids("tagIds").orEmpty(),
            createdAt = change.editedAt,
            transferId = change.entityId,
            unsent = true,
        )
        // What arrives is in the receiving account's own currency when the two accounts differ.
        val arrived = body["receivedAmount"] as? JsonObject
        return listOf(
            leg.copy(id = unsentLegId(change.entityId, "from"), accountId = body.text("fromAccountId")!!, amount = -amount, fxRate = body.text("fxRate")),
            leg.copy(
                id = unsentLegId(change.entityId, "to"),
                accountId = body.text("toAccountId")!!,
                amount = arrived?.getValue("amount")?.jsonPrimitive?.long ?: amount,
                currency = arrived?.text("currency") ?: leg.currency,
            ),
        ) + feeAndBonus(change, body, leg, amount)
    }

    /**
     * The fee and the bonus a new transfer asks for: the server makes each one a separate entry (an expense in the sending
     * account, an income in the receiving one), so until it has, the phone shows them as entries of their own, read-only like
     * the ones it will pull, and the two balances are right meanwhile. A percentage fee is worked out from the amount sent as
     * the server works it out.
     */
    private fun feeAndBonus(change: OutboxRow, body: JsonObject, template: ShownEntry, sent: Long): List<ShownEntry> {
        val alone = template.copy(kind = "expense", transferId = null, linked = true, tagIds = emptyList(), note = null)
        val fee = (body["fee"] as? JsonObject)?.let { fee ->
            val money = fee["amount"] as? JsonObject
            val cost = money?.getValue("amount")?.jsonPrimitive?.long ?: fee["basisPoints"]?.jsonPrimitive?.long?.let { feeFromBps(sent, it) }
            cost?.let {
                alone.copy(
                    id = unsentLegId(change.entityId, "fee"), accountId = body.text("fromAccountId")!!, categoryId = fee.text("categoryId"),
                    amount = -it,
                )
            }
        }
        val bonus = (body["bonus"] as? JsonObject)?.let { bonus ->
            val money = bonus.getValue("amount").jsonObject
            alone.copy(
                id = unsentLegId(change.entityId, "bonus"), accountId = body.text("toAccountId")!!, categoryId = bonus.text("categoryId"),
                kind = "income", amount = money.getValue("amount").jsonPrimitive.long, currency = money.text("currency")!!,
            )
        }
        return listOfNotNull(fee, bonus)
    }

    /** A transfer update carries every field (the received amount too, when the currencies differ); the outgoing leg is the negative one. */
    private fun editedLeg(leg: ShownEntry, body: JsonObject): ShownEntry {
        val outgoing = leg.amount < 0
        // The receiving leg has its own amount and currency when the accounts differ in currency.
        val money = (body["receivedAmount"] as? JsonObject)?.takeIf { !outgoing } ?: body.getValue("amount").jsonObject
        val amount = money.getValue("amount").jsonPrimitive.long
        val currency = money.text("currency")!!
        return leg.copy(
            accountId = body.text(if (outgoing) "fromAccountId" else "toAccountId")!!,
            amount = if (outgoing) -amount else amount,
            currency = currency,
            // The server keeps the saved rate unless one is sent, and only while the sent currency stays the same.
            fxRate = if (outgoing) body.text("fxRate") ?: leg.fxRate.takeIf { leg.currency == currency } else null,
            date = body.text("date")!!,
            time = body.text("time"),
            note = body.text("note"),
            tagIds = body.ids("tagIds") ?: leg.tagIds,
            unsent = true,
        )
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    /** The lines of a body's `splits`, or null when it has none (or a null). */
    private fun JsonObject.splitLines(): List<ShownSplit>? = (this["splits"] as? JsonArray)?.map { element ->
        val line = element.jsonObject
        val money = line.getValue("amount").jsonObject
        ShownSplit(line.text("id"), line.text("categoryId")!!, money.getValue("amount").jsonPrimitive.long, line.text("note"))
    }

    private fun JsonObject.ids(name: String): List<String>? =
        (this[name] as? JsonArray)?.map { it.jsonPrimitive.content }
}

/** How much each account's balance changes once the unsent changes are applied (cleared entries only). */
fun balanceChanges(mirror: List<ShownEntry>, shown: Map<String, ShownEntry?>): Map<String, Long> {
    val change = mutableMapOf<String, Long>()
    for (entry in mirror) if (entry.status == "cleared") change.merge(entry.accountId, -entry.amount, Long::plus)
    for (entry in shown.values.filterNotNull()) if (entry.status == "cleared") change.merge(entry.accountId, entry.amount, Long::plus)
    return change.filterValues { it != 0L }
}

/** How much each tag's count of entries changes once the unsent changes are applied (a transfer is one entry). */
fun tagUsageChanges(mirror: List<ShownEntry>, shown: Map<String, ShownEntry?>): Map<String, Int> {
    // An entry is its transfer when it has one: both legs carry the same tags and count as one.
    fun tagsByEntry(entries: List<ShownEntry>) =
        entries.groupBy { it.transferId ?: it.id }.mapValues { (_, legs) -> legs.flatMap { it.tagIds }.toSet() }
    val before = tagsByEntry(mirror)
    val after = tagsByEntry(shown.values.filterNotNull())
    val change = mutableMapOf<String, Int>()
    for (entry in before.keys + after.keys) {
        val was = before[entry].orEmpty()
        val now = after[entry].orEmpty()
        for (tag in now - was) change.merge(tag, 1, Int::plus)
        for (tag in was - now) change.merge(tag, -1, Int::plus)
    }
    return change
}

/** The order of the entries list (the same as the SQL list): newest date, then time (none last), then creation. */
val NewestFirst: Comparator<ShownEntry> =
    compareByDescending<ShownEntry> { it.date }
        .thenBy { it.time == null }
        .thenByDescending { it.time }
        .thenByDescending { it.createdAt }
        .thenByDescending { it.id }
