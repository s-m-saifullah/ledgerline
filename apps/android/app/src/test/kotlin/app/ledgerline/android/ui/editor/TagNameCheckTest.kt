package app.ledgerline.android.ui.editor

import app.ledgerline.android.ui.design.Choice
import org.junit.Assert.assertEquals
import org.junit.Test

/** The name rules of a new tag, the web's (`packages/shared/src/tags.ts`): what is sent is decided here, before any request. */
class TagNameCheckTest {
    private val known = listOf(Choice("1", "Work"), Choice("2", "Old trip", archived = true))

    @Test
    fun aNameIsSentTrimmed() {
        assertEquals(TagNameCheck.Free("Trip"), checkTagName("  Trip \n", known))
    }

    @Test
    fun nothingTypedIsBlank() {
        assertEquals(TagNameCheck.Blank, checkTagName("", known))
        assertEquals(TagNameCheck.Blank, checkTagName("   ", known))
    }

    @Test
    fun fortyCharactersFitAndForty1DoNot() {
        assertEquals(TagNameCheck.Free("x".repeat(40)), checkTagName("x".repeat(40), known))
        assertEquals(TagNameCheck.Invalid, checkTagName("x".repeat(41), known))
        // The limit counts the trimmed name.
        assertEquals(TagNameCheck.Free("x".repeat(40)), checkTagName("  " + "x".repeat(40) + "  ", known))
    }

    @Test
    fun aCommaOrASemicolonIsInvalid() {
        assertEquals(TagNameCheck.Invalid, checkTagName("a,b", known))
        assertEquals(TagNameCheck.Invalid, checkTagName("a;b", known))
        assertEquals(TagNameCheck.Invalid, checkTagName(",", known))
    }

    @Test
    fun aControlCharacterIsInvalid() {
        assertEquals(TagNameCheck.Invalid, checkTagName("a\u0000b", known))
        assertEquals(TagNameCheck.Invalid, checkTagName("a\u001fb", known))
        assertEquals(TagNameCheck.Invalid, checkTagName("a\tb", known))
        assertEquals(TagNameCheck.Invalid, checkTagName("a\u007fb", known))
        // Ordinary punctuation and letters outside ASCII are fine.
        assertEquals(TagNameCheck.Free("Café #1 (2026)"), checkTagName("Café #1 (2026)", known))
    }

    @Test
    fun anotherTagsNameIsTakenWhateverTheCaseOrSpacing() {
        assertEquals(TagNameCheck.Taken(archived = false), checkTagName("work", known))
        assertEquals(TagNameCheck.Taken(archived = false), checkTagName("  WORK ", known))
    }

    @Test
    fun anArchivedTagsNameIsTakenToo() {
        assertEquals(TagNameCheck.Taken(archived = true), checkTagName("old TRIP", known))
    }

    @Test
    fun aBadNameIsInvalidEvenWhenNothingHasItsName() {
        assertEquals(TagNameCheck.Invalid, checkTagName("Work,", known))
    }
}
