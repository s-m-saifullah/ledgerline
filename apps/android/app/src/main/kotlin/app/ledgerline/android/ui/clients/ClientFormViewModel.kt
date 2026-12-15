package app.ledgerline.android.ui.clients

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.Draft
import app.ledgerline.android.drafts.keepDraft
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.api.Contact
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** The Add or Edit client sheet as the screen sees it: the form, whether a Save was tried, whether a write is in flight and how the last one ended. */
data class ClientFormUi(
    val form: ClientForm,
    /** A Save was tried: the sheet says what is wrong with the form. */
    val showProblems: Boolean = false,
    val saving: Boolean = false,
    val error: WriteError? = null,
)

/** What the sheet keeps through Android ending the app: the form, with the ledger it belongs to. */
@Serializable
internal data class ClientFormDraft(val ledgerId: String, val form: ClientForm)

/**
 * Adding and editing a client (ADR 0043, accounts and clients, piece 3). Nothing is sent until Save, and Save asks no question.
 * The write is one idempotent call with a key per change, kept with the form through Android ending the app, because client
 * names are not unique and a lost key could make a second client. A saved add tells the screen to open the new client; a saved
 * edit that changed the name starts a sync, because the server renames the client's balance accounts too. A refusal shows the
 * server's own sentence and keeps the sheet and what was typed; a `409` or `404` also tells the screen to read again.
 */
@HiltViewModel
class ClientFormViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val writes: ContactWrites,
    private val sync: SyncCoordinator,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val keys = WriteKeys("cli", keysDraft(saved))
    private val draft = Draft(saved, "client", ClientFormDraft.serializer())
    private val restored = draft.load()
    private var ledgerId: String? = null
    private val _sheet = MutableStateFlow<ClientFormUi?>(null)
    private val _reread = MutableStateFlow(0)
    private val _went = MutableStateFlow<String?>(null)

    /** The sheet while it is open (null otherwise). */
    val sheet: StateFlow<ClientFormUi?> = _sheet.asStateFlow()

    /** Goes up each time the clients on screen should be read again. */
    val reread: StateFlow<Int> = _reread.asStateFlow()

    /** The client just added, for the screen to open; the screen says [wentHandled] once it has. */
    val went: StateFlow<String?> = _went.asStateFlow()

    init {
        restored?.let { viewModelScope.launch { restore(it) } }
        keepDraft(draft, sheet) { ClientFormDraft(ledgerId.orEmpty(), it.form) }
    }

    private suspend fun restore(kept: ClientFormDraft) {
        val ledger = reads.mirroredLedger().first()
        if (ledger != kept.ledgerId) {
            keys.clear()
            return
        }
        if (_sheet.value != null) return
        ledgerId = ledger
        _sheet.value = ClientFormUi(kept.form)
    }

    /** Opens the sheet for a new client. */
    fun openAdd() = show(ClientForm())

    /** Opens the sheet to edit [client], filled in as the phone holds it. */
    fun openEdit(client: Contact) = show(clientFormFor(client))

    private fun show(form: ClientForm) {
        keys.clear()
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first() ?: return@launch
            ledgerId = ledger
            _sheet.value = ClientFormUi(form)
        }
    }

    /** A change made by the person; it clears the last error (the problems stay shown while the form is fixed). Ignored while a client is being sent. */
    fun edit(change: (ClientForm) -> ClientForm) {
        val before = _sheet.value ?: return
        if (before.saving) return
        _sheet.value = before.copy(form = change(before.form), error = null)
    }

    /** Save: shows what is wrong, or sends the client (a new one, or the edit of an existing one), once. An edit that changed nothing sends nothing. */
    fun save() {
        val ui = _sheet.value ?: return
        if (ui.saving) return
        val form = ui.form
        val editing = form.editing
        val create = if (editing == null) form.createBody() else null
        val update = if (editing != null) form.updateBody() else null
        if (create == null && update == null) {
            if (form.problems().isNotEmpty()) _sheet.value = ui.copy(showProblems = true)
            return
        }
        val key = keys.keyFor(if (create != null) "create|$create" else "update|${editing!!.id}|$update")
        _sheet.value = ui.copy(saving = true, error = null)
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first()
            val result: Written<Contact> = when {
                ledger == null -> Written.Failed
                create != null -> writes.create(ledger, key, create)
                else -> writes.update(ledger, editing!!.id, key, update!!)
            }
            if (result is Written.Done) {
                keys.clear()
                _sheet.value = null
                _reread.update { it + 1 }
                if (create != null) {
                    _went.value = result.value.id
                } else if (update!!.name != editing!!.name) {
                    sync.pullNow()
                }
            } else {
                _sheet.update { it?.copy(saving = false, error = result.toWriteError()) }
                if (result.isStale()) _reread.update { it + 1 }
            }
        }
    }

    /** Closes the sheet and forgets its keys; not while a client is being sent. */
    fun close() {
        if (_sheet.value?.saving == true) return
        keys.clear()
        _sheet.value = null
    }

    fun wentHandled() {
        _went.value = null
    }
}
