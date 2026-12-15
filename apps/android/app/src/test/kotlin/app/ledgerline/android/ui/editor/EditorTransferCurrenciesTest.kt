package app.ledgerline.android.ui.editor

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
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.OutboxRow
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.outbox.rejected
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.HoldableSource
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeTokenProtector
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.android.ui.clients.StoredRate
import app.ledgerline.android.ui.clients.rateLookups
import app.ledgerline.android.ui.clients.routeRates
import app.ledgerline.api.ApiJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val Ledger = "ledger-a"
private const val Today = "2026-10-22"

/**
 * A transfer between accounts in two currencies on the phone (the web's transfer form): the amount that arrives, the rate
 * where neither side is dollars, what is sent and what is shown while it waits to be sent. The editor runs over the real
 * mirror and outbox and a mock server for the rate look-up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EditorTransferCurrenciesTest {
    private val harness = OnlineHarness()
    private val memory = FakeFormMemory()
    private val clock = FakeWallClock(Instant.parse("2026-10-22T15:00:00Z"))
    private lateinit var outbox: OutboxStore
    private var sessions = 0
    private val handle = androidx.lifecycle.SavedStateHandle()

    // Accounts: 1 Checking and 2 Cash in dollars, 3 Euros and 7 Euro savings in euros, 4 Pounds, 5 Old (archived euros),
    // 6 a client's balance account, 8 Yen (no decimals).
    @Before
    fun open() {
        harness.open()
        outbox = outboxFor(harness.database, clock)
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(
                    accounts = listOf(
                        account(1, name = "Checking"), account(2, name = "Cash"),
                        account(3, name = "Euros", currency = "EUR"), account(4, name = "Pounds", currency = "GBP"),
                        account(5, name = "Old", currency = "EUR", archived = true),
                        account(6, name = "Client balance", currency = "EUR").copy(contactId = id(99)),
                        account(7, name = "Euro savings", currency = "EUR"), account(8, name = "Yen", currency = "JPY"),
                    ),
                    tags = listOf(tag(30, name = "work")),
                    transactions = listOf(
                        entry(40, accountN = 1, amount = -500, kind = "transfer", payee = null).copy(transferId = "t1"),
                        entry(41, accountN = 2, amount = 500, kind = "transfer", payee = null).copy(transferId = "t1"),
                        // t6: euros to pounds, saved at 1.08 (neither side is dollars); t7: dollars to euros.
                        entry(50, accountN = 3, amount = -10_000, kind = "transfer", payee = null)
                            .copy(transferId = "t6", amount = app.ledgerline.api.Money(-10_000, "EUR"), fxRate = "1.08", date = "2026-10-20"),
                        entry(51, accountN = 4, amount = 8_600, kind = "transfer", payee = null)
                            .copy(transferId = "t6", amount = app.ledgerline.api.Money(8_600, "GBP"), fxRate = "1.25", date = "2026-10-20"),
                        entry(52, accountN = 1, amount = -5_000, kind = "transfer", payee = null).copy(transferId = "t7", date = "2026-10-20"),
                        entry(53, accountN = 3, amount = 4_500, kind = "transfer", payee = null)
                            .copy(transferId = "t7", amount = app.ledgerline.api.Money(4_500, "EUR"), date = "2026-10-20"),
                    ),
                ).toRows(Ledger),
                "c", Stamp,
            )
        }
    }

    @After
    fun close() = harness.close()

    private fun editor(saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()): EditorViewModel {
        val database = harness.database
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        // Signed out, so a save only fills the outbox and nothing is sent; the rate look-ups use the harness's signed-in session.
        val signedOut = SessionManager(FakeTokenProtector(), FakeClock())
        val sync = SyncCoordinator(signedOut, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, signedOut), engine, FakeScheduler(), choice, FakeClock())
        return EditorViewModel(
            database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, memory, clock,
            CategoryWrites(harness.writer(), MirrorStore(database)), TagWrites(harness.writer(), MirrorStore(database)), RateReads(harness.reader()), saved,
        )
    }

    private suspend fun EditorViewModel.opened(target: EditorTarget, session: String = "s${++sessions}"): EditorState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private suspend fun EditorViewModel.saved() = withTimeout(5_000) { state.first { it?.done == true || it?.errors?.isNotEmpty() == true }!! }

    private suspend fun rows() = harness.database.outbox().all()

    private fun body(row: OutboxRow) = ApiJson.parseToJsonElement(row.body).jsonObject

    /** A new transfer from [from] to [to] with what was typed; the To account is chosen in its own step, as on the screen. */
    private suspend fun newTransfer(from: Int, to: Int, amount: String = "50", received: String = "", typedRate: String = "", saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()): EditorViewModel {
        val vm = editor(saved)
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(from), amount = amount) }
        vm.update { it.copy(toAccountId = id(to)) }
        if (received.isNotEmpty() || typedRate.isNotEmpty()) vm.update { it.copy(received = received, rateTyped = typedRate) }
        return vm
    }

    private fun EditorViewModel.stored() = state.value!!.cross?.stored

    private fun EditorViewModel.waitForStored() = harness.until { stored().let { it != null && it != StoredRate.Looking } }

    // The To list.
    @Test
    fun aNewTransferOffersEveryOtherUsableAccountWhateverItsCurrency() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(1)) }
        assertEquals(listOf("Cash", "Euro savings", "Euros", "Pounds", "Yen"), vm.state.value!!.toAccounts.map { it.label })
        assertEquals(listOf("USD", "EUR", "EUR", "GBP", "JPY"), vm.state.value!!.toAccounts.map { it.currency })
    }

    @Test
    fun anOpenedTransferOffersEveryOtherUsableAccountInBothFieldsToo() = runBlocking {
        val state = editor().opened(EditorTarget.Transfer("t1"))
        assertEquals(listOf("Cash", "Euro savings", "Euros", "Pounds", "Yen"), state.toAccounts.map { it.label })
        assertEquals(listOf("Cash", "Checking", "Euro savings", "Euros", "Pounds", "Yen"), state.accounts.map { it.label })
    }

    // What the form holds.
    @Test
    fun twoAccountsInOneCurrencyAddNothingToTheForm() = runBlocking {
        val vm = newTransfer(1, 2)
        assertNull(vm.state.value!!.cross)
    }

    @Test
    fun twoCurrenciesAddWhatArrivesAndTheAccountsCurrencies() = runBlocking {
        val vm = newTransfer(1, 3, amount = "50", received = "45")
        val cross = vm.state.value!!.cross!!
        assertEquals(listOf("USD", "EUR", "50", "45"), listOf(cross.from, cross.to, cross.sent, cross.received))
    }

    @Test
    fun noRateIsLookedUpWhenOneSideIsDollarsOrBothAreTheSameCurrency() = runBlocking {
        harness.routeRates(mapOf(Today to "1.1"))
        newTransfer(1, 3, received = "45")
        newTransfer(3, 1, received = "55")
        newTransfer(3, 7)
        assertTrue(harness.quiet())
        assertTrue(harness.rateLookups().isEmpty())
    }

    // Saving.
    @Test
    fun aTransferBetweenTwoCurrenciesWithoutWhatArrivedIsNotSaved() = runBlocking {
        val vm = newTransfer(1, 3)
        vm.save()
        assertEquals(setOf(FormError.ReceivedMissing), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun whatArrivedMustBeAnAmountAboveZeroInTheReceivingCurrencysDecimals() = runBlocking {
        val vm = newTransfer(1, 3, received = "0")
        vm.save()
        assertEquals(setOf(FormError.ReceivedZero), vm.saved().errors)
        vm.update { it.copy(received = "1.005") }
        vm.save()
        assertEquals(setOf(FormError.ReceivedTooPrecise), vm.saved().errors)
        vm.update { it.copy(received = "abc") }
        vm.save()
        assertEquals(setOf(FormError.ReceivedInvalid), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aTransferToAnotherCurrencySendsWhatArrivedInItsOwnCurrency() = runBlocking {
        val vm = newTransfer(1, 3, amount = "50", received = "45.50")
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transfer.create", row.type)
        assertEquals(
            """{"fromAccountId":"${id(1)}","toAccountId":"${id(3)}","amount":{"amount":5000,"currency":"USD"},"receivedAmount":{"amount":4550,"currency":"EUR"},"date":"$Today","time":null,"note":null}""",
            row.body,
        )
    }

    @Test
    fun whatArrivedIsReadInTheReceivingCurrencysOwnDecimals() = runBlocking {
        val vm = newTransfer(1, 8, amount = "10.00", received = "1500")
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"amount":1500,"currency":"JPY"}""", body(rows().single())["receivedAmount"].toString())
    }

    @Test
    fun theTagsAndNoteOfATransferBetweenTwoCurrenciesAreSentToo() = runBlocking {
        val vm = newTransfer(1, 3, received = "45")
        vm.update { it.copy(note = "rent", tagIds = listOf(id(30))) }
        vm.save()
        assertTrue(vm.saved().done)
        val sent = body(rows().single())
        assertEquals("rent", sent["note"]!!.jsonPrimitive.content)
        assertEquals("""["${id(30)}"]""", sent["tagIds"].toString())
    }

    @Test
    fun aTransferInOneCurrencyIgnoresAnAmountReceivedLeftOverFromAnotherChoice() = runBlocking {
        val vm = newTransfer(1, 3, received = "45", typedRate = "0.9")
        vm.update { it.copy(toAccountId = id(2)) }
        vm.save()
        assertTrue(vm.saved().done)
        val sent = body(rows().single())
        assertNull(sent["receivedAmount"])
        assertNull(sent["fxRate"])
    }

    // The rate where neither side is dollars.
    @Test
    fun neitherSideDollarsLooksUpTheSentCurrencysStoredRateOnTheTransfersDate() = runBlocking {
        harness.routeRates(mapOf(Today to "1.0800000000"))
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        assertEquals(listOf("/api/v1/ledgers/ledger-a/exchange-rates/lookup?code=EUR&date=$Today"), harness.rateLookups())
        assertEquals(StoredRate.Found("1.0800000000", "2026-11-07"), vm.stored())
        vm.save()
        assertTrue(vm.saved().done)
        val sent = body(rows().single())
        assertEquals("""{"amount":8600,"currency":"GBP"}""", sent["receivedAmount"].toString())
        assertNull(sent["fxRate"])
    }

    @Test
    fun aRateTypedByHandIsSentAsTheStoredInverse() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = newTransfer(3, 4, amount = "100", received = "86", typedRate = "0.9")
        vm.waitForStored()
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("1.1111111111", body(rows().single())["fxRate"]!!.jsonPrimitive.content)
    }

    @Test
    fun aRateTypedWhereOneSideIsDollarsIsNotSent() = runBlocking {
        val vm = newTransfer(1, 3, received = "45", typedRate = "0.9")
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["fxRate"])
    }

    @Test
    fun noStoredRateAndNoneTypedStopsTheSaveUntilOneIsSet() = runBlocking {
        harness.routeRates(mapOf(Today to null))
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        assertEquals(StoredRate.Missing, vm.stored())
        vm.save()
        assertEquals(setOf(FormError.RateMissing), vm.saved().errors)
        assertTrue(rows().isEmpty())
        vm.update { it.copy(rateTyped = "0.9") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("1.1111111111", body(rows().single())["fxRate"]!!.jsonPrimitive.content)
    }

    @Test
    fun aTypedRateThatCannotBeStoredStopsTheSaveEvenWhenOneIsStored() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = newTransfer(3, 4, amount = "100", received = "86", typedRate = "abc")
        vm.waitForStored()
        vm.save()
        assertEquals(setOf(FormError.RateInvalid), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aLookUpThatFailedDoesNotStopTheSaveBecauseTheServerDecides() = runBlocking {
        harness.routeRates(emptyMap(), status = 500)
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        assertEquals(StoredRate.Unavailable, vm.stored())
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["fxRate"])
    }

    @Test
    fun typingMoreDoesNotAskForTheRateAgain() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        // What the first look-up caused has been taken; from here nothing more may arrive.
        while (!harness.quiet()) Unit
        val asked = harness.rateLookups().size
        vm.update { it.copy(amount = "120") }
        vm.update { it.copy(received = "103", note = "x") }
        assertTrue(harness.quiet())
        assertEquals(asked, harness.rateLookups().size)
    }

    @Test
    fun theRateLineDoesNotShowTheOldDaysRateWhileTheNewDaysIsOnItsWay() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08", "2026-10-20" to "1.05"))
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        harness.delayMillis = 400
        vm.update { it.copy(date = "2026-10-20") }
        assertEquals(StoredRate.Looking, vm.stored())
        harness.until { (vm.stored() as? StoredRate.Found)?.rate == "1.05" }
    }

    @Test
    fun aCorrectedTransferOpenedAgainLooksItsRateUpAgain() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val values = TransferValues(id(3), id(4), 10_000, "EUR", Today, null, null, receivedAmount = 8_600, receivedCurrency = "GBP")
        val created = outbox.createTransfer(Ledger, transferBody(values))
        outbox.settle(Ledger, outbox.takeBatch(Ledger), listOf(rejected(created)))
        val vm = editor()
        vm.opened(EditorTarget.Fix(created))
        harness.until { vm.stored() is StoredRate.Found }
        vm.opened(EditorTarget.Fix(created))
        harness.until { vm.stored() is StoredRate.Found }
        assertEquals(2, harness.rateLookups().size)
    }

    @Test
    fun changingTheDateLooksTheRateUpAgainForTheNewDay() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08", "2026-10-20" to "1.05"))
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        vm.update { it.copy(date = "2026-10-20") }
        harness.until { (vm.stored() as? StoredRate.Found)?.rate == "1.05" }
        assertEquals(
            listOf("/api/v1/ledgers/ledger-a/exchange-rates/lookup?code=EUR&date=$Today", "/api/v1/ledgers/ledger-a/exchange-rates/lookup?code=EUR&date=2026-10-20"),
            harness.rateLookups(),
        )
    }

    @Test
    fun changingTheSendingAccountToAnotherCurrencyLooksUpThatCurrencysRate() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = newTransfer(3, 4, amount = "100", received = "86")
        vm.waitForStored()
        vm.update { it.copy(accountId = id(8)) }
        harness.until { harness.rateLookups().size == 2 }
        assertEquals("/api/v1/ledgers/ledger-a/exchange-rates/lookup?code=JPY&date=$Today", harness.rateLookups().last())
    }

    @Test
    fun changingEitherAccountDropsTheRateTypedForTheOldOnes() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = newTransfer(3, 4, amount = "100", received = "86", typedRate = "0.9")
        vm.update { it.copy(toAccountId = id(8)) }
        assertEquals("", vm.state.value!!.form.rateTyped)
        vm.update { it.copy(rateTyped = "0.9") }
        vm.update { it.copy(accountId = id(7)) }
        assertEquals("", vm.state.value!!.form.rateTyped)
    }

    @Test
    fun typingTheAmountOrTheNoteKeepsTheRateTypedByHand() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = newTransfer(3, 4, amount = "100", received = "86", typedRate = "0.9")
        vm.update { it.copy(amount = "120", note = "x") }
        assertEquals("0.9", vm.state.value!!.form.rateTyped)
    }

    // After saving.
    @Test
    fun aTransferBetweenTwoCurrenciesJustSavedOpensInTheFormWithWhatWasSentAndWhatArrived() = runBlocking {
        val vm = newTransfer(1, 3, amount = "50", received = "45.50")
        vm.save()
        vm.saved()
        val transferId = rows().single().entityId
        val state = editor().opened(EditorTarget.Transfer(transferId))
        assertNull(state.readOnly)
        assertEquals(listOf("50.00", "45.50"), listOf(state.form.amount, state.form.received))
        assertEquals(listOf("USD", "EUR"), listOf(state.cross!!.from, state.cross!!.to))
    }

    // Editing a saved transfer (the web's edit form).
    @Test
    fun aSavedTransferBetweenTwoCurrenciesOpensInTheFormWithItsSavedRate() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        val state = vm.opened(EditorTarget.Transfer("t6"))
        assertNull(state.readOnly)
        assertEquals(listOf("100.00", "86.00", "EUR", "GBP"), state.cross!!.let { listOf(state.form.amount, state.form.received, it.from, it.to) })
        assertEquals("1.08", state.cross!!.saved)
        assertEquals(id(3), state.form.accountId)
        assertEquals(id(4), state.form.toAccountId)
    }

    @Test
    fun anEditOfTheNoteKeepsTheSavedRateByNotSendingOneAndSendsWhatArrived() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(note = "rent") }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transfer.update", row.type)
        assertEquals("t6", row.entityId)
        assertEquals("""{"amount":8600,"currency":"GBP"}""", body(row)["receivedAmount"].toString())
        assertEquals("""{"amount":10000,"currency":"EUR"}""", body(row)["amount"].toString())
        assertNull(body(row)["fxRate"])
        assertEquals("rent", body(row)["note"]!!.jsonPrimitive.content)
    }

    @Test
    fun anEditThatChangesNothingSendsNothing() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun theStoredRateIsShownBeforeTheSavedOneAsOnTheWeb() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        harness.until { vm.stored() is StoredRate.Found }
        assertEquals("1.2", vm.state.value!!.cross!!.rateInUse)
        assertEquals(listOf("/api/v1/ledgers/ledger-a/exchange-rates/lookup?code=EUR&date=2026-10-20"), harness.rateLookups())
    }

    @Test
    fun aSavedRateIsNotAMissingRateWhenTheLedgerHoldsNoneForTheDate() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to null))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        harness.until { vm.stored() == StoredRate.Missing }
        assertEquals("1.08", vm.state.value!!.cross!!.rateInUse)
        vm.update { it.copy(note = "x") }
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["fxRate"])
    }

    @Test
    fun changingTheSendingAccountToAnotherCurrencyDropsTheSavedRateAndNeedsAStoredOne() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to null))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(accountId = id(8)) }
        assertNull(vm.state.value!!.cross!!.saved)
        harness.until { vm.stored() == StoredRate.Missing }
        vm.save()
        assertEquals(setOf(FormError.RateMissing), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun anotherSendingAccountInTheSameCurrencyKeepsTheSavedRate() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to null))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(accountId = id(7)) }
        assertEquals("1.08", vm.state.value!!.cross!!.saved)
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["fxRate"])
    }

    @Test
    fun aRateTypedOnAnEditIsSent() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(rateTyped = "0.9") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("1.1111111111", body(rows().single())["fxRate"]!!.jsonPrimitive.content)
    }

    @Test
    fun changingAnAmountOfAnEditedTransferSendsBothAmounts() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(amount = "120.00", received = "103.00") }
        vm.save()
        assertTrue(vm.saved().done)
        val sent = body(rows().single())
        assertEquals("""{"amount":12000,"currency":"EUR"}""", sent["amount"].toString())
        assertEquals("""{"amount":10300,"currency":"GBP"}""", sent["receivedAmount"].toString())
    }

    @Test
    fun anEditedTransferInOneCurrencyCanGoToAnotherAndThenAsksForWhatArrives() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t1"))
        vm.update { it.copy(toAccountId = id(3)) }
        assertNotNull(vm.state.value!!.cross)
        vm.save()
        assertEquals(setOf(FormError.ReceivedMissing), vm.saved().errors)
        vm.update { it.copy(received = "4.50") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"amount":450,"currency":"EUR"}""", body(rows().single())["receivedAmount"].toString())
    }

    @Test
    fun aTransferBackToOneCurrencyOnAnEditSendsNoReceivedAmount() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t7"))
        vm.update { it.copy(toAccountId = id(2)) }
        assertNull(vm.state.value!!.cross)
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["receivedAmount"])
    }

    @Test
    fun theSendingCurrencyOfAnEditFollowsTheChosenAccountNotTheOldOne() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t7"))
        vm.update { it.copy(accountId = id(3), toAccountId = id(1), amount = "45.00", received = "50.00") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"amount":4500,"currency":"EUR"}""", body(rows().single())["amount"].toString())
    }

    // A transfer not yet sent: its pending body is replaced by the edit, so a typed rate has to be sent again.
    @Test
    fun anEditOfATransferNotYetSentKeepsItsTypedRate() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val first = newTransfer(3, 4, amount = "100", received = "86", typedRate = "0.9")
        first.waitForStored()
        first.save()
        first.saved()
        val transferId = rows().single().entityId
        val again = editor()
        val state = again.opened(EditorTarget.Transfer(transferId))
        assertEquals("1.1111111111", state.cross!!.saved)
        again.update { it.copy(note = "later") }
        again.save()
        again.saved()
        val row = rows().single()
        assertEquals("transfer.create", row.type)
        assertEquals("1.1111111111", body(row)["fxRate"]!!.jsonPrimitive.content)
        assertEquals("later", body(row)["note"]!!.jsonPrimitive.content)
    }

    private suspend fun pendingWithTypedRate(): String {
        harness.routeRates(mapOf(Today to "1.08"))
        val first = newTransfer(3, 4, amount = "100", received = "86", typedRate = "0.9")
        first.waitForStored()
        first.save()
        first.saved()
        return rows().single().entityId
    }

    @Test
    fun anEditThatChangesNothingOfATransferNotYetSentLeavesItsRowAlone() = runBlocking {
        val transferId = pendingWithTypedRate()
        val before = rows().single()
        clock.now = clock.now.plusSeconds(3_600)
        val again = editor()
        again.opened(EditorTarget.Transfer(transferId))
        again.save()
        assertTrue(again.saved().done)
        assertEquals(before, rows().single())
    }

    @Test
    fun aRateHeldByAChangeNotYetSentIsDroppedWhenOneSideBecomesDollars() = runBlocking {
        val transferId = pendingWithTypedRate()
        val again = editor()
        again.opened(EditorTarget.Transfer(transferId))
        again.update { it.copy(toAccountId = id(2), received = "110.00") }
        again.save()
        assertTrue(again.saved().done)
        val sent = body(rows().single())
        assertNull(sent["fxRate"])
        assertEquals("""{"amount":11000,"currency":"USD"}""", sent["receivedAmount"].toString())
    }

    @Test
    fun aNewRateTypedOverOneHeldByAChangeNotYetSentWins() = runBlocking {
        val transferId = pendingWithTypedRate()
        val again = editor()
        again.opened(EditorTarget.Transfer(transferId))
        again.update { it.copy(rateTyped = "0.8") }
        again.save()
        assertTrue(again.saved().done)
        assertEquals("1.25", body(rows().single())["fxRate"]!!.jsonPrimitive.content)
    }

    @Test
    fun anEditOfATransferNotYetSentThatHadNoTypedRateSendsNone() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val first = newTransfer(3, 4, amount = "100", received = "86")
        first.waitForStored()
        first.save()
        first.saved()
        val again = editor()
        again.opened(EditorTarget.Transfer(rows().single().entityId))
        again.update { it.copy(note = "later") }
        again.save()
        again.saved()
        assertNull(body(rows().single())["fxRate"])
    }

    @Test
    fun aTransferBetweenTwoCurrenciesCanBeDeleted() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        assertTrue(vm.state.value!!.canDelete)
        vm.delete()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transfer.delete", row.type)
        assertEquals("t6", row.entityId)
    }

    @Test
    fun aRejectedChangeToATwoCurrencyTransferOpensInTheFormAndIsSentAgain() = runBlocking {
        harness.routeRates(mapOf("2026-10-20" to "1.2"))
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(note = "bad") }
        vm.save()
        vm.saved()
        val batch = outbox.takeBatch(Ledger)
        outbox.settle(Ledger, batch, listOf(rejected(batch.single().id)))
        val fixing = editor()
        val state = fixing.opened(EditorTarget.Fix(batch.single().id))
        assertNull(state.readOnly)
        assertEquals(listOf("100.00", "86.00", "bad"), listOf(state.form.amount, state.form.received, state.form.note))
        assertEquals("1.08", state.cross!!.saved)
        fixing.update { it.copy(note = "good") }
        fixing.save()
        assertTrue(fixing.saved().done)
        val row = rows().single()
        assertEquals("good", body(row)["note"]!!.jsonPrimitive.content)
        assertEquals("""{"amount":8600,"currency":"GBP"}""", body(row)["receivedAmount"].toString())
        assertNull(rows().find { it.id == batch.single().id })
    }

    // A rejected one, corrected.
    @Test
    fun aRejectedTransferBetweenTwoCurrenciesComesBackToBeCorrectedWithWhatArrivedAndTheRate() = runBlocking {
        val values = TransferValues(id(3), id(4), 10_000, "EUR", Today, null, null, receivedAmount = 8_600, receivedCurrency = "GBP", fxRate = "1.1111111111")
        val created = outbox.createTransfer(Ledger, transferBody(values))
        outbox.settle(Ledger, outbox.takeBatch(Ledger), listOf(rejected(created)))
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = editor()
        val state = vm.opened(EditorTarget.Fix(created))
        assertTrue(state.isNew)
        assertEquals("100.00", state.form.amount)
        assertEquals("86.00", state.form.received)
        assertEquals("0.9", state.form.rateTyped)
        assertNotNull(state.cross)
        // The rate is looked up as the corrected transfer opens, as it is for a new one.
        harness.until { vm.stored() is StoredRate.Found }
        vm.update { it.copy(received = "87.00") }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals(OutboxRow.Pending, row.state)
        assertTrue(row.id != created)
        assertEquals("""{"amount":8700,"currency":"GBP"}""", body(row)["receivedAmount"].toString())
        assertEquals("1.1111111111", body(row)["fxRate"]!!.jsonPrimitive.content)
    }

    @Test
    fun aRejectedTransferWithNoRateTypedComesBackWithNoRateTyped() = runBlocking {
        val values = TransferValues(id(1), id(3), 5_000, "USD", Today, null, null, receivedAmount = 4_500, receivedCurrency = "EUR")
        val created = outbox.createTransfer(Ledger, transferBody(values))
        outbox.settle(Ledger, outbox.takeBatch(Ledger), listOf(rejected(created)))
        val state = editor().opened(EditorTarget.Fix(created))
        assertEquals("45.00", state.form.received)
        assertEquals("", state.form.rateTyped)
    }

    @Test
    fun aRejectedTransferInOneCurrencyComesBackWithNoAmountReceived() = runBlocking {
        val values = TransferValues(id(1), id(2), 5_000, "USD", Today, null, null)
        val created = outbox.createTransfer(Ledger, transferBody(values))
        outbox.settle(Ledger, outbox.takeBatch(Ledger), listOf(rejected(created)))
        val state = editor().opened(EditorTarget.Fix(created))
        assertEquals("", state.form.received)
        assertNull(state.cross)
    }

    // Android ending the app.
    @Test
    fun whatWasTypedForTwoCurrenciesSurvivesAndroidEndingTheApp() = runBlocking {
        harness.routeRates(mapOf(Today to "1.08"))
        val vm = editor(handle)
        vm.opened(EditorTarget.New(), "s-same")
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(3), amount = "100") }
        vm.update { it.copy(toAccountId = id(4)) }
        vm.update { it.copy(received = "86", rateTyped = "0.9") }
        val restarted = androidx.lifecycle.SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        val back = editor(restarted).opened(EditorTarget.New(), "s-same")
        assertEquals(listOf("86", "0.9"), listOf(back.form.received, back.form.rateTyped))
        assertEquals(listOf("EUR", "GBP"), listOf(back.cross!!.from, back.cross!!.to))
    }
}
