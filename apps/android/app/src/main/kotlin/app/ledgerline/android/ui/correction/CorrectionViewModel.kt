package app.ledgerline.android.ui.correction

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.Draft
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.MirrorDao
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.outbox.OutboxRow
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.WallClock
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.overlay.Overlay
import app.ledgerline.android.overlay.ShownEntry
import app.ledgerline.android.succeeded
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.ui.accounts.isLiability
import app.ledgerline.android.ui.clients.BaseCurrency
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.ZoneId
import javax.inject.Inject

/** What the correction screen opens on. Encoded as text so the screen can keep it across a rotation. */
sealed interface CorrectionTarget {
    /** Update balance on this account: the typed amount is the balance the account really has. */
    data class UpdateBalance(val accountId: String) : CorrectionTarget

    /** A saved correction (or one not sent yet), to change or delete. */
    data class Change(val entryId: String) : CorrectionTarget

    /** A correction the server rejected, opened to correct and send again. */
    data class Fix(val outboxId: String) : CorrectionTarget

    fun encode(): String = when (this) {
        is UpdateBalance -> "balance:$accountId"
        is Change -> "change:$entryId"
        is Fix -> "fix:$outboxId"
    }

    companion object {
        fun decode(text: String): CorrectionTarget {
            val (kind, value) = text.split(":", limit = 2)
            return when (kind) {
                "balance" -> UpdateBalance(value)
                "change" -> Change(value)
                else -> Fix(value)
            }
        }
    }
}

enum class CorrectionMode { UpdateBalance, Change }

data class CorrectionState(
    /** The opening of the screen this state belongs to; a later opening never sees an earlier one's state. */
    val session: String,
    val mode: CorrectionMode,
    val accountId: String,
    val accountName: String,
    val form: CorrectionForm,
    /** A card or a loan: its directions are Credit and Money owed. */
    val liability: Boolean = false,
    /** Update balance: what Ledgerline holds now (cleared entries, the ones not yet sent included); null for a change. */
    val balance: Long? = null,
    /** A change: the saved correction as the form first showed it, so Save waits for a difference; null for one made anew. */
    val before: CorrectionForm? = null,
    val refusal: Refusal? = null,
    val canDelete: Boolean = false,
    val saving: Boolean = false,
    val showProblems: Boolean = false,
    val failed: Boolean = false,
    val done: Boolean = false,
) {
    val updating: Boolean get() = mode == CorrectionMode.UpdateBalance

    /** Update balance: the correction the typed balance would make; null while it cannot be told. */
    val difference: Long? get() = if (updating && balance != null) form.difference(balance) else null

    /** Whether Save does something now. */
    val canSave: Boolean
        get() {
            if (refusal != null || saving || done) return false
            if (updating) return difference.let { it != null && it != 0L }
            val amount = form.signed()?.takeIf { it != 0L } ?: return false
            val was = before ?: return true
            return amount != was.signed() || form.date != was.date || form.note.trim() != was.note.trim()
        }
}

/** What the screen keeps through Android ending the app: the form of one opening, with the ledger it belongs to. */
@Serializable
internal data class CorrectionDraft(val session: String, val ledgerId: String, val form: CorrectionForm)

/**
 * Update balance, and changing or deleting a saved balance correction (ADR 0059). Saving only writes the outbox and asks the
 * sync to send; it works the same with or without a connection, as Add does. Update balance works out the difference against
 * what the phone holds now, the changes not yet sent counted, and saves it as one correction.
 */
@HiltViewModel
class CorrectionViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val dao: MirrorDao,
    private val view: LedgerView,
    private val outbox: OutboxStore,
    private val sync: SyncCoordinator,
    private val clock: WallClock,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _state = MutableStateFlow<CorrectionState?>(null)

    /** Null while loading. */
    val state: StateFlow<CorrectionState?> = _state.asStateFlow()

    private val draft = Draft(saved, "correction", CorrectionDraft.serializer())

    /** What was typed before Android ended the app; only the same opening of the screen, on the same ledger, takes it back. */
    private val restored = draft.load()
    private var session: String? = null
    private var loading: Job? = null
    private var following: Job? = null
    private var ledgerId = ""
    private lateinit var target: CorrectionTarget

    /** The correction being changed, as it stands with every pending change; null for a new one. */
    private var current: ShownEntry? = null
    private var fixRow: OutboxRow? = null

    init {
        // Every change is kept for a restart; a finished save and a refused account keep nothing.
        viewModelScope.launch(Dispatchers.Unconfined) {
            _state.filterNotNull().collect { shown ->
                when {
                    shown.done -> draft.save(null)
                    shown.refusal == null -> draft.save(CorrectionDraft(shown.session, ledgerId, shown.form))
                }
            }
        }
    }

    /** Opens the screen for [target]. Each opening has its own [session]: a new one starts from scratch, the same one (a rotation) keeps the form. */
    fun open(target: CorrectionTarget, session: String) {
        if (session == this.session) return
        this.session = session
        loading?.cancel()
        following?.cancel()
        _state.value = null
        current = null
        fixRow = null
        this.target = target
        loading = viewModelScope.launch {
            val loaded = load(target, session)
            val kept = restored?.takeIf { it.session == session && it.ledgerId == ledgerId && loaded.refusal == null }
            val shown = if (kept != null) loaded.copy(form = kept.form) else loaded
            _state.value = shown
            if (shown.updating && shown.refusal == null) follow(shown.accountId, session)
        }
    }

    /** What Ledgerline holds moves while the screen is open (a sync lands, an entry is added): the difference follows it. */
    private fun follow(accountId: String, opening: String) {
        following = viewModelScope.launch {
            view.accounts(ledgerId).collect { balances ->
                val now = balances.find { it.id == accountId }?.balance ?: return@collect
                _state.update { s -> if (s != null && s.session == opening && !s.done) s.copy(balance = now) else s }
            }
        }
    }

    /** The screen was left (saved, cancelled, or the session ended): nothing typed is kept. */
    fun leave() {
        draft.save(null)
    }

    /** Applies a finished write only if the owner is still in the same opening of the screen; what arrived meanwhile (a balance) stays. */
    private fun finish(opening: String, written: Boolean) {
        _state.update { s -> if (s != null && s.session == opening) s.copy(saving = false, done = written, failed = !written) else s }
    }

    private suspend fun load(target: CorrectionTarget, session: String): CorrectionState {
        val ledger = reads.mirroredLedger().first() ?: return refused(session, Refusal.Gone, "")
        ledgerId = ledger
        val accounts = dao.allAccounts(ledger).filter { it.deletedAt == null }
        val today = clock.now().atZone(ZoneId.systemDefault()).toLocalDate().toString()
        return when (target) {
            is CorrectionTarget.UpdateBalance -> {
                val account = accounts.find { it.id == target.accountId }
                refusalFor(account)?.let { return refused(session, it, today, account) }
                account!!
                val balance = view.accounts(ledger).first().find { it.id == account.id }?.balance ?: 0L
                CorrectionState(
                    session, CorrectionMode.UpdateBalance, account.id, account.name, updateBalanceForm(balance, account.currency, today),
                    liability = isLiability(account.type), balance = balance,
                )
            }
            is CorrectionTarget.Change -> {
                val entry = view.current(ledger, entryIds = listOf(target.entryId))[target.entryId]
                    ?.takeIf { it.kind == "adjustment" } ?: return refused(session, Refusal.Gone, today)
                current = entry
                changeState(session, entry, accounts, canDelete = true)
            }
            is CorrectionTarget.Fix -> {
                val row = outbox.find(target.outboxId)?.takeIf { it.state == OutboxRow.Rejected && it.action != "delete" && it.kind == "transaction" }
                    ?: return refused(session, Refusal.Gone, today)
                fixRow = row
                val base = if (row.action == "create") null else view.current(ledger, entryIds = listOf(row.entityId))[row.entityId] ?: return refused(session, Refusal.Gone, today)
                current = base
                val fixed = Overlay.apply(listOfNotNull(base), listOf(row.copy(state = OutboxRow.Pending)))[row.entityId]
                    ?.takeIf { it.kind == "adjustment" } ?: return refused(session, Refusal.Gone, today)
                changeState(session, fixed, accounts, canDelete = false)
            }
        }
    }

    private fun changeState(session: String, entry: ShownEntry, accounts: List<AccountRow>, canDelete: Boolean) = CorrectionState(
        session, CorrectionMode.Change, entry.accountId, accounts.find { it.id == entry.accountId }?.name.orEmpty(), editForm(entry),
        before = current?.let(::editForm), canDelete = canDelete,
    )

    private fun refused(session: String, refusal: Refusal, today: String, account: AccountRow? = null) = CorrectionState(
        session, CorrectionMode.UpdateBalance, account?.id.orEmpty(), account?.name.orEmpty(), CorrectionForm(account?.currency ?: BaseCurrency, date = today),
        refusal = refusal,
    )

    fun update(change: (CorrectionForm) -> CorrectionForm) {
        // Atomic: a balance arriving from the mirror at the same moment must not undo what was typed.
        _state.update { s ->
            if (s == null || s.refusal != null || s.saving || s.done) s else s.copy(form = change(s.form), showProblems = false, failed = false)
        }
    }

    private fun showProblems() = _state.update { it?.copy(showProblems = true) }

    /** Sends nothing the screen would not allow: a balance that matches, or an amount that is not one, stays where it is. */
    fun save() {
        val now = _state.value ?: return
        if (now.refusal != null || now.saving || now.done) return
        if (now.updating) {
            val balance = now.balance ?: return
            val body = updateBalanceBody(now.accountId, now.form, balance)
            if (body == null) {
                // A balance that already matches is not a problem; one that is not an amount is.
                if (now.difference != 0L) showProblems()
                return
            }
            run(now) { outbox.createEntry(ledgerId, body) }
            return
        }
        val fix = fixRow
        // A rejected new correction, corrected: its difference is the amount typed.
        if (fix?.action == "create") {
            val body = correctionBody(now.accountId, now.form)
            if (body == null) {
                showProblems()
                return
            }
            run(now) { outbox.replaceRejected(fix.id) { outbox.createEntry(ledgerId, body) } }
            return
        }
        val before = current ?: return
        val changes = correctionChanges(before, now.form)
        if (changes == null) {
            showProblems()
            return
        }
        // A corrected rejected change replaces it in one step: if the new one cannot be queued, the rejected one stays.
        run(now) {
            val queue: suspend () -> Unit = { if (changes.isNotEmpty()) outbox.updateEntry(ledgerId, before.id, changes) }
            if (fix == null) queue() else outbox.replaceRejected(fix.id) { queue() }
        }
    }

    fun delete() {
        val now = _state.value ?: return
        val entry = current ?: return
        if (!now.canDelete || now.refusal != null || now.saving || now.done) return
        run(now) { outbox.deleteEntry(ledgerId, entry.id) }
    }

    private fun run(now: CorrectionState, write: suspend () -> Unit) {
        _state.update { it?.copy(saving = true, failed = false, showProblems = false) }
        viewModelScope.launch {
            val written = succeeded { write() }
            if (written) sync.changed()
            finish(now.session, written)
        }
    }
}
