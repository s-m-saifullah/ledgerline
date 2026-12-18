package app.ledgerline.android.ui.editor

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.CategoryRow
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.overlay.ShownEntry

/** A transfer's own fee or bonus entry as a copy needs it: the amount in the entry's currency and its category. */
data class CopiedExtra(val minor: Long, val currency: String, val categoryId: String?)

/** What a copy checks the saved record against: what can still be chosen today. */
internal class CopyContext(
    val accounts: List<AccountRow>,
    val categories: List<CategoryRow>,
    val tags: List<TagRow>,
    val today: String,
) {
    /** The account when a new entry can still use it (not archived, not a client's balance account); otherwise left empty. */
    fun account(id: String): String? = accounts.find { it.id == id }?.takeIf { it.usable() }?.id

    /** The category when the Add form would offer it for this kind (live, and so is its main category); otherwise left empty. */
    fun category(id: String?, kind: String): String? {
        val category = categories.find { it.id == id && it.kind == kind } ?: return null
        val parent = category.parentId?.let { parentId -> categories.find { it.id == parentId } }
        return category.id.takeIf { category.archivedAt == null && parent?.archivedAt == null }
    }

    /** The tags that are still live, in the saved record's order. */
    fun tags(ids: List<String>): List<String> {
        val live = tags.filter { it.archivedAt == null }.map { it.id }.toSet()
        return ids.filter { it in live }
    }
}

/** An account a new entry or transfer can use: not archived and not a client's balance account. */
internal fun AccountRow.usable() = archivedAt == null && contactId == null

/**
 * The Add form of a new entry from a saved one (ADR 0058): its kind, account, category (a split keeps each line's category with
 * no amount and no note), payee and tags. The amount, date (today), time, status and note are an Add form's own starting values.
 */
internal fun duplicateEntryForm(entry: ShownEntry, context: CopyContext): EditorForm {
    val mode = if (entry.kind == "income") EntryMode.Income else EntryMode.Expense
    val kind = if (mode == EntryMode.Income) "income" else "expense"
    return EditorForm(
        mode = mode,
        amount = "",
        accountId = context.account(entry.accountId),
        toAccountId = null,
        categoryId = context.category(entry.categoryId, kind),
        date = context.today,
        payee = entry.payee.orEmpty(),
        note = "",
        tagIds = context.tags(entry.tagIds),
        splitLines = entry.splits.takeIf { entry.isSplit }?.map { SplitLine(categoryId = context.category(it.categoryId, kind)) },
    )
}

/**
 * The Add form of a new transfer from a saved one: both accounts, the tags, and the fee and the bonus it still has, as fixed
 * amounts. The amounts, the rate, the date (today), the time and the note start empty. A transfer that had no fee does not pick
 * up its sending account's usual one, and one that had no bonus keeps the switch off: the accounts are marked as already filled.
 */
internal fun duplicateTransferForm(from: ShownEntry, to: ShownEntry, fee: CopiedExtra?, bonus: CopiedExtra?, context: CopyContext): EditorForm {
    val sending = context.account(from.accountId)
    val receiving = context.account(to.accountId)
    return EditorForm(
        mode = EntryMode.Transfer,
        amount = "",
        accountId = sending,
        toAccountId = receiving,
        categoryId = null,
        date = context.today,
        payee = "",
        note = "",
        tagIds = context.tags(from.tagIds),
        feeText = fee?.let { amountText(it.minor, it.currency) }.orEmpty(),
        feeCategoryId = fee?.let { context.category(it.categoryId, "expense") },
        feeFor = sending,
        bonusOn = bonus != null,
        bonusAmount = bonus?.let { amountText(it.minor, it.currency) }.orEmpty(),
        bonusCategoryId = bonus?.let { context.category(it.categoryId, "income") },
        bonusFor = receiving,
        bonusKept = bonus != null,
    )
}
