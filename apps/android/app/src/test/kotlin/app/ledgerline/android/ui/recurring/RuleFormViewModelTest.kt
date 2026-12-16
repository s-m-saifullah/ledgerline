package app.ledgerline.android.ui.recurring

import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.PullSource
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.OnlineReader
import app.ledgerline.android.online.OnlineWriter
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.WallClock
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Category
import app.ledgerline.api.SyncResponse
import app.ledgerline.api.SyncTag
import app.ledgerline.api.Tag
import kotlinx.coroutines.runBlocking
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
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

private const val Ledger = "ledger-a"
private const val Base = "/api/v1/ledgers/ledger-a"
private val KeyPattern = Regex("^[A-Za-z0-9._:-]{8,128}$")

/** The rule form against a mock server and the real mirror: what it offers, what is sent, and what stays on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RuleFormViewModelTest {
    private val harness = OnlineHarness()
    private val pulls = AtomicInteger()
    private val saved = SavedStateHandle()
    private lateinit var model: RuleFormViewModel

    // 1 Everyday (USD), 2 Zed euro jar (EUR; the mirror lists accounts by name), 3 Old (archived). Categories: 41 Rent and 42 Food (expense), 43 Salary (income),
    // 44 Old fees (expense, archived). Tags: 61 Home, 62 Work (archived).
    private val rule = recurringRule(accountId = id(1), categoryId = id(41), version = 4)

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    private fun writes() = harness.recorded.filter { it.method != "GET" }

    private fun create() = writes().filter { it.target == "$Base/recurring-rules" }

    @Before
    fun open() {
        harness.open()
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(
                    accounts = listOf(account(1, name = "Everyday"), account(2, name = "Zed euro jar", currency = "EUR"), account(3, name = "Old", archived = true)),
                    categories = listOf(
                        syncCategory(41, "Rent"), syncCategory(42, "Food"), syncCategory(43, "Salary", kind = "income"), syncCategory(44, "Old fees", archived = true),
                    ),
                    tags = listOf(app.ledgerline.android.mirror.tag(61, name = "Home"), SyncTag(id(62), Stamp, Stamp, null, 1, "Work", Stamp)),
                ).toRows(Ledger),
                "c0", Stamp,
            )
        }
        model = build()
    }

    @After
    fun close() = harness.close()

    private fun build(reader: OnlineReader = harness.reader(), writer: OnlineWriter = harness.writer()): RuleFormViewModel {
        val reads = harness.database.reads()
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse {
                pulls.incrementAndGet()
                return page()
            }
        }
        val engine = SyncEngine(source, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outboxFor(harness.database), lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        return RuleFormViewModel(
            reads, RecurringWrites(writer), CategoryWrites(writer, MirrorStore(harness.database)), TagWrites(writer, MirrorStore(harness.database)), sync,
            WallClock { Instant.parse("2026-10-25T10:00:00Z") }, saved,
        )
    }

    private fun ui() = model.ui.value!!

    private fun startAdd() {
        model.startAdd("America/Chicago")
        harness.until { model.ui.value != null }
    }

    private fun startEdit(r: app.ledgerline.api.RecurringRule = rule) {
        model.startEdit(r, "America/Chicago")
        harness.until { model.ui.value != null }
    }

    private fun filled() {
        model.change { it.copy(title = "Rent", amount = "1200", categoryId = id(41), startDate = "2026-11-01") }
    }

    private fun finished() = harness.until { !ui().saving }

    /** Nothing more arrives: what was asked before is drained first, because the harness hands out queued requests and a send is asynchronous. */
    private fun assertNothingSent() {
        while (!harness.quiet()) Unit
        assertTrue(harness.recorded.none { it.method != "GET" })
    }

    private fun gone() = harness.until { model.ui.value == null }

    // ---- opening

    @Test
    fun aNewFormStartsOnTheFirstAccountFromTodayInTheLedgersZone() {
        startAdd()
        assertEquals(ruleFormFor(null, ui().accounts, LocalDate.of(2026, 10, 25)), ui().form)
        assertEquals(id(1), ui().form.accountId)
        assertEquals("2026-10-25", ui().form.startDate)
        assertNull(ui().editing)
    }

    @Test
    fun todayIsTheLedgersTodayNotThePhones() {
        model.startAdd("Pacific/Kiritimati")
        harness.until { model.ui.value != null }
        assertEquals("2026-10-26", ui().form.startDate)
    }

    @Test
    fun theAccountsOfferedAreTheUsableOnes() {
        startAdd()
        assertEquals(listOf(id(1), id(2)), ui().accounts.map { it.id })
    }

    @Test
    fun theTagsOfferedAreTheLiveOnesAndEveryTagIsKnown() {
        startAdd()
        assertEquals(listOf("Home"), ui().tags.map { it.label })
        assertEquals(listOf("Home", "Work"), ui().knownTags.map { it.label })
    }

    @Test
    fun editingFillsTheFormFromTheRuleAndRemembersWhatItOpenedWith() {
        startEdit()
        assertEquals(ruleFormFor(rule, ui().accounts, LocalDate.of(2026, 10, 25)), ui().form)
        assertEquals(ui().form, ui().initial)
        assertEquals(rule, ui().editing)
    }

    @Test
    fun anArchivedTagTheRuleHasStaysOffered() {
        startEdit(rule.copy(tagIds = listOf(id(62))))
        assertEquals(listOf("Home", "Work"), ui().tags.map { it.label }.sorted())
        assertTrue(ui().tags.first { it.label == "Work" }.archived)
    }

    @Test
    fun aRuleOnAnArchivedAccountKeepsThatAccountInTheList() {
        startEdit(rule.copy(accountId = id(3)))
        assertEquals(listOf(id(1), id(2), id(3)), ui().accounts.map { it.id }.sorted())
    }

    @Test
    fun closingForgetsTheForm() {
        startAdd()
        model.close()
        assertNull(model.ui.value)
    }

    // ---- typing

    @Test
    fun aChangeIsInTheFormAndTakesAnOldErrorAway() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        filled()
        model.save()
        finished()
        assertEquals(WriteError.Failed, ui().error)
        model.change { it.copy(note = "x") }
        assertEquals("x", ui().form.note)
        assertNull(ui().error)
    }

    @Test
    fun problemsAreSaidOnlyOnceASaveHasBeenTried() {
        startAdd()
        assertFalse(ui().showProblems)
        model.save()
        assertTrue(ui().showProblems)
        assertTrue(ui().issues.isNotEmpty())
        assertNothingSent()
    }

    @Test
    fun aFormWithAnIssueSendsNothing() {
        startAdd()
        model.change { it.copy(title = "Rent") }
        model.save()
        assertNothingSent()
    }

    // ---- making a rule

    @Test
    fun aNewRuleIsPostedOnceWithAKeyThenTheFormClosesTheRulesAreReadAgainAndTheSyncPulls() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule.copy(version = 1))) }
        filled()
        val pullsBefore = pulls.get()
        model.save()
        gone()
        val sent = create().single()
        assertEquals("POST", sent.method)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals(
            """{"title":"Rent","kind":"expense","accountId":"${id(1)}","toAccountId":null,"categoryId":"${id(41)}","amount":{"amount":-120000,"currency":"USD"},""" +
                """"receivedAmount":null,"bonus":null,"payee":null,"note":null,"frequency":"month","interval":1,"startDate":"2026-11-01","endDate":null}""",
            sent.body,
        )
        assertEquals(1, model.changes.value)
        harness.until { pulls.get() > pullsBefore }
    }

    @Test
    fun anIncomeWithTagsAnEndAndAWeeklyScheduleIsSentAsTyped() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        model.change {
            it.withKind("income").copy(
                title = "Salary", amount = "3000", categoryId = id(43), frequency = "week", interval = "2", startDate = "2026-11-06",
                endDate = "2027-11-06", payee = "Acme", note = "Pay", tagIds = listOf(id(61)),
            )
        }
        model.save()
        gone()
        assertTrue(create().single().body.contains(""""amount":{"amount":300000,"currency":"USD"}"""))
        assertTrue(create().single().body.contains(""""payee":"Acme","note":"Pay","tagIds":["${id(61)}"],"frequency":"week","interval":2,"startDate":"2026-11-06","endDate":"2027-11-06""""))
    }

    @Test
    fun theAmountIsInTheChosenAccountsCurrency() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        filled()
        model.change { it.copy(accountId = id(2)) }
        model.save()
        gone()
        assertTrue(create().single().body.contains(""""amount":{"amount":-120000,"currency":"EUR"}"""))
    }

    @Test
    fun aSecondTapWhileTheFirstIsOutSendsNothingMore() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        filled()
        model.save()
        assertTrue(ui().saving)
        model.save()
        gone()
        assertEquals(1, create().size)
    }

    @Test
    fun theFormCannotBeClosedWhileItIsBeingSaved() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        filled()
        model.save()
        model.close()
        assertTrue(model.ui.value != null)
        gone()
    }

    @Test
    fun aFailedSaveKeepsTheFormAndSaysWhy() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        filled()
        model.save()
        finished()
        assertEquals(WriteError.Failed, ui().error)
        assertEquals("Rent", ui().form.title)
        assertEquals(0, model.changes.value)
    }

    @Test
    fun noConnectionSaysSoAndKeepsWhatWasTyped() {
        model = build(writer = harness.writer(harness.closedOrigin()))
        startAdd()
        filled()
        model.save()
        finished()
        assertEquals(WriteError.Offline, ui().error)
        assertEquals("Rent", ui().form.title)
    }

    @Test
    fun aViewerIsForbidden() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { problem(403, "no") }
        filled()
        model.save()
        finished()
        assertEquals(WriteError.Forbidden, ui().error)
    }

    @Test
    fun theServersOwnSentenceIsShown() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { problem(409, "Set the ledger time zone first.") }
        filled()
        model.save()
        finished()
        assertEquals(WriteError.Rejected("Set the ledger time zone first."), ui().error)
    }

    @Test
    fun theSameFormSentAgainKeepsItsKeyAndAChangedOneDoesNot() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        filled()
        model.save()
        finished()
        model.save()
        harness.until { create().size == 2 && !ui().saving }
        assertEquals(create()[0].idempotencyKey, create()[1].idempotencyKey)
        model.change { it.copy(amount = "1300") }
        model.save()
        harness.until { create().size == 3 && !ui().saving }
        assertNotEquals(create()[0].idempotencyKey, create()[2].idempotencyKey)
    }

    @Test
    fun aKeyKeptBeforeAndroidEndedTheAppIsUsedAgain() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        filled()
        model.save()
        finished()
        model = build()
        startAdd()
        filled()
        model.save()
        harness.until { create().size == 2 && !ui().saving }
        assertEquals(create()[0].idempotencyKey, create()[1].idempotencyKey)
    }

    @Test
    fun aSaveThatWentThroughForgetsItsKey() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        filled()
        model.save()
        finished()
        assertEquals(1, keysDraft(saved).load()?.size)
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        model.save()
        gone()
        assertNull(keysDraft(saved).load())
    }

    @Test
    fun aRefusalBecauseTheRuleMovedOnAlsoAsksTheScreenToReadAgain() {
        startEdit()
        model.change { it.copy(note = "x") }
        harness.route("^$Base/recurring-rules/rule-1$") { problem(409, "This rule changed somewhere else.") }
        model.save()
        finished()
        assertEquals(WriteError.Rejected("This rule changed somewhere else."), ui().error)
        assertEquals(1, model.changes.value)
    }

    // ---- editing a rule

    @Test
    fun aRuleWithNothingChangedSendsNothing() {
        startEdit()
        assertFalse(ui().canSave)
        model.save()
        assertNothingSent()
    }

    @Test
    fun aChangedFieldPatchesTheWholeRuleWithTheVersion() {
        startEdit()
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(rule.copy(version = 5))) }
        model.change { it.copy(title = "Flat rent", note = " keep ") }
        assertTrue(ui().canSave)
        model.save()
        gone()
        val sent = writes().single()
        assertEquals("PATCH", sent.method)
        assertEquals("$Base/recurring-rules/rule-1", sent.target)
        assertTrue(sent.body.startsWith("""{"title":"Flat rent","kind":"expense","accountId":"${id(1)}""""))
        assertTrue(sent.body.contains(""""note":"keep""""))
        assertTrue(sent.body.endsWith(""""expectedVersion":4}"""))
        assertEquals(1, model.changes.value)
    }

    @Test
    fun whenOnlyTheSwitchMovedTheRuleIsPausedAndNothingElseIsSent() {
        startEdit()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(rule.copy(paused = true, version = 5))) }
        model.change { it.copy(active = false) }
        assertTrue(ui().canSave)
        model.save()
        gone()
        val sent = writes().single()
        assertEquals("$Base/recurring-rules/rule-1/pause", sent.target)
        assertEquals("""{"expectedVersion":4}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
    }

    @Test
    fun aPausedRuleWhoseSwitchIsTurnedOnIsResumed() {
        startEdit(rule.copy(paused = true, pausedReason = "manual", version = 7))
        harness.route("^$Base/recurring-rules/rule-1/resume$") { harness.json(200, recurringRuleJson(rule.copy(version = 8))) }
        model.change { it.copy(active = true) }
        model.save()
        gone()
        assertEquals("$Base/recurring-rules/rule-1/resume", writes().single().target)
        assertEquals("""{"expectedVersion":7}""", writes().single().body)
    }

    @Test
    fun aFieldAndTheSwitchTogetherAreAnEditThenAPauseOnTheVersionTheEditReturned() {
        startEdit()
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(rule.copy(version = 5))) }
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(rule.copy(paused = true, version = 6))) }
        model.change { it.copy(title = "Flat rent", active = false) }
        model.save()
        gone()
        assertEquals(listOf("PATCH", "POST"), writes().map { it.method })
        assertEquals("""{"expectedVersion":5}""", writes()[1].body)
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aPauseThatFailedAfterTheEditRepeatsBothWithTheirOwnKeys() {
        startEdit()
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(rule.copy(version = 5))) }
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.change { it.copy(title = "Flat rent", active = false) }
        model.save()
        finished()
        assertEquals(WriteError.Failed, ui().error)
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(rule.copy(paused = true, version = 6))) }
        model.save()
        gone()
        val w = writes()
        assertEquals(listOf("PATCH", "POST", "PATCH", "POST"), w.map { it.method })
        assertEquals(w[0].idempotencyKey, w[2].idempotencyKey)
        assertEquals(w[1].idempotencyKey, w[3].idempotencyKey)
    }

    // ---- a new category and a new tag

    private fun categoryReply(n: Int, name: String, kind: String) =
        harness.json(201, ApiJson.encodeToString(Category.serializer(), Category(id(n), Ledger, name, kind, null, null, null, n.toLong(), null, 1, Stamp, Stamp)))

    @Test
    fun theNewCategoryBoxOpensAndClosesAndTakesAName() {
        startAdd()
        model.toggleNewCategory()
        assertEquals("", ui().newCategory?.name)
        model.setNewCategoryName("Pets")
        assertEquals("Pets", ui().newCategory?.name)
        model.toggleNewCategory()
        assertNull(ui().newCategory)
    }

    @Test
    fun aNewCategoryIsMadeOfTheRulesKindAndChosen() {
        startAdd()
        harness.route("^$Base/categories$") { categoryReply(50, "Pets", "expense") }
        model.toggleNewCategory()
        model.setNewCategoryName(" Pets ")
        model.createCategory()
        harness.until { ui().newCategory == null }
        val sent = writes().single()
        assertEquals("""{"name":"Pets","kind":"expense"}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals(id(50), ui().form.categoryId)
        assertTrue(ui().categories.any { it.id == id(50) })
    }

    @Test
    fun anIncomeRuleMakesAnIncomeCategory() {
        startAdd()
        model.change { it.withKind("income") }
        harness.route("^$Base/categories$") { categoryReply(51, "Gifts", "income") }
        model.toggleNewCategory()
        model.setNewCategoryName("Gifts")
        model.createCategory()
        harness.until { ui().newCategory == null }
        assertEquals("""{"name":"Gifts","kind":"income"}""", writes().single().body)
    }

    @Test
    fun aCategoryThatCouldNotBeMadeStaysInTheBoxWithItsError() {
        startAdd()
        harness.route("^$Base/categories$") { problem(409, "A category with this name already exists.") }
        model.toggleNewCategory()
        model.setNewCategoryName("Food")
        model.createCategory()
        harness.until { ui().newCategory?.creating == false }
        assertEquals(WriteError.Rejected("A category with this name already exists."), ui().newCategory?.error)
        assertNull(ui().form.categoryId)
    }

    @Test
    fun aBlankCategoryNameSendsNothing() {
        startAdd()
        model.toggleNewCategory()
        model.setNewCategoryName("   ")
        model.createCategory()
        assertNothingSent()
    }

    @Test
    fun aNewTagIsMadeAndChosen() {
        startAdd()
        harness.route("^$Base/tags$") { harness.json(201, ApiJson.encodeToString(Tag.serializer(), Tag(id(63), Ledger, "Trip", null, 0, 1, Stamp, Stamp))) }
        model.createTag(" Trip ")
        harness.until { ui().form.tagIds == listOf(id(63)) }
        assertEquals("""{"name":"Trip"}""", writes().single().body)
        assertTrue(ui().tags.any { it.label == "Trip" })
        assertTrue(ui().knownTags.any { it.label == "Trip" })
        assertEquals(TagCreationDone, ui().tagCreation)
    }

    @Test
    fun aTagNameThatExistsSendsNothing() {
        startAdd()
        model.createTag("home")
        assertNothingSent()
    }

    @Test
    fun aTagThatCouldNotBeMadeSaysWhy() {
        startAdd()
        harness.route("^$Base/tags$") { problem(500, "boom") }
        model.createTag("Trip")
        harness.until { !ui().tagCreation.creating && ui().tagCreation.error != null }
        assertEquals(WriteError.Failed, ui().tagCreation.error)
        assertEquals(emptyList<String>(), ui().form.tagIds)
    }

    @Test
    fun ARuleWithTenTagsMakesNoMore() {
        startAdd()
        model.change { it.copy(tagIds = (1..10).map { n -> "t$n" }) }
        model.createTag("Trip")
        assertNothingSent()
    }

    // ---- what the guards and the keys are for

    private fun bothFail() {
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        harness.route("^$Base/categories$") { harness.json(500, "{}") }
        harness.route("^$Base/tags$") { harness.json(500, "{}") }
    }

    @Test
    fun aFormBeingSavedCannotBeOpenedAgain() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        filled()
        model.save()
        model.startEdit(rule, "America/Chicago")
        assertNothingSentExceptTheSave()
        assertNull(ui().editing)
        gone()
    }

    private fun assertNothingSentExceptTheSave() {
        harness.until { create().size == 1 }
    }

    @Test
    fun theNewCategoryBoxCannotBeClosedWhileItMakesTheCategory() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/categories$") { categoryReply(50, "Pets", "expense") }
        model.toggleNewCategory()
        model.setNewCategoryName("Pets")
        model.createCategory()
        model.toggleNewCategory()
        assertTrue(ui().newCategory?.creating == true)
        harness.until { ui().newCategory == null }
    }

    @Test
    fun aNameCannotBeTypedWhileTheCategoryIsBeingMade() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/categories$") { categoryReply(50, "Pets", "expense") }
        model.toggleNewCategory()
        model.setNewCategoryName("Pets")
        model.createCategory()
        model.setNewCategoryName("Other")
        assertEquals("Pets", ui().newCategory?.name)
        harness.until { ui().newCategory == null }
    }

    @Test
    fun typingANameTakesTheCategoryErrorAway() {
        startAdd()
        harness.route("^$Base/categories$") { problem(409, "A category with this name already exists.") }
        model.toggleNewCategory()
        model.setNewCategoryName("Food")
        model.createCategory()
        harness.until { ui().newCategory?.error != null }
        model.setNewCategoryName("Food 2")
        assertNull(ui().newCategory?.error)
    }

    @Test
    fun aCategoryIsNotMadeTwiceWhileItIsBeingMade() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/categories$") { categoryReply(50, "Pets", "expense") }
        model.toggleNewCategory()
        model.setNewCategoryName("Pets")
        model.createCategory()
        model.createCategory()
        harness.until { ui().newCategory == null }
        assertEquals(1, writes().size)
    }

    @Test
    fun noCategoryIsMadeWhileTheRuleIsBeingSaved() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        filled()
        model.toggleNewCategory()
        model.setNewCategoryName("Pets")
        model.save()
        model.createCategory()
        gone()
        assertTrue(writes().none { it.target == "$Base/categories" })
    }

    @Test
    fun theSameNameOfAnotherKindIsAnotherCategoryWithItsOwnKey() {
        startAdd()
        bothFail()
        model.toggleNewCategory()
        model.setNewCategoryName("Pets")
        model.createCategory()
        harness.until { ui().newCategory?.creating == false }
        model.change { it.withKind("income") }
        model.createCategory()
        harness.until { writes().size == 2 && ui().newCategory?.creating == false }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aCategoryThatWasMadeForgetsItsKey() {
        startAdd()
        harness.route("^$Base/categories$") { categoryReply(50, "Pets", "expense") }
        model.toggleNewCategory()
        model.setNewCategoryName("Pets")
        model.createCategory()
        harness.until { ui().newCategory == null }
        assertNull(keysDraft(saved, "categoryKeys").load())
    }

    @Test
    fun noTagIsMadeWhileTheRuleIsBeingSaved() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(rule)) }
        filled()
        model.save()
        model.createTag("Trip")
        gone()
        assertTrue(writes().none { it.target == "$Base/tags" })
    }

    @Test
    fun theTenthTagCanBeMadeAndAnEleventhCannot() {
        startAdd()
        harness.route("^$Base/tags$") { harness.json(201, ApiJson.encodeToString(Tag.serializer(), Tag(id(63), Ledger, "Trip", null, 0, 1, Stamp, Stamp))) }
        model.change { it.copy(tagIds = (1..9).map { n -> "t$n" }) }
        model.createTag("Trip")
        harness.until { ui().form.tagIds.size == 10 }
        model.createTag("Boat")
        // Drained first: a send is asynchronous, so a request that was wrongly made would not be in the list yet.
        while (!harness.quiet()) Unit
        assertEquals(1, writes().size)
    }

    @Test
    fun aTagMadeWhileTheRuleFilledUpIsListedButNotChosen() {
        startAdd()
        harness.delayMillis = 300
        harness.route("^$Base/tags$") { harness.json(201, ApiJson.encodeToString(Tag.serializer(), Tag(id(63), Ledger, "Trip", null, 0, 1, Stamp, Stamp))) }
        model.createTag("Trip")
        model.change { it.copy(tagIds = (1..10).map { n -> "t$n" }) }
        harness.until { !ui().tagCreation.creating && ui().tags.any { it.label == "Trip" } }
        assertFalse(id(63) in ui().form.tagIds)
    }

    @Test
    fun anArchivedTagsNameIsSaidToBeTakenAndALiveOnesIsNot() {
        startAdd()
        model.createTag("work")
        assertEquals(WriteError.Rejected(app.ledgerline.android.ui.editor.TagTakenSentence), ui().tagCreation.error)
        model.createTag("home")
        assertNull(ui().tagCreation.error)
        assertNothingSent()
    }

    @Test
    fun twoTagsThatFailedHaveTwoKeys() {
        startAdd()
        bothFail()
        model.createTag("Trip")
        harness.until { writes().size == 1 && !ui().tagCreation.creating }
        model.createTag("Boat")
        harness.until { writes().size == 2 && !ui().tagCreation.creating }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aTagThatWasMadeForgetsItsKey() {
        startAdd()
        harness.route("^$Base/tags$") { harness.json(201, ApiJson.encodeToString(Tag.serializer(), Tag(id(63), Ledger, "Trip", null, 0, 1, Stamp, Stamp))) }
        model.createTag("Trip")
        harness.until { ui().form.tagIds.isNotEmpty() }
        assertNull(keysDraft(saved, "tagKeys").load())
    }

    @Test
    fun theSameEditOfTwoRulesHasTwoKeys() {
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(500, "{}") }
        harness.route("^$Base/recurring-rules/rule-2$") { harness.json(500, "{}") }
        startEdit(rule.copy(id = "rule-1"))
        model.change { it.copy(note = "x") }
        model.save()
        harness.until { writes().size == 1 && !ui().saving }
        model.close()
        startEdit(rule.copy(id = "rule-2"))
        model.change { it.copy(note = "x") }
        model.save()
        harness.until { writes().size == 2 && !ui().saving }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aPauseAtAnotherVersionIsAnotherChangeWithItsOwnKey() {
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        startEdit()
        model.change { it.copy(active = false) }
        model.save()
        harness.until { writes().size == 1 && !ui().saving }
        model.close()
        startEdit(rule.copy(version = 9))
        model.change { it.copy(active = false) }
        model.save()
        harness.until { writes().size == 2 && !ui().saving }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aFieldAndTheSwitchOnAPausedRuleResumeOnTheVersionTheEditReturned() {
        startEdit(rule.copy(paused = true, pausedReason = "manual", version = 7))
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(rule.copy(paused = true, version = 8))) }
        harness.route("^$Base/recurring-rules/rule-1/resume$") { harness.json(200, recurringRuleJson(rule.copy(version = 9))) }
        model.change { it.copy(title = "Flat rent", active = true) }
        model.save()
        gone()
        assertEquals(listOf("PATCH", "POST"), writes().map { it.method })
        assertEquals("""{"expectedVersion":8}""", writes()[1].body)
    }
    // ---- transfer rules

    private fun transfer() = model.change { it.withKind("transfer").copy(title = "Move", amount = "100", toAccountId = id(2), receivedAmount = "92", startDate = "2026-11-01") }

    private val transferRule get() = recurringRule(kind = "transfer", accountId = id(1), amount = 10_000).copy(
        toAccountId = id(2), receivedAmount = app.ledgerline.api.Money(9_200, "EUR"), version = 4,
    )

    @Test
    fun aNewTransferRuleIsPostedWithItsReceivingAccountWhatArrivesItsFeeAndItsBonus() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(transferRule)) }
        transfer()
        model.change { it.copy(feeText = "1.5%", feeCategoryId = id(41), bonusOn = true, bonusAmount = "1.50", bonusCategoryId = id(43)) }
        model.save()
        gone()
        assertEquals(
            """{"title":"Move","kind":"transfer","accountId":"${id(1)}","toAccountId":"${id(2)}","categoryId":null,"amount":{"amount":10000,"currency":"USD"},""" +
                """"receivedAmount":{"amount":9200,"currency":"EUR"},"bonus":{"amount":{"amount":150,"currency":"EUR"},"categoryId":"${id(43)}"},""" +
                """"fee":{"categoryId":"${id(41)}","basisPoints":150},"payee":null,"note":null,"frequency":"month","interval":1,"startDate":"2026-11-01","endDate":null}""",
            create().single().body,
        )
    }

    @Test
    fun aFixedFeeIsSentAsAnAmountInTheSendingCurrency() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(transferRule)) }
        transfer()
        model.change { it.copy(feeText = "2", feeCategoryId = id(41)) }
        model.save()
        gone()
        assertTrue(create().single().body.contains(""""fee":{"categoryId":"${id(41)}","amount":{"amount":200,"currency":"USD"}}"""))
    }

    @Test
    fun aTransferWithNoReceivingAccountSendsNothingAndSaysSo() {
        startAdd()
        transfer()
        model.change { it.copy(toAccountId = null) }
        model.save()
        assertTrue(ui().showProblems)
        assertTrue(RuleIssue.ToAccountMissing in ui().issues)
        assertNothingSent()
    }

    @Test
    fun aTransferBetweenTwoCurrenciesWithNoAmountArrivingSendsNothing() {
        startAdd()
        transfer()
        model.change { it.copy(receivedAmount = "") }
        model.save()
        assertTrue(RuleIssue.ReceivedMissing in ui().issues)
        assertNothingSent()
    }

    @Test
    fun theMoreFoldOpensByItselfWhenAFeeNeedsItsCategory() {
        startAdd()
        transfer()
        assertFalse(ui().form.moreOpen)
        model.change { it.copy(feeText = "2") }
        assertTrue(ui().form.moreOpen)
    }

    @Test
    fun theMoreFoldOpensByItselfWhenTheBonusIsSwitchedOnWithNoCategory() {
        startAdd()
        transfer()
        model.change { it.copy(bonusOn = true) }
        assertTrue(ui().form.moreOpen)
    }

    @Test
    fun aFoldClosedByHandStaysClosedWhileTheCategoryIsStillMissing() {
        startAdd()
        transfer()
        model.change { it.copy(feeText = "2") }
        model.change { it.copy(moreOpen = false) }
        assertFalse(ui().form.moreOpen)
        model.change { it.copy(feeText = "25") }
        assertFalse(ui().form.moreOpen)
    }

    @Test
    fun theFoldOpensAgainWhenACategoryBecomesNeededAgain() {
        startAdd()
        transfer()
        model.change { it.copy(feeText = "2") }
        model.change { it.copy(feeCategoryId = id(41), moreOpen = false) }
        assertFalse(ui().form.moreOpen)
        model.change { it.copy(feeCategoryId = null) }
        assertTrue(ui().form.moreOpen)
    }

    @Test
    fun theFoldStaysShutWhenNoCategoryIsNeeded() {
        startAdd()
        transfer()
        model.change { it.copy(feeText = "2", feeCategoryId = id(41), bonusOn = true, bonusCategoryId = id(43), bonusAmount = "1") }
        assertFalse(ui().form.moreOpen)
    }

    @Test
    fun aSaveStoppedByAMissingCategoryOpensTheFoldWhereItIsAsked() {
        startAdd()
        transfer()
        model.change { it.copy(feeText = "2") }
        // Shut by hand while the category is still missing: only the Save can open it again.
        model.change { it.copy(moreOpen = false) }
        assertFalse(ui().form.moreOpen)
        model.save()
        assertTrue(ui().showProblems)
        assertTrue(ui().form.moreOpen)
        assertNothingSent()
    }

    @Test
    fun aSaveStoppedByAMissingBonusCategoryOpensTheFoldToo() {
        startAdd()
        transfer()
        model.change { it.copy(bonusOn = true, bonusAmount = "1") }
        model.change { it.copy(moreOpen = false) }
        assertEquals(setOf(RuleIssue.BonusCategoryMissing), ui().issues)
        model.save()
        assertTrue(ui().form.moreOpen)
        assertNothingSent()
    }

    @Test
    fun aSaveStoppedByAnEndBeforeTheStartOpensTheFold() {
        startAdd()
        filled()
        model.change { it.copy(endDate = "2026-10-01") }
        assertFalse(ui().form.moreOpen)
        model.save()
        assertTrue(ui().form.moreOpen)
        assertNothingSent()
    }

    @Test
    fun aSaveStoppedByAnythingElseLeavesTheFoldAlone() {
        startAdd()
        filled()
        model.change { it.copy(title = "") }
        model.save()
        assertFalse(ui().form.moreOpen)
    }

    @Test
    fun editingATransferRuleOpensItWithItsFields() {
        startEdit(transferRule)
        assertEquals("transfer", ui().form.kind)
        assertEquals(id(2), ui().form.toAccountId)
        assertEquals("92.00", ui().form.receivedAmount)
        assertFalse(ui().canSave)
    }

    @Test
    fun aChangedAmountThatArrivesPatchesTheWholeTransferRuleWithTheVersion() {
        startEdit(transferRule)
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(transferRule.copy(version = 5))) }
        model.change { it.copy(receivedAmount = "93") }
        model.save()
        gone()
        val sent = writes().single()
        assertEquals("PATCH", sent.method)
        assertTrue(sent.body.contains(""""kind":"transfer","accountId":"${id(1)}","toAccountId":"${id(2)}","categoryId":null"""))
        assertTrue(sent.body.contains(""""receivedAmount":{"amount":9300,"currency":"EUR"}"""))
        assertTrue(sent.body.endsWith(""""expectedVersion":4}"""))
    }

    @Test
    fun editingARuleDoesNotTakeAnotherAccountsUsualFee() {
        startEdit(transferRule)
        val before = ui().form
        model.change { it.withAccount(ui().accounts.first { a -> a.id == id(2) }, prefillFee = ui().editing == null) }
        assertEquals(before.feeText, ui().form.feeText)
    }

    @Test
    fun aTransferRuleToAnArchivedAccountKeepsItOffered() {
        startEdit(transferRule.copy(toAccountId = id(3)))
        assertTrue(ui().accounts.any { it.id == id(3) })
    }

    @Test
    fun theSameTransferSentAgainKeepsItsKeyAndAChangedFeeDoesNot() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        transfer()
        model.save()
        finished()
        model.save()
        harness.until { create().size == 2 && !ui().saving }
        assertEquals(create()[0].idempotencyKey, create()[1].idempotencyKey)
        model.change { it.copy(feeText = "2", feeCategoryId = id(41)) }
        model.save()
        harness.until { create().size == 3 && !ui().saving }
        assertNotEquals(create()[0].idempotencyKey, create()[2].idempotencyKey)
    }

    @Test
    fun aTransferRuleIsNotMadeTwiceWhileItIsBeingSaved() {
        startAdd()
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(transferRule)) }
        transfer()
        model.save()
        model.save()
        gone()
        assertEquals(1, create().size)
    }
}

private val TagCreationDone = app.ledgerline.android.ui.editor.TagCreation()
