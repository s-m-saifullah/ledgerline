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

    /** Waits for the pull a stale answer brings, and for it to finish writing, so it cannot land after the test is torn down. */
    private fun pulled() {
        harness.until { pulls.get() >= 1 }
        Thread.sleep(300)
    }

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
        pulled()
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

    private fun tagRow(n: Int) = runBlocking { harness.database.dao().allTags(Ledger) }.single { it.id == id(n) }

    private fun server(n: Int, name: String, version: Int, archived: Boolean = false) =
        harness.json(200, ApiJson.encodeToString(Tag.serializer(), Tag(id(n), Ledger, name, if (archived) Stamp else null, 0, version, Stamp, Stamp)))

    private fun rename(n: Int, name: String) {
        viewModel.startRename(tagRow(n))
        viewModel.changeName(name)
        viewModel.save()
    }

    @Test
    fun aRowsSheetOpensAndClosesAndShutsTheOtherThingsOpen() {
        viewModel.openMenu(tagRow(30))
        assertEquals(id(30), viewModel.view.value.menu?.id)
        viewModel.closeMenu()
        assertNull(viewModel.view.value.menu)
        viewModel.openMenu(tagRow(30))
        viewModel.startRename(tagRow(30))
        assertNull(viewModel.view.value.menu)
        assertEquals(TagForm("work", tagRow(30)), viewModel.view.value.form)
    }

    @Test
    fun renamingSendsTheTrimmedNameWithTheVersionAndTheListFollows() {
        harness.route("$TagsRoute/${id(30)}") { server(30, "office", 2) }
        rename(30, "  office ")
        finished()
        val sent = harness.recorded.single()
        assertEquals("PATCH", sent.method)
        assertEquals("$TagsRoute/${id(30)}", sent.target)
        assertEquals("""{"name":"office","expectedVersion":1}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertNull(viewModel.view.value.form)
        assertEquals(TagNotice.Renamed("office"), viewModel.view.value.notice)
        harness.until { active() == listOf("office", "trip") }
        assertEquals(2, tagRow(30).version)
    }

    @Test
    fun anUnchangedNameSendsNothingButAChangeOfCaseGoesThrough() {
        harness.route("$TagsRoute/${id(30)}") { server(30, "Work", 2) }
        rename(30, "work")
        rename(30, "  work ")
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        viewModel.changeName("Work")
        viewModel.save()
        finished()
        assertEquals("""{"name":"Work","expectedVersion":1}""", harness.recorded.single().body)
    }

    @Test
    fun aRenameToANameAnotherTagHasOrThatBreaksTheRulesSendsNothing() {
        for (name in listOf("", "   ", "x".repeat(41), "a,b", "TRIP", " old ")) rename(30, name)
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertNull(viewModel.view.value.notice)
    }

    @Test
    fun anArchivedTagCanBeRenamedToo() {
        harness.route("$TagsRoute/${id(32)}") { server(32, "older", 2, archived = true) }
        rename(32, "older")
        finished()
        assertEquals("""{"name":"older","expectedVersion":1}""", harness.recorded.single().body)
        harness.until { archived() == listOf("older") }
    }

    @Test
    fun aRenameThatTheServerRefusesKeepsTheSheetShowsItsSentenceAndPulls() {
        harness.route("$TagsRoute/${id(30)}") { problem(409, TakenSentence) }
        rename(30, "office")
        finished()
        assertEquals(WriteError.Rejected(TakenSentence), viewModel.view.value.error)
        assertEquals("office", viewModel.view.value.form?.name)
        assertEquals(tagRow(30), viewModel.view.value.form?.editing)
        pulled()
    }

    @Test
    fun aRenameWithNoConnectionKeepsTheSheetAndTheNewName() {
        val offline = TagsViewModel(
            harness.database.reads(), LedgerView(harness.database.reads(), harness.database.dao(), harness.database.outbox()),
            TagWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database)), syncStub(),
        )
        val collecting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { offline.items.collect { } }
        harness.until { offline.items.value != null }
        offline.startRename(tagRow(30))
        offline.changeName("office")
        offline.save()
        harness.until { !offline.view.value.saving }
        collecting.cancel()
        assertEquals("office", offline.view.value.form?.name)
        assertEquals(WriteError.Offline, offline.view.value.error)
    }

    @Test
    fun theSameRenameKeepsItsKeyAfterAFailureAndAChangedNameGetsAnotherAndAClosedSheetForgetsIt() {
        harness.route("$TagsRoute/${id(30)}") { harness.json(500, "{}") }
        rename(30, "office")
        finished()
        viewModel.save()
        harness.until { harness.recorded.size == 2 }
        finished()
        viewModel.changeName("desk")
        viewModel.save()
        harness.until { harness.recorded.size == 3 }
        finished()
        viewModel.closeForm()
        rename(30, "desk")
        harness.until { harness.recorded.size == 4 }
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
        assertNotEquals(keys[2], keys[3])
    }

    @Test
    fun aSecondTapOnSaveWhileRenamingSendsNothingMore() {
        harness.delayMillis = 400
        harness.route("$TagsRoute/${id(30)}") { server(30, "office", 2) }
        rename(30, "office")
        assertTrue(viewModel.view.value.saving)
        viewModel.save()
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun archivingSendsTheVersionAtOnceWithNoQuestionAndTheTagMovesToTheFold() {
        harness.route("$TagsRoute/${id(31)}/archive") { server(31, "trip", 2, archived = true) }
        viewModel.openMenu(tagRow(31))
        viewModel.archive(tagRow(31))
        finished()
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$TagsRoute/${id(31)}/archive", sent.target)
        assertEquals("""{"expectedVersion":1}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertNull(viewModel.view.value.menu)
        assertNull(viewModel.view.value.deleteAsk)
        assertEquals(TagNotice.Archived("trip"), viewModel.view.value.notice)
        harness.until { archived() == listOf("old", "trip") && active() == listOf("work") }
    }

    @Test
    fun unarchivingSendsTheVersionAndTheTagComesBack() {
        harness.route("$TagsRoute/${id(32)}/unarchive") { server(32, "old", 2) }
        viewModel.unarchive(tagRow(32))
        finished()
        assertEquals("$TagsRoute/${id(32)}/unarchive", harness.recorded.single().target)
        assertEquals("""{"expectedVersion":1}""", harness.recorded.single().body)
        assertEquals(TagNotice.Unarchived("old"), viewModel.view.value.notice)
        harness.until { active() == listOf("old", "trip", "work") }
    }

    @Test
    fun aRefusedArchiveShowsItsSentenceUnderTheBarAndPulls() {
        harness.route("$TagsRoute/${id(31)}/archive") { problem(409, "This tag is already archived.") }
        viewModel.archive(tagRow(31))
        finished()
        assertEquals(WriteError.Rejected("This tag is already archived."), viewModel.view.value.error)
        assertNull(viewModel.view.value.notice)
        pulled()
    }

    @Test
    fun aTapOnArchiveWhileAWriteIsRunningSendsNothingMore() {
        harness.delayMillis = 400
        harness.route("$TagsRoute/${id(31)}/archive") { server(31, "trip", 2, archived = true) }
        viewModel.archive(tagRow(31))
        viewModel.archive(tagRow(31))
        viewModel.unarchive(tagRow(32))
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun nothingElseStartsWhileAWriteIsRunning() {
        harness.delayMillis = 400
        harness.route("$TagsRoute/${id(31)}/archive") { server(31, "trip", 2, archived = true) }
        // A delete question is open when a write starts: confirming it must wait.
        viewModel.askDelete(tagRow(32))
        viewModel.archive(tagRow(31))
        assertTrue(viewModel.view.value.saving)
        viewModel.openMenu(tagRow(30))
        viewModel.startRename(tagRow(30))
        viewModel.askDelete(tagRow(30))
        viewModel.confirmDelete()
        assertNull(viewModel.view.value.menu)
        assertNull(viewModel.view.value.form)
        assertEquals(tagRow(32).id, viewModel.view.value.deleteAsk?.tag?.id)
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun openingASheetOrAQuestionClearsTheOldNoticeAndTheOldError() {
        harness.route("$TagsRoute/${id(31)}/archive") { server(31, "trip", 2, archived = true) }
        viewModel.archive(tagRow(31))
        finished()
        assertEquals(TagNotice.Archived("trip"), viewModel.view.value.notice)
        viewModel.openMenu(tagRow(30))
        assertNull(viewModel.view.value.notice)
        harness.route("$TagsRoute/${id(30)}/archive") { problem(409, "This tag is already archived.") }
        viewModel.archive(tagRow(30))
        finished()
        assertTrue(viewModel.view.value.error != null)
        viewModel.askDelete(tagRow(32))
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun startingARenameClearsTheOldNotice() {
        harness.route("$TagsRoute/${id(31)}/archive") { server(31, "trip", 2, archived = true) }
        viewModel.archive(tagRow(31))
        finished()
        assertEquals(TagNotice.Archived("trip"), viewModel.view.value.notice)
        viewModel.startRename(tagRow(30))
        assertNull(viewModel.view.value.notice)
    }

    private fun bumpVersion(n: Int) = runBlocking {
        harness.database.dao().putTags(listOf(tagRow(n).copy(version = 2)))
    }

    @Test
    fun everyWritesKeyFollowsTheVersionOfTheTagItIsFor() {
        harness.route("$TagsRoute/${id(30)}") { harness.json(500, "{}") }
        harness.route("$TagsRoute/${id(31)}/archive") { harness.json(500, "{}") }
        harness.route("$TagsRoute/${id(32)}/unarchive") { harness.json(500, "{}") }
        // The delete of an unused tag (the archived one) and the rename, the archive and the unarchive each fail once at version 1...
        rename(30, "office")
        finished()
        viewModel.archive(tagRow(31))
        finished()
        viewModel.unarchive(tagRow(32))
        finished()
        viewModel.askDelete(tagRow(32))
        harness.route("$TagsRoute/${id(32)}") { harness.json(500, "{}") }
        viewModel.confirmDelete()
        finished()
        val before = harness.recorded.map { it.idempotencyKey }
        assertEquals(4, before.distinct().size)
        // ...then the tags change on the server (a pull brings version 2) and the same writes are tried again.
        listOf(30, 31, 32).forEach { bumpVersion(it) }
        harness.until { tagRow(30).version == 2 && tagRow(31).version == 2 && tagRow(32).version == 2 }
        // (Nothing closes the sheet or clears the keys in between: only the version tells the two tries apart.)
        rename(30, "office")
        finished()
        viewModel.archive(tagRow(31))
        finished()
        viewModel.unarchive(tagRow(32))
        finished()
        viewModel.askDelete(tagRow(32))
        viewModel.confirmDelete()
        finished()
        val after = harness.recorded.map { it.idempotencyKey }.drop(4)
        assertEquals(4, after.size)
        assertEquals(emptySet<String?>(), before.toSet().intersect(after.toSet()))
    }

    @Test
    fun archivingAndUnarchivingTheSameTagNeverShareAKey() {
        harness.route("$TagsRoute/${id(31)}/archive") { harness.json(500, "{}") }
        harness.route("$TagsRoute/${id(31)}/unarchive") { harness.json(500, "{}") }
        viewModel.archive(tagRow(31))
        finished()
        viewModel.unarchive(tagRow(31))
        finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun unarchivingClosesTheSheetItWasChosenIn() {
        harness.route("$TagsRoute/${id(32)}/unarchive") { server(32, "old", 2) }
        viewModel.openMenu(tagRow(32))
        viewModel.unarchive(tagRow(32))
        assertNull(viewModel.view.value.menu)
        finished()
    }

    @Test
    fun anotherWriteClearsTheOldNoticeAndTheOldError() {
        harness.route("$TagsRoute/${id(31)}/archive") { server(31, "trip", 2, archived = true) }
        viewModel.archive(tagRow(31))
        finished()
        assertEquals(TagNotice.Archived("trip"), viewModel.view.value.notice)
        harness.route("$TagsRoute/${id(32)}/unarchive") { problem(409, "This tag is already active.") }
        viewModel.unarchive(tagRow(32))
        finished()
        assertNull(viewModel.view.value.notice)
        assertEquals(WriteError.Rejected("This tag is already active."), viewModel.view.value.error)
        viewModel.openMenu(tagRow(30))
        assertNull(viewModel.view.value.error)
    }

    @Test
    fun deletingATagInUseAsksAndSendsNothingAndOffersToArchiveInstead() {
        viewModel.openMenu(tagRow(30))
        viewModel.askDelete(tagRow(30))
        assertNull(viewModel.view.value.menu)
        assertEquals(DeleteAsk(tagRow(30), 2), viewModel.view.value.deleteAsk)
        assertTrue(viewModel.view.value.deleteAsk!!.canArchiveInstead)
        viewModel.confirmDelete()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertEquals(DeleteAsk(tagRow(30), 2), viewModel.view.value.deleteAsk)
    }

    @Test
    fun archivingInsteadArchivesAtOnceAndClosesTheQuestion() {
        harness.route("$TagsRoute/${id(30)}/archive") { server(30, "work", 2, archived = true) }
        viewModel.askDelete(tagRow(30))
        viewModel.archiveInstead()
        assertNull(viewModel.view.value.deleteAsk)
        finished()
        assertEquals("$TagsRoute/${id(30)}/archive", harness.recorded.single().target)
        assertEquals(TagNotice.Archived("work"), viewModel.view.value.notice)
    }

    @Test
    fun anArchivedTagInUseCannotBeArchivedInstead() {
        runBlocking {
            outbox.createEntry(
                Ledger,
                buildJsonObject {
                    put("accountId", id(1)); put("categoryId", null as String?); put("kind", "expense"); put("date", "2026-10-21")
                    put("amount", buildJsonObject { put("amount", -100L); put("currency", "USD") }); put("payee", "Cafe")
                    put("status", "cleared"); put("tagIds", JsonArray(listOf(JsonPrimitive(id(32)))))
                },
            )
        }
        harness.until { viewModel.usage.value[id(32)] == 1 }
        viewModel.askDelete(tagRow(32))
        // Counted with the change not yet sent: the phone refuses before the server could.
        assertEquals(DeleteAsk(tagRow(32), 1), viewModel.view.value.deleteAsk)
        assertFalse(viewModel.view.value.deleteAsk!!.canArchiveInstead)
        viewModel.archiveInstead()
        viewModel.confirmDelete()
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun deletingAnUnusedTagSendsTheVersionLeavesATombstoneAndSaysSo() {
        harness.route("$TagsRoute/${id(32)}") { harness.json(204, "") }
        viewModel.askDelete(tagRow(32))
        assertEquals(DeleteAsk(tagRow(32), 0), viewModel.view.value.deleteAsk)
        viewModel.confirmDelete()
        finished()
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals("$TagsRoute/${id(32)}", sent.target)
        assertEquals("""{"expectedVersion":1}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertNull(viewModel.view.value.deleteAsk)
        assertEquals(TagNotice.Deleted("old"), viewModel.view.value.notice)
        harness.until { archived().isEmpty() }
        assertTrue(tagRow(32).deletedAt != null)
    }

    @Test
    fun aDeleteTheServerRefusesShowsItsSentenceAndPulls() {
        harness.route("$TagsRoute/${id(32)}") { problem(409, "Remove this tag from its entries first, or archive it to keep its history.") }
        viewModel.askDelete(tagRow(32))
        viewModel.confirmDelete()
        finished()
        assertEquals(WriteError.Rejected("Remove this tag from its entries first, or archive it to keep its history."), viewModel.view.value.error)
        assertNull(viewModel.view.value.deleteAsk)
        pulled()
        assertEquals(null, tagRow(32).deletedAt)
    }

    @Test
    fun theDeleteQuestionCanBeDismissedAndAConfirmedDeleteIsNotSentTwice() {
        harness.delayMillis = 400
        harness.route("$TagsRoute/${id(32)}") { harness.json(204, "") }
        viewModel.askDelete(tagRow(32))
        viewModel.dismissDeleteAsk()
        assertNull(viewModel.view.value.deleteAsk)
        viewModel.confirmDelete()
        assertTrue(harness.quiet())
        viewModel.askDelete(tagRow(32))
        viewModel.confirmDelete()
        viewModel.confirmDelete()
        finished()
        assertEquals(1, harness.recorded.size)
    }

    @Test
    fun aRetriedDeleteKeepsItsKey() {
        harness.route("$TagsRoute/${id(32)}") { harness.json(500, "{}") }
        viewModel.askDelete(tagRow(32))
        viewModel.confirmDelete()
        finished()
        viewModel.askDelete(tagRow(32))
        viewModel.confirmDelete()
        harness.until { harness.recorded.size == 2 }
        finished()
        // The same delete of the same version keeps its key, so a lost reply and a second tap cannot do it twice.
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
    }

    // The real screen over this view model.

    private val opened = mutableListOf<String>()

    private fun showScreen() = compose.setContent {
        Box(Modifier.requiredHeight(3000.dp)) {
            TagsScreen(refreshing = false, onRefresh = {}, onBack = {}, onViewEntries = { opened += it }, bottomSpace = 0.dp, viewModel = viewModel)
        }
    }

    @Test
    fun theRealScreenShowsTheTagsWithTheirCountsAndARowOpensItsActionsThenItsTransactions() {
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("work").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2 transactions").assertExists()
        compose.onNodeWithText("1 transaction").assertExists()
        compose.onNodeWithText("work").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("View transactions").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(emptyList<String>(), opened)
        compose.onNodeWithText("View transactions").performClick()
        assertEquals(listOf(id(30)), opened)
        assertNull(viewModel.view.value.menu)
    }

    private fun openRow(name: String, then: String) {
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(then).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theRealScreenRenamesATagThroughItsSheet() {
        harness.route("$TagsRoute/${id(30)}") { harness.json(200, ApiJson.encodeToString(Tag.serializer(), Tag(id(30), Ledger, "office", null, 2, 2, Stamp, Stamp))) }
        openRow("work", "Rename")
        compose.onNodeWithText("Rename").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Rename tag").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Name").performTextReplacement("office")
        compose.onNode(androidx.compose.ui.test.hasText("Save") and androidx.compose.ui.test.hasClickAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Renamed to office.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("""{"name":"office","expectedVersion":1}""", harness.recorded.single().body)
        compose.onNodeWithText("office").assertExists()
    }

    @Test
    fun theRealScreenArchivesATagAtOnceWithNoQuestion() {
        harness.route("$TagsRoute/${id(31)}/archive") { harness.json(200, ApiJson.encodeToString(Tag.serializer(), Tag(id(31), Ledger, "trip", Stamp, 1, 2, Stamp, Stamp))) }
        openRow("trip", "Archive")
        compose.onNodeWithText("Archive").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Archived trip. It stays on its transactions.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("""{"expectedVersion":1}""", harness.recorded.single().body)
        assertEquals("POST", harness.recorded.single().method)
    }

    @Test
    fun theRealScreenRefusesToDeleteATagInUseAndOffersToArchiveIt() {
        harness.route("$TagsRoute/${id(30)}/archive") { harness.json(200, ApiJson.encodeToString(Tag.serializer(), Tag(id(30), Ledger, "work", Stamp, 2, 2, Stamp, Stamp))) }
        openRow("work", "Delete")
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Can't delete this tag").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("work is on 2 transactions, so it can't be deleted.").assertExists()
        assertTrue(harness.recorded.isEmpty())
        compose.onNodeWithText("Archive instead").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Archived work. It stays on its transactions.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("""{"expectedVersion":1}""", harness.recorded.single().body)
    }

    @Test
    fun theRealScreenUnarchivesAnArchivedTag() {
        harness.route("$TagsRoute/${id(32)}/unarchive") { harness.json(200, ApiJson.encodeToString(Tag.serializer(), Tag(id(32), Ledger, "old", null, 0, 2, Stamp, Stamp))) }
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 archived").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1 archived").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("old").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("old").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Unarchive").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Unarchive").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Unarchived old.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("$TagsRoute/${id(32)}/unarchive", harness.recorded.single().target)
    }

    @Test
    fun theRealScreenClosesTheSheetAndTheQuestionWithCancelAndSendsNothing() {
        openRow("work", "View transactions")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { viewModel.view.value.menu == null }
        compose.onNodeWithText("View transactions").assertDoesNotExist()
        compose.onNodeWithText("work").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Can't delete this tag").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Close").performClick()
        compose.waitUntil(5_000) { viewModel.view.value.deleteAsk == null }
        compose.onNodeWithText("Can't delete this tag").assertDoesNotExist()
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun theRealScreenDeletesAnUnusedTagAfterAQuestion() {
        harness.route("$TagsRoute/${id(32)}") { harness.json(204, "") }
        showScreen()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 archived").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1 archived").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("old").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("old").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Delete this tag?").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(harness.recorded.isEmpty())
        compose.onNode(androidx.compose.ui.test.hasText("Delete") and androidx.compose.ui.test.hasClickAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Deleted old.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("DELETE", harness.recorded.single().method)
        assertEquals("""{"expectedVersion":1}""", harness.recorded.single().body)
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
