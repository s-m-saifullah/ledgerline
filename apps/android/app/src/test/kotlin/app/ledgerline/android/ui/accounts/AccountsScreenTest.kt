package app.ledgerline.android.ui.accounts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.AccountWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.Account
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Money
import app.ledgerline.api.SyncAccount
import app.ledgerline.api.SyncCategory
import app.ledgerline.api.SyncResponse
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
private const val AccountsRoute = "/api/v1/ledgers/ledger-a/accounts"

/** The real Accounts screen over the real view model, a mock server and the real mirror. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AccountsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private lateinit var viewModel: AccountsViewModel

    private fun typed(n: Int, type: String, name: String, opening: Long): SyncAccount = account(n, name = name, openingAmount = opening).copy(type = type)

    private fun reply(n: Int, name: String, type: String = "bank", version: Int = 1, opening: Long = 0, archived: Boolean = false) =
        Account(id(n), Ledger, name, type, "USD", Money(opening, "USD"), null, null, null, null, null, Money(opening, "USD"), if (archived) Stamp else null, version, Stamp, Stamp)

    private fun answer(status: Int, value: Account) = harness.json(status, ApiJson.encodeToString(Account.serializer(), value))

    @Before
    fun open() {
        harness.open()
        val database = harness.database
        runBlocking {
            MirrorStore(database).replaceAll(
                Ledger,
                changes(
                    accounts = listOf(typed(1, "bank", "Checking", 10_000), typed(2, "card", "Visa", -5_000)),
                    transactions = listOf(entry(10, accountN = 1, amount = -1_000)),
                    categories = listOf(
                        SyncCategory(id(43), Stamp, Stamp, null, 1, null, "Bank fees", "expense", null, null, 1, null),
                        SyncCategory(id(41), Stamp, Stamp, null, 1, null, "Interest", "income", null, null, 2, null),
                    ),
                ).toRows(Ledger),
                "c0", Stamp,
            )
        }
        val lock = SyncLock()
        val engine = SyncEngine(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse = page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outboxFor(database), lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        viewModel = AccountsViewModel(database.reads(), LedgerView(database.reads(), database.dao(), database.outbox()), AccountWrites(harness.writer(), MirrorStore(database)), sync)
        compose.setContent {
            Box(Modifier.requiredHeight(3000.dp)) { AccountsScreen(refreshing = false, onRefresh = {}, onBack = {}, bottomSpace = 0.dp, viewModel = viewModel) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Checking").fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun close() = harness.close()

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun addingAnAccountFromTheTopBarShowsItInTheListWithTheServersAnswer() {
        harness.route(AccountsRoute) { answer(201, reply(33, "Savings jar", "savings", opening = 2_500)) }
        compose.onNodeWithContentDescription("Add account").performClick()
        waitFor("Opening balance")
        compose.onNode(hasSetTextAction() and hasContentDescription("Name")).performTextReplacement("Savings jar")
        compose.onNodeWithText("Type").performClick()
        compose.onNodeWithText("Savings").performClick()
        compose.onNode(hasTestTag("account-amount")).performTextReplacement("25")
        compose.onNode(hasText("Add account") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitFor("Added Savings jar.")
        compose.onNodeWithText("Savings jar").assertExists()
        compose.onNodeWithText("Savings · USD").assertExists()
        assertEquals("""{"name":"Savings jar","type":"savings","openingBalance":{"amount":2500,"currency":"USD"}}""", harness.recorded.single().body)
    }

    @Test
    fun aRowRenamesAnAccountThroughItsActionsAndOnlyTheNameIsSent() {
        harness.route("$AccountsRoute/${id(1)}") { answer(200, reply(1, "Main", version = 2, opening = 10_000)) }
        compose.onNodeWithText("Checking").performClick()
        compose.onNodeWithText("Edit").performClick()
        waitFor("Edit account")
        compose.onNode(hasSetTextAction() and hasContentDescription("Name")).performTextReplacement("Main")
        compose.onNode(hasText("Save") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitFor("Saved Main.")
        assertEquals("""{"expectedVersion":1,"name":"Main"}""", harness.recorded.single().body)
        compose.onNodeWithText("Main").assertExists()
    }

    @Test
    fun anArchiveAsksAndThenTheAccountMovesToTheArchivedFold() {
        harness.route("$AccountsRoute/${id(2)}/archive") { answer(200, reply(2, "Visa", "card", version = 2, opening = -5_000, archived = true)) }
        compose.onNodeWithText("Visa").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Archive this account?").assertExists()
        assertTrue(harness.recorded.isEmpty())
        compose.onNode(hasText("Archive") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitFor("Archived Visa.")
        waitFor("1 archived")
        assertEquals("""{"expectedVersion":1}""", harness.recorded.single().body)
    }

    @Test
    fun aDeleteOfAnAccountWithEntriesSaysSoAndSendsNothing() {
        compose.onNodeWithText("Checking").performClick()
        compose.onNodeWithText("Delete").performClick()
        waitFor("Can't delete this account")
        compose.onNode(hasText("Checking", substring = true) and hasText("1 transaction,", substring = true)).assertExists()
        assertTrue(harness.recorded.isEmpty())
    }

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    @Test
    fun anAccountMadeWithItsTransferSettingsSendsThemAndTheFoldKeepsWhatWasTyped() {
        harness.route(AccountsRoute) { answer(201, reply(33, "Wallet", "wallet")) }
        compose.onNodeWithContentDescription("Add account").performClick()
        waitFor("Opening balance")
        box("Name").performTextReplacement("Wallet")
        compose.onNodeWithText("Transfer settings").performClick()
        box("Bonus rate (%)").performTextReplacement("2.5")
        compose.onNodeWithText("Bonus category").performClick()
        compose.onNodeWithText("Interest").performClick()
        box("Usual fee").performTextReplacement("1.5%")
        compose.onNodeWithText("Fee category").performClick()
        compose.onNodeWithText("Bank fees").performClick()
        compose.onNodeWithText("Interest").assertExists()
        compose.onNodeWithText("Bank fees").assertExists()
        compose.onNode(hasText("Add account") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitFor("Added Wallet.")
        assertEquals(
            """{"name":"Wallet","type":"bank","openingBalance":{"amount":0,"currency":"USD"},"inboundBonusBps":250,"bonusCategoryId":"${id(41)}","feeCategoryId":"${id(43)}","defaultFee":{"basisPoints":150}}""",
            harness.recorded.single().body,
        )
    }

    @Test
    fun aSaveThatFindsAProblemInAShutFoldOpensItAndSaysWhat() {
        compose.onNodeWithContentDescription("Add account").performClick()
        waitFor("Opening balance")
        box("Name").performTextReplacement("Wallet")
        compose.onNodeWithText("Transfer settings").performClick()
        box("Bonus rate (%)").performTextReplacement("abc")
        compose.onNodeWithText("Transfer settings").performClick()
        compose.onAllNodesWithText("Bonus rate (%)").assertCountEquals(0)
        compose.onNode(hasText("Add account") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitFor("Enter a percentage from 0.01 to 100, with up to two decimals.")
        assertTrue(harness.recorded.isEmpty())
    }
}
