package app.ledgerline.android.ui.loans

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.Draft
import app.ledgerline.android.drafts.keepDraft
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.online.LoanWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.settings.PaymentChoicesStore
import app.ledgerline.android.ui.categories.MaxCategoryName
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.editor.categoryChoices
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.api.CreateCategory
import app.ledgerline.api.CreateContact
import app.ledgerline.api.LoanBalance
import app.ledgerline.api.LoanPerson
import app.ledgerline.api.LoanResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import javax.inject.Inject

/** The loan sheet as the screen sees it: the form, the problems found when Save was pressed, whether a write is in flight, how the last one ended and whether the question is showing. */
data class LoanUi(
    val form: LoanForm,
    val errors: Set<LoanProblem> = emptySet(),
    val saving: Boolean = false,
    val error: WriteError? = null,
    val asking: Boolean = false,
    /** The categories a waiver chooses from, of each kind. */
    val expenseCategories: List<Choice> = emptyList(),
    val incomeCategories: List<Choice> = emptyList(),
    val creatingCategory: Boolean = false,
    val categoryError: WriteError? = null,
) {
    /** The categories of the kind the waiver is: an expense when they owed you, else income. */
    val categories: List<Choice> get() = if (form.owedToYou) expenseCategories else incomeCategories
}

/** What the sheet keeps through Android ending the app: the form (it holds the accounts it can choose from), with the ledger it belongs to. */
@Serializable
internal data class LoanDraft(val ledgerId: String, val form: LoanForm)

/**
 * Lending to a person, borrowing from them, repaying or waiving what is open, and the balance from before Ledgerline, for one
 * person or through Add loan (ADR 0050, slice 6 and the loans parity amendment). Save checks the form and asks the
 * confirmation question; nothing is sent until it is answered. A starting balance moves no money and is sent at once, as on
 * the web. Each write is one idempotent call with a key per change, so a retry after a lost answer is safe; a new person is
 * created first, once, and stays with the form so a retry does not make a second one. A write that went through closes the
 * sheet and tells the screen to read again; a `409` or `404` (the loan changed meanwhile) shows the server's sentence and
 * does the same, because what the screen shows is out of date.
 */
@HiltViewModel
class RecordLoanViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val writes: LoanWrites,
    private val contacts: ContactWrites,
    private val categoryWrites: CategoryWrites,
    private val sync: SyncCoordinator,
    private val store: PaymentChoicesStore,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    /** Today's date as the form starts with it; a test sets it. */
    internal var today: () -> String = { LocalDate.now().toString() }

    private val keys = WriteKeys("loan", keysDraft(saved))
    private val draft = Draft(saved, "loan", LoanDraft.serializer())
    private val restored = draft.load()
    private var ledgerId: String? = null
    private val _sheet = MutableStateFlow<LoanUi?>(null)
    private val _reread = MutableStateFlow(0)

    /** The sheet while it is open (null otherwise). */
    val sheet: StateFlow<LoanUi?> = _sheet.asStateFlow()

    init {
        // What was typed comes back after Android ended the app (WP-18b); a draft of another ledger is never shown.
        restored?.let { viewModelScope.launch { restore(it) } }
        keepDraft(draft, sheet) { LoanDraft(ledgerId.orEmpty(), it.form) }
    }

    private suspend fun restore(kept: LoanDraft) {
        val ledger = reads.mirroredLedger().first()
        if (ledger != kept.ledgerId) {
            keys.clear()
            return
        }
        if (_sheet.value != null) return
        ledgerId = ledger
        _sheet.value = withCategories(ledger, LoanUi(kept.form))
    }

    /** Goes up each time the person on screen should be read again: after a move, and after a stale answer. */
    val reread: StateFlow<Int> = _reread.asStateFlow()

    /** Opens the sheet for [kind] with [who], whose loans are [loans]. A repayment or a waiver needs something open, so nothing opens for one without. */
    fun open(who: LoanWho, loans: List<LoanBalance>, kind: LoanKind) {
        val open = loans.filter { it.balance.amount != 0L }.map { OpenLoan(it.currency, it.balance.amount) }
        if ((kind == LoanKind.Repay || kind == LoanKind.Waive) && open.isEmpty()) return
        show { ledger -> LoanForm.start(who, kind, open, ownAccounts(ledger), today()).copy(held = loans.map { it.held() }) }
    }

    /** Add loan: who, then lent, borrowed or a loan already had. */
    fun openAdd(people: List<LoanPerson>) = show { ledger ->
        val choices = people.map { person -> LoanPersonChoice(person.id, person.name, person.archivedAt != null, person.balances.map { it.held() }) }
        val currencies = listOf(BaseCurrency) + reads.liveCurrencyCodes(ledger).filter { it != BaseCurrency }
        LoanForm.forPeople(choices, ownAccounts(ledger), currencies, today())
    }

    /** Change the balance from before Ledgerline of [loan]. */
    fun openChange(who: LoanWho, loan: LoanBalance) = show { LoanForm.change(who, loan.held(), today()) }

    private fun show(form: suspend (String) -> LoanForm) {
        keys.clear()
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first() ?: return@launch
            ledgerId = ledger
            val built = form(ledger)
            // The account of the last move, while it is still offered for this kind of move.
            val remembered = store.load().loanAccountId
            _sheet.value = withCategories(ledger, LoanUi(built.copy(accountId = remembered?.takeIf { id -> built.usable.any { it.id == id } })))
        }
    }

    private suspend fun ownAccounts(ledger: String) = reads.accountBalancesNow(ledger, includeHidden = false)
        .filter { it.archivedAt == null }
        .map { LoanAccount(it.id, it.name, it.currency) }

    private suspend fun withCategories(ledger: String, ui: LoanUi): LoanUi {
        val rows = reads.liveCategories(ledger).first()
        return ui.copy(
            expenseCategories = categoryChoices(rows, "expense", null),
            incomeCategories = categoryChoices(rows, "income", null),
        )
    }

    private fun LoanBalance.held() = HeldLoan(currency, balance.amount, openingBalance.amount, version)

    /** Makes the category typed in the waiver's picker, of the waiver's kind, and chooses it. */
    fun createCategory(raw: String) {
        val ui = _sheet.value ?: return
        val name = raw.trim()
        if (ui.saving || ui.creatingCategory || name.isEmpty() || name.length > MaxCategoryName) return
        val kind = if (ui.form.owedToYou) "expense" else "income"
        val key = keys.keyFor("category|$kind|$name")
        _sheet.value = ui.copy(creatingCategory = true, categoryError = null)
        viewModelScope.launch {
            val ledger = ledgerId ?: return@launch
            val result = categoryWrites.create(ledger, key, CreateCategory(name = name, kind = kind))
            _sheet.update { now ->
                when {
                    now == null -> null
                    result is Written.Done -> {
                        val choice = Choice(result.value.id, result.value.name)
                        val made = now.copy(creatingCategory = false, form = now.form.copy(categoryId = choice.id), errors = emptySet())
                        if (kind == "expense") made.copy(expenseCategories = made.expenseCategories + choice) else made.copy(incomeCategories = made.incomeCategories + choice)
                    }
                    else -> now.copy(creatingCategory = false, categoryError = result.toWriteError())
                }
            }
        }
    }

    private val _added = MutableStateFlow<String?>(null)

    /** The person Add loan saved for, for the screen to open; the screen says [addedHandled] once it has. */
    val added: StateFlow<String?> = _added.asStateFlow()

    fun addedHandled() {
        _added.value = null
    }

    /** A change made by the person; it clears the problems and the last error and withdraws a question being asked. Ignored while a move is being sent. */
    fun edit(change: (LoanForm) -> LoanForm) {
        val before = _sheet.value ?: return
        if (before.saving) return
        _sheet.value = before.copy(form = change(before.form), errors = emptySet(), error = null, asking = false)
    }

    /** Save: shows what is wrong, or asks the confirmation question. Sends nothing. */
    fun save() {
        val ui = _sheet.value ?: return
        if (ui.saving) return
        val problems = ui.form.problems()
        when {
            problems.isNotEmpty() -> _sheet.value = ui.copy(errors = problems.toSet(), asking = false)
            ui.form.kind == LoanKind.Opening -> send(ui)
            else -> _sheet.value = ui.copy(errors = emptySet(), error = null, asking = true)
        }
    }

    fun dismissAsk() = _sheet.update { it?.copy(asking = false) }

    /** The question was answered yes: sends the write, once. */
    fun confirm() {
        val ui = _sheet.value ?: return
        // Saving is never asked at once (Save does nothing while a write is sent), so a question being asked is not one being sent.
        if (ui.asking) send(ui)
    }

    private fun send(ui: LoanUi) {
        val form = ui.form
        val move = form.request()
        val waiver = form.waiveRequest()
        val opening = form.openingRequest()
        val body: Any = move ?: waiver ?: opening ?: return
        _sheet.value = ui.copy(saving = true, error = null, asking = false, errors = emptySet())
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first()
            if (ledger == null) {
                failed(Written.Failed)
                return@launch
            }
            val personId = personFor(ledger, form) ?: return@launch
            val key = keys.keyFor("${form.kind}|$personId|$body")
            val result: Written<LoanResult> = when {
                waiver != null -> writes.waive(ledger, personId, key, waiver)
                opening != null -> writes.opening(ledger, personId, key, opening)
                form.kind == LoanKind.Lend -> writes.lend(ledger, personId, key, move!!)
                form.kind == LoanKind.Borrow -> writes.borrow(ledger, personId, key, move!!)
                else -> writes.repay(ledger, personId, key, move!!)
            }
            if (result is Written.Done) {
                keys.clear()
                if (move != null) store.save(store.load().copy(loanAccountId = move.accountId))
                _sheet.value = null
                if (form.add != null) _added.value = personId
                _reread.update { it + 1 }
                sync.pullNow()
            } else {
                failed(result)
                if (result.isStale()) {
                    _reread.update { it + 1 }
                    sync.pullNow()
                }
            }
        }
    }

    /** The person the loan is with: the one chosen, or a new one created now; null when they could not be created. */
    private suspend fun personFor(ledger: String, form: LoanForm): String? {
        val adding = form.add ?: return form.who.id
        if (adding.chosen != NewLoanPerson) return form.who.id
        val name = form.who.name
        adding.createdId?.takeIf { adding.createdName == name }?.let { return it }
        val body = CreateContact(name = name, origin = "loan")
        val result = contacts.create(ledger, keys.keyFor("person|$name"), body)
        if (result !is Written.Done) {
            failed(result)
            return null
        }
        val id = result.value.id
        _sheet.update { now -> now?.copy(form = now.form.copy(add = now.form.add?.copy(createdName = name, createdId = id))) }
        return id
    }

    private fun failed(result: Written<*>) = _sheet.update { it?.copy(saving = false, error = result.toWriteError()) }

    /** Closes the sheet and forgets its keys; not while a write is being sent. */
    fun close() {
        val ui = _sheet.value
        if (ui?.saving == true) return
        keys.clear()
        _sheet.value = null
        // A person created for a loan that was then given up is in the list all the same.
        if (ui?.form?.add?.createdId != null) _reread.update { it + 1 }
    }
}
