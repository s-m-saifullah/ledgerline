package app.ledgerline.android.ui.accounts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.AccountWrites
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.editor.categoryChoices
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Accounts (ADR 0043, accounts PRs): the list reads the phone's own copy, so it works offline; adding, editing, archiving
 * and deleting go online as one idempotent call each. A write keeps its Idempotency-Key for the same change, so a reply lost
 * on the way and a second tap cannot make two accounts; a changed form gets a new key.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountsViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val ledgerView: LedgerView,
    private val writes: AccountWrites,
    private val sync: SyncCoordinator,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val ledger: StateFlow<String?> = reads.mirroredLedger().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _view = MutableStateFlow(AccountsView())
    // An account has an opening balance and names are not unique, so a create whose answer was lost must be sent again with the
    // key it had even if Android ended the app meanwhile: the server then does it once and never makes two.
    private val keys = WriteKeys("acct", keysDraft(saved))

    val view: StateFlow<AccountsView> = _view.asStateFlow()

    /** Every account of the list with what it is worth now (unsent changes included); null until the mirror has a ledger. */
    val items: StateFlow<List<AccountItem>?> = ledger
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(null)
            } else {
                combine(reads.liveAccounts(id), ledgerView.accounts(id)) { rows, balances ->
                    val byId = rows.associateBy { it.id }
                    balances.mapNotNull { balance -> byId[balance.id]?.let { AccountItem(it, balance.balance, balance.pending) } }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The accounts grouped for the screen; null until the mirror has a ledger. */
    val groups: StateFlow<AccountGroups?> = items.map { all -> all?.let(::accountGroups) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun toggleArchived() = _view.update { it.copy(archivedOpen = !it.archivedOpen) }

    fun startAdd() = openForm(null)

    fun startEdit(account: AccountRow) = openForm(account)

    private fun openForm(account: AccountRow?) {
        if (_view.value.saving) return
        viewModelScope.launch {
            // Opened at once from Home's empty state, the mirror may not have said which ledger it holds yet.
            val ledgerId = ledger.value ?: reads.mirroredLedger().first() ?: return@launch
            // The base currency, then the ones the ledger has added: a new account may be in any of them.
            val currencies = listOf(BaseCurrency) + reads.liveCurrencyCodes(ledgerId).filter { it != BaseCurrency }
            // A bonus goes to an income category and a fee to an expense one; one the account already uses stays listed even if archived since.
            val categories = reads.liveCategories(ledgerId).first()
            _view.update {
                it.copy(
                    form = accountFormFor(account, BaseCurrency), currencies = currencies, showProblems = false,
                    incomeCategories = categoryChoices(categories, "income", account?.bonusCategoryId),
                    expenseCategories = categoryChoices(categories, "expense", account?.feeCategoryId),
                    error = null, notice = null, menu = null,
                )
            }
        }
    }

    fun changeName(name: String) = changeForm { it.copy(name = name) }

    fun changeType(type: String) = changeForm { it.withType(type) }

    /** A new account may choose any currency the ledger has; an existing account's currency never changes. */
    fun changeCurrency(code: String) {
        val v = _view.value
        val form = v.form ?: return
        if (form.editing != null || code !in v.currencies) return
        changeForm { it.copy(currency = code) }
    }

    fun changeAmount(text: String) = changeForm { it.copy(amount = text) }

    fun changeNegative(on: Boolean) = changeForm { it.withNegative(on) }

    fun changeBonusRate(text: String) = changeForm { it.copy(bonusRate = text) }

    fun changeBonusCategory(id: String?) = changeForm { it.copy(bonusCategoryId = id) }

    fun changeFee(text: String) = changeForm { it.copy(fee = text) }

    fun changeFeeCategory(id: String?) = changeForm { it.copy(feeCategoryId = id) }

    fun toggleSettings() = changeForm { it.copy(settingsOpen = !it.settingsOpen) }

    private fun changeForm(change: (AccountForm) -> AccountForm) = _view.update { v -> v.copy(form = v.form?.let(change), error = null) }

    /** Closes the form; a try in flight keeps it open (the reply decides). */
    fun closeForm() {
        if (_view.value.saving) return
        keys.clear()
        _view.update { it.copy(form = null, error = null, showProblems = false) }
    }

    fun dismissNotice() = _view.update { it.copy(notice = null) }

    /** Update balance saved a correction: said once under the toolbar, where the list already shows the new balance. */
    fun showBalanceUpdated() = _view.update { it.copy(notice = AccountNotice.BalanceUpdated, error = null, menu = null) }

    /** A row was tapped: its actions. */
    fun openMenu(item: AccountItem) {
        if (_view.value.saving) return
        _view.update { it.copy(menu = item, error = null, notice = null) }
    }

    fun closeMenu() = _view.update { it.copy(menu = null) }

    /**
     * Makes the account the form describes, or edits the one it was opened for, the web's way: the same rules before anything
     * is sent (a form that breaks them sends nothing and says what is wrong), then one idempotent call. An edit sends only what
     * changed, with the version the phone held.
     */
    fun save() {
        val v = _view.value
        val form = v.form ?: return
        if (v.saving) return
        val check = checkAccountForm(form)
        if (!check.ok) {
            // A problem inside the Transfer settings fold must not stay hidden behind it.
            _view.update { it.copy(showProblems = true, form = it.form?.let { f -> if (check.settingsProblem) f.copy(settingsOpen = true) else f }) }
            return
        }
        val ledgerId = ledger.value ?: return
        val editing = form.editing
        if (editing == null) {
            val body = createAccountBody(form, check)
            val key = keys.keyFor("create|$body")
            run(AccountNotice.Added(body.name)) { writes.create(ledgerId, key, body) }
        } else {
            val body = updateAccountBody(editing, form, check) ?: return
            val key = keys.keyFor("update|${editing.id}|$body")
            run(AccountNotice.Saved(check.name!!)) { writes.update(ledgerId, editing.id, key, body) }
        }
    }

    /** Archive and Unarchive ask first, as the web does. */
    fun askArchive(account: AccountRow) = ask(ArchiveAsk(account, restore = false))

    fun askUnarchive(account: AccountRow) = ask(ArchiveAsk(account, restore = true))

    private fun ask(ask: ArchiveAsk) {
        if (_view.value.saving) return
        _view.update { it.copy(menu = null, archiveAsk = ask, error = null, notice = null) }
    }

    fun dismissArchiveAsk() = _view.update { it.copy(archiveAsk = null) }

    fun confirmArchive() {
        if (_view.value.saving) return
        val ask = _view.value.archiveAsk ?: return
        val ledgerId = ledger.value ?: return
        val account = ask.account
        val key = keys.keyFor("${if (ask.restore) "unarchive" else "archive"}|${account.id}|${account.version}")
        _view.update { it.copy(archiveAsk = null) }
        if (ask.restore) {
            run(AccountNotice.Unarchived(account.name)) { writes.unarchive(ledgerId, account.id, key, account.version) }
        } else {
            run(AccountNotice.Archived(account.name)) { writes.archive(ledgerId, account.id, key, account.version) }
        }
    }

    /**
     * Opens the delete question. The phone looks first at how many entries use the account, the unsent changes counted; with
     * any, the question says so and nothing is sent. The server refuses too (409), also for a recurring rule that uses it.
     */
    fun askDelete(account: AccountRow) {
        if (_view.value.saving) return
        val ledgerId = ledger.value ?: return
        viewModelScope.launch {
            val uses = reads.entriesUsingAccount(ledgerId, account.id)
            _view.update { it.copy(menu = null, error = null, notice = null, deleteAsk = DeleteAsk(account, uses)) }
        }
    }

    fun dismissDeleteAsk() = _view.update { it.copy(deleteAsk = null) }

    /** Deletes the account the question is about, when nothing stopped it. */
    fun confirmDelete() {
        if (_view.value.saving) return
        val ask = _view.value.deleteAsk ?: return
        if (ask.uses > 0) return
        val ledgerId = ledger.value ?: return
        val key = keys.keyFor("delete|${ask.account.id}|${ask.account.version}")
        _view.update { it.copy(deleteAsk = null) }
        run(AccountNotice.Deleted(ask.account.name)) { writes.delete(ledgerId, ask.account, key) }
    }

    /** From a question that says the account is in use: go on to the archive question, which keeps its history. */
    fun archiveInstead() {
        val ask = _view.value.deleteAsk?.takeIf { it.canArchiveInstead } ?: return
        _view.update { it.copy(deleteAsk = null) }
        askArchive(ask.account)
    }

    private fun run(done: AccountNotice, call: suspend () -> Written<*>) {
        _view.update { it.copy(saving = true, error = null, notice = null) }
        viewModelScope.launch {
            val result = call()
            _view.update { now ->
                if (result is Written.Done) {
                    keys.clear()
                    now.copy(saving = false, form = null, showProblems = false, notice = done)
                } else {
                    now.copy(saving = false, error = result.toWriteError())
                }
            }
            // A version that moved on (an edit elsewhere) or an account already gone answers 409 or 404: bring this phone up to date.
            if (result.isStale()) sync.pullNow()
        }
    }
}
