package app.ledgerline.android.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.drafts.Draft
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.CategoryRow
import app.ledgerline.android.mirror.MirrorDao
import app.ledgerline.android.mirror.MirrorReads
import app.ledgerline.android.mirror.TransactionRow
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.online.WriteKeys
import app.ledgerline.android.online.Written
import app.ledgerline.android.online.toWriteError
import app.ledgerline.android.outbox.OutboxRow
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.WallClock
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.overlay.Overlay
import app.ledgerline.android.overlay.ShownEntry
import app.ledgerline.android.succeeded
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.clients.RateAnswer
import app.ledgerline.android.ui.clients.RateFollower
import app.ledgerline.android.ui.clients.RateKey
import app.ledgerline.android.ui.clients.storedFor
import app.ledgerline.android.ui.accounts.percentText
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.api.ApiJson
import app.ledgerline.api.CreateCategory
import app.ledgerline.api.CreateTag
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.time.ZoneId
import javax.inject.Inject

/** What the editor keeps through Android ending the app: the form of one opening, with the ledger it belongs to. */
@Serializable
internal data class EditorDraft(val session: String, val ledgerId: String, val form: EditorForm)

/**
 * Adding, editing and deleting an entry or a transfer on the phone (ADR 0043, slice 4). Saving only writes the outbox
 * and asks the sync to send; it works the same with or without a connection. An entry can be split across categories
 * (2 to 50 lines that add up to the amount) and a web-made split is edited the same way; client payments, loans and fee
 * and bonus entries are shown read-only (edited on the web). A transfer is edited in the same form as a new one, also one
 * between two currencies and one with a fee or a bonus (those are separate entries the edit leaves alone), as the web does.
 */
@HiltViewModel
class EditorViewModel @Inject constructor(
    private val reads: MirrorReads,
    private val dao: MirrorDao,
    private val view: LedgerView,
    private val outbox: OutboxStore,
    private val sync: SyncCoordinator,
    private val memory: FormMemory,
    private val clock: WallClock,
    private val categoryWrites: CategoryWrites,
    private val tagWrites: TagWrites,
    private val rates: RateReads,
    saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _state = MutableStateFlow<EditorState?>(null)
    private val _newCategory = MutableStateFlow<NewCategory?>(null)
    private val categoryKeys = WriteKeys("cat")
    private val _tagCreation = MutableStateFlow(TagCreation())
    private val tagKeys = WriteKeys("tag")

    /** The inline "New category" box: null while closed. */
    val newCategory: StateFlow<NewCategory?> = _newCategory.asStateFlow()

    /** The Tag picker's "Create tag" step: working, or why it did not go through. */
    val tagCreation: StateFlow<TagCreation> = _tagCreation.asStateFlow()

    /** Null while loading. */
    val state: StateFlow<EditorState?> = _state.asStateFlow()

    private val draft = Draft(saved, "editor", EditorDraft.serializer())

    /** What was typed before Android ended the app; only the same opening of the editor, on the same ledger, takes it back (WP-18b). */
    private val restored = draft.load()
    private var session: String? = null
    private var loading: Job? = null
    private var ledgerId = ""
    private lateinit var target: EditorTarget
    private var accounts: List<AccountRow> = emptyList()
    private var categories: List<CategoryRow> = emptyList()
    private var knownTags: List<Choice> = emptyList()

    /** A saved transfer's own bonus and fee entries: the form says so, and the delete question offers them. */
    private var transferHasBonus = false
    private var transferHasFee = false

    /** The entry (or the transfer's outgoing and incoming legs) as it stands with every pending change. */
    private var current: ShownEntry? = null
    private var currentTo: ShownEntry? = null
    private var fixRow: OutboxRow? = null

    /** A transfer between two currencies where neither is dollars asks the server for the stored rate of the sent currency. */
    private val follower = RateFollower(viewModelScope, rates)
    private var followed: RateKey? = null
    private var rateAnswer: RateAnswer? = null

    /**
     * Opens the editor for [target]. The view model outlives one opening (it belongs to the activity), so each
     * opening has its own [session]: a new one starts from scratch, and the same one (a rotation) keeps the form.
     */
    fun open(target: EditorTarget, session: String) {
        if (session == this.session) return
        this.session = session
        loading?.cancel()
        _newCategory.value = null
        categoryKeys.clear()
        _tagCreation.value = TagCreation()
        tagKeys.clear()
        _state.value = null
        current = null
        currentTo = null
        fixRow = null
        transferHasBonus = false
        transferHasFee = false
        followed = null
        rateAnswer = null
        this.target = target
        loading = viewModelScope.launch {
            val loaded = load(target)
            val kept = restored?.takeIf { it.session == session && it.ledgerId == ledgerId && loaded.readOnly == null }
            val shown = (if (kept != null) stateFor(kept.form, loaded.isNew, loaded.tags, loaded.readOnly, loaded.canDelete, loaded.canDuplicate) else loaded).copy(session = session)
            _state.value = shown
            followRate(shown)
        }
    }

    init {
        // Every change is kept for a restart; a finished save and a read-only entry keep nothing.
        viewModelScope.launch(Dispatchers.Unconfined) {
            _state.filterNotNull().collect { shown ->
                when {
                    shown.done -> draft.save(null)
                    shown.readOnly == null -> draft.save(EditorDraft(shown.session, ledgerId, shown.form))
                }
            }
        }
    }

    /** The editor was left (saved, cancelled, or the session ended): nothing typed is kept. */
    fun leave() {
        draft.save(null)
    }

    /** Applies a finished save or delete only if the owner is still in the same opening of the editor. */
    private fun finish(state: EditorState) {
        if (state.session == session) _state.value = state
    }

    private suspend fun load(target: EditorTarget): EditorState {
        val ledger = reads.mirroredLedger().first() ?: return gone()
        ledgerId = ledger
        accounts = dao.allAccounts(ledger).filter { it.deletedAt == null }
        categories = dao.allCategories(ledger).filter { it.deletedAt == null }
        val tags = dao.allTags(ledger).filter { it.deletedAt == null }
        knownTags = tags.map { Choice(it.id, it.name, archived = it.archivedAt != null) }
        val today = clock.now().atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val tagChoices = { chosen: List<String> ->
            tags.filter { it.archivedAt == null || it.id in chosen }.sortedBy { it.name.lowercase() }.map { Choice(it.id, it.name, archived = it.archivedAt != null) }
        }
        return when (target) {
            is EditorTarget.New -> {
                val kind = target.mode.kind()
                val account = memory.account()?.takeIf { id -> accounts.any { it.id == id && it.usable() } }
                    ?: accounts.filter { it.usable() }.minByOrNull { it.name.lowercase() }?.id
                val category = memory.category(kind)?.takeIf { id -> categories.any { it.id == id && it.kind == kind && it.archivedAt == null } }
                val form = EditorForm(target.mode, "", account, null, category, today, "", "", emptyList())
                stateFor(form, isNew = true, tags = tagChoices(emptyList()))
            }
            is EditorTarget.Entry -> {
                val entry = view.current(ledger, entryIds = listOf(target.id))[target.id] ?: return gone()
                if (entry.kind == "transfer" && entry.transferId != null) return load(EditorTarget.Transfer(entry.transferId).also { this.target = it })
                current = entry
                stateFor(entryForm(entry), isNew = false, tags = tagChoices(entry.tagIds), readOnly = entryReadOnly(entry), canDelete = true, canDuplicate = true)
            }
            is EditorTarget.Transfer -> {
                val legs = view.current(ledger, transferIds = listOf(target.transferId)).values.filterNotNull()
                    .filter { it.transferId == target.transferId && it.kind == "transfer" }
                val from = legs.find { it.amount < 0 } ?: return gone()
                val to = legs.find { it.amount > 0 } ?: return gone()
                current = from
                currentTo = to
                transferHasBonus = reads.transferHasBonus(ledger, target.transferId)
                transferHasFee = reads.transferHasFee(ledger, target.transferId)
                stateFor(transferForm(from, to), isNew = false, tags = tagChoices(from.tagIds), readOnly = transferReadOnly(from, to), canDelete = true, canDuplicate = true)
            }
            is EditorTarget.DuplicateEntry -> {
                // A copy is of the saved record (with its pending changes), never of what was typed in an edit form. It is a new entry.
                val entry = view.current(ledger, entryIds = listOf(target.id))[target.id] ?: return gone()
                val form = duplicateEntryForm(entry, CopyContext(accounts, categories, tags, today))
                stateFor(form, isNew = true, tags = tagChoices(form.tagIds), readOnly = entryReadOnly(entry))
            }
            is EditorTarget.DuplicateTransfer -> {
                val legs = view.current(ledger, transferIds = listOf(target.transferId)).values.filterNotNull()
                    .filter { it.transferId == target.transferId && it.kind == "transfer" }
                val from = legs.find { it.amount < 0 } ?: return gone()
                val to = legs.find { it.amount > 0 } ?: return gone()
                // The fee and the bonus are entries of their own; the ones that are gone are not copied.
                val extra = { row: TransactionRow? -> row?.let { CopiedExtra(it.amount, it.currency, it.categoryId) } }
                val form = duplicateTransferForm(from, to, extra(reads.liveFeeOf(ledger, target.transferId)), extra(reads.liveBonusOf(ledger, target.transferId)), CopyContext(accounts, categories, tags, today))
                stateFor(form, isNew = true, tags = tagChoices(form.tagIds), readOnly = transferReadOnly(from, to))
            }
            is EditorTarget.Fix -> {
                val row = outbox.find(target.outboxId)?.takeIf { it.state == OutboxRow.Rejected && it.action != "delete" } ?: return gone()
                fixRow = row
                val pendingAgain = row.copy(state = OutboxRow.Pending)
                if (row.kind == "transaction") {
                    val base = if (row.action == "create") null else view.current(ledger, entryIds = listOf(row.entityId))[row.entityId] ?: return gone()
                    current = base
                    val fixed = Overlay.apply(listOfNotNull(base), listOf(pendingAgain))[row.entityId] ?: return gone()
                    stateFor(entryForm(fixed), isNew = row.action == "create", tags = tagChoices(fixed.tagIds))
                } else {
                    val base = if (row.action == "create") {
                        emptyList()
                    } else {
                        view.current(ledger, transferIds = listOf(row.entityId)).values.filterNotNull().filter { it.transferId == row.entityId }
                    }
                    current = base.find { it.amount < 0 }
                    currentTo = base.find { it.amount > 0 }
                    val fixed = Overlay.apply(base, listOf(pendingAgain)).values.filterNotNull().filter { it.transferId == row.entityId }
                    val from = fixed.find { it.amount < 0 } ?: return gone()
                    val to = fixed.find { it.amount > 0 } ?: return gone()
                    if (row.action != "create") {
                        transferHasBonus = reads.transferHasBonus(ledger, row.entityId)
                        transferHasFee = reads.transferHasFee(ledger, row.entityId)
                    }
                    // A rate the owner typed went into the body as the stored inverse; it comes back the way it was typed.
                    val typedRate = ApiJson.parseToJsonElement(row.body).jsonObject["fxRate"]?.jsonPrimitive?.contentOrNull?.let { invertRate(it) }.orEmpty()
                    val form = transferForm(from, to, typedRate).let { if (row.action == "create") it.withSentExtras(row.body, from, to) else it }
                    stateFor(form, isNew = row.action == "create", tags = tagChoices(from.tagIds))
                }
            }
        }
    }

    fun update(change: (EditorForm) -> EditorForm) {
        val now = _state.value ?: return
        if (now.readOnly != null || now.saving) return
        val before = now.form
        var form = change(before)
        if (form.mode != before.mode) {
            // A category belongs to one kind; a transfer has no category and needs a second account.
            form = form.copy(
                categoryId = if (form.mode == EntryMode.Transfer) null else memory.category(form.mode.kind())
                    ?.takeIf { id -> categories.any { it.id == id && it.kind == form.mode.kind() && it.archivedAt == null } },
                toAccountId = null,
                // A transfer has no split; a kind has its own categories, so the lines keep their amounts and lose their categories.
                splitLines = if (form.mode == EntryMode.Transfer) null else form.splitLines?.map { it.copy(categoryId = null) },
            )
        }
        if (form.accountId != before.accountId && form.toAccountId == form.accountId) form = form.copy(toAccountId = null)
        // A rate typed by hand belonged to the old accounts.
        if (form.accountId != before.accountId || form.toAccountId != before.toAccountId) form = form.copy(rateTyped = "")
        val next = stateFor(form, now.isNew, now.tags, now.readOnly, now.canDelete, now.canDuplicate).copy(errors = emptySet(), session = now.session)
        _state.value = next
        followRate(next)
    }

    /** Asks for the stored rate when the form needs one and has not asked for this currency and date yet. */
    private fun followRate(shown: EditorState) {
        val key = shown.cross?.takeIf { it.needsRate }?.let { RateKey(it.from, shown.form.date) }
        if (key == followed) return
        followed = key
        follower.follow(ledgerId, key) { answer ->
            rateAnswer = answer
            // Only the rate line changes; what is being typed is read again, so nothing typed meanwhile is lost.
            _state.value = _state.value?.let { latest -> latest.copy(cross = latest.cross?.copy(stored = answer.stored)) }
        }
    }

    /** Opens or closes the inline "New category" box (an expense or an income; a transfer has no category). */
    fun toggleNewCategory() {
        val now = _state.value ?: return
        if (now.readOnly != null || now.form.mode == EntryMode.Transfer || _newCategory.value?.creating == true) return
        _newCategory.value = if (_newCategory.value == null) NewCategory() else null
        categoryKeys.clear()
    }

    fun setNewCategoryName(name: String) {
        val box = _newCategory.value ?: return
        if (box.creating) return
        _newCategory.value = box.copy(name = name, error = null)
    }

    /**
     * Creates the category the web's way: top-level, of the entry's kind, online as one idempotent call. A retry of the same
     * name keeps its key, so a lost reply and a second tap cannot make two (the keys are forgotten when the box is opened or closed); on success the category is in the picker (the call
     * wrote it to the mirror) and chosen for the entry.
     */
    fun createCategory() {
        val now = _state.value ?: return
        val box = _newCategory.value ?: return
        if (box.creating || !box.valid || now.readOnly != null || now.saving || now.form.mode == EntryMode.Transfer) return
        val kind = now.form.mode.kind()
        val name = box.name.trim()
        val key = categoryKeys.keyFor("$kind|$name")
        val opening = session
        _newCategory.value = box.copy(creating = true, error = null)
        viewModelScope.launch {
            val result = categoryWrites.create(ledgerId, key, CreateCategory(name = name, kind = kind))
            // The owner may have closed the editor meanwhile; the category is saved either way, but this opening is gone.
            if (opening != session) return@launch
            if (result is Written.Done) {
                categories = categories.filter { it.id != result.value.id } + result.value
                // Choose it before the box closes: whoever sees the box closed (a screen, a test) then also sees the choice.
                update { it.copy(categoryId = result.value.id) }
                _newCategory.value = null
            } else {
                _newCategory.value = _newCategory.value?.copy(creating = false, error = result.toWriteError())
            }
        }
    }

    /** Makes the tag the web's way (see [checkTagName]), online as one idempotent call, and chooses it for the entry. */
    fun createTag(raw: String) {
        val now = _state.value ?: return
        if (now.readOnly != null || now.saving || _tagCreation.value.creating) return
        if (now.form.tagIds.size >= MaxTagsPerEntry) return
        val name = when (val check = checkTagName(raw, knownTags)) {
            is TagNameCheck.Free -> check.name
            // A live tag's name is in the picker already; only an archived one's is worth saying (the server counts it too).
            is TagNameCheck.Taken -> {
                _tagCreation.value = TagCreation(error = WriteError.Rejected(TagTakenSentence).takeIf { check.archived })
                return
            }
            TagNameCheck.Blank, TagNameCheck.Invalid -> return
        }
        // A retry of the same name keeps its key, so a lost reply and a second tap cannot make two.
        val key = tagKeys.keyFor(name)
        val opening = session
        _tagCreation.value = TagCreation(creating = true)
        viewModelScope.launch {
            val result = tagWrites.create(ledgerId, key, CreateTag(name))
            // The owner may have closed the editor meanwhile; the tag is saved either way, but this opening is gone.
            if (opening != session) return@launch
            if (result is Written.Done) {
                val made = Choice(result.value.id, result.value.name)
                knownTags = knownTags.filter { it.id != made.id } + made
                // Read the state again: the owner may have kept typing while the call was away.
                _state.value?.let { current ->
                    // Made, so in the list either way; chosen only while the entry has room for it.
                    val room = current.form.tagIds.size < MaxTagsPerEntry
                    _state.value = current.copy(
                        form = if (room) current.form.copy(tagIds = current.form.tagIds + made.id) else current.form,
                        tags = (current.tags.filter { it.id != made.id } + made).sortedBy { it.label.lowercase() },
                        knownTags = knownTags,
                    )
                }
                // Chosen before the step is seen done: whoever sees it done (a screen, a test) then also sees the choice.
                _tagCreation.value = TagCreation()
            } else {
                _tagCreation.value = TagCreation(error = result.toWriteError())
            }
        }
    }

    fun save() {
        val now = _state.value ?: return
        if (now.readOnly != null || now.saving) return
        val form = now.form
        val account = accounts.find { it.id == form.accountId }
        val errors = mutableSetOf<FormError>()
        if (account == null) errors += FormError.AccountMissing
        // An entry keeps its currency; a transfer is in the currency of the account it is sent from, which an edit may change.
        val currency = current?.currency?.takeIf { !now.isNew && target !is EditorTarget.Fix && form.mode != EntryMode.Transfer } ?: account?.currency ?: BaseCurrency
        val parsed = parseAmount(form.amount, currency)
        parsed.amountProblem<FormError>()?.let { errors += it }
        val minor = (parsed as? AmountInput.Valid)?.minor
        // As on the web, an expense or income needs a category.
        if (form.mode != EntryMode.Transfer && form.splitLines == null && form.categoryId == null) errors += FormError.CategoryMissing
        // A split is judged by the web's rules: each line has a category and an exact amount, and the lines add up to the total.
        val split = form.splitLines?.let { checkSplits(it, minor, currency, form.mode.kind()) }
        if (split != null && !split.ok) errors += FormError.SplitsInvalid
        if (form.mode == EntryMode.Transfer) {
            if (form.toAccountId == null) errors += FormError.ToAccountMissing
            if (form.toAccountId != null && form.toAccountId == form.accountId) errors += FormError.SameAccount
            // Two currencies: what arrives is needed, and a rate has to be there where neither side is dollars (the web's rules).
            now.cross?.let { cross ->
                cross.receivedIssue?.let { errors += it.receivedProblem() }
                if (cross.rateTypedIssue) errors += FormError.RateInvalid
                if (cross.rateMissing) errors += FormError.RateMissing
            }
            // A new transfer's fee and bonus (the web's rules): what is typed must be sendable, with a category each.
            now.extras?.let { errors += it.problems }
        }
        if (errors.isNotEmpty() || minor == null || account == null) {
            _state.value = now.copy(errors = errors)
            return
        }
        _state.value = now.copy(saving = true, errors = emptySet())
        viewModelScope.launch {
            val saved = succeeded { write(form, account, currency, minor, split?.values, now.cross, now.extras) }
            finish(if (saved) {
                // A split has no category of its own: the one used last stays the default.
                memory.remember(account.id, form.mode.kind(), if (form.splitLines == null) form.categoryId else memory.category(form.mode.kind()))
                sync.changed()
                now.copy(saving = false, done = true)
            } else {
                now.copy(saving = false, errors = setOf(FormError.CouldNotSave))
            })
        }
    }

    /** What Duplicate opens for the entry or transfer on screen: the Add form filled in from it, or null when it is not a saved one. */
    fun duplicateTarget(): EditorTarget? {
        val now = _state.value ?: return null
        if (!now.canDuplicate) return null
        return when (val t = target) {
            is EditorTarget.Entry -> EditorTarget.DuplicateEntry(t.id)
            is EditorTarget.Transfer -> EditorTarget.DuplicateTransfer(t.transferId)
            else -> null
        }
    }

    fun delete() {
        val now = _state.value ?: return
        if (!now.canDelete || now.readOnly != null || now.saving) return
        _state.value = now.copy(saving = true)
        viewModelScope.launch {
            val deleted = succeeded {
                when (val t = target) {
                    is EditorTarget.Entry -> outbox.deleteEntry(ledgerId, t.id)
                    // The bonus and the fee of the transfer go with it only when the owner leaves their switches on (the web's question).
                    is EditorTarget.Transfer -> outbox.deleteTransfer(
                        ledgerId, t.transferId,
                        transferDeleteBody(deleteBonus = now.hasBonus && now.form.alsoDeleteBonus, deleteFee = now.hasFee && now.form.alsoDeleteFee),
                    )
                    else -> error("Only a saved entry or transfer can be deleted.")
                }
            }
            if (deleted) sync.changed()
            finish(now.copy(saving = false, done = deleted, errors = if (deleted) emptySet() else setOf(FormError.CouldNotSave)))
        }
    }

    /** A corrected rejected change replaces it in one step: if the new one cannot be queued, the rejected one stays. */
    private suspend fun write(form: EditorForm, account: AccountRow, currency: String, minor: Long, splits: List<SplitValues>?, cross: TransferCross?, extras: TransferExtras?) {
        val fix = fixRow
        if (fix == null) queue(form, account, currency, minor, splits, cross, extras, null) else outbox.replaceRejected(fix.id) { queue(form, account, currency, minor, splits, cross, extras, fix) }
    }

    private suspend fun queue(form: EditorForm, account: AccountRow, currency: String, minor: Long, splits: List<SplitValues>?, cross: TransferCross?, extras: TransferExtras?, fix: OutboxRow?) {
        val isTransfer = form.mode == EntryMode.Transfer
        val creating = target.creates || fix?.action == "create"
        val payee = form.payee.trim().ifEmpty { null }
        val note = form.note.trim().ifEmpty { null }
        if (isTransfer) {
            // A change not yet sent is replaced by this one, so a rate it holds is sent again (the server keeps a saved rate by itself).
            val carried = if (current?.unsent == true && cross?.needsRate == true) cross.saved else null
            val values = TransferValues(
                account.id, form.toAccountId!!, minor, currency, form.date, form.time, note, form.tagIds,
                receivedAmount = cross?.receivedMinor, receivedCurrency = cross?.to, fxRate = cross?.manualRate ?: carried,
                // Only a new transfer has them (the edit form has no fields for them); an unsent one keeps them in the outbox.
                bonus = extras?.bonusValues(), fee = extras?.feeValues(),
            )
            if (creating) {
                outbox.createTransfer(ledgerId, transferBody(values))
            } else {
                val transferId = (target as? EditorTarget.Transfer)?.transferId ?: fix!!.entityId
                val before = current?.let { from -> currentTo?.let { to -> transferValues(from, to) } }
                val tagsChanged = before == null || values.tagIds.toSet() != before.tagIds.toSet()
                val fieldsChanged = before == null || values.copy(tagIds = before.tagIds) != before
                if (fieldsChanged || tagsChanged) outbox.updateTransfer(ledgerId, transferId, transferBody(values, includeTags = tagsChanged))
            }
            return
        }
        val kind = form.mode.kind()
        val values = EntryValues(
            kind, account.id, form.categoryId.takeIf { splits == null }, form.date, if (kind == "expense") -minor else minor, currency, payee, note,
            form.tagIds, form.time, if (form.pending) "pending" else "cleared", splits,
        )
        if (creating) {
            outbox.createEntry(ledgerId, entryCreateBody(values))
        } else {
            val entryId = (target as? EditorTarget.Entry)?.id ?: fix!!.entityId
            val changes = entryChanges(current!!, values)
            if (changes.isNotEmpty()) outbox.updateEntry(ledgerId, entryId, changes)
        }
    }

    private fun stateFor(
        form: EditorForm,
        isNew: Boolean,
        tags: List<Choice>,
        readOnly: ReadOnly? = null,
        canDelete: Boolean = false,
        canDuplicate: Boolean = false,
    ): EditorState {
        val editingEntry = !isNew && form.mode != EntryMode.Transfer
        // An entry keeps its currency; a transfer may be sent from any account.
        val keepCurrency = current?.currency?.takeIf { editingEntry }
        val accountChoices = accounts
            .filter { (it.usable() || it.id == form.accountId) && (keepCurrency == null || it.currency == keepCurrency) }
            .sortedBy { it.name.lowercase() }
            .map { Choice(it.id, it.name, it.currency) }
        val fromCurrency = accounts.find { it.id == form.accountId }?.currency
        val toChoices = accounts
            .filter { (it.usable() || it.id == form.toAccountId) && it.id != form.accountId }
            .sortedBy { it.name.lowercase() }
            .map { Choice(it.id, it.name, it.currency) }
        val categoryChoices = categoryChoices(categories, form.mode.kind(), form.categoryId, alsoSelected = form.splitLines.orEmpty().mapNotNull { it.categoryId })
        val modes = when {
            isNew && target !is EditorTarget.Fix -> EntryMode.entries
            editingEntry -> listOf(EntryMode.Expense, EntryMode.Income)
            else -> listOf(form.mode)
        }
        val fromRow = accounts.find { it.id == form.accountId }
        val toRow = accounts.find { it.id == form.toAccountId }
        // A new transfer's fee and bonus are filled in from its two accounts (the web's rules); an edit has none.
        val newTransfer = isNew && readOnly == null && form.mode == EntryMode.Transfer
        val shown = if (newTransfer) form.withTransferExtras(fromRow, toRow) else form
        val toCurrency = toRow?.currency
        val cross = if (readOnly == null && fromCurrency != null && toCurrency != null && fromCurrency != toCurrency) {
            val stored = rateAnswer.storedFor(RateKey(fromCurrency, form.date))
            // The server keeps a saved transfer's rate while the sent currency stays the same.
            val saved = current?.fxRate?.takeIf { current?.currency == fromCurrency }
            TransferCross(fromCurrency, toCurrency, form.amount, form.received, form.rateTyped, stored, saved)
        } else {
            null
        }
        return EditorState(
            isNew, shown, modes, accountChoices, toChoices, categoryChoices, tags, readOnly, canDelete, canDuplicate = canDuplicate && readOnly == null, knownTags = knownTags, cross = cross,
            hasBonus = transferHasBonus, hasFee = transferHasFee, extras = TransferExtras(shown, fromRow, toRow).takeIf { newTransfer },
            feeCategories = if (newTransfer) categoryChoices(categories, "expense", shown.feeCategoryId) else emptyList(),
            bonusCategories = if (newTransfer) categoryChoices(categories, "income", shown.bonusCategoryId) else emptyList(),
        )
    }

    private fun gone() = EditorState(
        isNew = false,
        form = EditorForm(EntryMode.Expense, "", null, null, null, "", "", "", emptyList()),
        modes = emptyList(), accounts = emptyList(), toAccounts = emptyList(), categories = emptyList(), tags = emptyList(),
        readOnly = ReadOnly.Gone,
    )

    private fun entryForm(entry: ShownEntry) = EditorForm(
        mode = if (entry.kind == "income") EntryMode.Income else EntryMode.Expense,
        amount = amountText(entry.amount, entry.currency),
        accountId = entry.accountId,
        toAccountId = null,
        categoryId = entry.categoryId,
        date = entry.date,
        time = entry.time,
        payee = entry.payee.orEmpty(),
        note = entry.note.orEmpty(),
        tagIds = entry.tagIds,
        pending = entry.status == "pending",
        splitLines = entry.splits.takeIf { entry.isSplit }?.let { splitLinesOf(it, entry.currency) },
    )

    private fun transferForm(from: ShownEntry, to: ShownEntry, typedRate: String = "") = EditorForm(
        mode = EntryMode.Transfer,
        amount = amountText(-from.amount, from.currency),
        received = if (to.currency != from.currency) amountText(to.amount, to.currency) else "",
        rateTyped = typedRate,
        accountId = from.accountId,
        toAccountId = to.accountId,
        categoryId = null,
        date = from.date,
        time = from.time,
        payee = "",
        note = from.note.orEmpty(),
        tagIds = from.tagIds,
    )

    /** A rejected new transfer comes back with the fee and the bonus it was sent with, not what its accounts would fill in now. */
    private fun EditorForm.withSentExtras(sentBody: String, from: ShownEntry, to: ShownEntry): EditorForm {
        val sent = ApiJson.parseToJsonElement(sentBody).jsonObject
        val fee = sent["fee"] as? JsonObject
        val bonus = sent["bonus"] as? JsonObject
        val feeMoney = fee?.get("amount") as? JsonObject
        val bonusMoney = bonus?.get("amount") as? JsonObject
        return copy(
            feeFor = from.accountId,
            feeText = when {
                feeMoney != null -> amountText(feeMoney.getValue("amount").jsonPrimitive.long, feeMoney.getValue("currency").jsonPrimitive.content)
                fee != null -> "${percentText(fee.getValue("basisPoints").jsonPrimitive.long)}%"
                else -> ""
            },
            feeCategoryId = fee?.get("categoryId")?.jsonPrimitive?.contentOrNull,
            bonusFor = to.accountId,
            bonusEdited = true,
            bonusOn = bonus != null,
            bonusAmount = bonusMoney?.let { amountText(it.getValue("amount").jsonPrimitive.long, it.getValue("currency").jsonPrimitive.content) }.orEmpty(),
            bonusCategoryId = bonus?.get("categoryId")?.jsonPrimitive?.contentOrNull,
        )
    }

    /** What the form would send if nothing were changed: the received amount where the currencies differ, and a rate only when it comes from a change not yet sent. */
    private fun transferValues(from: ShownEntry, to: ShownEntry): TransferValues {
        val across = to.currency != from.currency
        return TransferValues(
            from.accountId, to.accountId, -from.amount, from.currency, from.date, from.time, from.note, from.tagIds,
            receivedAmount = to.amount.takeIf { across }, receivedCurrency = to.currency.takeIf { across }, fxRate = from.fxRate.takeIf { from.unsent },
        )
    }

    private fun entryReadOnly(entry: ShownEntry): ReadOnly? = when {
        // A balance correction has its own screen (ADR 0059); this form would send it as an expense or income.
        entry.kind == "adjustment" -> ReadOnly.Linked
        // A split whose lines the phone does not have yet would be replaced blind by a save.
        entry.isSplit && entry.splits.isEmpty() -> ReadOnly.Gone
        entry.linked || accounts.find { it.id == entry.accountId }?.contactId != null -> ReadOnly.Linked
        else -> null
    }

    /** A transfer tied to a client or a loan is edited where it was made; every other one is edited here, as on the web. */
    private fun transferReadOnly(from: ShownEntry, to: ShownEntry): ReadOnly? =
        ReadOnly.Linked.takeIf { from.linked || to.linked || listOf(from.accountId, to.accountId).any { id -> accounts.find { it.id == id }?.contactId != null } }

    private fun EntryMode.kind() = when (this) {
        EntryMode.Expense -> "expense"
        EntryMode.Income -> "income"
        EntryMode.Transfer -> "transfer"
    }
}
