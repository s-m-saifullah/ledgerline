package app.ledgerline.android.ui.tags

import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.android.ui.editor.checkTagName

/** What just worked, said once under the toolbar. */
sealed interface TagNotice {
    data class Added(val name: String) : TagNotice

    data class Renamed(val name: String) : TagNotice

    data class Archived(val name: String) : TagNotice

    data class Unarchived(val name: String) : TagNotice

    data class Deleted(val name: String) : TagNotice
}

/** The name box of the Add sheet, or of the Rename sheet when [editing] is the tag being renamed (at the version the phone held). */
data class TagForm(val name: String = "", val editing: TagRow? = null) {
    /** A rename needs a different name (a change of case counts); an add needs only a name. */
    val changed: Boolean get() = editing == null || name.trim() != editing.name
}

/** One delete question waiting for an answer: [uses] is how many transactions carry the tag; with any, nothing may be sent. */
data class DeleteAsk(val tag: TagRow, val uses: Int) {
    /** Archiving keeps the history, so it is offered in place of a delete that cannot go ahead. */
    val canArchiveInstead: Boolean get() = tag.archivedAt == null
}

/** Everything the screen shows besides the tags themselves. */
data class TagsView(
    val search: String = "",
    val form: TagForm? = null,
    val saving: Boolean = false,
    val error: WriteError? = null,
    val notice: TagNotice? = null,
    /** The fold of archived tags is open (it also opens while a search finds some). */
    val archivedOpen: Boolean = false,
    /** The tag whose actions sheet is open. */
    val menu: TagRow? = null,
    val deleteAsk: DeleteAsk? = null,
)

/** The tags the screen lists: the active ones and the archived ones apart, each by name. */
data class TagGroups(val active: List<TagRow>, val archived: List<TagRow>)

/** The tags by name, active and archived apart, both narrowed by part of a name (the web's `splitTags`). */
fun tagGroups(items: List<TagRow>, search: String): TagGroups {
    val needle = search.trim().lowercase()
    val shown = items
        .filter { it.name.lowercase().contains(needle) }
        .sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
    return TagGroups(shown.filter { it.archivedAt == null }, shown.filter { it.archivedAt != null })
}

/**
 * What the typed name is, against every tag of the ledger (archived ones too: the server counts them). A tag being
 * renamed is not its own rival, so a change of case alone is allowed.
 */
fun tagFormCheck(form: TagForm, items: List<TagRow>): TagNameCheck =
    checkTagName(form.name, items.filter { it.id != form.editing?.id }.map { Choice(it.id, it.name, archived = it.archivedAt != null) })
