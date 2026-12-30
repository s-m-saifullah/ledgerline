package app.ledgerline.android.ui.clients

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.Paged
import app.ledgerline.android.ui.design.Avatar
import app.ledgerline.android.ui.design.CardGap
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.FilterChip
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.LedgerCard
import app.ledgerline.android.ui.design.ListRow
import app.ledgerline.android.ui.design.LoadMore
import app.ledgerline.android.ui.design.LoadingNote
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.RetryNote
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SearchBox
import app.ledgerline.android.ui.design.SecondaryButton
import app.ledgerline.android.ui.design.SectionLabel
import app.ledgerline.android.ui.design.SegmentedControl
import app.ledgerline.android.ui.design.SummaryFigure
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.format.DayClock
import app.ledgerline.android.ui.format.formatClock
import app.ledgerline.android.ui.format.formatDay
import app.ledgerline.android.ui.home.ListBottomSpace
import app.ledgerline.android.ui.home.Muted
import app.ledgerline.android.ui.privacy.LocalPrivacy
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.theme.LocalPalette
import app.ledgerline.api.Contact
import app.ledgerline.api.HistoryEvent
import app.ledgerline.api.Service
import app.ledgerline.api.ServicePayment
import java.time.LocalDate

/** What the clients list's controls show and do, as plain data. */
class ClientsListActions(
    val onBack: () -> Unit,
    val onSearch: (String) -> Unit,
    val onFilter: (ClientFilter) -> Unit,
    val onOpen: (String) -> Unit,
    val onMore: () -> Unit,
    val onRetry: () -> Unit,
    /** Opens the Add client sheet; the top bar's + shows only when this is set. */
    val onAdd: (() -> Unit)? = null,
)

/**
 * Clients (ADR 0046): a fixed top bar with Add, the search box and the Open, Settled and All chips under it (and Archived while
 * someone is archived; so a shorter result can never move them), then, scrolling, what the open clients owe together and one
 * grouped card of clients, those who owe the most first.
 */
@Composable
internal fun ClientsListContent(
    text: String,
    filter: ClientFilter,
    state: Online<Paged<Contact>>,
    actions: ClientsListActions,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    list: LazyListState = rememberLazyListState(),
) {
    Column(modifier) {
        TopBar(
            stringResource(R.string.clients_title),
            onBack = actions.onBack,
            action = actions.onAdd?.let { add ->
                {
                    val label = stringResource(R.string.clients_add)
                    IconButton(onClick = add, modifier = Modifier.size(TouchTarget).semantics { contentDescription = label }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = LocalPalette.current.accent)
                    }
                }
            },
        )
        val loaded = (state as? Online.Ready)?.value?.items.orEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SearchBox(stringResource(R.string.clients_search), text, actions.onSearch, Modifier.padding(horizontal = ScreenMargin))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = ScreenMargin), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val open = loaded.count { matches(it, ClientFilter.Open) }
                FilterChip(stringResource(R.string.client_filter_open, open), filter == ClientFilter.Open) { actions.onFilter(ClientFilter.Open) }
                FilterChip(stringResource(R.string.client_filter_settled), filter == ClientFilter.Settled) { actions.onFilter(ClientFilter.Settled) }
                FilterChip(stringResource(R.string.client_filter_all), filter == ClientFilter.All) { actions.onFilter(ClientFilter.All) }
                if (showsArchivedChip(filter, loaded)) {
                    FilterChip(stringResource(R.string.client_filter_archived), filter == ClientFilter.Archived) { actions.onFilter(ClientFilter.Archived) }
                }
            }
        }
        LazyColumn(state = list, contentPadding = PaddingValues(top = CardGap, bottom = ListBottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            when (state) {
                Online.Loading -> item { LoadingNote(stringResource(R.string.clients_loading)) }
                Online.Offline -> item { RetryNote(stringResource(R.string.clients_offline), actions.onRetry) }
                Online.Failed -> item { RetryNote(stringResource(R.string.clients_failed), actions.onRetry) }
                is Online.Ready -> clientItems(state.value, text, filter, actions, today)
            }
        }
    }
}

private fun LazyListScope.clientItems(paged: Paged<Contact>, text: String, filter: ClientFilter, actions: ClientsListActions, today: LocalDate) {
    val shown = visibleClients(paged.items, filter)
    // What they owe together is of everyone, not of a search's few; it waits for a search to be cleared.
    if (text.isEmpty()) clientsTotal(paged.items)?.let { total -> item { TotalCard(total) } }
    if (shown.isEmpty()) {
        item {
            EmptyState(
                stringResource(
                    when {
                        text.isNotEmpty() -> R.string.clients_empty_none
                        paged.items.isEmpty() -> R.string.clients_empty
                        filter == ClientFilter.Open -> R.string.clients_nobody_owes
                        filter == ClientFilter.Archived -> R.string.clients_no_archived
                        else -> R.string.clients_no_settled
                    },
                ),
            )
        }
    } else {
        item { GroupedListCard { shown.forEach { client -> row { ClientRow(client, today) { actions.onOpen(client.id) } } } } }
    }
    if (paged.hasMore) {
        item { LoadMore(stringResource(R.string.load_more_clients), paged.loadingMore, paged.moreFailed, actions.onMore) }
    }
}

/** What the open clients owe together, and how many of them; with a foreign currency without a rate, which is left out. */
@Composable
private fun TotalCard(total: ClientsTotal) {
    val owed = money(total.amount.amount, total.amount.currency)
    val label = stringResource(R.string.client_total_label)
    val count = pluralStringResource(R.plurals.more_clients_owe, total.clients, total.clients)
    val missing = total.unconverted.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.client_total_missing, it.joinToString(", ")) }
    val spoken = listOfNotNull(label, owed.spoken, count, missing).joinToString(", ")
    LedgerCard(
        modifier = if (owed.spoken != owed.text) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier,
        padding = PaddingValues(16.dp),
    ) {
        SummaryFigure(label, owed.text, listOfNotNull(count, missing))
    }
}

/** The hint under a client: how long ago the oldest unpaid service was, and when; or that nothing is open. */
@Composable
internal fun unpaidHint(client: Contact, today: LocalDate): String {
    val date = client.oldestOpenServiceDate ?: return stringResource(R.string.client_no_open)
    val days = daysAgo(date, today) ?: return stringResource(R.string.client_oldest_unpaid, formatDay(date, today))
    val ago = if (days == 0L) stringResource(R.string.client_today) else stringResource(R.string.client_days_ago, days.toInt())
    return stringResource(R.string.client_unpaid_since, ago, formatDay(date, today))
}

/** A client: their initials, the name with how long the oldest unpaid service has waited, and what they owe. */
@Composable
internal fun ClientRow(client: Contact, today: LocalDate, onClick: () -> Unit) {
    val name = if (client.archivedAt != null) stringResource(R.string.client_archived, client.name) else client.name
    val hint = unpaidHint(client, today)
    val owed = balances(client)
    val owing = client.openBalances.isNotEmpty()
    ListRow(
        title = name,
        subtitle = hint,
        leading = { Avatar(client.name) },
        trailing = if (owing) {
            {
                Column(horizontalAlignment = Alignment.End) {
                    owed.lines.forEach { Text(it, style = MaterialTheme.typography.titleMedium.tabular(), maxLines = 1, softWrap = false) }
                }
            }
        } else {
            null
        },
        onClick = onClick,
        described = if (LocalPrivacy.current) listOf(name, owed.spoken, hint).joinToString(", ") else null,
    )
}

/** What a client owes as shown and as read aloud: each currency's balance, then its value at today's rates. */
internal class OwedText(val lines: List<String>, val note: String?, val spoken: String)

/** What a client owes: each currency's balance, then (with a foreign currency) its value in dollars at today's rates. */
@Composable
internal fun balances(client: Contact): OwedText {
    val none = client.openBalances.isEmpty()
    val amounts = if (none) listOf(money(0, BaseCurrency)) else client.openBalances.map { money(it.amount, it.currency) }
    val foreign = client.openBalances.any { it.currency != BaseCurrency }
    val total = money(client.openBalance.amount, client.openBalance.currency)
    val note = if (!foreign) null else if (client.unconvertedCurrencies.isNotEmpty()) {
        stringResource(R.string.client_balance_note_missing, total.text, client.unconvertedCurrencies.joinToString(", "))
    } else {
        stringResource(R.string.client_balance_note, total.text)
    }
    val spokenNote = if (!foreign) null else if (client.unconvertedCurrencies.isNotEmpty()) {
        stringResource(R.string.client_balance_note_missing, total.spoken, client.unconvertedCurrencies.joinToString(", "))
    } else {
        stringResource(R.string.client_balance_note, total.spoken)
    }
    return OwedText(amounts.map { it.text }, note, (amounts.map { it.spoken } + listOfNotNull(spokenNote)).joinToString(", "))
}

@Composable
internal fun Balances(owed: OwedText) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        owed.lines.forEach { Text(it, style = MaterialTheme.typography.displaySmall.tabular(), maxLines = 1, softWrap = false) }
        owed.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Which of a client's two lists shows under the unpaid services. */
enum class ClientTab { Paid, History }

/** What one client's screen shows and does, as plain data. */
class ClientActions(
    val onBack: () -> Unit,
    val onTab: (ClientTab) -> Unit,
    val onMoreServices: () -> Unit,
    val onMoreHistory: () -> Unit,
    val onTogglePayments: (String) -> Unit,
    val onRetryClient: () -> Unit,
    val onRetryServices: () -> Unit,
    val onRetryHistory: () -> Unit,
    val onRetryPayments: (String) -> Unit,
    /** Opens the Record payment sheet for an unpaid service (ADR 0050); the default does nothing, for screens that only look. */
    val onRecordPayment: (Service) -> Unit = {},
    /** Opens the Record payment sheet for the client (ADR 0050, slice 4c); the button shows only when this is set and while they owe. */
    val onRecordReceipt: (() -> Unit)? = null,
    /** Opens the Log service sheet for the client (ADR 0050, slice 5); the buttons show only when this is set and the client is not archived. */
    val onLogService: (() -> Unit)? = null,
    /** Edit and delete a service (ADR 0050, slice 5b), offered in an opened service; the default does nothing, for screens that only look. */
    val onEditService: ((Service) -> Unit)? = null,
    val onDeleteService: ((Service) -> Unit)? = null,
    /** Duplicate service, offered in an opened service of a client who is not archived (ADR 0058, part 4). */
    val onDuplicateService: ((Service) -> Unit)? = null,
    /** Duplicate payment or receipt, offered on the payment rows that can be copied (ADR 0058, part 4): the service, then the saved payment. */
    val onDuplicatePayment: ((Service, ServicePayment) -> Unit)? = null,
    /** Opens the client's actions sheet (Edit, Archive or Unarchive, Delete); the top bar's more button shows only when this is set. */
    val onMenu: ((Contact) -> Unit)? = null,
)

/** A client can be paid when they owe something in some currency (the base total can read zero while a currency has no rate). */
fun canRecordReceipt(client: Contact): Boolean = client.openBalances.any { it.amount > 0 }

/**
 * One client (ADR 0046): a top bar with their name and an actions button, a balance card (what they owe, what is overdue, how
 * to reach them), the unpaid services pinned with Overdue marked, then Paid and History as a segmented control
 * (history is batched). An open unpaid service can record a payment (ADR 0050); logging services stays on the web.
 */
@Composable
internal fun ClientContent(
    client: Online<Contact>,
    services: Online<Paged<Service>>,
    history: Online<Paged<HistoryEvent>>,
    payments: Map<String, Online<List<ServicePayment>>>,
    today: String,
    tab: ClientTab,
    actions: ClientActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        val name = (client as? Online.Ready)?.value?.let { if (it.archivedAt != null) stringResource(R.string.client_archived, it.name) else it.name }
        TopBar(
            name ?: stringResource(R.string.clients_title),
            onBack = actions.onBack,
            action = (client as? Online.Ready)?.value?.let { loaded ->
                actions.onMenu?.let { menu ->
                    {
                        val label = stringResource(R.string.client_menu_open)
                        IconButton(onClick = { menu(loaded) }, modifier = Modifier.size(TouchTarget).semantics { contentDescription = label }) {
                            Icon(painterResource(R.drawable.ic_more), contentDescription = null, tint = LocalPalette.current.accent)
                        }
                    }
                }
            },
        )
        // An archived client takes no new service (as on the web).
        val logService = actions.onLogService?.takeIf { (client as? Online.Ready)?.value?.archivedAt == null }
        val clientOwes = (client as? Online.Ready)?.value?.let(::canRecordReceipt) == true
        val duplicateService = actions.onDuplicateService?.takeIf { (client as? Online.Ready)?.value?.let { it.archivedAt == null } == true }
        LazyColumn(contentPadding = PaddingValues(top = CardGap, bottom = ListBottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            val loadedServices = (services as? Online.Ready)?.value?.items.orEmpty()
            when (client) {
                Online.Loading -> item { LoadingNote(stringResource(R.string.client_loading)) }
                Online.Offline -> item { RetryNote(stringResource(R.string.clients_offline), actions.onRetryClient) }
                Online.Failed -> item { RetryNote(stringResource(R.string.client_failed), actions.onRetryClient) }
                is Online.Ready -> item { BalanceCard(client.value, overdueSummary(loadedServices, today), LocalDate.parse(today), actions.onRecordReceipt?.takeIf { canRecordReceipt(client.value) }, logService) }
            }
            val split = splitServices(loadedServices, today)
            val servicesState = services as? Online.Ready
            if (split.unpaid.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel(stringResource(R.string.client_unpaid_heading, countLabel(split.unpaid.size, servicesState?.value?.hasMore == true)))
                        GroupedListCard { split.unpaid.forEach { service -> row { ServiceRowOf(service, today, payments[service.id], actions, clientOwes, duplicateService) } } }
                    }
                }
            }
            item {
                val paidCount = servicesState?.let { countLabel(split.paid.size, it.value.hasMore) }
                val eventCount = (history as? Online.Ready)?.value?.let { countLabel(it.items.size, it.hasMore) }
                SegmentedControl(
                    listOf(
                        paidCount?.let { stringResource(R.string.client_tab_paid, it) } ?: stringResource(R.string.service_paid),
                        eventCount?.let { stringResource(R.string.client_tab_history, it) } ?: stringResource(R.string.history_title),
                    ),
                    tab.ordinal,
                    { actions.onTab(ClientTab.entries[it]) },
                    Modifier.padding(horizontal = ScreenMargin),
                )
            }
            when (tab) {
                ClientTab.Paid -> paidItems(services, split.paid, payments, today, actions, logService, clientOwes, duplicateService)
                ClientTab.History -> historyItems(history, actions)
            }
        }
    }
}

/** One service of the client's screen with everything the screen can do to it. */
@Composable
private fun ServiceRowOf(service: Service, today: String, payments: Online<List<ServicePayment>>?, actions: ClientActions, clientOwes: Boolean, duplicateService: ((Service) -> Unit)?) {
    ServiceRow(
        service,
        today,
        payments,
        { actions.onTogglePayments(service.id) },
        { actions.onRetryPayments(service.id) },
        { actions.onRecordPayment(service) },
        actions.onEditService?.let { edit -> { edit(service) } },
        actions.onDeleteService?.let { delete -> { delete(service) } },
        duplicateService?.let { duplicate -> { duplicate(service) } },
        actions.onDuplicatePayment?.let { duplicate -> { payment: ServicePayment -> duplicate(service, payment) } },
        clientOwes,
    )
}

private fun LazyListScope.paidItems(
    services: Online<Paged<Service>>,
    paid: List<Service>,
    payments: Map<String, Online<List<ServicePayment>>>,
    today: String,
    actions: ClientActions,
    logService: (() -> Unit)?,
    clientOwes: Boolean,
    duplicateService: ((Service) -> Unit)?,
) {
    when (services) {
        Online.Loading -> item { LoadingNote(stringResource(R.string.services_loading)) }
        Online.Offline -> item { RetryNote(stringResource(R.string.clients_offline), actions.onRetryServices) }
        Online.Failed -> item { RetryNote(stringResource(R.string.services_failed), actions.onRetryServices) }
        is Online.Ready -> {
            val everything = services.value.items
            if (everything.isEmpty()) item { EmptyState(stringResource(R.string.services_empty), logService?.let { stringResource(R.string.client_log_service) to it }) }
            if (paid.isNotEmpty()) {
                item { GroupedListCard { paid.forEach { service -> row { ServiceRowOf(service, today, payments[service.id], actions, clientOwes, duplicateService) } } } }
            }
            if (services.value.hasMore) {
                item { LoadMore(stringResource(R.string.load_more_services), services.value.loadingMore, services.value.moreFailed, actions.onMoreServices) }
            }
        }
    }
}

private fun LazyListScope.historyItems(history: Online<Paged<HistoryEvent>>, actions: ClientActions) {
    when (history) {
        Online.Loading -> item { LoadingNote(stringResource(R.string.history_loading)) }
        Online.Offline -> item { RetryNote(stringResource(R.string.clients_offline), actions.onRetryHistory) }
        Online.Failed -> item { RetryNote(stringResource(R.string.history_failed), actions.onRetryHistory) }
        is Online.Ready -> {
            val lines = batchHistory(history.value.items)
            if (lines.isNotEmpty()) item { GroupedListCard { lines.forEach { line -> row { HistoryLineRow(line) } } } }
            if (history.value.hasMore) {
                item { LoadMore(stringResource(R.string.load_more_history), history.value.loadingMore, history.value.moreFailed, actions.onMoreHistory) }
            }
        }
    }
}

/**
 * What they owe (a figure per currency, with its value at today's rates when there is a foreign one), a red line
 * when a service is overdue (how many, and the earliest due date), and how to reach them.
 */
@Composable
private fun BalanceCard(client: Contact, overdue: Pair<Int, String>?, today: LocalDate, onRecordReceipt: (() -> Unit)? = null, onLogService: (() -> Unit)? = null) {
    val owed = balances(client)
    val label = stringResource(R.string.client_open_balance)
    val overdueLine = overdue?.let { (count, due) -> pluralStringResource(R.plurals.client_overdue_line, count, count, formatDay(due, today)) }
    val contact = listOfNotNull(client.phone, client.email, client.note)
    LedgerCard(padding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = if (LocalPrivacy.current) Modifier.clearAndSetSemantics { contentDescription = "$label ${owed.spoken}" } else Modifier,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Balances(owed)
            }
            if (overdueLine != null) Text(overdueLine, style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.danger)
            contact.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            // Record payment is the screen's one filled button (the prototype's `receive`); each unpaid service keeps its own
            // outlined one, and Log service is outlined beside it (also for a client who owes nothing).
            if (onRecordReceipt != null || onLogService != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    if (onRecordReceipt != null) PrimaryButton(stringResource(R.string.client_record_payment), onRecordReceipt, Modifier.weight(1f))
                    if (onLogService != null) SecondaryButton(stringResource(R.string.client_log_service), onLogService, Modifier.weight(1f))
                }
            }
        }
    }
}

/** The date of a service as a hint shows it: the day (with its year when it is not this year), and the time when it has one. */
internal fun whenOf(service: Service, clock: DayClock): String =
    formatDay(service.serviceDate, clock.today) + (service.serviceTime?.let { " · ${formatClock(it, clock.is24Hour)}" } ?: "")
