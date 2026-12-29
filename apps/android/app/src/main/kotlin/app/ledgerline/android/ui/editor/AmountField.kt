package app.ledgerline.android.ui.editor

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.ledgerline.android.ui.design.LedgerField
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.privacy.spokenWhenPrivate
import app.ledgerline.android.ui.theme.LocalPalette

/** Whether the owner typed amounts from the cents (More, Settings), provided once by the activity like privacy mode. */
val LocalCentsFirst = compositionLocalOf { false }

/**
 * The money box. With "Type amounts from the cents" off it is the ordinary box (a decimal keyboard, and the text is
 * checked when saved). With it on, typed digits fill in from the right and the caret stays at the end, as on the web.
 * Either way the box holds a plain decimal string, so the form, validation and the outbox see the same value.
 */
@Composable
fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    digits: Int,
    centsFirst: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: String? = null,
    /** What a screen reader says for [supportingText] when it holds a masked amount. */
    supportingSpoken: String? = null,
    /** The editor's big, borderless amount: centred, the amount size, the error under it in words. */
    hero: Boolean = false,
    /** A row-sized, borderless amount aligned to the end, for a row that has its own label (a split line); the screen says any problem. */
    compact: Boolean = false,
    /** For the box itself (a test tag), where [modifier] is for the whole piece. */
    fieldModifier: Modifier = Modifier,
    /** An amount that only narrows a list: the text is the other boxes' size, not the large one of an amount being saved. */
    plain: Boolean = false,
) {
    // The field keeps its own selection; a text the form changed from outside (an entry opened) replaces it.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    val onType = { typed: TextFieldValue ->
        if (!centsFirst) {
            field = typed
            if (typed.text != value) onValueChange(typed.text)
        } else {
            // A tap that only moves the caret keeps the text and puts the caret back at the end.
            val next = if (typed.text == field.text) field.text else CentsFirst.edit(field.text, typed.text, digits)
            field = TextFieldValue(next, TextRange(next.length))
            if (next != value) onValueChange(next)
        }
    }
    val keyboard = KeyboardOptions(keyboardType = if (centsFirst) KeyboardType.Number else KeyboardType.Decimal)
    val style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum")
    if (hero || compact) {
        val palette = LocalPalette.current
        val look = if (hero) style else MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
        val align = if (hero) TextAlign.Center else TextAlign.End
        Column(modifier = modifier, horizontalAlignment = if (hero) Alignment.CenterHorizontally else Alignment.End) {
            BasicTextField(
                value = field,
                onValueChange = onType,
                textStyle = look.copy(color = if (isError) palette.danger else palette.text, textAlign = align),
                // No caret over the hint while the box is empty: it would sit in the middle of the muted zero.
                cursorBrush = SolidColor(if (field.text.isEmpty()) Color.Transparent else palette.accent),
                keyboardOptions = keyboard,
                singleLine = true,
                modifier = fieldModifier.fillMaxWidth().heightIn(min = TouchTarget).semantics { contentDescription = label },
                decorationBox = { inner ->
                    Box(contentAlignment = if (hero) Alignment.Center else Alignment.CenterEnd, modifier = Modifier.heightIn(min = TouchTarget)) {
                        if (field.text.isEmpty()) {
                            Text(if (centsFirst) CentsFirst.placeholder(digits) else "0", style = look, color = palette.muted, textAlign = align)
                        }
                        inner()
                    }
                },
            )
            if (supportingText != null) {
                Text(supportingText, style = MaterialTheme.typography.bodyMedium, color = palette.danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        return
    }
    LedgerField(
        value = field,
        onValueChange = onType,
        label = { Text(label) },
        placeholder = if (centsFirst) ({ Text(CentsFirst.placeholder(digits)) }) else null,
        textStyle = (if (plain) LocalTextStyle.current else MaterialTheme.typography.headlineMedium).copy(fontFeatureSettings = "tnum"),
        keyboardOptions = keyboard,
        singleLine = true,
        isError = isError,
        supportingText = supportingText?.let { { Text(it, modifier = if (supportingSpoken != null) Modifier.spokenWhenPrivate(supportingSpoken) else Modifier) } },
        modifier = modifier,
    )
}
