package app.ledgerline.android.ui.loans

import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.editor.AmountInput
import app.ledgerline.android.ui.editor.amountProblem
import app.ledgerline.android.ui.editor.amountText
import app.ledgerline.android.ui.editor.parseAmount
import app.ledgerline.api.LoanMove
import app.ledgerline.api.LoanOpening
import app.ledgerline.api.Money
import app.ledgerline.api.WaiveLoan
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** What the sheet does with the money: [Lend] and [Borrow] open a loan or add to it, [Repay] settles some of what is open. */
enum class LoanKind { Lend, Borrow, Repay, Waive, Opening }

/** The choice "A new person" in Add loan. */
const val NewLoanPerson = "new"

/** The longest name the server takes. */
const val LoanNameMax = 100

/** One of a person's loans as the form needs it: what is open, the balance from before Ledgerline and the version that changes it. */
@Serializable
data class HeldLoan(val currency: String, val balance: Long, val opening: Long, val version: Int)

/** A person Add loan can choose. */
@Serializable
data class LoanPersonChoice(val id: String, val name: String, val archived: Boolean, val loans: List<HeldLoan>)

/**
 * What Add loan asks first: who. [chosen] is empty while nobody is chosen, [NewLoanPerson], or a person's id. A new person
 * who was created stays in [createdId] (for the name [createdName]), so a retry of the loan does not create them twice.
 */
@Serializable
data class AddLoan(
    val people: List<LoanPersonChoice>,
    val chosen: String,
    val newName: String = "",
    val createdName: String? = null,
    val createdId: String? = null,
)

/** The person the money moves to or from, as the phone holds them when the sheet opens. */
@Serializable
data class LoanWho(val id: String, val name: String)

/** One of the owner's own open accounts (an account kept for a client or a person is not one). */
@Serializable
data class LoanAccount(val id: String, val name: String, val currency: String)

/** What is open with the person in one currency: positive when they owe you, negative when you owe them. */
@Serializable
data class OpenLoan(val currency: String, val balance: Long)

/** What is wrong with the form; each is said next to the field it belongs to. */
enum class LoanProblem { PersonMissing, NameMissing, AmountMissing, AmountInvalid, AmountTooPrecise, AmountZero, AmountTooLarge, AccountMissing, CategoryMissing, MoreThanOpen }

/** The longest note the server takes. */
const val LoanNoteMax = 2_000

/**
 * The loan form (ADR 0050, slice 6 and the loans parity amendment; the web's `LoanDialog`): lend, borrow, repay, waive, or a
 * balance from before Ledgerline, for one person or, opened by Add loan ([add]), for the person chosen in it. The amount
 * starts empty, also for a repayment. For a lend or a borrow the account decides the currency; a repayment or a waiver is
 * in the currency of the loan being settled ([currency], the one chosen if it is open, else the first). A balance from
 * before Ledgerline moves no money: it has a currency, a direction and an amount, and replaces the one in its currency.
 * With no account chosen the first one offered is used, as on the web.
 */
@Serializable
data class LoanForm(
    val who: LoanWho,
    val kind: LoanKind,
    /** The loans with something left, in the order the server lists them. */
    val open: List<OpenLoan>,
    val accounts: List<LoanAccount>,
    val date: String,
    val accountId: String? = null,
    /** The currency chosen for a repayment, a waiver or a starting balance. */
    val chosenCurrency: String? = null,
    val amount: String = "",
    val note: String = "",
    /** Set while the sheet was opened by Add loan. */
    val add: AddLoan? = null,
    /** For a starting balance: all the person's loans, settled ones too (it replaces the one in its currency). */
    val held: List<HeldLoan> = emptyList(),
    /** The currencies a balance from before Ledgerline can be in. */
    val currencies: List<String> = emptyList(),
    /** For a balance from before Ledgerline: you owe them, not they you. */
    val iOwe: Boolean = false,
    /** For a waiver. */
    val categoryId: String? = null,
    /** Changing a balance from before Ledgerline: its currency stays. */
    val editing: Boolean = false,
) {
    private val settles: Boolean get() = kind == LoanKind.Repay || kind == LoanKind.Waive

    /** Lending, borrowing and repaying move money through one of your own accounts. */
    val moves: Boolean get() = kind == LoanKind.Lend || kind == LoanKind.Borrow || kind == LoanKind.Repay

    /** The currency of the loan being settled or of the starting balance; null for a lend or a borrow. */
    val currency: String?
        get() = when {
            settles -> chosenCurrency?.takeIf { c -> open.any { it.currency == c } } ?: open.firstOrNull()?.currency
            kind == LoanKind.Opening -> chosenCurrency ?: BaseCurrency
            else -> null
        }

    /** The currencies the sheet can choose from; the row shows only when there is more than one. */
    val currencyChoices: List<String>
        get() = when {
            settles -> open.map { it.currency }
            // A starting balance being changed was given no currencies, so its own stays.
            kind == LoanKind.Opening -> currencies
            else -> emptyList()
        }.takeIf { it.size > 1 }.orEmpty()

    /** What is left in [currency], signed: positive when they owe you. */
    val balance: Long get() = open.firstOrNull { it.currency == currency }?.balance ?: 0

    val owedToYou: Boolean get() = balance > 0

    /** The loan whose starting balance this form replaces, when there is one in the currency chosen. */
    val existing: HeldLoan? get() = if (kind == LoanKind.Opening) held.firstOrNull { it.currency == currency } else null

    /** The accounts to choose from: any for a lend or a borrow, those in the loan's currency for a repayment. */
    val usable: List<LoanAccount> get() = if (kind == LoanKind.Repay) accounts.filter { it.currency == currency } else accounts

    /** The account the money goes through: the chosen one while it is offered, else the first offered. */
    val account: LoanAccount? get() = if (moves) usable.firstOrNull { it.id == accountId } ?: usable.firstOrNull() else null

    /** Money comes into the account when borrowing and when they pay you back; it goes out when lending and when you pay them back. */
    val accountReceives: Boolean get() = kind == LoanKind.Borrow || (kind == LoanKind.Repay && owedToYou)

    /** The currency the amount is in: the loan's for a repayment or a starting balance, else the account's (the base currency until there is one). */
    val amountCurrency: String get() = currency ?: account?.currency ?: BaseCurrency

    private val parsed: AmountInput get() = parseAmount(amount, amountCurrency)

    /** A repayment in another currency starts over with the account (the one chosen may not be in it); what was typed stays. */
    fun withCurrency(code: String) = copy(chosenCurrency = code, accountId = null, categoryId = null)

    /** Add loan's "what happened". */
    fun withKind(next: LoanKind) = copy(kind = next)

    /** Add loan's "who": their name and loans come with them; the currency chosen for someone else does not. */
    fun choosePerson(id: String): LoanForm {
        val adding = add ?: return this
        val person = adding.people.firstOrNull { it.id == id }
        val loans = person?.loans.orEmpty()
        return copy(
            add = adding.copy(chosen = id),
            who = LoanWho(person?.id.orEmpty(), person?.name ?: if (id == NewLoanPerson) adding.newName.trim() else ""),
            held = loans,
            open = loans.filter { it.balance != 0L }.map { OpenLoan(it.currency, it.balance) },
            chosenCurrency = null,
        )
    }

    fun typeName(text: String): LoanForm {
        val adding = add ?: return this
        val name = text.take(LoanNameMax)
        return copy(add = adding.copy(newName = name), who = LoanWho("", name.trim()))
    }

    fun problems(): List<LoanProblem> = buildList {
        if (add != null) {
            if (add.chosen.isEmpty()) add(LoanProblem.PersonMissing)
            if (add.chosen == NewLoanPerson && add.newName.isBlank()) add(LoanProblem.NameMissing)
        }
        if (kind != LoanKind.Waive) {
            val input = parsed
            // Zero is a way to clear a starting balance that exists; it cannot make a new one.
            if (!(input == AmountInput.Zero && existing != null)) input.amountProblem<LoanProblem>()?.let { add(it) }
            if (input is AmountInput.Valid && kind == LoanKind.Repay && input.minor > abs(balance)) add(LoanProblem.MoreThanOpen)
        }
        if (moves && account == null) add(LoanProblem.AccountMissing)
        if (kind == LoanKind.Waive && categoryId == null) add(LoanProblem.CategoryMissing)
    }

    private val minor: Long get() = (parsed as? AmountInput.Valid)?.minor ?: 0

    private val trimmedNote: String? get() = note.trim().take(LoanNoteMax).ifEmpty { null }

    /** The body of a lend, borrow or repayment; null while anything is wrong or for the other kinds. */
    fun request(): LoanMove? {
        if (!moves || problems().isNotEmpty()) return null
        return LoanMove(account!!.id, Money(minor, amountCurrency), date, time = null, note = trimmedNote)
    }

    fun waiveRequest(): WaiveLoan? {
        if (kind != LoanKind.Waive || problems().isNotEmpty()) return null
        return WaiveLoan(currency ?: return null, categoryId!!, date, trimmedNote)
    }

    fun openingRequest(): LoanOpening? {
        if (kind != LoanKind.Opening || problems().isNotEmpty()) return null
        return LoanOpening(Money(if (iOwe) -minor else minor, amountCurrency), existing?.version)
    }

    companion object {
        /** Add loan: with people to choose from nobody is preselected, so a loan is never saved to the wrong one. */
        fun forPeople(people: List<LoanPersonChoice>, accounts: List<LoanAccount>, currencies: List<String>, today: String) = LoanForm(
            LoanWho("", ""), LoanKind.Lend, emptyList(), accounts, today,
            add = AddLoan(people, if (people.isEmpty()) NewLoanPerson else ""),
            currencies = currencies,
        )

        /** Changing the balance from before Ledgerline of [loan]. */
        fun change(who: LoanWho, loan: HeldLoan, today: String) = LoanForm(
            who, LoanKind.Opening, emptyList(), emptyList(), today,
            chosenCurrency = loan.currency,
            amount = amountText(loan.opening, loan.currency),
            held = listOf(loan),
            iOwe = loan.opening < 0,
            editing = true,
        )

        fun start(who: LoanWho, kind: LoanKind, open: List<OpenLoan>, accounts: List<LoanAccount>, today: String) =
            LoanForm(who, kind, open, accounts, today)
    }
}
