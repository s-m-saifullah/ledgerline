package app.ledgerline.android.ui.home

import app.ledgerline.android.mirror.EntryFilters
import app.ledgerline.android.mirror.MirrorDatabase
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.settings.FilterKeep
import app.ledgerline.android.settings.KeepMode
import app.ledgerline.android.settings.KeepUnit
import app.ledgerline.android.settings.SavedFilters
import app.ledgerline.android.testing.FakeFilterStore
import app.ledgerline.android.testing.FakePhoneSettings
import kotlinx.coroutines.test.TestCoroutineScheduler
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.memoryDatabase
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.session.ClientsProvider
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.session.SessionState
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.HoldableSource
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeServerAddressStore
import app.ledgerline.android.testing.FakeTokenProtector
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.api.SessionToken
import app.ledgerline.api.SyncCategory
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Transactions is narrowed to lives in the view model, so a tab switch keeps it and a sign-out clears it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EntryFiltersViewModelTest {
    private lateinit var database: MirrorDatabase
    private lateinit var session: SessionManager
    private lateinit var viewModel: SignedInViewModel
    private lateinit var outbox: app.ledgerline.android.outbox.OutboxStore
    private val ledger = "ledger-a"
    private val scheduler = TestCoroutineScheduler()
    private val settings = FakePhoneSettings()
    private val store = FakeFilterStore()
    private val clock = FakeWallClock()

    /** A view model as the app builds it; a second one is the app opened again. */
    private fun newViewModel(): SignedInViewModel {
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(ledger)
        val runner = SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, session)
        val sync = SyncCoordinator(session, runner, engine, FakeScheduler(), choice, FakeClock())
        return SignedInViewModel(
            FakeServerAddressStore(null),
            ClientsProvider(session),
            session,
            sync,
            LedgerView(database.reads(), database.dao(), database.outbox()),
            outbox,
            database.reads(),
            settings,
            store,
            app.ledgerline.android.testing.FakePaymentChoicesStore(),
            clock,
        )
    }

    private fun category(n: Int, name: String, kind: String = "expense", archived: Boolean = false) =
        SyncCategory(id(n), Stamp, Stamp, null, 1, null, name, kind, null, null, n.toLong(), if (archived) Stamp else null)

    @Before
    fun open() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        database = memoryDatabase()
        outbox = outboxFor(database)
        session = SessionManager(FakeTokenProtector(), FakeClock())
        session.signedIn(SessionToken("tok"))
        session.skipProtect()
        viewModel = newViewModel()
        // 150 entries: "Bakery 1" to "Bakery 149" and one "Cinema", newest first by date.
        val entries = (1..149).map { entry(10 + it, payee = "Bakery $it").copy(date = "2026-09-%02d".format(1 + it % 28)) } +
            entry(500, payee = "Cinema").copy(date = "2026-10-20", status = "pending")
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(account(1, name = "Checking"), account(2, name = "Old").copy(archivedAt = Stamp)),
                tags = listOf(tag(20, name = "work"), tag(21, name = "Archived tag").copy(archivedAt = Stamp)),
                transactions = entries,
            ).copy(
                categories = listOf(category(31, "Salary", "income"), category(30, "Food"), category(32, "Old food", archived = true)),
            ).toRows(ledger),
            "c",
            Stamp,
        )
    }

    @After
    fun close() {
        // Its background reads must stop before the database closes, or they fail inside whichever test runs next.
        viewModel.viewModelScope.cancel()
        database.close()
        Dispatchers.resetMain()
    }

    private suspend fun shown(): List<String?> =
        withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready } as Mirrored.Ready).items.map { it.line.payee } }

    @Test
    fun itStartsUnfilteredAndAFilterNarrowsTheListUntilCleared() = runBlocking {
        assertEquals(EntryFilters(), viewModel.filters.value)
        assertEquals(100, shown().size)
        viewModel.setFilters(EntryFilters(text = "cinema"))
        scheduler.advanceTimeBy(300)
        assertEquals(listOf("Cinema"), withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.size == 1 } as Mirrored.Ready).items.map { it.line.payee } })
        viewModel.clearFilters()
        assertEquals(EntryFilters(), viewModel.filters.value)
        assertEquals(100, withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.size == 100 } as Mirrored.Ready).items.size })
    }

    @Test
    fun changingTheFiltersStartsTheListAgainFromItsFirstPage() = runBlocking {
        assertEquals(100, shown().size)
        viewModel.showMoreEntries()
        assertEquals(150, withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.size == 150 } as Mirrored.Ready).items.size })
        viewModel.setFilters(EntryFilters(status = "pending"))
        viewModel.clearFilters()
        assertEquals(100, withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.size == 100 } as Mirrored.Ready).items.size })
        assertTrue(viewModel.canShowMore.first { it })
    }

    @Test
    fun anEndDateBeforeTheStartShowsNoEntriesUntilItIsCorrected() = runBlocking {
        viewModel.setFilters(EntryFilters(from = "2026-10-31", to = "2026-10-01"))
        assertEquals(emptyList<String?>(), withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.isEmpty() } as Mirrored.Ready).items.map { it.line.payee } })
        viewModel.setFilters(EntryFilters(from = "2026-10-01", to = "2026-10-31"))
        assertEquals(listOf("Cinema"), withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.size == 1 } as Mirrored.Ready).items.map { it.line.payee } })
    }

    @Test
    fun aMaximumBelowTheMinimumShowsNoEntriesUntilItIsCorrected() = runBlocking {
        // A typed amount waits for the pause: the list is being watched, and the test's clock is moved past it.
        val job = CoroutineScope(Dispatchers.Unconfined).launch { viewModel.entries.collect {} }
        viewModel.setFilters(EntryFilters(minAmount = "9", maxAmount = "8"))
        scheduler.advanceTimeBy(300)
        withTimeout(5_000) { viewModel.entries.first { it is Mirrored.Ready && it.items.isEmpty() } }
        viewModel.setFilters(EntryFilters(minAmount = "8", maxAmount = "900000"))
        scheduler.advanceTimeBy(300)
        withTimeout(5_000) { viewModel.entries.first { it is Mirrored.Ready && it.items.isNotEmpty() } }
        job.cancel()
    }

    @Test
    fun theFiltersOfferEveryAccountCategoryAndTagWithArchivedOnesMarked() = runBlocking {
        val options = withTimeout(5_000) { viewModel.filterOptions.first { it.accounts.isNotEmpty() && it.categories.isNotEmpty() && it.tags.isNotEmpty() } }
        assertEquals(listOf(Choice(id(1), "Checking", "USD"), Choice(id(2), "Old", "USD", archived = true)), options.accounts)
        // Expense categories first, then income, an archived one marked rather than hidden.
        assertEquals(listOf("Food", "Old food", "Salary"), options.categories.map { it.label })
        assertEquals(listOf(false, true, false), options.categories.map { it.archived })
        assertEquals(listOf(Choice(id(21), "Archived tag", archived = true), Choice(id(20), "work")), options.tags)
    }

    @Test
    fun signingOutClearsTheFilters() = runBlocking {
        viewModel.setFilters(EntryFilters(text = "x", status = "pending"))
        viewModel.signOut()
        withTimeout(5_000) { session.state.first { it == SessionState.SignedOut } }
        assertFalse(viewModel.filters.value.applied)
    }

    private val pending = EntryFilters(status = "pending")

    private fun keepFor(amount: Int, unit: KeepUnit) = FilterKeep(KeepMode.ForAWhile, amount, unit)

    @Test
    fun byDefaultTheFiltersStayUntilTheAppClosesAndNothingIsSaved() = runBlocking {
        assertEquals(KeepMode.UntilAppCloses, settings.filterKeep.value.mode)
        viewModel.setFilters(pending)
        viewModel.leftTransactions()
        clock.now = clock.now.plusSeconds(10 * 86_400)
        viewModel.expireFilters()
        assertEquals(pending, viewModel.filters.value)
        assertEquals(null, store.saved)
    }

    @Test
    fun untilILeaveClearsTheFiltersWhenTransactionsIsLeftAndOnlyThen() = runBlocking {
        settings.setFilterKeep(FilterKeep(KeepMode.UntilLeave))
        viewModel.setFilters(pending)
        assertEquals(pending, viewModel.filters.value)
        viewModel.leftTransactions()
        assertFalse(viewModel.filters.value.applied)
        assertEquals(null, store.saved)
    }

    @Test
    fun aChosenTimeSavesTheFiltersOnThePhoneAndClearingThemForgetsThem() = runBlocking {
        settings.setFilterKeep(keepFor(1, KeepUnit.Hours))
        viewModel.setFilters(pending)
        assertEquals(SavedFilters(pending, clock.now.toEpochMilli()), store.saved)
        viewModel.clearFilters()
        assertEquals(null, store.saved)
    }

    @Test
    fun aChosenTimeRunsFromTheLastChangeAndThenTheFiltersClear() = runBlocking {
        settings.setFilterKeep(keepFor(30, KeepUnit.Minutes))
        viewModel.setFilters(pending)
        clock.now = clock.now.plusSeconds(29 * 60)
        viewModel.expireFilters()
        assertEquals(pending, viewModel.filters.value)
        // A change restarts the time.
        viewModel.setFilters(pending.copy(text = "x"))
        clock.now = clock.now.plusSeconds(29 * 60)
        viewModel.expireFilters()
        assertTrue(viewModel.filters.value.applied)
        clock.now = clock.now.plusSeconds(60)
        viewModel.expireFilters()
        assertFalse(viewModel.filters.value.applied)
        assertEquals(null, store.saved)
    }

    @Test
    fun theTimeAlsoRunsOutByItselfWhileTheAppIsOpen() = runBlocking {
        settings.setFilterKeep(keepFor(2, KeepUnit.Minutes))
        viewModel.setFilters(pending)
        clock.now = clock.now.plusSeconds(120)
        scheduler.advanceTimeBy(120_000)
        scheduler.runCurrent()
        assertFalse(viewModel.filters.value.applied)
    }

    @Test
    fun filtersKeptForATimeComeBackWhenTheAppOpensAgainUnlessTheTimeIsUp() = runBlocking {
        settings.setFilterKeep(keepFor(1, KeepUnit.Days))
        viewModel.setFilters(pending.copy(text = "cafe"))
        viewModel.viewModelScope.cancel()
        // The app is opened again an hour later: the filters are back.
        clock.now = clock.now.plusSeconds(3600)
        val reopened = newViewModel()
        assertEquals(pending.copy(text = "cafe"), reopened.filters.value)
        reopened.viewModelScope.cancel()
        // And two days later they are gone, along with what was saved.
        clock.now = clock.now.plusSeconds(2 * 86_400)
        val later = newViewModel()
        assertFalse(later.filters.value.applied)
        assertEquals(null, store.saved)
        later.viewModelScope.cancel()
    }

    @Test
    fun savedFiltersAreIgnoredWhenTheSettingIsNoLongerATime() = runBlocking {
        store.saved = SavedFilters(pending, clock.now.toEpochMilli())
        settings.setFilterKeep(FilterKeep(KeepMode.UntilAppCloses))
        val reopened = newViewModel()
        assertFalse(reopened.filters.value.applied)
        assertEquals(null, store.saved)
        reopened.viewModelScope.cancel()
    }

    @Test
    fun changingTheSettingStartsTheTimeNowOrForgetsTheSavedFilters() = runBlocking {
        viewModel.setFilters(pending)
        assertEquals(null, store.saved)
        clock.now = clock.now.plusSeconds(500)
        settings.setFilterKeep(keepFor(1, KeepUnit.Hours))
        // The filters already on screen are kept from now on.
        assertEquals(SavedFilters(pending, clock.now.toEpochMilli()), store.saved)
        settings.setFilterKeep(FilterKeep(KeepMode.UntilAppCloses, 1, KeepUnit.Hours))
        assertEquals(null, store.saved)
    }

    @Test
    fun signingOutForgetsWhatWasSaved() = runBlocking {
        settings.setFilterKeep(keepFor(1, KeepUnit.Days))
        viewModel.setFilters(pending)
        viewModel.signOut()
        withTimeout(5_000) { session.state.first { it == SessionState.SignedOut } }
        assertEquals(null, store.saved)
    }

    // Typing waits for a pause before the list is read (WP-19a): a read per character walked the whole ledger each time.
    private suspend fun readyWith(count: Int) = withTimeout(5_000) { (viewModel.entries.first { it is Mirrored.Ready && it.items.size == count } as Mirrored.Ready).items.map { it.line.payee } }

    private fun CoroutineScope.watching() = launch(Dispatchers.Unconfined) { viewModel.entries.collect { } }

    @Test
    fun theBoxShowsEachLetterAtOnceButTheListWaitsForAPause() = runBlocking {
        val watcher = watching()
        assertEquals(100, shown().size)
        "Cin".fold("") { typed, c -> (typed + c).also { viewModel.setFilters(EntryFilters(text = it)) } }
        assertEquals("the box has what was typed", "Cin", viewModel.filters.value.text)
        // Real time passes, the app's clock does not: nothing is read for a text still being typed.
        Thread.sleep(400)
        assertEquals(100, (viewModel.entries.value as Mirrored.Ready).items.size)
        scheduler.advanceTimeBy(SearchPauseMillis - 1)
        Thread.sleep(200)
        assertEquals(100, (viewModel.entries.value as Mirrored.Ready).items.size)
        scheduler.advanceTimeBy(2)
        assertEquals(listOf("Cinema"), readyWith(1))
        watcher.cancel()
    }

    @Test
    fun aLetterTypedBeforeThePauseEndsRestartsIt() = runBlocking {
        val watcher = watching()
        assertEquals(100, shown().size)
        viewModel.setFilters(EntryFilters(text = "Cin"))
        scheduler.advanceTimeBy(SearchPauseMillis - 50)
        viewModel.setFilters(EntryFilters(text = "Cine"))
        scheduler.advanceTimeBy(SearchPauseMillis - 50)
        Thread.sleep(300)
        assertEquals("the first pause was cancelled by the next letter", 100, (viewModel.entries.value as Mirrored.Ready).items.size)
        scheduler.advanceTimeBy(100)
        assertEquals(listOf("Cinema"), readyWith(1))
        watcher.cancel()
    }

    @Test
    fun aChipOrAnyOtherFilterAppliesAtOnceWithoutAPause() = runBlocking {
        val watcher = watching()
        assertEquals(100, shown().size)
        viewModel.setFilters(EntryFilters(status = "pending"))
        assertEquals(listOf("Cinema"), readyWith(1))
        watcher.cancel()
    }

    @Test
    fun clearingTheSearchAppliesAtOnce() = runBlocking {
        val watcher = watching()
        viewModel.setFilters(EntryFilters(text = "Cinema"))
        scheduler.advanceTimeBy(SearchPauseMillis + 1)
        assertEquals(listOf("Cinema"), readyWith(1))
        viewModel.setFilters(EntryFilters())
        assertEquals(100, readyWith(100).size)
        watcher.cancel()
    }

    @Test
    fun aFilterChangedWhileASearchWaitsIsNotHeldBackByIt() = runBlocking {
        val watcher = watching()
        assertEquals(100, shown().size)
        viewModel.setFilters(EntryFilters(text = "Cin"))
        // The owner taps the Pending chip before the pause ends: that applies at once, with the text typed so far.
        viewModel.setFilters(EntryFilters(text = "Cin", status = "pending"))
        assertEquals(listOf("Cinema"), readyWith(1))
        watcher.cancel()
    }

    @Test
    fun keptFiltersWithATextApplyAtOnceWhenTheAppOpensAgain() = runBlocking {
        settings.setFilterKeep(keepFor(1, KeepUnit.Days))
        viewModel.setFilters(EntryFilters(text = "Cinema"))
        viewModel.viewModelScope.cancel()
        val reopened = newViewModel()
        val watcher = launch(Dispatchers.Unconfined) { reopened.entries.collect { } }
        // No pause is advanced: what was typed before is not typed again.
        val items = withTimeout(5_000) { (reopened.entries.first { it is Mirrored.Ready && it.items.size == 1 } as Mirrored.Ready).items.map { it.line.payee } }
        assertEquals(listOf("Cinema"), items)
        watcher.cancel()
        reopened.viewModelScope.cancel()
    }

    // The total of the filtered list (the web's Total card): read only while the card is on, open and a filter is applied.
    private val everything = EntryFilters(accountId = id(1))

    /** Collects the totals in the background, as the screen does. */
    private fun CoroutineScope.collectTotals() = launch { viewModel.totals.collect {} }

    /** True when no total shows up in half a second: a read is asynchronous, so a bare `null` right away proves nothing. */
    private suspend fun noTotalComes() = kotlinx.coroutines.withTimeoutOrNull(500) { viewModel.totals.first { it != null } } == null

    @Test
    fun theTotalCardIsOnAndShutByDefaultAndItsChoicesLiveInTheSettings() = runBlocking {
        assertTrue(viewModel.showTotal.value)
        assertFalse(viewModel.totalOpen.value)
        viewModel.setTotalOpen(true)
        assertTrue(settings.totalOpen.value)
        assertTrue(viewModel.totalOpen.value)
    }

    @Test
    fun aShutCardReadsNothing() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setFilters(everything)
        assertTrue(noTotalComes())
        job.cancel()
    }

    @Test
    fun anOpenCardAddsUpEveryEntryTheFiltersFindNotOnlyTheFirstPage() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        viewModel.setFilters(everything)
        val total = withTimeout(5_000) { viewModel.totals.first { it != null } }!!.single()
        // 150 entries of 10.00 each, the list shows 100 of them.
        assertEquals(150, total.count)
        assertEquals(150_000L, total.net)
        viewModel.setFilters(pending)
        val pendingTotal = withTimeout(5_000) { viewModel.totals.first { it?.singleOrNull()?.count == 1 } }!!.single()
        assertEquals(1_000L, pendingTotal.moneyIn)
        job.cancel()
    }

    @Test
    fun withoutAFilterThereIsNothingToAddUp() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        assertTrue(noTotalComes())
        viewModel.setFilters(everything)
        withTimeout(5_000) { viewModel.totals.first { it != null } }
        viewModel.clearFilters()
        withTimeout(5_000) { viewModel.totals.first { it == null } }
        job.cancel()
    }

    @Test
    fun turningTheSettingOffReadsNothingEvenWithAFilterAndTheCardOpen() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        viewModel.setFilters(everything)
        withTimeout(5_000) { viewModel.totals.first { it != null } }
        settings.setShowTotal(false)
        withTimeout(5_000) { viewModel.totals.first { it == null } }
        job.cancel()
    }

    @Test
    fun theTotalWaitsForTheTypingToPauseLikeTheList() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        viewModel.setFilters(everything)
        withTimeout(5_000) { viewModel.totals.first { it?.singleOrNull()?.count == 150 } }
        viewModel.setFilters(everything.copy(text = "cinema"))
        // A letter typed reads nothing: the pause has not come (the clock is the test's own).
        assertEquals(null, kotlinx.coroutines.withTimeoutOrNull(500) { viewModel.totals.first { it?.singleOrNull()?.count == 1 } })
        scheduler.advanceTimeBy(300)
        withTimeout(5_000) { viewModel.totals.first { it?.singleOrNull()?.count == 1 } }
        job.cancel()
    }

    @Test
    fun anAmountBeingTypedWaitsForAPauseAsTheSearchDoes() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        viewModel.setFilters(everything)
        withTimeout(5_000) { viewModel.totals.first { it?.singleOrNull()?.count == 150 } }
        viewModel.setFilters(everything.copy(minAmount = "900000"))
        assertEquals(null, kotlinx.coroutines.withTimeoutOrNull(500) { viewModel.totals.first { it?.isEmpty() == true } })
        scheduler.advanceTimeBy(300)
        withTimeout(5_000) { viewModel.totals.first { it?.isEmpty() == true } }
        job.cancel()
    }

    @Test
    fun aMaximumBelowTheMinimumHasNoTotal() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        viewModel.setFilters(EntryFilters(minAmount = "9", maxAmount = "8"))
        assertTrue(noTotalComes())
        job.cancel()
    }

    @Test
    fun anEndDateBeforeTheStartHasNoTotal() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).collectTotals()
        viewModel.setTotalOpen(true)
        viewModel.setFilters(EntryFilters(from = "2026-10-31", to = "2026-10-01"))
        assertTrue(noTotalComes())
        job.cancel()
    }

    @Test
    fun theCardCarriesTheSettingsAndItsRowShutsAndOpensIt() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).launch { viewModel.totalCard.collect {} }
        val shut = withTimeout(5_000) { viewModel.totalCard.first { it.on && !it.open } }
        shut.onToggle()
        assertTrue(settings.totalOpen.value)
        val open = withTimeout(5_000) { viewModel.totalCard.first { it.open } }
        open.onToggle()
        assertFalse(settings.totalOpen.value)
        settings.setShowTotal(false)
        assertFalse(withTimeout(5_000) { viewModel.totalCard.first { !it.on } }.on)
        job.cancel()
    }

    @Test
    fun theCardCarriesTheFiguresOnceOpenWithAFilter() = runBlocking {
        val job = CoroutineScope(Dispatchers.Unconfined).launch { viewModel.totalCard.collect {} }
        viewModel.setTotalOpen(true)
        viewModel.setFilters(pending)
        val card = withTimeout(5_000) { viewModel.totalCard.first { it.totals?.singleOrNull()?.count == 1 } }
        assertTrue(card.open)
        assertEquals(1_000L, card.totals!!.single().moneyIn)
        job.cancel()
    }

    @Test
    fun theDateFilterModeIsTheSettingsAndCountsBackFromTodayByDefault() = runBlocking {
        assertTrue(viewModel.rollingRanges.value)
        settings.setRollingRanges(false)
        assertFalse(viewModel.rollingRanges.value)
    }
}
