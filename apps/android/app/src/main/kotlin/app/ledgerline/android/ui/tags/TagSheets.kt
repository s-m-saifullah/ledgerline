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
import androidx.compose.ui.res.pluralStringResource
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
import app.ledgerline.android.ui.design.ActionsContent
import app.ledgerline.android.ui.design.LedgerField
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SheetAction
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.editor.MaxTagName
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.android.ui.editor.TagWriteCopy

/**
 * The Add and Rename sheet's content, apart from the sheet itself so it can be tested and photographed: a title, a name and one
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
    val editing = form.editing != null
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val side = Modifier.padding(horizontal = ScreenMargin)
        Column(side) { SheetTitle(stringResource(if (editing) R.string.tag_form_rename_title else R.string.tag_form_add_title), actions.closeForm) }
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
            stringResource(
                when {
                    saving && editing -> R.string.tag_saving_rename
                    saving -> R.string.tag_saving
                    editing -> R.string.tag_save_rename
                    else -> R.string.tag_save_add
                },
            ),
            onClick = actions.save,
            modifier = side.fillMaxWidth(),
            enabled = !saving && check is TagNameCheck.Free && form.changed,
        )
    }
}

/** A tag's actions as a sheet (ADR 0046): its transactions first, then the web's three; Delete in red, Archive and Unarchive taking each other's place. */
@Composable
internal fun TagActionsContent(tag: TagRow, actions: TagsActions, modifier: Modifier = Modifier) {
    val choices = buildList {
        add(SheetAction(stringResource(R.string.tag_view_transactions), { actions.viewEntries(tag) }))
        add(SheetAction(stringResource(R.string.tag_rename), { actions.rename(tag) }))
        if (tag.archivedAt == null) add(SheetAction(stringResource(R.string.tag_archive), { actions.archive(tag) }))
        else add(SheetAction(stringResource(R.string.tag_unarchive), { actions.unarchive(tag) }))
        // As on the web the item is always there: the question that follows says what stops a delete, and recommends archiving.
        add(SheetAction(stringResource(R.string.tag_delete), { actions.askDelete(tag) }, danger = true))
    }
    ActionsContent(tag.name, actions.closeMenu, choices, modifier)
}

/** Delete asks first; when transactions carry the tag it explains and recommends archiving, and nothing is sent. */
@Composable
internal fun DeleteQuestion(ask: DeleteAsk, actions: TagsActions) {
    val name = ask.tag.name
    if (ask.uses == 0) {
        Question(
            title = stringResource(R.string.tag_delete_title),
            confirm = stringResource(R.string.tag_delete_confirm),
            onConfirm = actions.confirmDelete,
            onDismiss = actions.dismissDeleteAsk,
            danger = true,
        ) { Text(stringResource(R.string.tag_delete_body, name)) }
        return
    }
    Question(
        title = stringResource(R.string.tag_delete_blocked_title),
        confirm = stringResource(if (ask.canArchiveInstead) R.string.tag_delete_archive_instead else R.string.close),
        onConfirm = if (ask.canArchiveInstead) actions.archiveInstead else actions.dismissDeleteAsk,
        onDismiss = actions.dismissDeleteAsk,
        cancel = if (ask.canArchiveInstead) stringResource(R.string.close) else null,
    ) {
        Text(pluralStringResource(R.plurals.tag_delete_blocked, ask.uses, name, ask.uses))
        if (ask.canArchiveInstead) Text(stringResource(R.string.tag_delete_blocked_archive))
    }
}
