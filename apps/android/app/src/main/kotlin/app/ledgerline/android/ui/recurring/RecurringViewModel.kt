package app.ledgerline.android.ui.recurring

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.OnlineReader
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.map
import app.ledgerline.android.online.readOnTrigger
import app.ledgerline.android.online.readings
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.online.view
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RecurringRun
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The rule sheet while it is open: which rule, whether a write is out, what went wrong, and the delete question. */
data class RuleSheetUi(
    val ruleId: String,
    val busy: Boolean = false,
    val error: WriteError? = null,
    val askDelete: Boolean = false,
)

/**
 * Recurring rules, read online (ADR 0043, recurring PRs) while the screen shows them, after every pull, and on Retry; a
 * rule's runs are read while its sheet is open. Pausing, resuming, deleting and skipping are one idempotent call each,
 * and what the server says about the rule (a version that moved on, a rule already gone) is shown in the sheet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecurringViewModel @Inject constructor(
    private val reader: OnlineReader,
    private val reads: MirrorReads,
    private val writes: RecurringWrites,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val retries = MutableStateFlow(0)
    private val selected = MutableStateFlow<String?>(null)
    // A change sent again after Android ended the app carries the key it had, so the server does it once.
    private val keys = WriteKeys("rec", keysDraft(saved))

    // The rules and, in the same read, the ledger's time zone and the role of the signed-in account: the list has to say
    // whether a rule can be added or opened, and a rule cannot be made until the ledger has a time zone (ADR 0024).
    val rules: StateFlow<Online<RecurringData>> = readOnTrigger(viewModelScope, reads.readings(flowOf("rules"), retries), { it.view() }) { reading ->
        reader.read {
            val rules = recurringRules(reading.ledger).items
            val ledgers = ledgers().items
            val ledger = ledgers.firstOrNull { it.id == reading.ledger } ?: ledgers.firstOrNull()
            RecurringData(rules, ledger?.timeZone, canWrite = ledger?.role != "viewer")
        }
    }

    /** Account names by id, from the phone's own copy, for the account each row names. */
    val accountNames: StateFlow<Map<String, String>> = reads.mirroredLedger()
        .flatMapLatest { ledger -> if (ledger == null) flowOf(emptyMap()) else reads.liveAccounts(ledger).map { rows -> rows.associate { it.id to it.name } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _sheet = MutableStateFlow<RuleSheetUi?>(null)
    val sheet: StateFlow<RuleSheetUi?> = _sheet.asStateFlow()

    /** The open rule's occurrences, newest first. */
    val runs: StateFlow<Online<List<RecurringRun>>> = readOnTrigger(viewModelScope, reads.readings(selected.filterNotNull(), retries), { it.view() }) { reading ->
        reader.read { recurringRuns(reading.ledger, reading.params) }.map { it.items }
    }

    fun retry() {
        retries.value += 1
    }

    fun open(rule: RecurringRule) {
        if (_sheet.value?.busy == true) return
        selected.value = rule.id
        _sheet.value = RuleSheetUi(rule.id)
    }

    fun close() {
        if (_sheet.value?.busy == true) return
        _sheet.value = null
    }

    /** The rule the sheet is open for, as the last read has it. */
    private fun openRule(): RecurringRule? {
        val id = _sheet.value?.ruleId ?: return null
        return (rules.value as? Online.Ready)?.value?.rules?.firstOrNull { it.id == id }
    }

    /** Pauses the open rule, or resumes it when it is paused; the sheet closes when it went through. */
    fun togglePaused() {
        val rule = openRule() ?: return
        if (_sheet.value?.busy == true) return
        val resume = rule.paused
        // Pause and resume are one change of the rule at one version: the version moves on when either goes through.
        val key = keys.keyFor("toggle|${rule.id}|${rule.version}")
        send(rule.ledgerId, closeWhenDone = true) { ledger -> if (resume) writes.resume(ledger, rule.id, key, rule.version) else writes.pause(ledger, rule.id, key, rule.version) }
    }

    fun askDelete() = _sheet.update { it?.takeIf { sheet -> !sheet.busy }?.copy(askDelete = true, error = null) ?: it }

    fun dismissDelete() = _sheet.update { it?.copy(askDelete = false) }

    /** Deletes the open rule once the question has been answered; the entries it made stay. */
    fun confirmDelete() {
        val rule = openRule() ?: return
        val sheet = _sheet.value ?: return
        // Sending takes the question away, so a delete that is out cannot be confirmed again.
        if (!sheet.askDelete) return
        val key = keys.keyFor("delete|${rule.id}|${rule.version}")
        send(rule.ledgerId, closeWhenDone = true) { ledger -> writes.delete(ledger, rule.id, key, rule.version) }
    }

    /** Skips an occurrence that needs attention (the web's "Skip this one"); the runs and the rules are read again. */
    fun skip(run: RecurringRun) {
        if (!canSkip(run) || _sheet.value?.busy == true) return
        val rule = openRule() ?: return
        // An occurrence is skipped once, so its id is the whole change.
        val key = keys.keyFor("skip|${run.id}")
        send(rule.ledgerId, closeWhenDone = false) { ledger -> writes.skip(ledger, run.id, key, run.version) }
    }

    private fun send(ledger: String, closeWhenDone: Boolean, call: suspend (String) -> Written<*>) {
        _sheet.update { it?.copy(busy = true, error = null, askDelete = false) }
        viewModelScope.launch {
            val result = call(ledger)
            if (result is Written.Done) {
                keys.clear()
                if (closeWhenDone) _sheet.value = null else _sheet.update { it?.copy(busy = false) }
                retry()
            } else {
                _sheet.update { it?.copy(busy = false, error = result.toWriteError()) }
                // A rule that changed elsewhere or is already gone: show what the server says and read the rules again.
                if (result.isStale()) retry()
            }
        }
    }
}
