package app.ledgerline.android.ui.clients

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.ledgerline.android.R
import app.ledgerline.android.ui.design.ActionsContent
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.SheetAction
import app.ledgerline.android.ui.design.text
import app.ledgerline.api.Contact

/** What a client's actions sheet can do: edit (which closes the sheet and opens the form), ask one of the three questions, or close. */
class ClientMenuActions(
    val edit: (Contact) -> Unit,
    val ask: (ClientAction) -> Unit,
    val close: () -> Unit,
)

/** What a question can do. */
class ClientQuestionActions(val confirm: () -> Unit, val dismiss: () -> Unit)

/** A client's actions as a sheet (ADR 0046): Edit client, Archive or Unarchive client, and Delete client in red. */
@Composable
internal fun ClientActionsContent(client: Contact, actions: ClientMenuActions, modifier: Modifier = Modifier) {
    val choices = buildList {
        add(SheetAction(stringResource(R.string.client_edit), { actions.edit(client) }))
        if (client.archivedAt == null) add(SheetAction(stringResource(R.string.client_archive), { actions.ask(ClientAction.Archive) }))
        else add(SheetAction(stringResource(R.string.client_unarchive), { actions.ask(ClientAction.Unarchive) }))
        // As on the web the item is always there: the server's sentence says what stops a delete (services, or a loan record).
        add(SheetAction(stringResource(R.string.client_delete), { actions.ask(ClientAction.Delete) }, danger = true))
    }
    ActionsContent(client.name, actions.close, choices, modifier)
}

/**
 * The question before Archive, Unarchive or Delete (the web's one sentence for each): the client, the rule, and the confirm
 * button, in the danger color for a delete. A refusal (the server's own sentence) is shown inside it, and the question stays
 * so the sentence can be read.
 */
@Composable
internal fun ClientQuestion(ask: ClientAsk, actions: ClientQuestionActions) {
    val delete = ask.action == ClientAction.Delete
    Question(
        title = stringResource(
            when (ask.action) {
                ClientAction.Archive -> R.string.client_archive_title
                ClientAction.Unarchive -> R.string.client_unarchive_title
                ClientAction.Delete -> R.string.client_delete_title
            },
        ),
        confirm = stringResource(
            when (ask.action) {
                ClientAction.Archive -> R.string.client_archive_confirm
                ClientAction.Unarchive -> R.string.client_unarchive_confirm
                ClientAction.Delete -> R.string.client_delete_confirm
            },
        ),
        onConfirm = actions.confirm,
        onDismiss = actions.dismiss,
        danger = delete,
        enabled = !ask.saving,
    ) {
        Text(ask.name, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(
                when (ask.action) {
                    ClientAction.Archive -> R.string.client_archive_body
                    ClientAction.Unarchive -> R.string.client_unarchive_body
                    ClientAction.Delete -> R.string.client_delete_body
                },
            ),
        )
        ask.error?.let { Text(it.text(ClientWriteCopy), color = MaterialTheme.colorScheme.error) }
    }
}
