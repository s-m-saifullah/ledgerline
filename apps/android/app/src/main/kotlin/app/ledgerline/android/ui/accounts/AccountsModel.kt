package app.ledgerline.android.ui.accounts

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.AmountInput
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.android.ui.editor.amountText
import app.ledgerline.android.ui.editor.issue
import app.ledgerline.android.ui.editor.parseAmount
import app.ledgerline.android.ui.editor.readTypedDecimal
import app.ledgerline.api.Change
import app.ledgerline.api.CreateAccount
import app.ledgerline.api.DefaultFee
import app.ledgerline.api.Money
import app.ledgerline.api.UpdateAccount
import java.math.BigDecimal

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
    /** The transfer bonus as typed, a percentage ("2.5"); empty is none. */
    val bonusRate: String = "",
    /** The income category the bonus goes to; only used while a rate is typed. */
    val bonusCategoryId: String? = null,
    /** The usual fee as typed: "2" is a fixed amount in the account's currency, "2%" a percentage; empty is none. */
    val fee: String = "",
    val feeCategoryId: String? = null,
    /** The Transfer settings fold is open. */
    val settingsOpen: Boolean = false,
)

/** A new account in [currency], or [row] as it is now. */
fun accountFormFor(row: AccountRow?, currency: String): AccountForm {
    if (row == null) return AccountForm(currency)
    val opening = row.openingAmount
    return AccountForm(
        currency = row.currency, editing = row, name = row.name, type = row.type,
        amount = if (opening == 0L) "" else amountText(opening, row.currency), negative = opening < 0, directionTouched = true,
        bonusRate = percentText(row.inboundBonusBps), bonusCategoryId = row.bonusCategoryId,
        fee = feeText(row), feeCategoryId = row.feeCategoryId,
        settingsOpen = row.inboundBonusBps != null || row.bonusCategoryId != null || row.feeCategoryId != null || storedFee(row) != FeeInput.None,
    )
}

/** Another type; a card or a loan starts as Money owed and the others as not, until the owner chooses the direction. */
fun AccountForm.withType(type: String): AccountForm = copy(type = type, negative = if (directionTouched) negative else isLiability(type))

fun AccountForm.withNegative(on: Boolean): AccountForm = copy(negative = on, directionTouched = true)

enum class NameIssue { Missing, TooLong }

/** What the Usual fee box holds once read (ADR 0025): nothing, a fixed amount, a percentage, or a mistake. */
sealed interface FeeInput {
    data object None : FeeInput

    data class Fixed(val minor: Long) : FeeInput

    data class Percent(val bps: Long) : FeeInput

    data class Invalid(val issue: FeeIssue) : FeeInput
}

/** What is wrong with a fee: not a percentage from 0.01 to 100, not an amount the currency can hold, or too large. */
enum class FeeIssue { Percent, Amount, TooLarge }

private val PercentPattern = Regex("^(\\d{1,3})(?:\\.(\\d{1,2}))?$")

/** "2.5" is 250 basis points; anything that is not 0.01 to 100 with at most two decimals is null (the web's `percentToBps`). */
fun parsePercentBps(text: String): Long? {
    val match = PercentPattern.matchEntire(readTypedDecimal(text.trim().replace(',', '.'))) ?: return null
    val bps = match.groupValues[1].toLong() * 100 + match.groupValues[2].padEnd(2, '0').toLong()
    return bps.takeIf { it in 1..MaxBasisPoints }
}

/** A hundred percent, the most a bonus or a fee may be. */
private const val MaxBasisPoints = 10_000L

/** Basis points as typed into the rate box ("2.5"); empty for none. */
fun percentText(bps: Long?): String =
    if (bps == null) "" else BigDecimal.valueOf(bps, 2).stripTrailingZeros().toPlainString()

/** The box's text read: a plain number is a fixed fee in [currency], a number with % a percentage of what is sent. */
fun parseFee(text: String, currency: String): FeeInput {
    val typed = text.trim()
    if (typed.isEmpty()) return FeeInput.None
    if (typed.endsWith("%")) return parsePercentBps(typed.dropLast(1))?.let { FeeInput.Percent(it) } ?: FeeInput.Invalid(FeeIssue.Percent)
    return when (val amount = parseAmount(typed, currency)) {
        is AmountInput.Valid -> FeeInput.Fixed(amount.minor)
        AmountInput.TooLarge -> FeeInput.Invalid(FeeIssue.TooLarge)
        else -> FeeInput.Invalid(FeeIssue.Amount)
    }
}

/** An account's remembered fee as it would be typed into the box ("2.00" or "1.5%"); empty for none. */
fun feeText(row: AccountRow): String = when (val fee = storedFee(row)) {
    FeeInput.None, is FeeInput.Invalid -> ""
    is FeeInput.Fixed -> amountText(fee.minor, row.currency)
    is FeeInput.Percent -> "${percentText(fee.bps)}%"
}

/** The fee the phone holds for [row] (a fixed one is in the account's own currency, the server's rule). */
private fun storedFee(row: AccountRow): FeeInput = when {
    row.defaultFeeAmount != null -> FeeInput.Fixed(row.defaultFeeAmount)
    row.defaultFeeBps != null -> FeeInput.Percent(row.defaultFeeBps)
    else -> FeeInput.None
}

/** The fee as the API holds it; null for no fee (or one that cannot be read, which is never sent). */
private fun feeBody(fee: FeeInput, currency: String): DefaultFee? = when (fee) {
    is FeeInput.Fixed -> DefaultFee(amount = Money(fee.minor, currency))
    is FeeInput.Percent -> DefaultFee(basisPoints = fee.bps)
    FeeInput.None, is FeeInput.Invalid -> null
}

/** What the form says once read: the name and the signed opening balance when they are fine, and what is wrong when not. */
data class AccountCheck(
    val name: String?,
    val openingMinor: Long?,
    val nameIssue: NameIssue?,
    val amountIssue: AmountIssue?,
    /** The bonus in basis points, or null for none (or a rate that cannot be read: see [bonusRateIssue]). */
    val bonusBps: Long? = null,
    val bonusRateIssue: Boolean = false,
    val fee: FeeInput = FeeInput.None,
) {
    val feeIssue: FeeIssue? get() = (fee as? FeeInput.Invalid)?.issue

    /** Something is wrong inside the Transfer settings fold. */
    val settingsProblem: Boolean get() = bonusRateIssue || feeIssue != null

    val ok: Boolean get() = name != null && openingMinor != null && nameIssue == null && amountIssue == null && !settingsProblem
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
    val rate = form.bonusRate.trim()
    val bonusBps = if (rate.isEmpty()) null else parsePercentBps(rate)
    return AccountCheck(
        name.takeIf { nameIssue == null }, minor?.let { if (form.negative) -it else it }, nameIssue, amountIssue,
        bonusBps = bonusBps, bonusRateIssue = rate.isNotEmpty() && bonusBps == null, fee = parseFee(form.fee, form.currency),
    )
}

/** The most characters an account's name may have (the server's limit). */
const val MaxAccountName = 100

/** What an edit does to each of the four transfer settings, against the account as the phone holds it. */
data class SettingsEdit(
    val bonusBps: Change<Long> = Change.Unchanged,
    val bonusCategoryId: Change<String> = Change.Unchanged,
    val feeCategoryId: Change<String> = Change.Unchanged,
    val fee: Change<DefaultFee> = Change.Unchanged,
) {
    val isEmpty: Boolean get() = this == SettingsEdit()
}

fun settingsEdit(row: AccountRow, form: AccountForm, check: AccountCheck): SettingsEdit {
    // A bonus category goes with a rate: while none is typed, none is wanted.
    val bonusCategory = form.bonusCategoryId.takeIf { form.bonusRate.isNotBlank() }
    return SettingsEdit(
        bonusBps = if (check.bonusRateIssue) Change.Unchanged else changeOf(check.bonusBps, row.inboundBonusBps),
        bonusCategoryId = changeOf(bonusCategory, row.bonusCategoryId),
        feeCategoryId = changeOf(form.feeCategoryId, row.feeCategoryId),
        fee = when {
            check.fee is FeeInput.Invalid || check.fee == storedFee(row) -> Change.Unchanged
            else -> feeBody(check.fee, row.currency)?.let { Change.Set(it) } ?: Change.Clear
        },
    )
}

private fun <T : Any> changeOf(wanted: T?, stored: T?): Change<T> = when {
    wanted == stored -> Change.Unchanged
    wanted == null -> Change.Clear
    else -> Change.Set(wanted)
}

/** An add needs only a valid form; an edit needs something different from the account as the phone holds it. */
fun AccountForm.changed(check: AccountCheck): Boolean {
    val row = editing ?: return true
    return check.name != row.name || type != row.type || check.openingMinor != row.openingAmount || !settingsEdit(row, this, check).isEmpty
}

fun createAccountBody(form: AccountForm, check: AccountCheck): CreateAccount = CreateAccount(
    check.name!!, form.type, Money(check.openingMinor!!, form.currency),
    inboundBonusBps = check.bonusBps,
    bonusCategoryId = form.bonusCategoryId.takeIf { check.bonusBps != null },
    feeCategoryId = form.feeCategoryId,
    defaultFee = feeBody(check.fee, form.currency),
)

/** Only what differs from [row]; null when nothing does. The settings are untouched unless the form changed them. */
fun updateAccountBody(row: AccountRow, form: AccountForm, check: AccountCheck): UpdateAccount? {
    val name = check.name?.takeIf { it != row.name }
    val type = form.type.takeIf { it != row.type }
    val opening = check.openingMinor?.takeIf { it != row.openingAmount }?.let { Money(it, row.openingCurrency) }
    val settings = settingsEdit(row, form, check)
    if (name == null && type == null && opening == null && settings.isEmpty) return null
    return UpdateAccount(row.version, name, type, opening, settings.bonusBps, settings.bonusCategoryId, settings.feeCategoryId, settings.fee)
}

/** What just worked, said once under the toolbar. */
sealed interface AccountNotice {
    data class Added(val name: String) : AccountNotice

    data class Saved(val name: String) : AccountNotice

    data class Archived(val name: String) : AccountNotice

    data class Unarchived(val name: String) : AccountNotice

    data class Deleted(val name: String) : AccountNotice

    /** A balance correction was saved from Update balance (it waits in the outbox when the phone is offline). */
    data object BalanceUpdated : AccountNotice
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
    /** The active income categories a bonus may go to, and the expense ones a fee may be filed under (a chosen archived one stays listed, marked). */
    val incomeCategories: List<Choice> = emptyList(),
    val expenseCategories: List<Choice> = emptyList(),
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
