package app.ledgerline.android.ui.recurring

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.CategoryRow
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.isStale
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.outbox.WallClock
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.MaxTagsPerEntry
import app.ledgerline.android.ui.editor.NewCategory
import app.ledgerline.android.ui.editor.TagCreation
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.android.ui.editor.TagTakenSentence
import app.ledgerline.android.ui.editor.checkTagName
import app.ledgerline.api.ApiJson
import app.ledgerline.api.CreateCategory
import app.ledgerline.api.CreateRecurringRule
import app.ledgerline.api.CreateTag
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.UpdateRecurringRule
import app.ledgerline.api.toUpdate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/**
 * The rule form while it is open (ADR 0043, recurring PRs): the [form] and the [initial] it opened with, the rule being edited
 * (null for a new one), the ledger's [today] and the phone's own copy of the accounts, categories and tags the pickers offer.
 */
data class RuleFormUi(
    val form: RuleForm,
    val initial: RuleForm,
    val editing: RecurringRule?,
    val today: LocalDate,
    /** The accounts the rule can run on (see [usableAccounts]). */
    val accounts: List<AccountRow>,
    val categories: List<CategoryRow>,
    /** The tags to offer: the live ones, and an archived one the rule already has. */
    val tags: List<Choice>,
    /** Every tag of the ledger, archived ones too: the server refuses a name any tag has. */
    val knownTags: List<Choice>,
    val showProblems: Boolean = false,
    val saving: Boolean = false,
    val error: WriteError? = null,
    val newCategory: NewCategory? = null,
    val tagCreation: TagCreation = TagCreation(),
) {
    val issues: Set<RuleIssue> get() = checkRuleForm(form, accounts)
    val preview: RulePreview? get() = form.preview(today, creating = editing == null)

    /** Whether Save has anything to do: a new rule always, an existing one once a field or the Active switch moved. */
    val canSave: Boolean get() = !saving && (editing == null || form.fieldsChanged(initial) || form.active != initial.active)
}

/**
 * Adding and editing a recurring rule, online (ADR 0043, recurring PRs). The pickers read the phone's own copy; a save is one
 * idempotent call (or, for an existing rule whose Active switch moved too, the edit and then the pause or resume, each with
 * its own key, as the web does), and the server makes the occurrences already due at once, so a lost reply sent again must
 * carry the key it had, also after Android ended the app.
 */
@HiltViewModel
class RuleFormViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val writes: RecurringWrites,
    private val categoryWrites: CategoryWrites,
    private val tagWrites: TagWrites,
    private val sync: SyncCoordinator,
    private val clock: WallClock,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _ui = MutableStateFlow<RuleFormUi?>(null)
    val ui: StateFlow<RuleFormUi?> = _ui.asStateFlow()

    private val _changes = MutableStateFlow(0)

    /** Counts what may have changed the rules (a save, or a refusal because the rule had changed elsewhere): the screen reads them again. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    // A rule made twice would make its occurrences twice: a save sent again after Android ended the app carries the key it had.
    private val keys = WriteKeys("rule", keysDraft(saved))
    private val categoryKeys = WriteKeys("cat", keysDraft(saved, "categoryKeys"))
    private val tagKeys = WriteKeys("tag", keysDraft(saved, "tagKeys"))
    private var ledgerId = ""

    /** Counts the openings, so an answer that arrives after the form was closed (or opened again) changes nothing. */
    private var opening = 0

    fun startAdd(timeZone: String) = open(null, timeZone)

    fun startEdit(rule: RecurringRule, timeZone: String) = open(rule, timeZone)

    private fun open(rule: RecurringRule?, timeZone: String) {
        if (_ui.value?.saving == true) return
        val mine = ++opening
        viewModelScope.launch {
            val ledger = rule?.ledgerId ?: reads.mirroredLedger().first() ?: return@launch
            val usable = usableAccounts(reads.liveAccounts(ledger).first(), rule)
            val categories = reads.liveCategories(ledger).first()
            val known = reads.liveTags(ledger).first().map { Choice(it.id, it.name, archived = it.archivedAt != null) }
            if (mine != opening) return@launch
            ledgerId = ledger
            val today = ledgerToday(timeZone, clock.now())
            val form = ruleFormFor(rule, usable, today)
            val offered = known.filter { !it.archived || it.id in form.tagIds }.sortedBy { it.label.lowercase() }
            _ui.value = RuleFormUi(form, form, rule, today, usable, categories, offered, known)
        }
    }

    fun close() {
        if (_ui.value?.saving == true) return
        opening++
        _ui.value = null
    }

    /**
     * Changes the form; what was said about the last save goes (it is about what was typed before). The More fold, where a transfer's
     * fee and bonus categories are, opens by itself when one of them becomes needed and missing, and stays as the owner leaves it.
     */
    fun change(update: (RuleForm) -> RuleForm) = _ui.update { ui ->
        ui?.let {
            val next = update(it.form)
            val opens = !it.form.categoriesNeeded(it.accounts) && next.categoriesNeeded(it.accounts)
            it.copy(form = if (opens) next.copy(moreOpen = true) else next, error = null)
        }
    }

    // ---- a new category, made from the Category field

    /** Opens or closes the inline "New category" box. */
    fun toggleNewCategory() {
        val ui = _ui.value ?: return
        if (ui.newCategory?.creating == true) return
        _ui.value = ui.copy(newCategory = if (ui.newCategory == null) NewCategory() else null)
    }

    fun setNewCategoryName(name: String) {
        val box = _ui.value?.newCategory ?: return
        if (box.creating) return
        _ui.update { it?.copy(newCategory = box.copy(name = name, error = null)) }
    }

    /**
     * Makes the category the web's way: top-level, of the rule's kind, online as one idempotent call. A retry of the same name keeps
     * its key; on success the category is in the picker (the call wrote it to the mirror) and chosen for the rule.
     */
    fun createCategory() {
        val ui = _ui.value ?: return
        val box = ui.newCategory ?: return
        if (box.creating || !box.valid || ui.saving) return
        val kind = ui.form.kind
        val name = box.name.trim()
        val key = categoryKeys.keyFor("$kind|$name")
        val mine = opening
        _ui.update { it?.copy(newCategory = box.copy(creating = true, error = null)) }
        viewModelScope.launch {
            val result = categoryWrites.create(ledgerId, key, CreateCategory(name = name, kind = kind))
            if (mine != opening) return@launch
            if (result is Written.Done) {
                val made = result.value
                categoryKeys.clear()
                // Chosen before the box closes: whoever sees the box closed then also sees the choice.
                _ui.update { it?.copy(categories = it.categories.filter { c -> c.id != made.id } + made, form = it.form.copy(categoryId = made.id), newCategory = null) }
            } else {
                _ui.update { it?.copy(newCategory = it.newCategory?.copy(creating = false, error = result.toWriteError())) }
            }
        }
    }

    // ---- a new tag, made from the Tags picker

    /** Makes the tag the web's way (see [checkTagName]), online as one idempotent call, and chooses it for the rule. */
    fun createTag(raw: String) {
        val ui = _ui.value ?: return
        if (ui.saving || ui.tagCreation.creating || ui.form.tagIds.size >= MaxTagsPerEntry) return
        val name = when (val check = checkTagName(raw, ui.knownTags)) {
            is TagNameCheck.Free -> check.name
            // A live tag's name is in the picker already; only an archived one's is worth saying (the server counts it too).
            is TagNameCheck.Taken -> {
                _ui.value = ui.copy(tagCreation = TagCreation(error = WriteError.Rejected(TagTakenSentence).takeIf { check.archived }))
                return
            }
            TagNameCheck.Blank, TagNameCheck.Invalid -> return
        }
        val key = tagKeys.keyFor(name)
        val mine = opening
        _ui.value = ui.copy(tagCreation = TagCreation(creating = true))
        viewModelScope.launch {
            val result = tagWrites.create(ledgerId, key, CreateTag(name))
            if (mine != opening) return@launch
            if (result is Written.Done) {
                tagKeys.clear()
                val made = Choice(result.value.id, result.value.name)
                _ui.update {
                    it?.copy(
                        // Made, so in the list either way; chosen only while the rule has room for it.
                        form = if (it.form.tagIds.size < MaxTagsPerEntry) it.form.copy(tagIds = it.form.tagIds + made.id) else it.form,
                        tags = (it.tags.filter { t -> t.id != made.id } + made).sortedBy { t -> t.label.lowercase() },
                        knownTags = it.knownTags.filter { t -> t.id != made.id } + made,
                        tagCreation = TagCreation(),
                    )
                }
            } else {
                _ui.update { it?.copy(tagCreation = TagCreation(error = result.toWriteError())) }
            }
        }
    }

    // ---- saving

    /**
     * Saves as the web does: a new rule is one create; an existing rule is an edit when a field changed and then a pause or
     * resume when its Active switch moved (only the switch moved: no edit at all). Each write has its own key for the life of
     * the attempt, so a retry after a lost answer repeats the same requests and never changes the rule twice. What is wrong with
     * the form is said under its fields and nothing is sent.
     */
    fun save() {
        val ui = _ui.value ?: return
        // Save is off while a save is out (see canSave), and for an existing rule with nothing changed.
        if (!ui.canSave) return
        val rule = ui.editing
        val toggle = rule != null && ui.form.active != !rule.paused
        // Only the switch moved: no edit at all (canSave says something moved, so nothing moved means a field did).
        val needsBody = rule == null || ui.form.fieldsChanged(ui.initial)
        val body = if (needsBody) ui.form.request(ui.accounts) ?: run {
            // What is said inside the More fold must be seen: a missing category there, or an end before the start, opens it.
            val inFold = ui.issues.any { it == RuleIssue.FeeCategoryMissing || it == RuleIssue.BonusCategoryMissing || it == RuleIssue.EndBeforeStart }
            _ui.value = ui.copy(form = if (inFold) ui.form.copy(moreOpen = true) else ui.form, showProblems = true, error = null)
            return
        } else {
            null
        }
        val mine = opening
        _ui.value = ui.copy(saving = true, showProblems = true, error = null)
        viewModelScope.launch {
            val result = send(rule, body, toggle, ui.form.active)
            if (mine != opening) return@launch
            if (result is Written.Done) {
                keys.clear()
                _ui.value = null
                opening++
                _changes.update { it + 1 }
                // The server made the occurrences already due: bring them to the phone.
                sync.pullNow()
            } else {
                _ui.update { it?.copy(saving = false, error = result.toWriteError()) }
                // A rule that changed elsewhere or is already gone: say what the server says and read the rules again.
                if (result.isStale()) _changes.update { it + 1 }
            }
        }
    }

    private suspend fun send(rule: RecurringRule?, body: CreateRecurringRule?, toggle: Boolean, active: Boolean): Written<RecurringRule> {
        if (rule == null) return writes.create(ledgerId, keys.keyFor("create|" + ApiJson.encodeToString(CreateRecurringRule.serializer(), body!!)), body)
        var current: Written<RecurringRule> = Written.Done(rule)
        if (body != null) {
            val update = body.toUpdate(rule.version)
            current = writes.update(ledgerId, rule.id, keys.keyFor("update|${rule.id}|" + ApiJson.encodeToString(UpdateRecurringRule.serializer(), update)), update)
        }
        val after = (current as? Written.Done)?.value ?: return current
        if (!toggle) return current
        val key = keys.keyFor("toggle|${after.id}|${after.version}")
        return if (active) writes.resume(ledgerId, after.id, key, after.version) else writes.pause(ledgerId, after.id, key, after.version)
    }
}
