package app.ledgerline.android.ui.tags

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.LedgerField
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.editor.MaxTagName
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.android.ui.editor.TagWriteCopy

/**
 * The Add sheet's content, apart from the sheet itself so it can be tested and photographed: a title, a name and one
 * button. What is wrong with the name is said under it as it is typed (the editor's rules and words); the button is off
 * until the name can be sent.
 */
@Composable
internal fun TagFormContent(
    form: TagForm,
    items: List<TagRow>,
    saving: Boolean,
    error: WriteError?,
    actions: TagsActions,
    modifier: Modifier = Modifier,
) {
    val check = tagFormCheck(form, items)
    val problem = when (check) {
        TagNameCheck.Invalid -> R.string.editor_tag_invalid
        is TagNameCheck.Taken -> R.string.tag_name_taken
        TagNameCheck.Blank, is TagNameCheck.Free -> null
    }
    val nameLabel = stringResource(R.string.tag_name)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val side = Modifier.padding(horizontal = ScreenMargin)
        Column(side) { SheetTitle(stringResource(R.string.tag_form_add_title), actions.closeForm) }
        Column(side, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(nameLabel, style = MaterialTheme.typography.bodyMedium)
            LedgerField(
                value = form.name,
                onValueChange = { typed -> actions.changeName(typed.take(MaxTagName + 20)) },
                isError = problem != null,
                supportingText = problem?.let { id -> { Text(stringResource(id)) } },
                singleLine = true,
                enabled = !saving,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { actions.save() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = nameLabel },
            )
        }
        error?.let {
            Text(
                it.text(TagWriteCopy),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = side.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        PrimaryButton(
            stringResource(if (saving) R.string.tag_saving else R.string.tag_save_add),
            onClick = actions.save,
            modifier = side.fillMaxWidth(),
            enabled = !saving && check is TagNameCheck.Free,
        )
    }
}
