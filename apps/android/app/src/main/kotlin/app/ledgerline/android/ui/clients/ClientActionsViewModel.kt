package app.ledgerline.android.ui.clients

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.ContactWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.api.Contact
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ClientAction { Archive, Unarchive, Delete }

/** A question waiting for an answer: [action] on the client [clientId] ([name]) at the version the phone held. */
data class ClientAsk(
    val action: ClientAction,
    val clientId: String,
    val name: String,
    val version: Int,
    val saving: Boolean = false,
    val error: WriteError? = null,
)

/**
 * The client's actions menu and its three questions (ADR 0043, accounts and clients, piece 3): Archive, Unarchive and Delete all
 * ask first, as the web's dialog does. Each is one idempotent call with the version the phone held; a refusal (the server's own
 * sentence, for a client with services or a loan record) stays in the question; a `409` or `404` also tells the screen to read again.
 */
@HiltViewModel
class ClientActionsViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val writes: ContactWrites,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val keys = WriteKeys("cliact", keysDraft(saved))
    private val _menu = MutableStateFlow<Contact?>(null)
    private val _question = MutableStateFlow<ClientAsk?>(null)
    private val _reread = MutableStateFlow(0)
    private val _deleted = MutableStateFlow<String?>(null)

    /** The client whose actions sheet is open. */
    val menu: StateFlow<Contact?> = _menu.asStateFlow()

    /** The question while it is showing (null otherwise). */
    val question: StateFlow<ClientAsk?> = _question.asStateFlow()

    /** Goes up each time the client on screen should be read again. */
    val reread: StateFlow<Int> = _reread.asStateFlow()

    /** The client just deleted, for the screen to leave; the screen says [deletedHandled] once it has. */
    val deleted: StateFlow<String?> = _deleted.asStateFlow()

    /** A client's actions sheet opens. */
    fun openMenu(client: Contact) {
        if (_question.value?.saving == true) return
        _menu.value = client
    }

    fun closeMenu() {
        _menu.value = null
    }

    /** An action was chosen in the menu: the menu closes and the question opens; nothing is sent until it is answered yes. */
    fun ask(action: ClientAction) {
        val client = _menu.value ?: return
        _menu.value = null
        _question.value = ClientAsk(action, client.id, client.name, client.version)
    }

    /** The question was answered yes: sends the write, once. The key is kept until the write is done or the question is dismissed, so a retry is the same write. */
    fun confirm() {
        val ask = _question.value ?: return
        if (ask.saving) return
        val key = keys.keyFor("${ask.action}|${ask.clientId}|${ask.version}")
        _question.value = ask.copy(saving = true, error = null)
        viewModelScope.launch {
            val ledger = reads.mirroredLedger().first()
            val result: Written<*> = when {
                ledger == null -> Written.Failed
                ask.action == ClientAction.Archive -> writes.archive(ledger, ask.clientId, key, ask.version)
                ask.action == ClientAction.Unarchive -> writes.unarchive(ledger, ask.clientId, key, ask.version)
                else -> writes.delete(ledger, ask.clientId, key, ask.version)
            }
            if (result is Written.Done) {
                keys.clear()
                _question.value = null
                _reread.update { it + 1 }
                if (ask.action == ClientAction.Delete) _deleted.value = ask.clientId
            } else {
                _question.update { it?.copy(saving = false, error = result.toWriteError()) }
                if (result.isStale()) _reread.update { it + 1 }
            }
        }
    }

    /** The question was answered no (or its sentence was read): closes it and forgets the key; not while a write is being sent. */
    fun dismiss() {
        if (_question.value?.saving == true) return
        keys.clear()
        _question.value = null
    }

    fun deletedHandled() {
        _deleted.value = null
    }
}
