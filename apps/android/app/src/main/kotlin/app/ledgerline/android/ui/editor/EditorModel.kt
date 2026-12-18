package app.ledgerline.android.ui.editor

import android.content.Context
import androidx.core.content.edit
import app.ledgerline.android.mirror.CategoryRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

enum class EntryMode { Expense, Income, Transfer }

/** What the editor opens on. Encoded as text so the screen can keep it across a rotation. */
sealed interface EditorTarget {
    data class New(val mode: EntryMode = EntryMode.Expense) : EditorTarget
    data class Entry(val id: String) : EditorTarget
    data class Transfer(val transferId: String) : EditorTarget

    /** A new entry filled in from a saved one (ADR 0058): the Add form, never an edit. */
    data class DuplicateEntry(val id: String) : EditorTarget

    /** A new transfer filled in from a saved one, with the fee and the bonus it still has. */
    data class DuplicateTransfer(val transferId: String) : EditorTarget

    /** A change the server rejected, opened to correct and send again. */
    data class Fix(val outboxId: String) : EditorTarget

    fun encode(): String = when (this) {
        is New -> "new:${mode.name}"
        is Entry -> "entry:$id"
        is Transfer -> "transfer:$transferId"
        is DuplicateEntry -> "copy-entry:$id"
        is DuplicateTransfer -> "copy-transfer:$transferId"
        is Fix -> "fix:$outboxId"
    }

    /** Whether saving makes a new record (an add or a copy) and not a change to a saved one. */
    val creates: Boolean get() = this is New || this is DuplicateEntry || this is DuplicateTransfer

    companion object {
        fun decode(text: String): EditorTarget {
            val (kind, value) = text.split(":", limit = 2)
            return when (kind) {
                "new" -> New(EntryMode.valueOf(value))
                "entry" -> Entry(value)
                "transfer" -> Transfer(value)
                "copy-entry" -> DuplicateEntry(value)
                "copy-transfer" -> DuplicateTransfer(value)
                else -> Fix(value)
            }
        }
    }
}

/** Why an entry cannot be edited on the phone (it is shown, and edited on the web). */
enum class ReadOnly { Linked, Gone }

enum class FormError {
    AmountMissing, AmountInvalid, AmountTooPrecise, AmountZero, AmountTooLarge,
    AccountMissing, ToAccountMissing, SameAccount, CategoryMissing, SplitsInvalid, CouldNotSave,
    /** A transfer between two currencies: the amount received (the same five problems as the amount sent). */
    ReceivedMissing, ReceivedInvalid, ReceivedTooPrecise, ReceivedZero, ReceivedTooLarge,
    /** A rate typed that cannot be stored, or none stored for the date and none typed. */
    RateInvalid, RateMissing,
    /** A new transfer's fee: not an amount or a percentage, a percentage that comes to less than the smallest unit, or no category. */
    FeeInvalid, FeeTooSmall, FeeCategoryMissing,
    /** A new transfer's bonus switched on: no valid amount, or no category. */
    BonusInvalid, BonusCategoryMissing,
}

/**
 * The categories of one kind in the web's order: each main category with its subcategories under it, by their sort
 * order. Archived ones are left out unless one is the current choice (which then shows as archived) or [includeArchived]
 * asks for them all, as a filter does: an archived category still has entries.
 */
internal fun categoryChoices(
    categories: List<CategoryRow>,
    kind: String,
    selectedId: String?,
    includeArchived: Boolean = false,
    /** More categories that are chosen (a split entry's lines), shown even when archived. */
    alsoSelected: Collection<String> = emptyList(),
): List<Choice> {
    val ofKind = categories.filter { it.kind == kind }
    val ids = ofKind.map { it.id }.toSet()
    val order = compareBy<CategoryRow>({ it.sortOrder }, { it.id })
    // A subcategory whose main category is gone is listed as a main one rather than lost.
    val roots = ofKind.filter { it.parentId == null || it.parentId !in ids }.sortedWith(order)
    val children = ofKind.filter { it.parentId in ids }.groupBy { it.parentId }
    return roots.flatMap { root ->
        (listOf(root) + children[root.id].orEmpty().sortedWith(order)).mapNotNull { category ->
            val archived = category.archivedAt != null || root.archivedAt != null
            if (archived && !includeArchived && category.id != selectedId && category.id !in alsoSelected) return@mapNotNull null
            val label = if (category.id != root.id) "${root.name} › ${category.name}" else category.name
            Choice(category.id, label, archived = archived)
        }
    }
}

/** The most tags one entry can have (the server's limit, as the web's picker). */
const val MaxTagsPerEntry = 10

@Serializable
data class EditorForm(
    val mode: EntryMode,
    val amount: String,
    val accountId: String?,
    val toAccountId: String?,
    val categoryId: String?,
    val date: String,
    val payee: String,
    val note: String,
    val tagIds: List<String>,
    /** "HH:mm", or null: empty for a new entry, as on the web. */
    val time: String? = null,
    /** The web's Status: off is cleared (the default), on is pending. A transfer has none. */
    val pending: Boolean = false,
    /** The lines of a split entry, or null when it has one category. [categoryId] is kept while split is on, for when it is switched off. */
    val splitLines: List<SplitLine>? = null,
    /** A transfer between two currencies: the amount that arrives, typed in the receiving account's currency. */
    val received: String = "",
    /** A transfer whose accounts are both outside the base currency: the rate typed by hand, base currency first. */
    val rateTyped: String = "",
    /** The delete question's two switches, on when the transfer has a bonus or a fee entry (the web's defaults). */
    val alsoDeleteBonus: Boolean = true,
    val alsoDeleteFee: Boolean = true,
    /** A new transfer's fee as typed ("2" or "2%"), filled from the sending account until the owner types (see [withTransferExtras]). */
    val feeText: String = "",
    val feeCategoryId: String? = null,
    /** The sending account the fee was last filled in for, so choosing another refills it and nothing else does. */
    val feeFor: String? = null,
    /** The bonus: on by default when the receiving account has a rate, its amount follows what arrives until the owner types one. */
    val bonusOn: Boolean = false,
    val bonusAmount: String = "",
    val bonusCategoryId: String? = null,
    val bonusFor: String? = null,
    val bonusEdited: Boolean = false,
    /** A copy of a transfer shows the copied bonus until a valid amount arrives, then follows it like any new transfer. */
    val bonusKept: Boolean = false,
    /** The fold with the fee and bonus categories; it opens by itself while one is needed and missing. */
    val extrasOpen: Boolean = false,
)

/** Split on: two lines, the first in the entry's category. Nothing changes when it is on already. */
fun EditorForm.splitOn(): EditorForm =
    if (splitLines != null) this else copy(splitLines = listOf(SplitLine(categoryId = categoryId), SplitLine()))

/** Split off: the entry's own category again (the first line's when it had none). */
fun EditorForm.splitOff(): EditorForm {
    val lines = splitLines ?: return this
    return copy(splitLines = null, categoryId = categoryId ?: lines.firstOrNull()?.categoryId)
}

/** One more empty line, up to the most an entry can have. */
fun EditorForm.addLine(): EditorForm =
    splitLines?.takeIf { it.size < MaxSplitLines }?.let { copy(splitLines = it + SplitLine()) } ?: this

/** The line at [index] gone, down to the fewest an entry can have. */
fun EditorForm.removeLine(index: Int): EditorForm =
    splitLines?.takeIf { it.size > MinSplitLines }?.let { lines -> copy(splitLines = lines.filterIndexed { i, _ -> i != index }) } ?: this

/** The line at [index] changed. */
fun EditorForm.setLine(index: Int, change: (SplitLine) -> SplitLine): EditorForm =
    splitLines?.let { lines -> copy(splitLines = lines.mapIndexed { i, line -> if (i == index) change(line) else line }) } ?: this

/** The form with From and To exchanged: a transfer's swap button. Between two currencies the two amounts change places too. */
fun EditorForm.swapped(crossCurrency: Boolean = false) = copy(
    accountId = toAccountId,
    toAccountId = accountId,
    // Each figure stays with its own currency; a rate typed by hand belonged to the old way round.
    amount = if (crossCurrency) received else amount,
    received = if (crossCurrency) amount else received,
    rateTyped = "",
)

data class EditorState(
    val isNew: Boolean,
    val form: EditorForm,
    /** The kinds the owner may switch between: all three for a new entry, expense and income for an entry. */
    val modes: List<EntryMode>,
    val accounts: List<Choice>,
    val toAccounts: List<Choice>,
    val categories: List<Choice>,
    val tags: List<Choice>,
    val readOnly: ReadOnly? = null,
    val canDelete: Boolean = false,
    /** A saved entry or transfer the phone can edit: the top bar offers Duplicate beside the trash. */
    val canDuplicate: Boolean = false,
    val errors: Set<FormError> = emptySet(),
    val saving: Boolean = false,
    val done: Boolean = false,
    /** The opening of the editor this state belongs to; a later opening never sees an earlier one's state. */
    val session: String = "",
    /** Every tag of the ledger, archived ones too, to tell whether a typed name is taken. */
    val knownTags: List<Choice> = emptyList(),
    /** A transfer between two currencies: what the form adds for it; null for everything else. */
    val cross: TransferCross? = null,
    /** A saved transfer has a bonus entry or a fee entry of its own (the form says so, and the delete question offers them). */
    val hasBonus: Boolean = false,
    val hasFee: Boolean = false,
    /** A new transfer's fee and bonus; null for everything else (an edit leaves both alone, as on the web). */
    val extras: TransferExtras? = null,
    /** The categories the fee (expenses) and the bonus (income) can be filed under, for a new transfer. */
    val feeCategories: List<Choice> = emptyList(),
    val bonusCategories: List<Choice> = emptyList(),
)

/** The inline "New category" box under the Category field (the web's quick add). Null in the view model while it is closed. */
data class NewCategory(
    val name: String = "",
    val creating: Boolean = false,
    val error: WriteError? = null,
) {
    /** The name the API takes: something in it, and no more than 100 characters. */
    val valid: Boolean get() = name.trim().let { it.isNotEmpty() && it.length <= app.ledgerline.android.ui.categories.MaxCategoryName }
}

/** The account and categories used last, so a new entry is mostly filled in already. */
interface FormMemory {
    fun account(): String?

    fun category(kind: String): String?

    fun remember(accountId: String, kind: String, categoryId: String?)
}

@Singleton
class PrefsFormMemory @Inject constructor(@ApplicationContext context: Context) : FormMemory {
    private val prefs = context.getSharedPreferences("editor", Context.MODE_PRIVATE)

    override fun account() = prefs.getString("account", null)

    override fun category(kind: String) = prefs.getString("category_$kind", null)

    override fun remember(accountId: String, kind: String, categoryId: String?) = prefs.edit {
        putString("account", accountId)
        if (kind != "transfer") putString("category_$kind", categoryId)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class FormMemoryModule {
    @Binds
    abstract fun bindFormMemory(memory: PrefsFormMemory): FormMemory
}
