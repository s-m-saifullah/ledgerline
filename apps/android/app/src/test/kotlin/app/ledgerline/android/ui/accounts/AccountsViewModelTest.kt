package app.ledgerline.android.ui.accounts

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
import app.ledgerline.android.mirror.syncCurrency
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.AccountWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.OutboxStore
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
import app.ledgerline.api.DefaultFee
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Money
import app.ledgerline.api.SyncAccount
import app.ledgerline.api.SyncCategory
import app.ledgerline.api.SyncResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

private const val Ledger = "ledger-a"
private const val AccountsRoute = "/api/v1/ledgers/ledger-a/accounts"
private val KeyPattern = Regex("^acct-[A-Za-z0-9._:-]{4,124}$")

/** Accounts against a mock server and the real mirror: what is listed, what is sent, and what stays on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AccountsViewModelTest {
    private val harness = OnlineHarness()
    private val pulls = AtomicInteger()
    private lateinit var viewModel: AccountsViewModel
    private lateinit var outbox: OutboxStore
    private lateinit var watching: Job

    // 1 Checking (bank, 100.00, two cleared entries of -10.00 and -5.00), 2 Visa (card, -50.00, nothing), 3 Old (archived bank),
    // 4 a client's balance account (never listed). The ledger has EUR added.
    private fun typed(n: Int, type: String, name: String, opening: Long = 0, archived: Boolean = false, contactId: String? = null): SyncAccount =
        account(n, name = name, openingAmount = opening, archived = archived, contactId = contactId).copy(type = type)

    private fun reply(n: Int, name: String, type: String = "bank", version: Int = 1, opening: Long = 0, currency: String = "USD", archived: Boolean = false) =
        Account(id(n), Ledger, name, type, currency, Money(opening, currency), null, null, null, null, null, Money(opening, currency), if (archived) Stamp else null, version, Stamp, Stamp)

    private fun answer(status: Int, value: Account) = harness.json(status, ApiJson.encodeToString(Account.serializer(), value))

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    @Before
    fun open() {
        harness.open()
        val database = harness.database
        runBlocking {
            MirrorStore(database).replaceAll(
                Ledger,
                changes(
                    accounts = listOf(
                        typed(1, "bank", "Checking", 10_000), typed(2, "card", "Visa", -5_000), typed(3, "bank", "Old", archived = true),
                        typed(4, "bank", "Client balance", contactId = id(90)),
                    ),
                    transactions = listOf(entry(10, accountN = 1, amount = -1_000), entry(11, accountN = 1, amount = -500)),
                    categories = listOf(
                        category(41, "Interest", "income"), category(42, "Salary", "income"), category(43, "Bank fees", "expense"),
                        category(44, "Transport", "expense"), category(45, "Old fees", "expense", archived = true),
                        category(46, "Old interest", "income", archived = true),
                    ),
                    currencies = listOf(syncCurrency(70, "EUR")),
                ).toRows(Ledger),
                "c0", Stamp,
            )
        }
        outbox = outboxFor(database)
        viewModel = AccountsViewModel(database.reads(), LedgerView(database.reads(), database.dao(), database.outbox()), AccountWrites(harness.writer(), MirrorStore(database)), syncStub())
        // The screen collects these while it shows; here a collector stands in for it.
        watching = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch {
            launch { viewModel.groups.collect { } }
            launch { viewModel.items.collect { } }
        }
        harness.until { viewModel.groups.value != null }
    }

    @After
    fun close() {
        watching.cancel()
        harness.close()
    }

    private fun syncStub(): SyncCoordinator {
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse {
                pulls.incrementAndGet()
                return page()
            }
        }
        val engine = SyncEngine(source, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice(Ledger)
        return SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
    }

    private fun groups() = viewModel.groups.value!!

    private fun liquid() = groups().liquid.map { it.row.name }

    private fun finished() = harness.until { !viewModel.view.value.saving }

    /** Waits for the pull a stale answer brings, and for it to finish writing, so it cannot land after the test is torn down. */
    private fun pulled() {
        harness.until { pulls.get() >= 1 }
        Thread.sleep(300)
    }

    private fun category(n: Int, name: String, kind: String, archived: Boolean = false) =
        SyncCategory(id(n), Stamp, Stamp, null, 1, null, name, kind, null, null, n.toLong(), if (archived) Stamp else null)

    private fun rowOf(n: Int) = runBlocking { harness.database.dao().allAccounts(Ledger).single { it.id == id(n) } }

    private fun add(name: String, type: String = "bank", amount: String = "", negative: Boolean = false) {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName(name)
        viewModel.changeType(type)
        viewModel.changeAmount(amount)
        if (negative) viewModel.changeNegative(true)
        viewModel.save()
    }

    // ---- the list

    @Test
    fun theListFollowsTheMirrorInTwoGroupsWithTheArchivedOnesApartAndNoClientBalanceAccount() {
        assertEquals(listOf("Checking"), liquid())
        assertEquals(listOf("Visa"), groups().debt.map { it.row.name })
        assertEquals(listOf("Old"), groups().archived.map { it.row.name })
    }

    @Test
    fun eachRowHasItsBalanceFromTheMirror() {
        assertEquals(8_500L, groups().liquid.single().balance)
        assertEquals(-5_000L, groups().debt.single().balance)
    }

    @Test
    fun anUnsentEntryMovesTheBalanceAtOnce() {
        runBlocking {
            outbox.createEntry(
                Ledger,
                buildJsonObject {
                    put("accountId", id(1)); put("categoryId", null as String?); put("kind", "expense"); put("date", "2026-10-21")
                    put("amount", buildJsonObject { put("amount", -300L); put("currency", "USD") }); put("payee", "Cafe"); put("status", "cleared")
                },
            )
        }
        harness.until { groups().liquid.single().balance == 8_200L }
    }

    @Test
    fun theArchivedFoldOpensAndShutsAgain() {
        assertFalse(viewModel.view.value.archivedOpen)
        viewModel.toggleArchived()
        assertTrue(viewModel.view.value.archivedOpen)
        viewModel.toggleArchived()
        assertFalse(viewModel.view.value.archivedOpen)
    }

    // ---- the form

    @Test
    fun theAddFormOpensEmptyInTheBaseCurrencyWithTheLedgersCurrenciesToChooseFrom() {
        assertNull(viewModel.view.value.form)
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        assertEquals(accountFormFor(null, "USD"), viewModel.view.value.form)
        assertEquals(listOf("USD", "EUR"), viewModel.view.value.currencies)
        assertFalse(viewModel.view.value.showProblems)
    }

    @Test
    fun theEditFormOpensWithTheAccountAsThePhoneHoldsItAndItsCurrencyIsFixed() {
        viewModel.startEdit(rowOf(1))
        harness.until { viewModel.view.value.form != null }
        assertEquals(accountFormFor(rowOf(1), "USD"), viewModel.view.value.form)
        viewModel.changeCurrency("EUR")
        assertEquals("USD", viewModel.view.value.form!!.currency)
    }

    @Test
    fun theFieldsChangeTheFormAndANewAccountMayChooseAnotherCurrency() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("Euro wallet")
        viewModel.changeType("wallet")
        viewModel.changeCurrency("EUR")
        viewModel.changeAmount("12.50")
        viewModel.changeNegative(true)
        assertEquals(AccountForm("EUR", null, "Euro wallet", "wallet", "12.50", negative = true, directionTouched = true), viewModel.view.value.form)
        viewModel.changeCurrency("GBP")
        assertEquals("EUR", viewModel.view.value.form!!.currency)
    }

    @Test
    fun aCardStartsAsMoneyOwedUntilTheOwnerChoosesTheDirection() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeType("card")
        assertTrue(viewModel.view.value.form!!.negative)
        viewModel.changeType("bank")
        assertFalse(viewModel.view.value.form!!.negative)
    }

    @Test
    fun closingTheFormClearsItsErrorAndItsProblems() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.save()
        assertTrue(viewModel.view.value.showProblems)
        viewModel.closeForm()
        assertNull(viewModel.view.value.form)
        assertFalse(viewModel.view.value.showProblems)
        assertNull(viewModel.view.value.error)
    }

    // ---- adding

    @Test
    fun addingSendsTheFormClosesItSaysSoAndTheAccountIsListedAndKept() {
        harness.route(AccountsRoute) { answer(201, reply(33, "Savings jar", "savings", opening = 2_500)) }
        add("  Savings jar ", "savings", "25")
        finished()
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals(AccountsRoute, sent.target)
        assertEquals("""{"name":"Savings jar","type":"savings","openingBalance":{"amount":2500,"currency":"USD"}}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals("Bearer tok", harness.tokens.single())
        assertNull(viewModel.view.value.form)
        assertEquals(AccountNotice.Added("Savings jar"), viewModel.view.value.notice)
        harness.until { "Savings jar" in liquid() }
        assertEquals(2_500L, groups().liquid.single { it.row.name == "Savings jar" }.balance)
    }

    @Test
    fun aCardWithMoneyOwedSendsANegativeBalanceInTheChosenCurrency() {
        harness.route(AccountsRoute) { answer(201, reply(33, "Euro card", "card", opening = -4_000, currency = "EUR")) }
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("Euro card")
        viewModel.changeType("card")
        viewModel.changeCurrency("EUR")
        viewModel.changeAmount("40")
        viewModel.save()
        finished()
        assertEquals("""{"name":"Euro card","type":"card","openingBalance":{"amount":-4000,"currency":"EUR"}}""", harness.recorded.single().body)
    }

    @Test
    fun aFormThatBreaksTheRulesSendsNothingAndSaysWhatIsWrong() {
        add("", amount = "abc")
        assertFalse(viewModel.view.value.saving)
        assertTrue(viewModel.view.value.showProblems)
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertNotEquals(null, viewModel.view.value.form)
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun noProblemIsSaidUntilASaveHasBeenTried() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        assertFalse(viewModel.view.value.showProblems)
        viewModel.changeAmount("abc")
        assertFalse(viewModel.view.value.showProblems)
    }

    @Test
    fun noConnectionKeepsTheFormAndSaysSo() {
        val offline = AccountsViewModel(
            harness.database.reads(), LedgerView(harness.database.reads(), harness.database.dao(), harness.database.outbox()),
            AccountWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database)), syncStub(),
        )
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { offline.items.collect { } }
        harness.until { offline.items.value != null }
        offline.startAdd()
        harness.until { offline.view.value.form != null }
        offline.changeName("Savings jar")
        offline.save()
        harness.until { !offline.view.value.saving }
        collecting.cancel()
        assertEquals("Savings jar", offline.view.value.form!!.name)
        assertEquals(WriteError.Offline, offline.view.value.error)
        assertNull(offline.view.value.notice)
    }

    @Test
    fun theServersSentenceIsShownAndAStaleAnswerBringsAPull() {
        harness.route(AccountsRoute) { problem(409, "Choose an active account.") }
        add("Savings jar")
        finished()
        assertEquals(WriteError.Rejected("Choose an active account."), viewModel.view.value.error)
        assertEquals("Savings jar", viewModel.view.value.form!!.name)
        pulled()
    }

    @Test
    fun aViewerIsToldTheyMayNotChangeTheLedgerAndNothingIsPulled() {
        harness.route(AccountsRoute) { problem(403, "no") }
        add("Savings jar")
        finished()
        assertEquals(WriteError.Forbidden, viewModel.view.value.error)
        assertEquals(0, pulls.get())
    }

    @Test
    fun editingTheFormClearsTheError() {
        harness.route(AccountsRoute) { harness.json(500, "{}") }
        add("Savings jar")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.changeName("Savings jar 2")
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun theSameFormKeepsItsKeyAfterAFailureAndAChangedOneGetsAnother() {
        harness.route(AccountsRoute) { harness.json(500, "{}") }
        add("Savings jar")
        finished()
        viewModel.save()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.changeAmount("5")
        viewModel.save()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun aCreateSentAgainAfterTheAppWasEndedKeepsItsKey() {
        val handle = androidx.lifecycle.SavedStateHandle()
        fun viewModelOn(saved: androidx.lifecycle.SavedStateHandle) = AccountsViewModel(
            harness.database.reads(), LedgerView(harness.database.reads(), harness.database.dao(), harness.database.outbox()),
            AccountWrites(harness.writer(), MirrorStore(harness.database)), syncStub(), saved,
        )
        val first = viewModelOn(handle)
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { first.items.collect { } }
        harness.until { first.items.value != null }
        harness.route(AccountsRoute) { harness.json(500, "{}") }
        first.startAdd()
        harness.until { first.view.value.form != null }
        first.changeName("Savings jar")
        first.changeAmount("25")
        first.save()
        harness.until { harness.recorded.size == 1 && !first.view.value.saving }
        collecting.cancel()
        // Android ends the app: what was kept comes back in a new handle, and the same form is typed again.
        val back = androidx.lifecycle.SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        val second = viewModelOn(back)
        val again = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { second.items.collect { } }
        harness.until { second.items.value != null }
        second.startAdd()
        harness.until { second.view.value.form != null }
        second.changeName("Savings jar")
        second.changeAmount("25")
        second.save()
        harness.until { harness.recorded.size == 2 && !second.view.value.saving }
        again.cancel()
        assertEquals(harness.recorded[0].idempotencyKey, harness.recorded[1].idempotencyKey)
    }

    @Test
    fun aSuccessForgetsTheKeysSoALaterAccountOfTheSameFormIsANewOne() {
        val handle = androidx.lifecycle.SavedStateHandle()
        harness.route(AccountsRoute) { answer(201, reply(33, "Savings jar")) }
        val vm = AccountsViewModel(
            harness.database.reads(), LedgerView(harness.database.reads(), harness.database.dao(), harness.database.outbox()),
            AccountWrites(harness.writer(), MirrorStore(harness.database)), syncStub(), handle,
        )
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { vm.items.collect { } }
        harness.until { vm.items.value != null }
        vm.startAdd()
        harness.until { vm.view.value.form != null }
        vm.changeName("Savings jar")
        vm.save()
        harness.until { vm.view.value.notice != null }
        collecting.cancel()
        assertTrue(handle.keys().all { handle.get<Any>(it).let { value -> value == null || value.toString().isEmpty() || value.toString() == "{}" } })
    }

    @Test
    fun aKeyIsNeverReusedForALaterAccountOfTheSameForm() {
        harness.route(AccountsRoute) { answer(201, reply(33, "Savings jar")) }
        add("Savings jar")
        finished()
        harness.route(AccountsRoute) { answer(201, reply(34, "Savings jar")) }
        add("Savings jar")
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun aSecondTapWhileSavingSendsNothingMoreAndTheFormStaysOpen() {
        harness.delayMillis = 400
        harness.route(AccountsRoute) { answer(201, reply(33, "Savings jar")) }
        add("Savings jar")
        assertTrue(viewModel.view.value.saving)
        viewModel.save()
        viewModel.closeForm()
        assertNotEquals(null, viewModel.view.value.form)
        finished()
        assertEquals(1, harness.recorded.size)
    }

    // ---- editing

    @Test
    fun savingAnEditSendsTheVersionAndOnlyWhatChangedAndSaysSo() {
        harness.route("$AccountsRoute/${id(1)}") { answer(200, reply(1, "Main", version = 2, opening = 10_000)) }
        viewModel.startEdit(rowOf(1))
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName(" Main ")
        viewModel.save()
        finished()
        val sent = harness.recorded.single()
        assertEquals("PATCH", sent.method)
        assertEquals("""{"expectedVersion":1,"name":"Main"}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertNull(viewModel.view.value.form)
        assertEquals(AccountNotice.Saved("Main"), viewModel.view.value.notice)
        harness.until { "Main" in liquid() }
    }

    @Test
    fun anEditWithNothingNewSendsNothingAndTheFormStays() {
        viewModel.startEdit(rowOf(1))
        harness.until { viewModel.view.value.form != null }
        viewModel.save()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertNotEquals(null, viewModel.view.value.form)
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun anEditKeepsItsKeyAfterAFailureAndAChangedOneGetsAnother() {
        harness.route("$AccountsRoute/${id(1)}") { harness.json(500, "{}") }
        viewModel.startEdit(rowOf(1))
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("Main")
        viewModel.save()
        finished()
        viewModel.save()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.changeName("Main 2")
        viewModel.save()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun anEditThatBreaksTheRulesSendsNothingAndSaysWhatIsWrong() {
        viewModel.startEdit(rowOf(1))
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("")
        viewModel.save()
        assertTrue(viewModel.view.value.showProblems)
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    // ---- the transfer settings

    /** Account 1 as the phone would hold it with every setting made: a 2.5% bonus to Interest, a 2.00 fee filed under Bank fees. */
    private fun withSettings(): app.ledgerline.android.mirror.AccountRow {
        val row = rowOf(1).copy(
            inboundBonusBps = 250, bonusCategoryId = id(41), feeCategoryId = id(43), defaultFeeAmount = 200, defaultFeeCurrency = "USD",
        )
        runBlocking { MirrorStore(harness.database).putAccount(row) }
        return row
    }

    private fun edit(row: app.ledgerline.android.mirror.AccountRow) {
        viewModel.startEdit(row)
        harness.until { viewModel.view.value.form != null }
    }

    @Test
    fun theFormOffersTheActiveIncomeCategoriesForABonusAndTheActiveExpenseOnesForAFee() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        assertEquals(listOf("Interest", "Salary"), viewModel.view.value.incomeCategories.map { it.label })
        assertEquals(listOf("Bank fees", "Transport"), viewModel.view.value.expenseCategories.map { it.label })
    }

    @Test
    fun aSavedCategoryThatIsArchivedNowStaysListedAndMarkedWhileItIsTheChoice() {
        val row = rowOf(1).copy(feeCategoryId = id(45), defaultFeeBps = 100)
        runBlocking { MirrorStore(harness.database).putAccount(row) }
        edit(row)
        val old = viewModel.view.value.expenseCategories.single { it.id == id(45) }
        assertTrue(old.archived)
        assertEquals(3, viewModel.view.value.expenseCategories.size)
    }

    @Test
    fun aSavedBonusCategoryThatIsArchivedNowStaysListedAndMarkedWhileItIsTheChoice() {
        val row = rowOf(1).copy(inboundBonusBps = 100, bonusCategoryId = id(46))
        runBlocking { MirrorStore(harness.database).putAccount(row) }
        edit(row)
        assertTrue(viewModel.view.value.incomeCategories.single { it.id == id(46) }.archived)
        assertEquals(3, viewModel.view.value.incomeCategories.size)
    }

    @Test
    fun theSettingsFieldsChangeTheFormAndTheFoldOpensAndShuts() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        assertFalse(viewModel.view.value.form!!.settingsOpen)
        viewModel.toggleSettings()
        assertTrue(viewModel.view.value.form!!.settingsOpen)
        viewModel.changeBonusRate("2.5")
        viewModel.changeBonusCategory(id(41))
        viewModel.changeFee("2%")
        viewModel.changeFeeCategory(id(43))
        val form = viewModel.view.value.form!!
        assertEquals("2.5", form.bonusRate)
        assertEquals(id(41), form.bonusCategoryId)
        assertEquals("2%", form.fee)
        assertEquals(id(43), form.feeCategoryId)
        viewModel.changeFeeCategory(null)
        assertNull(viewModel.view.value.form!!.feeCategoryId)
        viewModel.toggleSettings()
        assertFalse(viewModel.view.value.form!!.settingsOpen)
    }

    @Test
    fun editingASettingClearsTheErrorLikeAnyField() {
        harness.route("$AccountsRoute/${id(1)}") { harness.json(500, "{}") }
        edit(rowOf(1))
        viewModel.changeFee("3")
        viewModel.save()
        finished()
        assertNotEquals(null, viewModel.view.value.error)
        viewModel.changeFee("4")
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun aNewAccountSendsItsSettings() {
        harness.route(AccountsRoute) { answer(201, reply(9, "Wallet", "wallet")) }
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("Wallet")
        viewModel.changeType("wallet")
        viewModel.changeBonusRate("2.5")
        viewModel.changeBonusCategory(id(41))
        viewModel.changeFee("1.5%")
        viewModel.changeFeeCategory(id(43))
        viewModel.save()
        finished()
        assertEquals(
            """{"name":"Wallet","type":"wallet","openingBalance":{"amount":0,"currency":"USD"},"inboundBonusBps":250,"bonusCategoryId":"${id(41)}","feeCategoryId":"${id(43)}","defaultFee":{"basisPoints":150}}""",
            harness.recorded.single().body,
        )
    }

    @Test
    fun aNewAccountsFixedFeeIsInTheCurrencyChosenForIt() {
        harness.route(AccountsRoute) { answer(201, reply(9, "Euro", "wallet", currency = "EUR")) }
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("Euro")
        viewModel.changeCurrency("EUR")
        viewModel.changeFee("2")
        viewModel.save()
        finished()
        assertEquals(
            """{"name":"Euro","type":"bank","openingBalance":{"amount":0,"currency":"EUR"},"defaultFee":{"amount":{"amount":200,"currency":"EUR"}}}""",
            harness.recorded.single().body,
        )
    }

    @Test
    fun anEditOfTheSettingsSendsOnlyThemWithTheVersion() {
        val row = withSettings()
        harness.route("$AccountsRoute/${id(1)}") { answer(200, reply(1, "Checking", version = 2, opening = 10_000)) }
        edit(row)
        viewModel.changeBonusRate("3")
        viewModel.changeFee("5%")
        viewModel.save()
        finished()
        assertEquals("""{"expectedVersion":1,"inboundBonusBps":300,"defaultFee":{"basisPoints":500}}""", harness.recorded.single().body)
        assertEquals(AccountNotice.Saved("Checking"), viewModel.view.value.notice)
    }

    @Test
    fun anEditOfTheBasicsLeavesTheSettingsAlone() {
        val row = withSettings()
        harness.route("$AccountsRoute/${id(1)}") { answer(200, reply(1, "Main", version = 2, opening = 10_000)) }
        edit(row)
        viewModel.changeName("Main")
        viewModel.save()
        finished()
        assertEquals("""{"expectedVersion":1,"name":"Main"}""", harness.recorded.single().body)
    }

    @Test
    fun clearingSettingsSendsExplicitNulls() {
        val row = withSettings()
        harness.route("$AccountsRoute/${id(1)}") { answer(200, reply(1, "Checking", version = 2, opening = 10_000)) }
        edit(row)
        viewModel.changeBonusRate("")
        viewModel.changeFee("")
        viewModel.changeFeeCategory(null)
        viewModel.save()
        finished()
        assertEquals(
            """{"expectedVersion":1,"inboundBonusBps":null,"bonusCategoryId":null,"feeCategoryId":null,"defaultFee":null}""",
            harness.recorded.single().body,
        )
    }

    @Test
    fun anEditWhoseSettingsAreUntouchedSendsNothing() {
        edit(withSettings())
        viewModel.save()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun aSettingThatCannotBeReadSendsNothingAndOpensTheFoldToShowIt() {
        edit(rowOf(1))
        assertFalse(viewModel.view.value.form!!.settingsOpen)
        viewModel.changeBonusRate("abc")
        viewModel.save()
        assertTrue(viewModel.view.value.showProblems)
        assertTrue(viewModel.view.value.form!!.settingsOpen)
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun aProblemOutsideTheFoldLeavesItAsItWas() {
        viewModel.startAdd()
        harness.until { viewModel.view.value.form != null }
        viewModel.changeName("")
        viewModel.save()
        assertTrue(viewModel.view.value.showProblems)
        assertFalse(viewModel.view.value.form!!.settingsOpen)
    }

    @Test
    fun aChangedSettingGetsANewKeyAndAnUnchangedRetryKeepsIt() {
        harness.route("$AccountsRoute/${id(1)}") { harness.json(500, "{}") }
        edit(rowOf(1))
        viewModel.changeFee("2%")
        viewModel.save()
        finished()
        viewModel.save()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.changeFee("3%")
        viewModel.save()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun aRefusedSettingKeepsTheFormWithWhatWasTypedAndSaysWhy() {
        harness.route("$AccountsRoute/${id(1)}") { problem(409, "This category is archived.") }
        edit(rowOf(1))
        viewModel.changeFeeCategory(id(43))
        viewModel.save()
        finished()
        val view = viewModel.view.value
        assertEquals(id(43), view.form!!.feeCategoryId)
        assertEquals(WriteError.Rejected("This category is archived."), view.error)
        pulled()
    }

    @Test
    fun theSavedSettingsAreWhatTheFormOpensWithNextTime() {
        val saved = Account(
            id(1), Ledger, "Checking", "bank", "USD", Money(10_000, "USD"), 300, id(42), id(44), DefaultFee(basisPoints = 500), null,
            Money(10_000, "USD"), null, 2, Stamp, Stamp,
        )
        harness.route("$AccountsRoute/${id(1)}") { answer(200, saved) }
        edit(rowOf(1))
        viewModel.changeBonusRate("3")
        viewModel.save()
        finished()
        harness.until { rowOf(1).inboundBonusBps == 300L }
        edit(rowOf(1))
        val form = viewModel.view.value.form!!
        assertEquals("3", form.bonusRate)
        assertEquals(id(42), form.bonusCategoryId)
        assertEquals("5%", form.fee)
        assertEquals(id(44), form.feeCategoryId)
        assertTrue(form.settingsOpen)
    }

    // ---- the actions

    @Test
    fun aRowOpensItsActionsAndTheyCloseAgain() {
        val item = groups().liquid.single()
        viewModel.openMenu(item)
        assertEquals(item, viewModel.view.value.menu)
        viewModel.closeMenu()
        assertNull(viewModel.view.value.menu)
    }

    @Test
    fun anArchiveAsksFirstAndSendsTheVersionOnlyWhenConfirmed() {
        harness.route("$AccountsRoute/${id(1)}/archive") { answer(200, reply(1, "Checking", version = 2, opening = 10_000, archived = true)) }
        viewModel.openMenu(groups().liquid.single())
        viewModel.askArchive(rowOf(1))
        assertEquals(ArchiveAsk(rowOf(1), restore = false), viewModel.view.value.archiveAsk)
        assertNull(viewModel.view.value.menu)
        assertTrue(harness.recorded.isEmpty())
        viewModel.confirmArchive()
        finished()
        val sent = harness.recorded.single()
        assertEquals("$AccountsRoute/${id(1)}/archive", sent.target)
        assertEquals("""{"expectedVersion":1}""", sent.body)
        assertNull(viewModel.view.value.archiveAsk)
        assertEquals(AccountNotice.Archived("Checking"), viewModel.view.value.notice)
        harness.until { "Checking" in groups().archived.map { it.row.name } }
    }

    @Test
    fun anUnarchiveAsksFirstToo() {
        harness.route("$AccountsRoute/${id(3)}/unarchive") { answer(200, reply(3, "Old", version = 2)) }
        viewModel.askUnarchive(rowOf(3))
        assertEquals(ArchiveAsk(rowOf(3), restore = true), viewModel.view.value.archiveAsk)
        viewModel.confirmArchive()
        finished()
        assertEquals("$AccountsRoute/${id(3)}/unarchive", harness.recorded.single().target)
        assertEquals(AccountNotice.Unarchived("Old"), viewModel.view.value.notice)
        harness.until { "Old" in liquid() }
    }

    @Test
    fun aDismissedQuestionSendsNothingAndAConfirmWithNoQuestionDoesNothing() {
        viewModel.askArchive(rowOf(1))
        viewModel.dismissArchiveAsk()
        assertNull(viewModel.view.value.archiveAsk)
        viewModel.confirmArchive()
        viewModel.confirmDelete()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun aDeleteCountsTheEntriesThatUseTheAccountAndSendsNothingWhileAnyDo() {
        viewModel.askDelete(rowOf(1))
        harness.until { viewModel.view.value.deleteAsk != null }
        assertEquals(DeleteAsk(rowOf(1), 2), viewModel.view.value.deleteAsk)
        viewModel.confirmDelete()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun anUnsentEntryCountsToo() {
        runBlocking {
            outbox.createEntry(
                Ledger,
                buildJsonObject {
                    put("accountId", id(2)); put("categoryId", null as String?); put("kind", "expense"); put("date", "2026-10-21")
                    put("amount", buildJsonObject { put("amount", -300L); put("currency", "USD") }); put("status", "cleared")
                },
            )
        }
        viewModel.askDelete(rowOf(2))
        harness.until { viewModel.view.value.deleteAsk != null }
        assertEquals(1, viewModel.view.value.deleteAsk!!.uses)
    }

    @Test
    fun anAccountNothingUsesIsDeletedWithItsVersionAndLeavesATombstone() {
        harness.route("$AccountsRoute/${id(2)}") { harness.json(204, "") }
        viewModel.askDelete(rowOf(2))
        harness.until { viewModel.view.value.deleteAsk != null }
        assertEquals(0, viewModel.view.value.deleteAsk!!.uses)
        viewModel.confirmDelete()
        finished()
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals("""{"expectedVersion":1}""", sent.body)
        assertNull(viewModel.view.value.deleteAsk)
        assertEquals(AccountNotice.Deleted("Visa"), viewModel.view.value.notice)
        harness.until { groups().debt.isEmpty() }
        assertTrue(rowOf(2).deletedAt != null)
    }

    @Test
    fun archiveInsteadMovesOnToTheArchiveQuestionForAnActiveAccountOnly() {
        viewModel.askDelete(rowOf(1))
        harness.until { viewModel.view.value.deleteAsk != null }
        viewModel.archiveInstead()
        assertNull(viewModel.view.value.deleteAsk)
        assertEquals(ArchiveAsk(rowOf(1), restore = false), viewModel.view.value.archiveAsk)
        viewModel.dismissArchiveAsk()
        viewModel.askDelete(rowOf(3))
        harness.until { viewModel.view.value.deleteAsk != null }
        viewModel.archiveInstead()
        assertNull(viewModel.view.value.archiveAsk)
    }

    @Test
    fun aDeleteTheServerRefusesShowsItsSentenceKeepsTheAccountAndBringsAPull() {
        harness.route("$AccountsRoute/${id(2)}") { problem(409, "A recurring rule still uses this account.") }
        viewModel.askDelete(rowOf(2))
        harness.until { viewModel.view.value.deleteAsk != null }
        viewModel.confirmDelete()
        finished()
        assertEquals(WriteError.Rejected("A recurring rule still uses this account."), viewModel.view.value.error)
        assertNull(rowOf(2).deletedAt)
        pulled()
    }

    @Test
    fun anActionKeepsItsKeyForTheSameVersionAndAVersionThatMovedGetsAnother() {
        harness.route("$AccountsRoute/${id(1)}/archive") { harness.json(500, "{}") }
        viewModel.askArchive(rowOf(1))
        viewModel.confirmArchive()
        finished()
        viewModel.askArchive(rowOf(1))
        viewModel.confirmArchive()
        harness.until { harness.recorded.size == 2 }
        finished()
        runBlocking { harness.database.dao().putAccounts(listOf(rowOf(1).copy(version = 2))) }
        viewModel.askArchive(rowOf(1))
        viewModel.confirmArchive()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun theNoticeIsDismissedAndAnActionInFlightBlocksAnother() {
        harness.delayMillis = 400
        // A failed answer leaves a form standing, which a tap let through would have opened.
        harness.route("$AccountsRoute/${id(1)}/archive") { harness.json(500, "{}") }
        viewModel.askArchive(rowOf(1))
        viewModel.confirmArchive()
        assertTrue(viewModel.view.value.saving)
        viewModel.askDelete(rowOf(2))
        viewModel.openMenu(groups().debt.single())
        viewModel.startAdd()
        assertNull(viewModel.view.value.deleteAsk)
        assertNull(viewModel.view.value.menu)
        finished()
        // The form would open a moment later, if a tap had been let through.
        Thread.sleep(300)
        assertNull(viewModel.view.value.form)
        assertEquals(1, harness.recorded.size)
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.dismissNotice()
        assertNull(viewModel.view.value.notice)
    }
}
