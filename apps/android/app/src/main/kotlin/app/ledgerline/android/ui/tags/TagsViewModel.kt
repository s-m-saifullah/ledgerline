package app.ledgerline.android.ui.tags

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.api.CreateTag
import app.ledgerline.api.UpdateTag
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Tags (ADR 0043, tags PRs): the list reads the phone's own copy, so it works offline; adding, renaming, archiving and
 * deleting go online as one idempotent call each (the same `TagWrites` the editor's "Create tag" uses). A write keeps its Idempotency-Key for the same
 * change, so a reply lost on the way and a second tap cannot make two tags; a changed name gets a new key.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TagsViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val ledgerView: LedgerView,
    private val writes: TagWrites,
    private val sync: SyncCoordinator,
) : ViewModel() {
    private val ledger: StateFlow<String?> = reads.mirroredLedger().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _view = MutableStateFlow(TagsView())
    private val keys = WriteKeys("tag")

    val view: StateFlow<TagsView> = _view.asStateFlow()

    /** Every live tag of the ledger; null until the mirror has a ledger. */
    val items: StateFlow<List<TagRow>?> = ledger
        .flatMapLatest { id -> if (id == null) flowOf(null) else reads.liveTags(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** How many entries carry each tag, unsent changes included. */
    val usage: StateFlow<Map<String, Int>> = ledger
        .flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else ledgerView.tagUsage(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** The tags for the chosen search; null until the mirror has a ledger. */
    val groups: StateFlow<TagGroups?> = combine(items, _view) { all, v -> all?.let { tagGroups(it, v.search) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setSearch(text: String) = _view.update { it.copy(search = text) }

    fun toggleArchived() = _view.update { it.copy(archivedOpen = !it.archivedOpen) }

    fun startAdd() = _view.update { it.copy(form = TagForm(), notice = null) }

    fun changeName(name: String) = _view.update { v -> v.copy(form = v.form?.copy(name = name), error = null) }

    /** Closes the sheet; a try in flight keeps it open (the reply decides). */
    fun closeForm() {
        if (_view.value.saving) return
        keys.clear()
        _view.update { it.copy(form = null, error = null) }
    }

    fun dismissNotice() = _view.update { it.copy(notice = null) }

    /** A row was tapped: its actions. */
    fun openMenu(tag: TagRow) {
        if (_view.value.saving) return
        _view.update { it.copy(menu = tag, error = null, notice = null) }
    }

    fun closeMenu() = _view.update { it.copy(menu = null) }

    /** Rename swaps the actions for the name sheet, holding the tag at the version the phone has now. */
    fun startRename(tag: TagRow) {
        if (_view.value.saving) return
        _view.update { it.copy(form = TagForm(tag.name, tag), menu = null, error = null, notice = null) }
    }

    /**
     * Makes the tag the sheet names, or renames the one it was opened for, the web's way and the editor's: the same rules
     * before anything is sent (so a name that breaks them, or that another tag has, archived ones too, sends nothing), then
     * one idempotent call.
     */
    fun save() {
        val v = _view.value
        val form = v.form ?: return
        if (v.saving) return
        val name = (tagFormCheck(form, items.value.orEmpty()) as? TagNameCheck.Free)?.name ?: return
        if (!form.changed) return
        val ledgerId = ledger.value ?: return
        val editing = form.editing
        if (editing == null) {
            val key = keys.keyFor("create|$name")
            run(TagNotice.Added(name)) { writes.create(ledgerId, key, CreateTag(name)) }
        } else {
            val key = keys.keyFor("update|${editing.id}|${editing.version}|$name")
            run(TagNotice.Renamed(name)) { writes.update(ledgerId, editing.id, key, UpdateTag(name, editing.version)) }
        }
    }

    /** Archiving is reversible and keeps the tag on its transactions, so, as on the web, it asks nothing. */
    fun archive(tag: TagRow) {
        if (_view.value.saving) return
        val ledgerId = ledger.value ?: return
        val key = keys.keyFor("archive|${tag.id}|${tag.version}")
        _view.update { it.copy(menu = null) }
        run(TagNotice.Archived(tag.name)) { writes.archive(ledgerId, tag.id, key, tag.version) }
    }

    fun unarchive(tag: TagRow) {
        if (_view.value.saving) return
        val ledgerId = ledger.value ?: return
        val key = keys.keyFor("unarchive|${tag.id}|${tag.version}")
        _view.update { it.copy(menu = null) }
        run(TagNotice.Unarchived(tag.name)) { writes.unarchive(ledgerId, tag.id, key, tag.version) }
    }

    /**
     * Opens the delete question. The phone looks first at how many transactions carry the tag, the unsent changes counted
     * (the same number as the row's); with any, the question says so and nothing is sent. The server refuses too (409).
     */
    fun askDelete(tag: TagRow) {
        if (_view.value.saving) return
        _view.update { it.copy(menu = null, error = null, notice = null, deleteAsk = DeleteAsk(tag, usage.value[tag.id] ?: 0)) }
    }

    fun dismissDeleteAsk() = _view.update { it.copy(deleteAsk = null) }

    /** Deletes the tag the question is about, when nothing stopped it. */
    fun confirmDelete() {
        if (_view.value.saving) return
        val ask = _view.value.deleteAsk ?: return
        if (ask.uses > 0) return
        val ledgerId = ledger.value ?: return
        val key = keys.keyFor("delete|${ask.tag.id}|${ask.tag.version}")
        _view.update { it.copy(deleteAsk = null) }
        run(TagNotice.Deleted(ask.tag.name)) { writes.delete(ledgerId, ask.tag, key) }
    }

    /** From a question that says the tag is in use: go on to archiving it, which keeps its history. */
    fun archiveInstead() {
        val ask = _view.value.deleteAsk?.takeIf { it.canArchiveInstead } ?: return
        _view.update { it.copy(deleteAsk = null) }
        archive(ask.tag)
    }

    private fun run(done: TagNotice, call: suspend () -> Written<*>) {
        _view.update { it.copy(saving = true, error = null, notice = null) }
        viewModelScope.launch {
            val result = call()
            _view.update { now ->
                if (result is Written.Done) {
                    keys.clear()
                    now.copy(saving = false, form = null, notice = done)
                } else {
                    now.copy(saving = false, error = result.toWriteError())
                }
            }
            // A version that moved on (an edit elsewhere), a name taken meanwhile or a tag already gone answers 409 or 404:
            // bring this phone up to date.
            if (result.isStale()) sync.pullNow()
        }
    }
}
