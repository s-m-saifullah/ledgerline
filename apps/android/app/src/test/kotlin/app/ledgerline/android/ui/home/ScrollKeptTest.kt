package app.ledgerline.android.ui.home

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import app.ledgerline.android.R
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.BudgetWrites
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.outbox.rejected
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.session.ClientsProvider
import app.ledgerline.android.settings.FilterKeep
import app.ledgerline.android.settings.KeepMode
import app.ledgerline.android.settings.KeepUnit
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeFilterStore
import app.ledgerline.android.testing.FakePaymentChoicesStore
import app.ledgerline.android.testing.FakePhoneSettings
import app.ledgerline.android.testing.FakeServerAddressStore
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.android.ui.budgets.BudgetsViewModel
import app.ledgerline.android.ui.budgets.budgetLine
import app.ledgerline.android.ui.budgets.budgetMonth
import app.ledgerline.android.ui.editor.EntryValues
import app.ledgerline.android.ui.editor.entryCreateBody
import app.ledgerline.android.ui.editor.EditorViewModel
import app.ledgerline.android.ui.editor.FakeFormMemory
import app.ledgerline.android.ui.insights.InsightsViewModel
import app.ledgerline.android.ui.insights.insights
import app.ledgerline.android.ui.settings.SettingsViewModel
import app.ledgerline.android.ui.update.UpdateViewModel
import app.ledgerline.android.update.ApkInfo
import app.ledgerline.android.update.ApkReader
import app.ledgerline.android.update.InstalledApp
import app.ledgerline.android.update.Release
import app.ledgerline.android.update.ReleaseAnswer
import app.ledgerline.android.update.UpdateConfig
import app.ledgerline.android.update.UpdateFiles
import app.ledgerline.android.update.UpdateInstaller
import app.ledgerline.android.update.UpdateManager
import app.ledgerline.android.update.UpdateSource
import app.ledgerline.android.update.UpdateStore
import app.ledgerline.api.BudgetMonth
import app.ledgerline.api.CashFlowReport
import app.ledgerline.api.HomeSummary
import app.ledgerline.api.Money
import app.ledgerline.api.NetWorthReport
import app.ledgerline.api.SpendingCategory
import app.ledgerline.api.SpendingReport
import app.ledgerline.api.SyncResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.YearMonth

private const val Ledger = "ledger-a"
private const val Base = "/api/v1/ledgers/ledger-a"

/**
 * An activity Hilt's helper accepts without an app built by Hilt: the screens inside ask it for view models, and get the
 * ones the test put in the store. It answers the one question the helper asks first ("which view models are yours?") with
 * "none". That question is Hilt's own, not public, hence the proxy; an upgrade that changes it fails these tests.
 */
class StandInActivity : ComponentActivity(), GeneratedComponentManager<Any> {
    override fun generatedComponent(): Any {
        val asked = Class.forName("dagger.hilt.android.internal.lifecycle.HiltViewModelFactory\$ActivityCreatorEntryPoint")
        return Proxy.newProxyInstance(asked.classLoader, arrayOf(GeneratedComponent::class.java, asked)) { _, method, _ ->
            if (method.name == "getViewModelKeys") emptyMap<Class<*>, Boolean>() else null
        }
    }
}

private fun two(n: Int) = n.toString().padStart(2, '0')

/**
 * A list keeps its place: after what covered it closes, and after another tab. Over the real signed-in screen with its
 * real view models, the real mirror and a mock server, on a screen small enough that every list scrolls.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h500dp")
class ScrollKeptTest {
    /** The test manifest does not name the stand-in, so the phone is told about it first. */
    @get:Rule(order = 0)
    val registered = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, StandInActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<StandInActivity>()

    private val harness = OnlineHarness()

    /** The view models' own time, moved by hand: reading stops five seconds after a list leaves the screen. */
    private val time = TestCoroutineScheduler()
    private val store = ViewModelStore()
    private val owner = object : ViewModelStoreOwner {
        override val viewModelStore = store
    }
    private lateinit var outbox: OutboxStore
    private lateinit var app: SignedInViewModel
    private val clock = FakeWallClock(Instant.parse("2026-10-25T10:00:00Z"))

    @After
    fun close() {
        store.clear()
        harness.close()
    }

    /** The screen over [keep] as the filter setting. Entries are pending, so Home's pending note finds them all. */
    private fun show(keep: FilterKeep = FilterKeep(), refused: Int = 0, into: (@Composable () -> Unit) -> Unit = { compose.setContent(it) }) {
        harness.open()
        Dispatchers.setMain(UnconfinedTestDispatcher(time))
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(
                    accounts = (1..30).map { account(it, name = "Account ${two(it)}") },
                    categories = listOf(syncCategory(41, "Food")),
                    transactions = (1..28).map { entry(it, payee = "Shop ${two(it)}").copy(date = "2026-10-${two(it)}", status = "pending") },
                ).toRows(Ledger),
                "c0", Stamp,
            )
        }
        harness.pulled("2026-10-25T10:00:00.000Z")
        routes()
        val reads = harness.database.reads()
        outbox = outboxFor(harness.database)
        if (refused > 0) {
            runBlocking {
                repeat(refused) {
                    outbox.createEntry(Ledger, entryCreateBody(EntryValues("expense", id(1), id(41), "2026-10-22", -500, "USD", "Refused ${two(it + 1)}", null, emptyList())))
                }
                val batch = outbox.takeBatch(Ledger)
                outbox.settle(Ledger, batch, batch.map { rejected(it.id) })
            }
        }
        val view = LedgerView(reads, harness.database.dao(), harness.database.outbox())
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse = page()
        }
        val engine = SyncEngine(source, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        val reader = harness.reader()
        val writer = harness.writer()
        val phone = FakePhoneSettings(keep)
        app = SignedInViewModel(
            FakeServerAddressStore(null), ClientsProvider(harness.session), harness.session, sync, view, outbox, reads,
            phone, FakeFilterStore(), FakePaymentChoicesStore(), clock,
        )
        val home = HomeViewModel(reader, reads)
        val budgets = BudgetsViewModel(reader, reads, BudgetWrites(writer))
        val insightsModel = InsightsViewModel(reader, reads)
        val update = UpdateViewModel(updates(phone))
        val settings = SettingsViewModel(phone)
        // What the screens inside ask Hilt for by themselves, handed to them through the store.
        seed(EditorViewModel(reads, harness.database.dao(), view, outbox, sync, FakeFormMemory(), clock, CategoryWrites(writer, MirrorStore(harness.database)), TagWrites(writer, MirrorStore(harness.database)), RateReads(reader)), "editor")
        seed(settings)
        seed(update)
        into {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                SignedInScreen(app, home, budgets, insightsModel, update, settings)
            }
        }
    }

    private inline fun <reified T : ViewModel> seed(model: T, key: String? = null) {
        val provider = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <V : ViewModel> create(modelClass: Class<V>): V = model as V
            },
        )
        if (key == null) provider[T::class.java] else provider[key, T::class.java]
    }

    private fun routes() {
        val month = YearMonth.now().toString()
        val lines = (1..30).map { budgetLine("Budget ${two(it)}", 30_000, 1_000, month = month) }
        val report = insights(month)
        val spent = (1..30).map { SpendingCategory("c-$it", "Spent ${two(it)}", null, false, Money(1_000, "USD"), 333, emptyList()) }
        harness.route("$Base/home\\?.*") { harness.ok(HomeSummary.serializer(), homeSummary(month = month)) }
        harness.route("$Base/budgets\\?.*") { harness.ok(BudgetMonth.serializer(), budgetMonth(month, lines)) }
        harness.route("$Base/reports/spending.*") { harness.ok(SpendingReport.serializer(), report.spending.copy(categories = spent)) }
        harness.route("$Base/reports/cash-flow.*") { harness.ok(CashFlowReport.serializer(), report.cashFlow) }
        harness.route("$Base/reports/net-worth.*") { harness.ok(NetWorthReport.serializer(), report.netWorth) }
    }

    /** An update check that finds nothing newer, on a build that can check (so Settings has its button). */
    private fun updates(phone: FakePhoneSettings): UpdateManager {
        val source = object : UpdateSource {
            override suspend fun releases(etag: String?): ReleaseAnswer = ReleaseAnswer.NotModified
        }
        val files = object : UpdateFiles {
            override suspend fun hashText(release: Release) = ""

            override suspend fun apk(release: Release, onProgress: (Long) -> Unit) = File("none")

            override fun apkFile() = File("none")

            override fun deleteApk() = Unit
        }
        val reader = object : ApkReader {
            override fun read(file: File): ApkInfo? = null

            override fun ownSignerSha256(): String = "own"
        }
        val installer = object : UpdateInstaller {
            override fun canInstall() = true

            override fun openPermissionSettings() = Unit

            override suspend fun install(file: File) = Unit
        }
        val saved = object : UpdateStore {
            override val lastCheckMillis = 1L
            override val found: Release? = null
            override val etag: String? = null
            override val recent: List<Release>? = null
            override var dismissedCode = 0

            override fun recordCheck(at: Long, found: Release?, recent: List<Release>, etag: String?) = Unit
        }
        val config = UpdateConfig("o/r", "http://localhost:3103", "http://localhost:3103", "own", allowCleartext = true)
        return UpdateManager(config, source, files, reader, installer, saved, phone, { 2L }, InstalledApp(1, "0.0.1", "app.ledgerline.android"))
    }

    // ---- what the tests do ----

    private fun text(id: Int) = compose.activity.getString(id)

    /** A row's words: written on it, or what a screen reader says for it (entry rows speak theirs as one). */
    private fun says(words: String) = hasText(words, substring = true) or hasContentDescription(words, substring = true)

    private fun row(words: String) = compose.onNode(says(words))

    private fun waitFor(words: String) = compose.waitUntil(10_000) { compose.onAllNodes(says(words)).fetchSemanticsNodes().isNotEmpty() }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun tab(title: Int) {
        compose.onNode(hasText(text(title)) and isSelectable()).performClick()
        compose.waitForIdle()
    }

    private fun top(what: SemanticsMatcher): Dp = compose.onNode(what).getUnclippedBoundsInRoot().top

    private fun top(shown: String): Dp = top(says(shown))

    /** Scrolls the list to what [target] says, which was out of sight, and says where it came to rest. */
    private fun scrollDownTo(target: String, what: SemanticsMatcher = says(target)): Dp {
        compose.onNode(what).assertIsNotDisplayed()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(what)
        // Found is not always on screen yet: a row composed just past the edge is brought in.
        compose.onNode(what).performScrollTo()
        compose.waitForIdle()
        return top(what)
    }

    private fun stillAt(target: String, where: Dp, what: SemanticsMatcher = says(target)) {
        waitFor(target)
        compose.onNode(what).assertIsDisplayed()
        assertEquals(where.value, top(what).value, 1f)
    }

    private fun openAndCloseAdd() {
        compose.onNodeWithContentDescription(text(R.string.add)).performClick()
        waitFor(text(R.string.editor_title_new))
        back()
    }

    /** Long enough away that what a list shows is read again when it comes back. */
    private fun aLongWhile() {
        compose.runOnUiThread {
            time.advanceTimeBy(6_000)
            time.runCurrent()
        }
        compose.waitForIdle()
    }

    private fun asked(path: String) = harness.targets.count { it.startsWith("$Base/$path") }

    private fun onTransactions() {
        tab(R.string.entries_title)
        waitFor("Shop 28")
    }

    /** The phone's own accounts have been read: Home lists them and Insights sums them, apart from what is read online. */
    private fun accountsRead() {
        compose.waitUntil(10_000) { (app.accounts.value as? Mirrored.Ready)?.items?.isNotEmpty() == true }
        compose.waitForIdle()
    }

    /** The month's note about pending entries. Its words only: an account row's description also speaks of them. */
    private val pendingNote = hasText("counted yet", substring = true)

    /** Both of Home's reads have landed: the month (its pending note is near the top) and the accounts further down. */
    private fun onHome() {
        compose.waitUntil(10_000) { compose.onAllNodes(pendingNote).fetchSemanticsNodes().isNotEmpty() }
        accountsRead()
    }

    /** Opens Needs your attention from its banner, which is read apart from the rest of Home. */
    private fun openAttention() {
        waitFor("need your attention")
        compose.onNodeWithText("need your attention", substring = true).performClick()
        waitFor(text(R.string.attention_title))
    }

    // ---- what covers a list and goes again ----

    @Test
    fun transactionsKeepsItsPlaceThroughTheEditor() {
        show()
        onTransactions()
        val at = scrollDownTo("Shop 10")
        row("Shop 10").performClick()
        waitFor(text(R.string.editor_title_entry))
        back()
        stillAt("Shop 10", at)
    }

    @Test
    fun transactionsKeepsItsPlaceAfterALongWhileInTheEditor() {
        show()
        onTransactions()
        val at = scrollDownTo("Shop 10")
        row("Shop 10").performClick()
        waitFor(text(R.string.editor_title_entry))
        aLongWhile()
        back()
        stillAt("Shop 10", at)
    }

    @Test
    fun budgetsKeepsItsPlaceWhileItsMonthIsReadAgain() {
        show()
        tab(R.string.budgets_title)
        waitFor("Budget 01")
        val at = scrollDownTo("Budget 20")
        compose.onNodeWithContentDescription(text(R.string.add)).performClick()
        waitFor(text(R.string.editor_title_new))
        aLongWhile()
        assertEquals(1, asked("budgets"))
        back()
        compose.waitUntil(10_000) { asked("budgets") == 2 }
        compose.waitForIdle()
        stillAt("Budget 20", at)
    }

    @Test
    fun homeKeepsItsPlaceThroughAdd() {
        show()
        onHome()
        val at = scrollDownTo("Account 20")
        openAndCloseAdd()
        stillAt("Account 20", at)
    }

    @Test
    fun budgetsKeepsItsPlaceThroughAdd() {
        show()
        tab(R.string.budgets_title)
        waitFor("Budget 01")
        val at = scrollDownTo("Budget 20")
        openAndCloseAdd()
        stillAt("Budget 20", at)
    }

    @Test
    fun insightsKeepsItsPlaceThroughAdd() {
        show()
        tab(R.string.insights_title)
        waitFor("Spent 01")
        accountsRead()
        val at = scrollDownTo("Spent 20")
        openAndCloseAdd()
        stillAt("Spent 20", at)
    }

    @Test
    fun needsYourAttentionKeepsItsPlaceThroughTheEditorAndSoDoesTheListBehindIt() {
        show(refused = 12)
        onHome()
        openAttention()
        // A plain column, so its buttons are reached by scrolling to them.
        val edit = compose.onAllNodesWithText(text(R.string.attention_edit))[9]
        edit.assertIsNotDisplayed()
        edit.performScrollTo()
        val at = edit.getUnclippedBoundsInRoot().top
        edit.performClick()
        waitFor(text(R.string.editor_title_fix))
        back()
        waitFor(text(R.string.attention_title))
        edit.assertIsDisplayed()
        assertEquals(at.value, edit.getUnclippedBoundsInRoot().top.value, 1f)
    }

    @Test
    fun needsYourAttentionOpenedAgainStartsAtTheTop() {
        show(refused = 12)
        onHome()
        openAttention()
        compose.onAllNodesWithText(text(R.string.attention_edit))[9].performScrollTo()
        back()
        openAttention()
        compose.onAllNodesWithText(text(R.string.attention_edit))[0].assertIsDisplayed()
    }

    @Test
    fun moreKeepsItsPlaceThroughAScreenOpenedFromIt() {
        show()
        tab(R.string.more_title)
        waitFor(text(R.string.more_clients_title))
        val settings = text(R.string.more_settings_title)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(settings))
        compose.waitForIdle()
        val at = top(settings)
        compose.onNodeWithText(text(R.string.more_clients_title)).assertIsNotDisplayed()
        compose.onNodeWithText(settings).performClick()
        waitFor(text(R.string.theme_detail))
        back()
        stillAt(settings, at)
    }

    private fun onSettings() {
        // More comes back where it was left, so nothing of it is waited for: the tab is drawn once the tap has settled.
        tab(R.string.more_title)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text(R.string.more_settings_title)))
        compose.onNodeWithText(text(R.string.more_settings_title)).performClick()
        waitFor(text(R.string.theme_detail))
    }

    @Test
    fun settingsKeepsItsPlaceThroughTheUpdateScreenAndAnotherTabStartsItOver() {
        show()
        onSettings()
        // The button, not the switch whose words begin the same.
        val check = text(R.string.updates_check)
        val button = hasText(check) and hasClickAction()
        val at = scrollDownTo(check, button)
        compose.onNode(button).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.theme_detail)).fetchSemanticsNodes().isEmpty() }
        back()
        stillAt(check, at, button)
        // Left for good, then opened from More again: a screen opened again starts at the top.
        back()
        waitFor(text(R.string.more_title))
        onSettings()
        compose.onNodeWithText(text(R.string.theme_detail)).assertIsDisplayed()
    }

    // ---- other tabs ----

    private fun keptThroughAnotherTab(target: String, at: Dp, from: Int) {
        tab(if (from == R.string.home_title) R.string.budgets_title else R.string.home_title)
        tab(from)
        stillAt(target, at)
    }

    @Test
    fun transactionsKeepsItsPlaceThroughAnotherTab() {
        show()
        onTransactions()
        val at = scrollDownTo("Shop 10")
        keptThroughAnotherTab("Shop 10", at, R.string.entries_title)
    }

    @Test
    fun homeKeepsItsPlaceThroughAnotherTab() {
        show()
        onHome()
        val at = scrollDownTo("Account 20")
        keptThroughAnotherTab("Account 20", at, R.string.home_title)
    }

    @Test
    fun budgetsKeepsItsPlaceThroughAnotherTab() {
        show()
        tab(R.string.budgets_title)
        waitFor("Budget 01")
        val at = scrollDownTo("Budget 20")
        keptThroughAnotherTab("Budget 20", at, R.string.budgets_title)
    }

    @Test
    fun insightsKeepsItsPlaceThroughAnotherTab() {
        show()
        tab(R.string.insights_title)
        waitFor("Spent 01")
        accountsRead()
        val at = scrollDownTo("Spent 20")
        keptThroughAnotherTab("Spent 20", at, R.string.insights_title)
    }

    @Test
    fun moreKeepsItsPlaceThroughAnotherTab() {
        show()
        tab(R.string.more_title)
        waitFor(text(R.string.more_clients_title))
        val settings = text(R.string.more_settings_title)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(settings))
        compose.waitForIdle()
        keptThroughAnotherTab(settings, top(settings), R.string.more_title)
    }

    // ---- where the old place would be in another list ----

    @Test
    fun transactionsOpenedAlreadyNarrowedStartsAtTheTop() {
        show()
        onTransactions()
        scrollDownTo("Shop 10")
        tab(R.string.home_title)
        onHome()
        compose.onNode(pendingNote).performScrollTo().performClick()
        waitFor("Shop 28")
        row("Shop 28").assertIsDisplayed()
    }

    @Test
    fun filtersDroppedOnLeavingTransactionsStartItAtTheTop() {
        show(keep = FilterKeep(KeepMode.UntilLeave))
        onTransactions()
        // A chip that every entry matches, so the narrowed list is as long as the whole one.
        compose.onNodeWithText(text(R.string.filter_kind_expense)).performClick()
        waitFor("Shop 28")
        scrollDownTo("Shop 10")
        tab(R.string.home_title)
        onTransactions()
        row("Shop 28").assertIsDisplayed()
    }

    @Test
    fun filtersThatRanOutWhileAwayStartTransactionsAtTheTop() {
        show(keep = FilterKeep(KeepMode.ForAWhile, amount = 2, unit = KeepUnit.Hours))
        onTransactions()
        compose.onNodeWithText(text(R.string.filter_kind_expense)).performClick()
        waitFor("Shop 28")
        scrollDownTo("Shop 10")
        tab(R.string.home_title)
        clock.now = clock.now.plusSeconds(3 * 60 * 60)
        onTransactions()
        compose.onNode(says("Shop 28")).assertIsDisplayed()
    }

    // ---- the screen built again (a rotation) ----

    @Test
    fun theSettingsPlaceSurvivesTheScreenBeingBuiltAgain() {
        val restore = StateRestorationTester(compose)
        show(into = { restore.setContent(it) })
        onSettings()
        val check = text(R.string.updates_check)
        val button = hasText(check) and hasClickAction()
        val at = scrollDownTo(check, button)
        restore.emulateSavedInstanceStateRestore()
        stillAt(check, at, button)
    }

    @Test
    fun theNeedsYourAttentionPlaceSurvivesTheScreenBeingBuiltAgain() {
        val restore = StateRestorationTester(compose)
        show(refused = 12, into = { restore.setContent(it) })
        onHome()
        openAttention()
        val edit = compose.onAllNodesWithText(text(R.string.attention_edit))[9]
        edit.performScrollTo()
        val at = edit.getUnclippedBoundsInRoot().top
        restore.emulateSavedInstanceStateRestore()
        waitFor(text(R.string.attention_title))
        edit.assertIsDisplayed()
        assertEquals(at.value, edit.getUnclippedBoundsInRoot().top.value, 1f)
    }

    @Test
    fun aPlaceFoundAfterFiltersWereDroppedSurvivesTheScreenBeingBuiltAgain() {
        val restore = StateRestorationTester(compose)
        show(keep = FilterKeep(KeepMode.UntilLeave), into = { restore.setContent(it) })
        onTransactions()
        compose.onNodeWithText(text(R.string.filter_kind_expense)).performClick()
        waitFor("Shop 28")
        tab(R.string.home_title)
        onTransactions()
        val at = scrollDownTo("Shop 10")
        restore.emulateSavedInstanceStateRestore()
        stillAt("Shop 10", at)
    }

    @Test
    fun withFiltersThatStayTheNarrowedListKeepsItsPlace() {
        show()
        onTransactions()
        compose.onNodeWithText(text(R.string.filter_kind_expense)).performClick()
        waitFor("Shop 28")
        val at = scrollDownTo("Shop 10")
        keptThroughAnotherTab("Shop 10", at, R.string.entries_title)
    }
}
