package app.ledgerline.android.ui.editor

import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice

/** The longest tag name the server takes. */
const val MaxTagName = 40

/** What a typed tag name is, worked out before anything is sent. */
sealed interface TagNameCheck {
    /** Nothing but spaces, or nothing. */
    data object Blank : TagNameCheck

    /** Breaks the name rules: too long, a `,` or `;`, or a control character. */
    data object Invalid : TagNameCheck

    /** Another tag has this name (an archived one too: the server counts them). */
    data class Taken(val archived: Boolean) : TagNameCheck

    /** A name that can be sent, as it is sent: trimmed. */
    data class Free(val name: String) : TagNameCheck
}

/** The server's own sentence for a name that is taken, said here too when the phone already knows it (it sends nothing). */
const val TagTakenSentence = "A tag with this name already exists, including archived tags."

private val Separators = Regex("[,;]")
private val ControlCharacters = Regex("[\\u0000-\\u001f\\u007f]")

/**
 * The web's rules for a tag name (`packages/shared/src/tags.ts`): trimmed, 1 to [MaxTagName] characters, no `,` or `;`
 * (the CSV column's separators), no control characters. [known] is every tag of the ledger, archived ones too, because the
 * server refuses a name any tag has, whatever the case.
 */
fun checkTagName(raw: String, known: List<Choice>): TagNameCheck {
    val name = raw.trim()
    if (name.isEmpty()) return TagNameCheck.Blank
    if (name.length > MaxTagName || Separators.containsMatchIn(name) || ControlCharacters.containsMatchIn(name)) return TagNameCheck.Invalid
    val same = known.firstOrNull { it.label.trim().equals(name, ignoreCase = true) }
    return if (same != null) TagNameCheck.Taken(same.archived) else TagNameCheck.Free(name)
}

/** The "make a tag" step of the Tag picker: working, or what went wrong. */
data class TagCreation(val creating: Boolean = false, val error: WriteError? = null)
