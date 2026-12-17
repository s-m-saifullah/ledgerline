package app.ledgerline.android.ui.currencies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.CurrencyWrites
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.ui.editor.rateFromTyped
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Currencies (ADR 0043, currencies PRs): the list reads the phone's own copy, so it works offline; adding a currency and
 * fetching the rates go online as one idempotent call each. A write keeps its Idempotency-Key for the same change, so a reply
 * lost on the way and a second tap cannot add a currency twice.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CurrenciesViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val writes: CurrencyWrites,
    private val sync: SyncCoordinator,
) : ViewModel() {
    private val ledger: StateFlow<String?> = reads.mirroredLedger().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _view = MutableStateFlow(CurrenciesView())
    private val keys = WriteKeys("currency")

    val view: StateFlow<CurrenciesView> = _view.asStateFlow()

    /** The added currencies with their newest rates; null until the mirror has a ledger. */
    val items: StateFlow<List<CurrencyItem>?> = ledger
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else combine(reads.liveCurrencies(id), reads.newestRates(id), ::currencyItems)
        }
        // A sheet whose currency was removed elsewhere (a pull) has nothing left to show.
        .onEach { list ->
            if (list != null) _view.update { v -> if (v.sheet != null && list.none { it.code == v.sheet.code }) v.copy(sheet = null, deleteAsk = false) else v }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Today's date as a rate set now is dated; a test sets it. */
    internal var today: () -> String = { java.time.LocalDate.now().toString() }

    /** A currency's row was tapped: its sheet opens with the newest rate read base first in the box. */
    fun open(item: CurrencyItem) {
        if (_view.value.saving) return
        _view.update { it.copy(sheet = CurrencySheet(item.code, rateFigure(item).orEmpty()), deleteAsk = false, error = null, notice = null) }
    }

    /** Closes the sheet; a try in flight keeps it open (the reply decides). */
    fun closeSheet() {
        if (_view.value.saving) return
        keys.clear()
        _view.update { it.copy(sheet = null, deleteAsk = false, error = null) }
    }

    fun changeRate(text: String) {
        if (_view.value.saving) return
        _view.update { v -> v.copy(sheet = v.sheet?.copy(rate = text, problem = false), error = null) }
    }

    /**
     * Sets the rate the sheet holds, as the web does: what is typed is read base first ("1 USD is worth 122.5") and stored
     * inverted; a rate that is not a positive number sends nothing and is said under the box. It is today's rate: the one
     * stored for today is edited with its version, otherwise today's is made. A rate set by hand is kept by every refresh.
     */
    fun saveRate() {
        val v = _view.value
        val sheet = v.sheet ?: return
        if (v.saving || v.refreshing) return
        val stored = rateFromTyped(sheet.rate)
        if (stored == null) {
            _view.update { it.copy(sheet = sheet.copy(problem = true)) }
            return
        }
        val ledgerId = ledger.value ?: return
        // The rate and version are read now, so a pull that came while the sheet was open is what this works from.
        val item = items.value?.firstOrNull { it.code == sheet.code } ?: return
        val date = today()
        val existing = item.latest?.takeIf { it.date == date }
        val key = keys.keyFor("rate|${sheet.code}|$date|$stored|${existing?.version}")
        _view.update { it.copy(saving = true, error = null, notice = null) }
        viewModelScope.launch {
            val result = writes.setRate(ledgerId, key, sheet.code, date, stored, existing?.version)
            if (result is Written.Done) {
                _view.update { it.copy(saving = false, sheet = null, deleteAsk = false, notice = CurrencyNotice.RateSaved) }
            } else {
                _view.update { it.copy(saving = false, error = result.toWriteError()) }
                // A rate changed meanwhile elsewhere answers 409 or 404: bring this phone up to date.
                if (result.isStale()) sync.pullNow()
            }
        }
    }

    fun askDelete() {
        val v = _view.value
        if (v.saving || v.sheet == null) return
        _view.update { it.copy(deleteAsk = true, error = null) }
    }

    fun dismissDelete() = _view.update { it.copy(deleteAsk = false) }

    /** Deletes the currency the open question is about; its stored rates and the transactions in it stay. */
    fun confirmDelete() {
        val v = _view.value
        val sheet = v.sheet ?: return
        if (!v.deleteAsk || v.saving) return
        val ledgerId = ledger.value ?: return
        val row = items.value?.firstOrNull { it.code == sheet.code }?.row ?: return
        val key = keys.keyFor("delete|${row.id}|${row.version}")
        _view.update { it.copy(saving = true, deleteAsk = false, error = null, notice = null) }
        viewModelScope.launch {
            val result = writes.delete(ledgerId, row, key)
            if (result is Written.Done) {
                // The tombstone in the mirror takes the currency out of the list, and the sheet closes with it.
                _view.update { it.copy(saving = false, notice = CurrencyNotice.Deleted(sheet.code)) }
            } else {
                _view.update { it.copy(saving = false, error = result.toWriteError()) }
                if (result.isStale()) sync.pullNow()
            }
        }
    }

    fun startAdd() = _view.update { it.copy(form = AddCurrencyForm(), error = null, notice = null) }

    /** The list of currencies takes the sheet's place until one is chosen or Cancel is tapped. */
    fun showList() = _view.update { v -> if (v.saving) v else v.copy(form = v.form?.copy(picking = true)) }

    fun hideList() = _view.update { v -> v.copy(form = v.form?.copy(picking = false)) }

    fun choose(code: String) = _view.update { v -> if (v.saving) v else v.copy(form = v.form?.copy(code = code, picking = false), error = null) }

    /** Closes the sheet; a try in flight keeps it open (the reply decides). */
    fun closeForm() {
        if (_view.value.saving) return
        keys.clear()
        _view.update { it.copy(form = null, error = null) }
    }

    fun dismissNotice() = _view.update { it.copy(notice = null) }

    /**
     * Adds the chosen currency (one idempotent call), then, as the web does, asks for its rate; whether that works does not
     * change the add (the row says "No rate yet" until one is stored). The new currency is in the list at once.
     */
    fun add() {
        val v = _view.value
        val code = v.form?.code?.takeIf { it.isNotEmpty() } ?: return
        if (v.saving || v.refreshing) return
        val ledgerId = ledger.value ?: return
        val key = keys.keyFor("pin|$code")
        _view.update { it.copy(saving = true, error = null, notice = null) }
        viewModelScope.launch {
            val result = writes.pin(ledgerId, key, code)
            if (result is Written.Done) {
                writes.refresh(ledgerId, keys.keyFor("refresh|$code"), code)
                keys.clear()
                _view.update { it.copy(saving = false, form = null, notice = CurrencyNotice.Added(code)) }
                sync.pullNow()
            } else {
                _view.update { it.copy(saving = false, error = result.toWriteError()) }
                // A currency added meanwhile on the web answers 409: bring this phone up to date.
                if (result.isStale()) sync.pullNow()
            }
        }
    }

    /** Fetches the newest rate of every added currency; the answer says how many changed, were kept (set by hand) or could not be fetched. */
    fun refreshRates() {
        val v = _view.value
        if (v.saving || v.refreshing) return
        val ledgerId = ledger.value ?: return
        val key = keys.keyFor("refresh|all")
        _view.update { it.copy(refreshing = true, error = null, notice = null) }
        viewModelScope.launch {
            val result = writes.refresh(ledgerId, key, null)
            if (result is Written.Done) {
                keys.clear()
                _view.update { it.copy(refreshing = false, notice = CurrencyNotice.Refreshed(result.value)) }
                // The new rates come with the next pull.
                sync.pullNow()
            } else {
                _view.update { it.copy(refreshing = false, error = result.toWriteError()) }
                if (result.isStale()) sync.pullNow()
            }
        }
    }
}
