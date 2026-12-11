package app.ledgerline.android.ui.home

import app.ledgerline.android.mirror.EntryFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Tags screen's "show transactions": the tag alone, every date, nothing else narrowed. */
class TagEntriesTest {
    @Test
    fun aTagsEntriesAreTheTagAloneWithNoOtherFilter() {
        val filters = tagEntries("t-1")
        assertEquals(EntryFilters(tagId = "t-1"), filters)
        assertNull(filters.from)
        assertNull(filters.to)
        assertNull(filters.categoryId)
    }
}
