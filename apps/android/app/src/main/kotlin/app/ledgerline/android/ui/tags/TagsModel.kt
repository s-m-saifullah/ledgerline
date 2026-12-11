package app.ledgerline.android.ui.tags

import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.android.ui.editor.checkTagName

/** What just worked, said once under the toolbar. */
sealed interface TagNotice {
    data class Added(val name: String) : TagNotice
}

/** The name box of the Add sheet. */
data class TagForm(val name: String = "")

/** Everything the screen shows besides the tags themselves. */
data class TagsView(
    val search: String = "",
    val form: TagForm? = null,
    val saving: Boolean = false,
    val error: WriteError? = null,
    val notice: TagNotice? = null,
    /** The fold of archived tags is open (it also opens while a search finds some). */
    val archivedOpen: Boolean = false,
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

/** What the typed name is, against every tag of the ledger (archived ones too: the server counts them). */
fun tagFormCheck(form: TagForm, items: List<TagRow>): TagNameCheck =
    checkTagName(form.name, items.map { Choice(it.id, it.name, archived = it.archivedAt != null) })
