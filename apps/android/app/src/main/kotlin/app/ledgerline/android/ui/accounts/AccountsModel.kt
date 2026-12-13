package app.ledgerline.android.ui.accounts

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.editor.AmountInput
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.android.ui.editor.amountText
import app.ledgerline.android.ui.editor.issue
import app.ledgerline.android.ui.editor.parseAmount
import app.ledgerline.api.CreateAccount
import app.ledgerline.api.Money
import app.ledgerline.api.UpdateAccount

/*
 * What the Accounts screen decides, as plain functions of plain data (ADR 0046): the groups, the one hint of a row, the
 * form's rules and the bodies it sends. The screens only draw the answers.
 */

/** The account types in the web's order. */
val AccountTypes = listOf("bank", "cash", "card", "wallet", "loan", "savings")

/** A card or a loan is a debt: below zero is what is owed. */
fun isLiability(type: String): Boolean = type == "card" || type == "loan"

/** What a balance means when it is not plain money to hand (the web's `accountHint`). */
enum class BalanceNote { None, Overdrawn, Owed, Credit }

fun balanceNote(type: String, balance: Long): BalanceNote = when {
    isLiability(type) -> when {
        balance < 0 -> BalanceNote.Owed
        balance > 0 -> BalanceNote.Credit
        else -> BalanceNote.None
    }
    balance < 0 -> BalanceNote.Overdrawn
    else -> BalanceNote.None
}

/** One account of the list: as the phone holds it, and what it is worth now (unsent changes included). */
data class AccountItem(val row: AccountRow, val balance: Long, val pending: Int)

/** The active accounts in two groups, money to hand first, and the archived ones apart; a client's own balance accounts are left out. */
data class AccountGroups(val liquid: List<AccountItem>, val debt: List<AccountItem>, val archived: List<AccountItem>) {
    val isEmpty: Boolean get() = liquid.isEmpty() && debt.isEmpty() && archived.isEmpty()
}

fun accountGroups(items: List<AccountItem>): AccountGroups {
    val own = items.filter { it.row.contactId == null }.sortedWith(compareBy({ it.row.name.lowercase() }, { it.row.id }))
    val active = own.filter { it.row.archivedAt == null }
    return AccountGroups(active.filter { !isLiability(it.row.type) }, active.filter { isLiability(it.row.type) }, own.filter { it.row.archivedAt != null })
}

/**
 * The Add or Edit form. [amount] is the opening balance as typed, without a sign; [negative] says which way it goes
 * (Overdrawn, or Money owed for a card or a loan). [editing] is the account being edited, at the version the phone held.
 */
data class AccountForm(
    val currency: String,
    val editing: AccountRow? = null,
    val name: String = "",
    val type: String = "bank",
    val amount: String = "",
    val negative: Boolean = false,
    /** The owner chose the direction, so a change of type no longer picks it. */
    val directionTouched: Boolean = false,
)

/** A new account in [currency], or [row] as it is now. */
fun accountFormFor(row: AccountRow?, currency: String): AccountForm {
    if (row == null) return AccountForm(currency)
    val opening = row.openingAmount
    return AccountForm(
        currency = row.currency, editing = row, name = row.name, type = row.type,
        amount = if (opening == 0L) "" else amountText(opening, row.currency), negative = opening < 0, directionTouched = true,
    )
}

/** Another type; a card or a loan starts as Money owed and the others as not, until the owner chooses the direction. */
fun AccountForm.withType(type: String): AccountForm = copy(type = type, negative = if (directionTouched) negative else isLiability(type))

fun AccountForm.withNegative(on: Boolean): AccountForm = copy(negative = on, directionTouched = true)

enum class NameIssue { Missing, TooLong }

/** What the form says once read: the name and the signed opening balance when they are fine, and what is wrong when not. */
data class AccountCheck(val name: String?, val openingMinor: Long?, val nameIssue: NameIssue?, val amountIssue: AmountIssue?) {
    val ok: Boolean get() = name != null && openingMinor != null && nameIssue == null && amountIssue == null
}

fun checkAccountForm(form: AccountForm): AccountCheck {
    val name = form.name.trim()
    val nameIssue = when {
        name.isEmpty() -> NameIssue.Missing
        name.length > MaxAccountName -> NameIssue.TooLong
        else -> null
    }
    // An empty or zero balance is zero (the web fills in 0.00); anything else is read as the amount box reads it.
    val parsed = if (form.amount.isBlank()) AmountInput.Valid(0) else parseAmount(form.amount, form.currency)
    val minor = when (parsed) {
        is AmountInput.Valid -> parsed.minor
        AmountInput.Zero -> 0L
        else -> null
    }
    val amountIssue = if (minor == null) parsed.issue() else null
    return AccountCheck(name.takeIf { nameIssue == null }, minor?.let { if (form.negative) -it else it }, nameIssue, amountIssue)
}

/** The most characters an account's name may have (the server's limit). */
const val MaxAccountName = 100

/** An add needs only a valid form; an edit needs something different from the account as the phone holds it. */
fun AccountForm.changed(check: AccountCheck): Boolean {
    val row = editing ?: return true
    return check.name != row.name || type != row.type || check.openingMinor != row.openingAmount
}

fun createAccountBody(form: AccountForm, check: AccountCheck): CreateAccount =
    CreateAccount(check.name!!, form.type, Money(check.openingMinor!!, form.currency))

/** Only what differs from [row]; null when nothing does. */
fun updateAccountBody(row: AccountRow, form: AccountForm, check: AccountCheck): UpdateAccount? {
    val name = check.name?.takeIf { it != row.name }
    val type = form.type.takeIf { it != row.type }
    val opening = check.openingMinor?.takeIf { it != row.openingAmount }?.let { Money(it, row.openingCurrency) }
    if (name == null && type == null && opening == null) return null
    return UpdateAccount(row.version, name, type, opening)
}

/** What just worked, said once under the toolbar. */
sealed interface AccountNotice {
    data class Added(val name: String) : AccountNotice

    data class Saved(val name: String) : AccountNotice

    data class Archived(val name: String) : AccountNotice

    data class Unarchived(val name: String) : AccountNotice

    data class Deleted(val name: String) : AccountNotice
}

/** An archive or unarchive question waiting for an answer. */
data class ArchiveAsk(val account: AccountRow, val restore: Boolean)

/** One delete question waiting for an answer: [uses] is how many entries use the account; with any, nothing may be sent. */
data class DeleteAsk(val account: AccountRow, val uses: Int) {
    /** Archiving keeps the history, so it is offered in place of a delete that cannot go ahead. */
    val canArchiveInstead: Boolean get() = account.archivedAt == null
}

/** Everything the screens show besides the accounts themselves. */
data class AccountsView(
    val archivedOpen: Boolean = false,
    val form: AccountForm? = null,
    /** The currencies the form may choose for a new account: the base one, and the ones the ledger has added. */
    val currencies: List<String> = emptyList(),
    /** A Save was tried: the form says what is wrong with it. */
    val showProblems: Boolean = false,
    val saving: Boolean = false,
    val error: WriteError? = null,
    val notice: AccountNotice? = null,
    /** The account whose actions sheet is open. */
    val menu: AccountItem? = null,
    val archiveAsk: ArchiveAsk? = null,
    val deleteAsk: DeleteAsk? = null,
)
