package app.ledgerline.android.ui.tags

import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.mirror.id
import app.ledgerline.android.ui.editor.TagNameCheck
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the Tags screen lists and what its Add sheet says about a typed name. */
class TagsModelTest {
    private fun tag(n: Int, name: String, archived: Boolean = false) =
        TagRow("ledger-a", id(n), 1, Stamp, Stamp, null, name, if (archived) Stamp else null)

    private val items = listOf(tag(1, "work"), tag(2, "Trip"), tag(3, "old", archived = true), tag(4, "alpha"), tag(5, "Zed", archived = true))

    private fun names(rows: List<TagRow>) = rows.map { it.name }

    @Test
    fun tagsAreByNameIgnoringCaseWithActiveAndArchivedApart() {
        val groups = tagGroups(items, "")
        assertEquals(listOf("alpha", "Trip", "work"), names(groups.active))
        assertEquals(listOf("old", "Zed"), names(groups.archived))
    }

    @Test
    fun aSearchNarrowsBothListsByPartOfANameIgnoringCase() {
        val groups = tagGroups(items, "  R ")
        assertEquals(listOf("Trip", "work"), names(groups.active))
        // A small letter finds a capital one, and the other way round.
        assertEquals(listOf("Trip"), names(tagGroups(items, " tr ").active))
        assertEquals(listOf("Trip"), names(tagGroups(items, "TRIP").active))
        assertEquals(emptyList<String>(), names(groups.archived))
        val old = tagGroups(items, "OL")
        assertEquals(emptyList<String>(), names(old.active))
        assertEquals(listOf("old"), names(old.archived))
    }

    @Test
    fun aSearchThatFindsNothingGivesTwoEmptyLists() {
        assertEquals(TagGroups(emptyList(), emptyList()), tagGroups(items, "zzz"))
    }

    @Test
    fun aBlankSearchKeepsEveryTag() {
        val groups = tagGroups(items, "   ")
        assertEquals(5, groups.active.size + groups.archived.size)
    }

    @Test
    fun noTagsGiveTwoEmptyLists() {
        assertEquals(TagGroups(emptyList(), emptyList()), tagGroups(emptyList(), "x"))
    }

    @Test
    fun theSameNameKeepsAStableOrderByIdOrName() {
        val twins = listOf(tag(9, "same"), tag(8, "same"))
        assertEquals(listOf(id(8), id(9)), tagGroups(twins, "").active.map { it.id })
    }

    @Test
    fun aRenameNeedsADifferentNameAndAChangeOfCaseCounts() {
        val work = items[0]
        assertEquals(false, TagForm("work", work).changed)
        assertEquals(false, TagForm("  work  ", work).changed)
        assertEquals(true, TagForm("Work", work).changed)
        assertEquals(true, TagForm("office", work).changed)
        // An add has nothing to be unchanged from.
        assertEquals(true, TagForm("").changed)
        assertEquals(true, TagForm("work").changed)
    }

    @Test
    fun aTagBeingRenamedIsNotItsOwnRivalButEveryOtherTagIs() {
        val work = items[0]
        assertEquals(TagNameCheck.Free("Work"), tagFormCheck(TagForm("Work", work), items))
        assertEquals(TagNameCheck.Free("work"), tagFormCheck(TagForm("work", work), items))
        assertEquals(TagNameCheck.Taken(archived = false), tagFormCheck(TagForm("trip", work), items))
        assertEquals(TagNameCheck.Taken(archived = true), tagFormCheck(TagForm("OLD", work), items))
        // An add has no tag of its own: its name is taken by any.
        assertEquals(TagNameCheck.Taken(archived = false), tagFormCheck(TagForm("work"), items))
    }

    @Test
    fun onlyAnActiveTagCanBeArchivedInsteadOfDeleted() {
        assertEquals(true, DeleteAsk(items[0], 5).canArchiveInstead)
        assertEquals(false, DeleteAsk(items[2], 5).canArchiveInstead)
    }

    @Test
    fun theAddFormJudgesANameAgainstEveryTagArchivedOnesToo() {
        assertEquals(TagNameCheck.Blank, tagFormCheck(TagForm("  "), items))
        assertEquals(TagNameCheck.Invalid, tagFormCheck(TagForm("a,b"), items))
        assertEquals(TagNameCheck.Taken(archived = false), tagFormCheck(TagForm("WORK"), items))
        assertEquals(TagNameCheck.Taken(archived = true), tagFormCheck(TagForm(" old "), items))
        assertEquals(TagNameCheck.Free("Holiday"), tagFormCheck(TagForm(" Holiday "), items))
    }
}
