package app.ledgerline.android.ui.loans

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.Draft
import app.ledgerline.android.drafts.keepDraft
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.LoanWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.api.Contact
import app.ledgerline.api.LoanBalance
import app.ledgerline.api.UpdateContact
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

enum class PersonTask { Rename, Archive, Unarchive, Delete }

/**
 * What is being asked about a person: the details the phone held, the name typed for a rename and, to delete a loan, its
 * balance and the dates of the entries still using it (null while they are looked up).
 */
@Serializable
data class PersonAsk(
    val task: PersonTask,
    val personId: String,
    val name: String,
    val phone: String?,
    val email: String?,
    val note: String?,
    val version: Int,
    val typed: String = name,
    val accountId: String = "",
    val currency: String = "",
    val loanVersion: Int = 0,
    val dates: List<String>? = null,
    val more: Boolean = false,
)

data class PersonUi(val ask: PersonAsk, val saving: Boolean = false, val error: WriteError? = null, val nameMissing: Boolean = false)

/** What the question keeps through Android ending the app, with the ledger it belongs to. */
@Serializable
internal data class PersonDraft(val ledgerId: String, val ask: PersonAsk)

/** How many dates of the entries still using a loan are listed, as on the web. */
const val ShownLoanDates = 50

/**
 * Rename, archive, unarchive and deleting a loan (the web's `PersonDialog` and `RemoveLoanDialog`; the loans parity amendment
 * of ADR 0050). Each is one idempotent call with the version the phone held. A loan that entries still use lists their dates,
 * from the phone's own entries, and offers no delete; the server refuses it too. A refusal keeps the question with the
 * server's sentence, and a `409` or `404` also tells the screen to read again.
 */
@HiltViewModel
class LoanPersonViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val contacts: ContactWrites,
    private val loans: LoanWrites,
    private val sync: SyncCoordinator,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val keys = WriteKeys("lnp", keysDraft(saved))
    private val draft = Draft(saved, "loanPerson", PersonDraft.serializer())
    private val restored = draft.load()
    private var ledgerId: String? = null
    private val _sheet = MutableStateFlow<PersonUi?>(null)
    private val _reread = MutableStateFlow(0)

    /** The question or rename sheet while it is open (null otherwise). */
    val sheet: StateFlow<PersonUi?> = _sheet.asStateFlow()

    /** Goes up each time the person on screen should be read again. */
    val reread: StateFlow<Int> = _reread.asStateFlow()

    init {
        restored?.let { viewModelScope.launch { restore(it) } }
        keepDraft(draft, sheet) { PersonDraft(ledgerId.orEmpty(), it.ask) }
    }

    private suspend fun restore(kept: PersonDraft) {
        val ledger = reads.mirroredLedger().first()
        if (ledger != kept.ledgerId) {
            keys.clear()
            return
        }
        if (_sheet.value != null) return
        ledgerId = ledger
        _sheet.value = PersonUi(kept.ask)
    }

    fun open(task: PersonTask, person: Contact, loan: LoanBalance? = null) {
        if (task == PersonTask.Delete && loan == null) return
        keys.clear()
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first() ?: return@launch
            ledgerId = ledger
            val ask = PersonAsk(
                task, person.id, person.name, person.phone, person.email, person.note, person.version,
                accountId = loan?.accountId.orEmpty(), currency = loan?.currency.orEmpty(), loanVersion = loan?.version ?: 0,
            )
            _sheet.value = PersonUi(ask)
            if (task == PersonTask.Delete) {
                val using = reads.filteredEntryLinesNow(ledger, ShownLoanDates + 1, loan!!.accountId, null, false, null, null, null, null, null)
                _sheet.update { it?.copy(ask = it.ask.copy(dates = using.take(ShownLoanDates).map { line -> line.date }, more = using.size > ShownLoanDates)) }
            }
        }
    }

    fun type(name: String) {
        _sheet.update { if (it == null || it.saving) it else it.copy(ask = it.ask.copy(typed = name.take(LoanNameMax)), error = null, nameMissing = false) }
    }

    /** Sends what was asked, once. */
    fun confirm() {
        val ui = _sheet.value ?: return
        val ask = ui.ask
        if (ui.saving) return
        // Nothing is deleted while the entries are being looked up, or while some still use the loan.
        if (ask.task == PersonTask.Delete && ask.dates?.isEmpty() != true) return
        val name = ask.typed.trim()
        if (ask.task == PersonTask.Rename && name.isEmpty()) {
            _sheet.value = ui.copy(nameMissing = true)
            return
        }
        val key = keys.keyFor("${ask.task}|${ask.personId}|${ask.version}|${ask.accountId}|${ask.loanVersion}|$name")
        _sheet.value = ui.copy(saving = true, error = null, nameMissing = false)
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first()
            val result: Written<*> = when {
                ledger == null -> Written.Failed
                ask.task == PersonTask.Rename -> contacts.update(ledger, ask.personId, key, UpdateContact(name, ask.phone, ask.email, ask.note, ask.version))
                ask.task == PersonTask.Archive -> contacts.archive(ledger, ask.personId, key, ask.version)
                ask.task == PersonTask.Unarchive -> contacts.unarchive(ledger, ask.personId, key, ask.version)
                else -> loans.remove(ledger, ask.personId, ask.accountId, key, ask.loanVersion)
            }
            if (result is Written.Done) {
                keys.clear()
                _sheet.value = null
                _reread.update { it + 1 }
                sync.pullNow()
            } else {
                _sheet.update { it?.copy(saving = false, error = result.toWriteError()) }
                if (result.isStale()) _reread.update { it + 1 }
            }
        }
    }

    /** Closes the question and forgets its key; not while a write is being sent. */
    fun dismiss() {
        if (_sheet.value?.saving == true) return
        keys.clear()
        _sheet.value = null
    }
}
