package app.ledgerline.android.ui.currencies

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
import app.ledgerline.android.online.WriteError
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
import app.ledgerline.api.ApiJson
import app.ledgerline.api.PinnedCurrency
import app.ledgerline.api.RefreshRatesResult
import app.ledgerline.api.SyncResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

private const val Ledger = "ledger-a"
private const val CurrenciesRoute = "/api/v1/ledgers/ledger-a/currencies"
private const val RefreshRoute = "/api/v1/ledgers/ledger-a/exchange-rates/refresh"
private const val RatesRoute = "/api/v1/ledgers/ledger-a/exchange-rates"
private val EuroRoute = "/api/v1/ledgers/ledger-a/currencies/${id(2)}"
private val KeyPattern = Regex("^currency-[A-Za-z0-9._:-]{4,124}$")

/** Currencies against a mock server and the real mirror: what is listed, what is sent, and what stays on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CurrenciesViewModelTest {
    private val harness = OnlineHarness()
    private val pulls = AtomicInteger()
    private lateinit var viewModel: CurrenciesViewModel
    private lateinit var watching: Job

    private fun pinned(n: Int, code: String, latest: app.ledgerline.api.ExchangeRate? = null) =
        PinnedCurrency(id(n), Ledger, code, 1, latest, Stamp, Stamp)

    private fun rated(n: Int, code: String, date: String, value: String) =
        app.ledgerline.api.ExchangeRate(id(n), Ledger, code, date, value, "api", 1, Stamp, Stamp)

    private fun answerPin(value: PinnedCurrency) = harness.json(201, ApiJson.encodeToString(PinnedCurrency.serializer(), value))

    private fun answerRefresh(updated: Long = 1, kept: Long = 0, failed: List<String> = emptyList()) =
        harness.json(200, ApiJson.encodeToString(RefreshRatesResult.serializer(), RefreshRatesResult(updated, kept, failed)))

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    private fun syncFor(source: PullSource, database: app.ledgerline.android.mirror.MirrorDatabase): SyncCoordinator {
        val lock = SyncLock()
        val engine = SyncEngine(source, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        return SyncCoordinator(
            harness.session,
            SyncRunner(engine, PushEngine(FakeServer(), outboxFor(database), lock), FakeLookup(), choice, harness.session),
            engine, FakeScheduler(), choice, FakeClock(),
        )
    }

    @Before
    fun open() {
        harness.open()
        val database = harness.database
        runBlocking {
            MirrorStore(database).replaceAll(
                Ledger,
                changes(
                    currencies = listOf(syncCurrency(1, "GBP"), syncCurrency(2, "EUR"), syncCurrency(5, "CHF", deletedAt = Stamp)),
                    rates = listOf(
                        syncRate(10, "EUR", "2026-11-08", "1.1000"),
                        syncRate(11, "EUR", "2026-11-10", "1.1217", source = "manual"),
                        syncRate(12, "EUR", "2026-11-09", "1.1100"),
                        syncRate(13, "GBP", "2026-11-10", "1.2658", deletedAt = Stamp),
                        syncRate(14, "EUR", "2026-11-12", "9.9999", deletedAt = Stamp),
                        syncRate(15, "CHF", "2026-11-10", "1.1000"),
                        syncRate(16, "EUR", "2026-11-10", "7.7000", deletedAt = Stamp),
                    ),
                ).toRows(Ledger),
                "c0", Stamp,
            )
        }
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse {
                pulls.incrementAndGet()
                return page()
            }
        }
        viewModel = CurrenciesViewModel(database.reads(), CurrencyWrites(harness.writer(), MirrorStore(database)), syncFor(source, database))
        watching = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { viewModel.items.collect { } }
        harness.until { viewModel.items.value != null }
    }

    @After
    fun close() {
        watching.cancel()
        harness.close()
    }

    private fun finished() = harness.until { !viewModel.view.value.saving && !viewModel.view.value.refreshing }

    private fun pulled() {
        harness.until { pulls.get() >= 1 }
        Thread.sleep(300)
    }

    private fun add(code: String) {
        viewModel.startAdd()
        viewModel.choose(code)
        viewModel.add()
    }

    @Test
    fun theListFollowsTheMirrorByCodeWithTheNewestRateByDateAndNothingSent() {
        val items = viewModel.items.value!!
        assertEquals(listOf("EUR", "GBP"), items.map { it.code })
        // The newest DATE wins (not the last stored), a removed rate counts for nothing (a removed newer one does not hide
        // an older one), and a removed currency is not listed.
        assertEquals("1.1217", items[0].latest?.rate)
        assertEquals("manual", items[0].latest?.source)
        assertNull(items[1].latest)
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun aRemovedRateOfTheNewestDayIsNotReadAsTheNewestRate() {
        val newest = runBlocking { harness.database.reads().newestRates(Ledger).first() }
        assertEquals(listOf("CHF" to "1.1000", "EUR" to "1.1217"), newest.map { it.code to it.rate }.sortedBy { it.first })
    }

    @Test
    fun theAddSheetOpensEmptyAndClosesWithItsErrorGone() {
        assertNull(viewModel.view.value.form)
        viewModel.startAdd()
        assertEquals(AddCurrencyForm(), viewModel.view.value.form)
        viewModel.showList()
        assertEquals(AddCurrencyForm(picking = true), viewModel.view.value.form)
        viewModel.choose("JPY")
        assertEquals(AddCurrencyForm(code = "JPY"), viewModel.view.value.form)
        viewModel.showList()
        viewModel.hideList()
        assertEquals(AddCurrencyForm(code = "JPY"), viewModel.view.value.form)
        viewModel.closeForm()
        assertNull(viewModel.view.value.form)
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun addingPinsTheCurrencyThenFetchesItsRateClosesAndPulls() {
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY")) }
        harness.route(RefreshRoute) { answerRefresh() }
        add("JPY")
        finished()
        val (pin, refresh) = harness.recorded
        assertEquals("POST", pin.method)
        assertEquals(CurrenciesRoute, pin.target)
        assertEquals("""{"code":"JPY"}""", pin.body)
        assertTrue(KeyPattern.matches(pin.idempotencyKey.orEmpty()))
        assertEquals("POST", refresh.method)
        assertEquals(RefreshRoute, refresh.target)
        assertEquals("""{"code":"JPY"}""", refresh.body)
        assertTrue(KeyPattern.matches(refresh.idempotencyKey.orEmpty()))
        assertNotEquals(pin.idempotencyKey, refresh.idempotencyKey)
        assertNull(viewModel.view.value.form)
        assertEquals(CurrencyNotice.Added("JPY"), viewModel.view.value.notice)
        harness.until { "JPY" in viewModel.items.value!!.map { it.code } }
        pulled()
    }

    @Test
    fun theNewCurrencyIsListedAtOnceFromTheAnswerBeforeAnyPull() {
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY", rated(20, "JPY", "2026-11-11", "0.0067"))) }
        harness.route(RefreshRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        harness.until { viewModel.items.value!!.any { it.code == "JPY" } }
        assertEquals("0.0067", viewModel.items.value!!.single { it.code == "JPY" }.latest?.rate)
        assertTrue(runBlocking { harness.database.dao().allCurrencies(Ledger) }.any { it.id == id(3) })
    }

    @Test
    fun aRateFetchThatFailsAfterTheAddDoesNotFailTheAdd() {
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY")) }
        harness.route(RefreshRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        assertNull(viewModel.view.value.error)
        assertNull(viewModel.view.value.form)
        assertEquals(CurrencyNotice.Added("JPY"), viewModel.view.value.notice)
    }

    @Test
    fun addingWithNothingChosenSendsNothing() {
        viewModel.startAdd()
        viewModel.add()
        assertFalse(viewModel.view.value.saving)
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun aRefusedAddKeepsTheSheetSaysTheServersSentenceAndBringsAPull() {
        harness.route(CurrenciesRoute) { problem(409, "That currency is already added.") }
        add("JPY")
        finished()
        assertEquals(WriteError.Rejected("That currency is already added."), viewModel.view.value.error)
        assertEquals(AddCurrencyForm(code = "JPY"), viewModel.view.value.form)
        assertEquals(1, harness.recorded.size)
        pulled()
    }

    @Test
    fun aViewerIsToldTheyMayNotChangeTheLedgerAndNothingIsPulled() {
        harness.route(CurrenciesRoute) { problem(403, "no") }
        add("JPY")
        finished()
        assertEquals(WriteError.Forbidden, viewModel.view.value.error)
        assertEquals(0, pulls.get())
    }

    @Test
    fun choosingAnotherCurrencyClearsTheError() {
        harness.route(CurrenciesRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.choose("CAD")
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun theSameCurrencyKeepsItsKeyAfterAFailureAndAnotherGetsANewOne() {
        harness.route(CurrenciesRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        viewModel.add()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.choose("CAD")
        viewModel.add()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun noConnectionKeepsTheSheetAndTheChoiceAndSaysSo() {
        val database = harness.database
        val offline = CurrenciesViewModel(
            database.reads(), CurrencyWrites(harness.writer(harness.closedOrigin()), MirrorStore(database)),
            syncFor(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int) = page() }, database),
        )
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { offline.items.collect { } }
        harness.until { offline.items.value != null }
        offline.startAdd()
        offline.choose("JPY")
        offline.add()
        harness.until { !offline.view.value.saving }
        collecting.cancel()
        assertEquals(AddCurrencyForm(code = "JPY"), offline.view.value.form)
        assertEquals(WriteError.Offline, offline.view.value.error)
        assertNull(offline.view.value.notice)
    }

    @Test
    fun aSecondTapWhileAddingSendsNothingMore() {
        harness.delayMillis = 400
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY")) }
        harness.route(RefreshRoute) { answerRefresh() }
        add("JPY")
        assertTrue(viewModel.view.value.saving)
        viewModel.add()
        viewModel.closeForm()
        assertEquals(AddCurrencyForm(code = "JPY"), viewModel.view.value.form)
        finished()
        assertEquals(2, harness.recorded.size)
    }

    @Test
    fun refreshingAsksForEveryCurrencyThenSaysWhatItDidAndPulls() {
        harness.route(RefreshRoute) { answerRefresh(updated = 2, kept = 1, failed = listOf("GBP")) }
        viewModel.refreshRates()
        assertTrue(viewModel.view.value.refreshing || harness.recorded.isNotEmpty())
        finished()
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals(RefreshRoute, sent.target)
        assertEquals("{}", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals(CurrencyNotice.Refreshed(RefreshRatesResult(2, 1, listOf("GBP"))), viewModel.view.value.notice)
        assertNull(viewModel.view.value.error)
        pulled()
    }

    @Test
    fun aSecondRefreshAfterTheFirstDoneUsesANewKey() {
        harness.route(RefreshRoute) { answerRefresh() }
        viewModel.refreshRates()
        finished()
        viewModel.refreshRates()
        harness.until { harness.recorded.size == 2 }
        finished()
        assertNotEquals(harness.recorded[0].idempotencyKey, harness.recorded[1].idempotencyKey)
    }

    @Test
    fun aRefreshThatFailedIsTriedAgainWithTheSameKeyAndSaysWhy() {
        harness.route(RefreshRoute) { harness.json(500, "{}") }
        viewModel.refreshRates()
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        assertNull(viewModel.view.value.notice)
        viewModel.refreshRates()
        harness.until { harness.recorded.size == 2 }
        finished()
        assertEquals(harness.recorded[0].idempotencyKey, harness.recorded[1].idempotencyKey)
        assertEquals(0, pulls.get())
    }

    @Test
    fun aSecondTapWhileRefreshingSendsNothingMore() {
        harness.delayMillis = 400
        harness.route(RefreshRoute) { answerRefresh() }
        viewModel.refreshRates()
        assertTrue(viewModel.view.value.refreshing)
        viewModel.refreshRates()
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun aCurrencyAddedAgainLaterDoesNotReplayTheFirstKey() {
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY")) }
        harness.route(RefreshRoute) { answerRefresh() }
        add("JPY")
        finished()
        add("JPY")
        finished()
        val pins = harness.recorded.filter { it.target == CurrenciesRoute }
        assertEquals(2, pins.size)
        assertNotEquals(pins[0].idempotencyKey, pins[1].idempotencyKey)
    }

    @Test
    fun aSheetClosedAndOpenedAgainDoesNotReplayTheKeyOfTheFailedTry() {
        harness.route(CurrenciesRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        viewModel.closeForm()
        add("JPY")
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun aNewSheetOpenedOverAFailedTryHasNoProblemInIt() {
        harness.route(CurrenciesRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.startAdd()
        assertNull(viewModel.view.value.error)
        assertEquals(AddCurrencyForm(), viewModel.view.value.form)
    }

    @Test
    fun aRefreshTheServerSaysIsStaleBringsAPull() {
        harness.route(RefreshRoute) { problem(409, "Try again.") }
        viewModel.refreshRates()
        finished()
        assertEquals(WriteError.Rejected("Try again."), viewModel.view.value.error)
        pulled()
    }

    @Test
    fun aViewerRefreshingIsToldAndNothingIsPulled() {
        harness.route(RefreshRoute) { problem(403, "no") }
        viewModel.refreshRates()
        finished()
        assertEquals(WriteError.Forbidden, viewModel.view.value.error)
        assertEquals(0, pulls.get())
    }

    @Test
    fun aRetryDoesNotShowTheOldProblemWhileItIsSent() {
        harness.route(CurrenciesRoute) { harness.json(500, "{}") }
        add("JPY")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        harness.delayMillis = 400
        viewModel.add()
        assertTrue(viewModel.view.value.saving)
        assertNull(viewModel.view.value.error)
        finished()
    }

    @Test
    fun nothingCanBeChosenOrOpenedWhileAnAddIsOut() {
        harness.delayMillis = 400
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY")) }
        harness.route(RefreshRoute) { answerRefresh() }
        add("JPY")
        assertTrue(viewModel.view.value.saving)
        viewModel.choose("CAD")
        viewModel.showList()
        assertEquals(AddCurrencyForm(code = "JPY"), viewModel.view.value.form)
        finished()
    }

    @Test
    fun aRefreshIsNotSentWhileAnAddIsOutAndAnAddIsNotSentWhileARefreshIsOut() {
        harness.delayMillis = 400
        harness.route(CurrenciesRoute) { answerPin(pinned(3, "JPY")) }
        harness.route(RefreshRoute) { answerRefresh() }
        add("JPY")
        viewModel.refreshRates()
        assertFalse(viewModel.view.value.refreshing)
        finished()
        assertEquals(listOf(CurrenciesRoute, RefreshRoute), harness.recorded.map { it.target })
        harness.recorded.clear()
        viewModel.refreshRates()
        viewModel.startAdd()
        viewModel.choose("CAD")
        viewModel.add()
        assertFalse(viewModel.view.value.saving)
        finished()
        assertEquals(listOf(RefreshRoute), harness.recorded.map { it.target })
    }

    // The currency sheet: setting a rate and deleting the currency.

    private fun euro() = viewModel.items.value!!.single { it.code == "EUR" }

    private fun answerRate(date: String, rate: String, version: Int = 1, status: Int = 201) = harness.json(
        status,
        ApiJson.encodeToString(
            app.ledgerline.api.ExchangeRate.serializer(),
            app.ledgerline.api.ExchangeRate(id(30), Ledger, "EUR", date, rate, "manual", version, Stamp, Stamp),
        ),
    )

    private fun setRate(typed: String) {
        viewModel.open(euro())
        viewModel.changeRate(typed)
        viewModel.saveRate()
    }

    @Test
    fun aCurrencysSheetOpensWithTheNewestRateReadBaseFirstAndNoNoticeOrProblem() {
        viewModel.open(euro())
        assertEquals(CurrencySheet("EUR", app.ledgerline.android.ui.editor.invertRate("1.1217")), viewModel.view.value.sheet)
        assertFalse(viewModel.view.value.deleteAsk)
        viewModel.closeSheet()
        assertNull(viewModel.view.value.sheet)
        viewModel.open(viewModel.items.value!!.single { it.code == "GBP" })
        assertEquals(CurrencySheet("GBP", ""), viewModel.view.value.sheet)
    }

    @Test
    fun openingASheetForgetsTheNoticeAndTheProblemOfBefore() {
        harness.route(RefreshRoute) { harness.json(500, "{}") }
        viewModel.refreshRates()
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.open(euro())
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun openingASheetForgetsTheNoticeOfBefore() {
        harness.route(RefreshRoute) { answerRefresh() }
        viewModel.refreshRates()
        finished()
        assertNotNull(viewModel.view.value.notice)
        viewModel.open(euro())
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun aSheetClosedAndOpenedAgainDoesNotReplayTheKeyOfTheFailedRate() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        setRate("2")
        finished()
        viewModel.closeSheet()
        setRate("2")
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun aSheetCannotBeOpenedWhileATryIsOut() {
        harness.delayMillis = 400
        viewModel.today = { "2026-12-17" }
        harness.route(RatesRoute) { answerRate("2026-12-17", "0.5") }
        setRate("2")
        assertTrue(viewModel.view.value.saving)
        viewModel.open(viewModel.items.value!!.single { it.code == "GBP" })
        assertEquals("EUR", viewModel.view.value.sheet!!.code)
        finished()
    }

    @Test
    fun closingTheSheetForgetsTheProblemOfAFailedTry() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        setRate("2")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.closeSheet()
        assertNull(viewModel.view.value.error)
        assertNull(viewModel.view.value.sheet)
    }

    @Test
    fun typingAfterAFailedTryClearsTheError() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        setRate("2")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.changeRate("3")
        assertNull(viewModel.view.value.error)
        assertEquals("3", viewModel.view.value.sheet!!.rate)
    }

    @Test
    fun theKeyOfARateFollowsTheCurrencyTheDayTheRateAndTheStoredVersion() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        viewModel.today = { "2026-12-17" }
        setRate("2")
        finished()
        // Another currency, the same day and rate.
        viewModel.open(viewModel.items.value!!.single { it.code == "GBP" })
        viewModel.changeRate("2")
        viewModel.saveRate()
        finished()
        // The same currency and rate on another day.
        viewModel.today = { "2026-12-18" }
        viewModel.open(euro())
        viewModel.changeRate("2")
        viewModel.saveRate()
        finished()
        // The same day and rate, but the stored rate it edits has moved on (a pull brought a newer version).
        viewModel.today = { "2026-11-10" }
        viewModel.open(euro())
        viewModel.changeRate("2")
        viewModel.saveRate()
        finished()
        runBlocking {
            val stored = harness.database.dao().allRates(Ledger).single { it.id == id(11) }
            harness.database.dao().putRates(listOf(stored.copy(version = 2)))
        }
        harness.until { euro().latest?.version == 2 }
        viewModel.saveRate()
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(5, keys.size)
        assertEquals(5, keys.toSet().size)
    }

    @Test
    fun typingARateKeepsItAndClearsTheProblemAndTheError() {
        viewModel.open(euro())
        viewModel.changeRate("abc")
        viewModel.saveRate()
        assertTrue(viewModel.view.value.sheet!!.problem)
        viewModel.changeRate("123")
        assertEquals(CurrencySheet("EUR", "123", problem = false), viewModel.view.value.sheet)
    }

    @Test
    fun aRateThatIsNotAPositiveNumberSendsNothingAndSaysSo() {
        for (typed in listOf("", "   ", "0", "0.0", ".", "abc", "1.2.3", "-5", "1,5")) {
            viewModel.open(euro())
            viewModel.changeRate(typed)
            viewModel.saveRate()
            assertTrue(typed, viewModel.view.value.sheet!!.problem)
            assertFalse(viewModel.view.value.saving)
        }
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun aRateForANewDayIsMadeWithTheRateStoredInverted() {
        viewModel.today = { "2026-12-17" }
        harness.route(RatesRoute) { answerRate("2026-12-17", "1.25") }
        setRate(".8")
        finished()
        val sent = harness.recorded.single()
        assertEquals("PUT", sent.method)
        assertEquals(RatesRoute, sent.target)
        assertEquals("""{"code":"EUR","date":"2026-12-17","rate":"1.25"}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals("Bearer tok", harness.tokens.single())
        assertNull(viewModel.view.value.sheet)
        assertEquals(CurrencyNotice.RateSaved, viewModel.view.value.notice)
        harness.until { euro().latest?.rate == "1.25" }
        assertEquals("manual", euro().latest?.source)
    }

    @Test
    fun aRateSetOnTheDayOfTheStoredOneEditsItWithItsVersion() {
        viewModel.today = { "2026-11-10" }
        harness.route(RatesRoute) { answerRate("2026-11-10", "0.5", version = 2, status = 200) }
        setRate("2")
        finished()
        assertEquals("""{"code":"EUR","date":"2026-11-10","rate":"0.5","expectedVersion":1}""", harness.recorded.single().body)
        harness.until { euro().latest?.rate == "0.5" }
    }

    @Test
    fun aRateSetOnAnotherDayThanTheStoredOneMakesANewOne() {
        viewModel.today = { "2026-11-11" }
        harness.route(RatesRoute) { answerRate("2026-11-11", "0.5") }
        setRate("2")
        finished()
        assertEquals("""{"code":"EUR","date":"2026-11-11","rate":"0.5"}""", harness.recorded.single().body)
    }

    @Test
    fun aCurrencyWithNoRateGetsItsFirstOne() {
        viewModel.today = { "2026-12-17" }
        harness.route(RatesRoute) { answerRate("2026-12-17", "0.01") }
        viewModel.open(viewModel.items.value!!.single { it.code == "GBP" })
        viewModel.changeRate("100")
        viewModel.saveRate()
        finished()
        assertEquals("""{"code":"GBP","date":"2026-12-17","rate":"0.01"}""", harness.recorded.single().body)
    }

    @Test
    fun noConnectionKeepsTheSheetAndTheTypedRate() {
        val database = harness.database
        val offline = CurrenciesViewModel(
            database.reads(), CurrencyWrites(harness.writer(harness.closedOrigin()), MirrorStore(database)),
            syncFor(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int) = page() }, database),
        )
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { offline.items.collect { } }
        harness.until { offline.items.value != null }
        offline.open(offline.items.value!!.single { it.code == "EUR" })
        offline.changeRate("2")
        offline.saveRate()
        harness.until { !offline.view.value.saving }
        collecting.cancel()
        assertEquals(CurrencySheet("EUR", "2"), offline.view.value.sheet)
        assertEquals(WriteError.Offline, offline.view.value.error)
        assertNull(offline.view.value.notice)
    }

    @Test
    fun aRefusedRateKeepsTheSheetSaysTheServersSentenceAndBringsAPull() {
        harness.route(RatesRoute) { problem(409, "That rate changed. Reopen it.") }
        setRate("2")
        finished()
        assertEquals(WriteError.Rejected("That rate changed. Reopen it."), viewModel.view.value.error)
        assertEquals(CurrencySheet("EUR", "2"), viewModel.view.value.sheet)
        pulled()
    }

    @Test
    fun aViewerSettingARateIsToldAndNothingIsPulled() {
        harness.route(RatesRoute) { problem(403, "no") }
        setRate("2")
        finished()
        assertEquals(WriteError.Forbidden, viewModel.view.value.error)
        assertEquals(0, pulls.get())
    }

    @Test
    fun theSameRateKeepsItsKeyAfterAFailureAndAChangedRateGetsAnother() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        setRate("2")
        finished()
        viewModel.saveRate()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.changeRate("3")
        viewModel.saveRate()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun aSecondTapWhileSavingSendsNothingMoreAndTheSheetStaysOpen() {
        harness.delayMillis = 400
        viewModel.today = { "2026-12-17" }
        harness.route(RatesRoute) { answerRate("2026-12-17", "0.5") }
        setRate("2")
        assertTrue(viewModel.view.value.saving)
        viewModel.saveRate()
        viewModel.closeSheet()
        viewModel.askDelete()
        viewModel.changeRate("5")
        assertEquals(CurrencySheet("EUR", "2"), viewModel.view.value.sheet)
        assertFalse(viewModel.view.value.deleteAsk)
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun aRateIsNotSentWhileARefreshIsOut() {
        harness.delayMillis = 400
        harness.route(RefreshRoute) { answerRefresh() }
        viewModel.refreshRates()
        viewModel.open(euro())
        viewModel.changeRate("2")
        viewModel.saveRate()
        finished()
        assertEquals(listOf(RefreshRoute), harness.recorded.map { it.target })
    }

    @Test
    fun theSheetClosesWhenItsCurrencyIsRemovedElsewhere() {
        viewModel.open(euro())
        viewModel.askDelete()
        assertNotNull(viewModel.view.value.sheet)
        assertTrue(viewModel.view.value.deleteAsk)
        runBlocking {
            val row = harness.database.dao().allCurrencies(Ledger).single { it.code == "EUR" }
            harness.database.dao().putCurrencies(listOf(row.copy(version = 2, deletedAt = Stamp)))
        }
        harness.until { viewModel.view.value.sheet == null }
        assertFalse(viewModel.view.value.deleteAsk)
    }

    @Test
    fun theDeleteQuestionForgetsTheProblemOfAFailedTry() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        setRate("2")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.askDelete()
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun aDeleteIsNotSentWhileARateIsBeingSaved() {
        harness.delayMillis = 400
        viewModel.today = { "2026-12-17" }
        harness.route(RatesRoute) { answerRate("2026-12-17", "0.5") }
        harness.route(EuroRoute) { harness.json(204, "") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.changeRate("2")
        viewModel.saveRate()
        assertTrue(viewModel.view.value.saving)
        viewModel.confirmDelete()
        finished()
        assertEquals(listOf(RatesRoute), harness.recorded.map { it.target })
    }

    @Test
    fun aDeleteForgetsTheProblemOfARateThatFailedUnderItsQuestion() {
        harness.route(RatesRoute) { harness.json(500, "{}") }
        harness.route(EuroRoute) { harness.json(204, "") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.changeRate("2")
        viewModel.saveRate()
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        harness.delayMillis = 400
        viewModel.confirmDelete()
        assertTrue(viewModel.view.value.saving)
        assertNull(viewModel.view.value.error)
        finished()
    }

    @Test
    fun aDeleteTriedAgainAfterTheCurrencyMovedOnGetsANewKey() {
        harness.route(EuroRoute) { harness.json(500, "{}") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.confirmDelete()
        finished()
        runBlocking {
            val row = harness.database.dao().allCurrencies(Ledger).single { it.code == "EUR" }
            harness.database.dao().putCurrencies(listOf(row.copy(version = 2)))
        }
        harness.until { euro().row.version == 2 }
        viewModel.askDelete()
        viewModel.confirmDelete()
        harness.until { harness.recorded.size == 2 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertNotEquals(keys[0], keys[1])
        assertEquals("""{"expectedVersion":2}""", harness.recorded[1].body)
    }

    @Test
    fun closingTheSheetClosesItsQuestionAndForgetsTheProblem() {
        viewModel.open(euro())
        viewModel.askDelete()
        assertTrue(viewModel.view.value.deleteAsk)
        viewModel.closeSheet()
        assertNull(viewModel.view.value.sheet)
        assertFalse(viewModel.view.value.deleteAsk)
    }

    @Test
    fun theDeleteQuestionOpensAndClosesAndNeedsASheet() {
        viewModel.askDelete()
        assertFalse(viewModel.view.value.deleteAsk)
        viewModel.open(euro())
        viewModel.askDelete()
        assertTrue(viewModel.view.value.deleteAsk)
        viewModel.dismissDelete()
        assertFalse(viewModel.view.value.deleteAsk)
        assertNotNull(viewModel.view.value.sheet)
    }

    @Test
    fun deletingSendsTheVersionClosesEverythingSaysSoAndTheCurrencyLeavesTheListButItsRatesStay() {
        harness.route(EuroRoute) { harness.json(204, "") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.confirmDelete()
        finished()
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals(EuroRoute, sent.target)
        assertEquals("""{"expectedVersion":1}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertNull(viewModel.view.value.sheet)
        assertFalse(viewModel.view.value.deleteAsk)
        assertEquals(CurrencyNotice.Deleted("EUR"), viewModel.view.value.notice)
        harness.until { viewModel.items.value!!.none { it.code == "EUR" } }
        assertTrue(runBlocking { harness.database.dao().allRates(Ledger) }.any { it.code == "EUR" })
        assertEquals(2, runBlocking { harness.database.dao().allCurrencies(Ledger) }.single { it.code == "EUR" }.version)
    }

    @Test
    fun deletingNeedsTheQuestionFirst() {
        viewModel.open(euro())
        viewModel.confirmDelete()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun aRefusedDeleteKeepsTheSheetSaysWhyAndBringsAPull() {
        harness.route(EuroRoute) { problem(409, "That currency changed.") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.confirmDelete()
        finished()
        assertEquals(WriteError.Rejected("That currency changed."), viewModel.view.value.error)
        assertNotNull(viewModel.view.value.sheet)
        assertFalse(viewModel.view.value.deleteAsk)
        assertTrue(viewModel.items.value!!.any { it.code == "EUR" })
        pulled()
    }

    @Test
    fun aViewerDeletingIsToldAndNothingIsPulled() {
        harness.route(EuroRoute) { problem(403, "no") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.confirmDelete()
        finished()
        assertEquals(WriteError.Forbidden, viewModel.view.value.error)
        assertEquals(0, pulls.get())
    }

    @Test
    fun aDeleteThatFailedIsTriedAgainWithTheSameKey() {
        harness.route(EuroRoute) { harness.json(500, "{}") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.confirmDelete()
        finished()
        viewModel.askDelete()
        viewModel.confirmDelete()
        harness.until { harness.recorded.size == 2 }
        finished()
        assertEquals(harness.recorded[0].idempotencyKey, harness.recorded[1].idempotencyKey)
        assertEquals(WriteError.Failed, viewModel.view.value.error)
    }

    @Test
    fun aSecondDeleteWhileOneIsOutSendsNothingMore() {
        harness.delayMillis = 400
        harness.route(EuroRoute) { harness.json(204, "") }
        viewModel.open(euro())
        viewModel.askDelete()
        viewModel.confirmDelete()
        assertTrue(viewModel.view.value.saving)
        viewModel.confirmDelete()
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun theNoticeIsDismissedAndAnOpenedSheetForgetsIt() {
        harness.route(RefreshRoute) { answerRefresh() }
        viewModel.refreshRates()
        finished()
        assertTrue(viewModel.view.value.notice != null)
        viewModel.dismissNotice()
        assertNull(viewModel.view.value.notice)
        viewModel.refreshRates()
        finished()
        viewModel.startAdd()
        assertNull(viewModel.view.value.notice)
    }
}
