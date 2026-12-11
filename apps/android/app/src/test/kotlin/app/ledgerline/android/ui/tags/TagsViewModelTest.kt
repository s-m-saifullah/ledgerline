package app.ledgerline.android.ui.tags

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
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
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.tagLink
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.SyncResponse
import app.ledgerline.api.Tag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

private const val Ledger = "ledger-a"
private const val TagsRoute = "/api/v1/ledgers/ledger-a/tags"
private val KeyPattern = Regex("^tag-[A-Za-z0-9._:-]{4,124}$")
private const val TakenSentence = "A tag with this name already exists, including archived tags."

/** Tags against a mock server and the real mirror: what is listed and counted, what is sent, and what stays on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TagsViewModelTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private val pulls = AtomicInteger()
    private lateinit var viewModel: TagsViewModel
    private lateinit var outbox: OutboxStore
    private lateinit var watching: Job

    private fun created(n: Int, name: String) = Tag(id(n), Ledger, name, null, 0, 1, Stamp, Stamp)

    private fun answer(value: Tag) = harness.json(201, ApiJson.encodeToString(Tag.serializer(), value))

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
                    accounts = listOf(account(1, name = "Checking")),
                    tags = listOf(tag(30, name = "work"), tag(31, name = "trip"), tag(32, name = "old").copy(archivedAt = Stamp)),
                    transactions = listOf(entry(10, amount = -1_000), entry(11, amount = -500)),
                    links = listOf(tagLink(40, 10, 30), tagLink(41, 11, 30), tagLink(42, 11, 31)),
                ).toRows(Ledger),
                "c0", Stamp,
            )
        }
        outbox = outboxFor(database)
        val lock = SyncLock()
        val source = object : PullSource {
            override suspend fun pull(ledgerId: String, cursor: String?, limit: Int): SyncResponse {
                pulls.incrementAndGet()
                return page()
            }
        }
        val engine = SyncEngine(source, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val runner = SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, harness.session)
        val sync = SyncCoordinator(harness.session, runner, engine, FakeScheduler(), choice, FakeClock())
        viewModel = TagsViewModel(database.reads(), LedgerView(database.reads(), database.dao(), database.outbox()), TagWrites(harness.writer(), MirrorStore(database)), sync)
        // The screen collects these while it shows; here a collector stands in for it.
        watching = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch {
            launch { viewModel.groups.collect { } }
            launch { viewModel.items.collect { } }
            launch { viewModel.usage.collect { } }
        }
        harness.until { viewModel.groups.value != null && viewModel.usage.value.isNotEmpty() }
    }

    @After
    fun close() {
        watching.cancel()
        harness.close()
    }

    private fun active() = viewModel.groups.value!!.active.map { it.name }

    private fun archived() = viewModel.groups.value!!.archived.map { it.name }

    private fun typeAndSave(name: String) {
        viewModel.startAdd()
        viewModel.changeName(name)
        viewModel.save()
    }

    private fun finished() = harness.until { !viewModel.view.value.saving }

    @Test
    fun theListFollowsTheMirrorByNameWithTheArchivedOnesApart() {
        assertEquals(listOf("trip", "work"), active())
        assertEquals(listOf("old"), archived())
    }

    @Test
    fun theSearchNarrowsBothLists() {
        viewModel.setSearch("o")
        harness.until { active() == listOf("work") }
        assertEquals(listOf("old"), archived())
        viewModel.setSearch("zzz")
        harness.until { active().isEmpty() }
        assertEquals(emptyList<String>(), archived())
    }

    @Test
    fun theCountsComeFromTheMirrorAndFollowUnsentChanges() {
        assertEquals(mapOf(id(30) to 2, id(31) to 1), viewModel.usage.value)
        runBlocking {
            outbox.createEntry(
                Ledger,
                buildJsonObject {
                    put("accountId", id(1)); put("categoryId", null as String?); put("kind", "expense"); put("date", "2026-10-21")
                    put("amount", buildJsonObject { put("amount", -100L); put("currency", "USD") }); put("payee", "Cafe")
                    put("status", "cleared"); put("tagIds", JsonArray(listOf(JsonPrimitive(id(30)))))
                },
            )
        }
        harness.until { viewModel.usage.value[id(30)] == 3 }
    }

    @Test
    fun theArchivedFoldOpensAndShutsAgain() {
        assertFalse(viewModel.view.value.archivedOpen)
        viewModel.toggleArchived()
        assertTrue(viewModel.view.value.archivedOpen)
        viewModel.toggleArchived()
        assertFalse(viewModel.view.value.archivedOpen)
    }

    @Test
    fun theAddSheetOpensEmptyAndClosesWithItsErrorGone() {
        assertNull(viewModel.view.value.form)
        viewModel.startAdd()
        assertEquals(TagForm(""), viewModel.view.value.form)
        viewModel.changeName("Holiday")
        assertEquals(TagForm("Holiday"), viewModel.view.value.form)
        viewModel.closeForm()
        assertNull(viewModel.view.value.form)
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun addingSendsTheTrimmedNameClosesTheSheetSaysSoAndTheTagIsListed() {
        harness.route(TagsRoute) { answer(created(33, "Holiday")) }
        typeAndSave("  Holiday ")
        finished()
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals(TagsRoute, sent.target)
        assertEquals("""{"name":"Holiday"}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals("Bearer tok", harness.tokens.single())
        assertNull(viewModel.view.value.form)
        assertEquals(TagNotice.Added("Holiday"), viewModel.view.value.notice)
        harness.until { "Holiday" in active() }
        assertTrue(runBlocking { harness.database.dao().allTags(Ledger) }.any { it.id == id(33) })
    }

    @Test
    fun aNameThatBreaksTheRulesOrIsTakenSendsNothing() {
        for (name in listOf("", "   ", "x".repeat(41), "a,b", "a;b", "WORK", " trip ", "old")) {
            typeAndSave(name)
            assertFalse(viewModel.view.value.saving)
        }
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun noConnectionKeepsTheSheetAndTheNameAndSaysSo() {
        val offline = TagsViewModel(
            harness.database.reads(), LedgerView(harness.database.reads(), harness.database.dao(), harness.database.outbox()),
            TagWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database)), syncStub(),
        )
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { offline.items.collect { } }
        harness.until { offline.items.value != null }
        offline.startAdd()
        offline.changeName("Holiday")
        offline.save()
        harness.until { !offline.view.value.saving }
        collecting.cancel()
        assertEquals(TagForm("Holiday"), offline.view.value.form)
        assertEquals(WriteError.Offline, offline.view.value.error)
        assertNull(offline.view.value.notice)
    }

    private fun syncStub(): SyncCoordinator {
        val lock = SyncLock()
        val engine = SyncEngine(object : PullSource { override suspend fun pull(ledgerId: String, cursor: String?, limit: Int) = page() }, MirrorStore(harness.database), lock)
        val choice = FakeLedgerChoice(Ledger)
        return SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
    }

    @Test
    fun theServersSentenceIsShownAndABrokenVersionBringsAPull() {
        harness.route(TagsRoute) { problem(409, TakenSentence) }
        typeAndSave("Holiday")
        finished()
        assertEquals(WriteError.Rejected(TakenSentence), viewModel.view.value.error)
        assertEquals(TagForm("Holiday"), viewModel.view.value.form)
        harness.until { pulls.get() >= 1 }
    }

    @Test
    fun aViewerIsToldTheyMayNotChangeTheLedgerAndNothingIsPulled() {
        harness.route(TagsRoute) { problem(403, "no") }
        typeAndSave("Holiday")
        finished()
        assertEquals(WriteError.Forbidden, viewModel.view.value.error)
        assertEquals(0, pulls.get())
    }

    @Test
    fun editingTheNameClearsTheError() {
        harness.route(TagsRoute) { harness.json(500, "{}") }
        typeAndSave("Holiday")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.changeName("Holiday 2")
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun theSameNameKeepsItsKeyAfterAFailureAndAChangedNameGetsAnother() {
        harness.route(TagsRoute) { harness.json(500, "{}") }
        typeAndSave("Holiday")
        finished()
        viewModel.save()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.changeName("Holiday 2")
        viewModel.save()
        harness.until { harness.recorded.size == 3 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    @Test
    fun aKeyIsNeverReusedForALaterTagOfTheSameName() {
        harness.route(TagsRoute) { answer(created(33, "Holiday")) }
        typeAndSave("Holiday")
        finished()
        // The tag goes away elsewhere (deleted), and the same name is made again: it must not replay the first answer.
        runBlocking {
            harness.database.dao().putTags(listOf(harness.database.dao().allTags(Ledger).single { it.id == id(33) }.let { it.copy(version = 2, deletedAt = Stamp) }))
        }
        harness.until { "Holiday" !in active() }
        harness.route(TagsRoute) { answer(created(34, "Holiday")) }
        typeAndSave("Holiday")
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun aSecondTapWhileSavingSendsNothingMoreAndTheSheetStaysOpen() {
        harness.delayMillis = 400
        harness.route(TagsRoute) { answer(created(33, "Holiday")) }
        typeAndSave("Holiday")
        assertTrue(viewModel.view.value.saving)
        viewModel.save()
        viewModel.closeForm()
        assertEquals(TagForm("Holiday"), viewModel.view.value.form)
        finished()
        assertEquals(1, harness.recorded.size)
        assertNull(viewModel.view.value.form)
    }

    @Test
    fun theNoticeGoesWhenAnotherAddStarts() {
        harness.route(TagsRoute) { answer(created(33, "Holiday")) }
        typeAndSave("Holiday")
        finished()
        assertEquals(TagNotice.Added("Holiday"), viewModel.view.value.notice)
        viewModel.startAdd()
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun theNoticeGoesWhenItIsDismissed() {
        harness.route(TagsRoute) { answer(created(33, "Holiday")) }
        typeAndSave("Holiday")
        finished()
        viewModel.dismissNotice()
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun closingTheSheetAfterAFailureTakesTheErrorAway() {
        harness.route(TagsRoute) { harness.json(500, "{}") }
        typeAndSave("Holiday")
        finished()
        assertEquals(WriteError.Failed, viewModel.view.value.error)
        viewModel.closeForm()
        assertNull(viewModel.view.value.form)
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun aKeyIsForgottenWhenTheSheetIsClosed() {
        harness.route(TagsRoute) { harness.json(500, "{}") }
        typeAndSave("Holiday")
        finished()
        viewModel.closeForm()
        typeAndSave("Holiday")
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    // The real screen over this view model.

    private val opened = mutableListOf<String>()

    private fun showScreen() = compose.setContent {
        Box(Modifier.requiredHeight(3000.dp)) {
            TagsScreen(refreshing = false, onRefresh = {}, onBack = {}, onViewEntries = { opened += it }, bottomSpace = 0.dp, viewModel = viewModel)
        }
    }

    @Test
    fun theRealScreenShowsTheTagsWithTheirCountsAndARowOpensItsTransactions() {
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("work").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2 transactions").assertExists()
        compose.onNodeWithText("1 transaction").assertExists()
        compose.onNodeWithText("work").performClick()
        assertEquals(listOf(id(30)), opened)
    }

    @Test
    fun theRealScreenSearchesAndOpensTheArchivedFold() {
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("work").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("old").assertDoesNotExist()
        compose.onNodeWithText("1 archived").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("old").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("tr")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("work").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("trip").assertExists()
    }

    @Test
    fun theRealScreenAddsATagThroughTheRealViewModel() {
        harness.route(TagsRoute) { answer(created(33, "Holiday")) }
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("work").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Add tag").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size > 1 }
        compose.onNodeWithContentDescription("Name").performTextReplacement("Holiday")
        compose.onNode(androidx.compose.ui.test.hasText("Add tag") and androidx.compose.ui.test.hasClickAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Added Holiday.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Holiday").assertExists()
        assertEquals("""{"name":"Holiday"}""", harness.recorded.single().body)
    }
}
