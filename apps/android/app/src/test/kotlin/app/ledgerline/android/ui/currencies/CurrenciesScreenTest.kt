package app.ledgerline.android.ui.currencies

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.syncCurrency
import app.ledgerline.android.mirror.syncRate
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.CurrencyWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.android.ui.theme.LedgerlineTheme
import app.ledgerline.api.ApiJson
import app.ledgerline.api.PinnedCurrency
import app.ledgerline.api.RefreshRatesResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Ledger = "ledger-a"

/** The real screen over the real view model, the real mirror and a mock server: a currency is chosen from the list and added. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CurrenciesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private lateinit var viewModel: CurrenciesViewModel

    @Before
    fun open() {
        harness.open()
        val database = harness.database
        runBlocking {
            MirrorStore(database).replaceAll(
                Ledger,
                changes(currencies = listOf(syncCurrency(1, "EUR")), rates = listOf(syncRate(10, "EUR", "2026-11-10", "0.5"))).toRows(Ledger),
                "c0", Stamp,
            )
        }
        val lock = SyncLock()
        val engine = SyncEngine(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int) = page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(
            harness.session,
            SyncRunner(engine, PushEngine(FakeServer(), outboxFor(database), lock), FakeLookup(), choice, harness.session),
            engine, FakeScheduler(), choice, FakeClock(),
        )
        viewModel = CurrenciesViewModel(database.reads(), CurrencyWrites(harness.writer(), MirrorStore(database)), sync)
    }

    @After
    fun close() = harness.close()

    @Test
    fun aCurrencyIsChosenFromTheListAddedAndSaidSo() {
        harness.route("/api/v1/ledgers/ledger-a/currencies") {
            harness.json(201, ApiJson.encodeToString(PinnedCurrency.serializer(), PinnedCurrency(id(3), Ledger, "JPY", 1, null, Stamp, Stamp)))
        }
        harness.route("/api/v1/ledgers/ledger-a/exchange-rates/refresh") {
            harness.json(200, ApiJson.encodeToString(RefreshRatesResult.serializer(), RefreshRatesResult(1, 0, emptyList())))
        }
        compose.setContent {
            LedgerlineTheme { CurrenciesScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Euro") == 1 }
        compose.onNodeWithText("1 USD = 2 EUR · fetched").assertExists()
        compose.onNodeWithContentDescription("Add currency").performClick()
        compose.onNodeWithText("Choose…").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Japanese")
        compose.onNodeWithText("Japanese Yen (JPY)").performClick()
        compose.onNodeWithText("Japanese Yen (JPY)").assertExists()
        compose.onNodeWithText("Add").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Added JPY.") == 1 }
        assertEquals(listOf("/api/v1/ledgers/ledger-a/currencies", "/api/v1/ledgers/ledger-a/exchange-rates/refresh"), harness.recorded.map { it.target })
        // The sheet is gone and the new currency is a row.
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Japanese Yen") == 1 }
        assertTrue(compose.onAllNodesWithTextCount("Add") == 0)
    }

    @Test
    fun refreshRatesAsksTheServerAndSaysWhatItDid() {
        harness.route("/api/v1/ledgers/ledger-a/exchange-rates/refresh") {
            harness.json(200, ApiJson.encodeToString(RefreshRatesResult.serializer(), RefreshRatesResult(0, 1, listOf("EUR"))))
        }
        compose.setContent {
            LedgerlineTheme { CurrenciesScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Refresh rates") == 1 }
        compose.onNodeWithText("Refresh rates").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextCount("Rates are already up to date. Kept 1 you set yourself. Couldn't fetch EUR. You can set those by hand.") == 1
        }
        assertEquals("{}", harness.recorded.single().body)
    }

    @Test
    fun aRateIsTypedSavedAndTheRowReadsIt() {
        viewModel.today = { "2026-12-17" }
        harness.route("/api/v1/ledgers/ledger-a/exchange-rates") {
            harness.json(
                201,
                ApiJson.encodeToString(
                    app.ledgerline.api.ExchangeRate.serializer(),
                    app.ledgerline.api.ExchangeRate(id(30), Ledger, "EUR", "2026-12-17", "0.25", "manual", 1, Stamp, Stamp),
                ),
            )
        }
        compose.setContent {
            LedgerlineTheme { CurrenciesScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Euro") == 1 }
        compose.onNodeWithText("Euro").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("4")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Rate saved.") == 1 }
        assertEquals("""{"code":"EUR","date":"2026-12-17","rate":"0.25"}""", harness.recorded.single().body)
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("1 USD = 4 EUR · set by you") == 1 }
        assertTrue(compose.onAllNodesWithTextCount("Save") == 0)
    }

    @Test
    fun aCurrencyIsDeletedAfterTheQuestionAndLeavesTheList() {
        harness.route("/api/v1/ledgers/ledger-a/currencies/${id(1)}") { harness.json(204, "") }
        compose.setContent {
            LedgerlineTheme { CurrenciesScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Euro") == 1 }
        compose.onNodeWithText("Euro").performClick()
        compose.onNodeWithText("Delete currency").performClick()
        compose.onNodeWithText("Delete EUR?").assertExists()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Deleted EUR.") == 1 }
        assertEquals("DELETE", harness.recorded.single().method)
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Euro") == 0 }
    }

    @Test
    fun cancelClosesTheSheetAndTheQuestionClosesOnlyItself() {
        compose.setContent {
            LedgerlineTheme { CurrenciesScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Euro") == 1 }
        compose.onNodeWithText("Euro").performClick()
        compose.onNodeWithText("Delete currency").performClick()
        compose.onNodeWithText("Delete EUR?").assertExists()
        compose.onAllNodesWithText("Cancel").onLast().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Delete EUR?") == 0 }
        compose.onNodeWithText("Save").assertExists()
        compose.onAllNodesWithText("Cancel").onLast().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Save") == 0 }
        assertTrue(harness.recorded.isEmpty())
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodesWithText(text).fetchSemanticsNodes().size
}
