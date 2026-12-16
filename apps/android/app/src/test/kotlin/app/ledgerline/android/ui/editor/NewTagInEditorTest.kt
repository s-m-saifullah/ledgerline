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
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.HoldableSource
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.Tag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val Ledger = "ledger-a"
private const val TagsRoute = "/api/v1/ledgers/ledger-a/tags"
private val KeyPattern = Regex("^tag-[A-Za-z0-9._:-]{4,124}$")
private const val TakenSentence = "A tag with this name already exists, including archived tags."

/** "Create tag" in the Tag picker: what is sent, what the picker and the entry get, and what stays on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NewTagInEditorTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = OnlineHarness()
    private val memory = FakeFormMemory()
    private var sessions = 0
    private val server = FakeServer()

    private fun created(n: Int, name: String) = Tag(id(n), Ledger, name, null, 0, 1, Stamp, Stamp)

    private fun answer(value: Tag) = harness.json(201, ApiJson.encodeToString(Tag.serializer(), value))

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    @Before
    fun open() {
        harness.open()
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(
                    accounts = listOf(account(1, name = "Checking"), account(2, name = "Cash")),
                    tags = listOf(tag(30, name = "work"), tag(31, name = "trip"), tag(33, name = "old").copy(archivedAt = Stamp)),
                    transactions = listOf(
                        entry(11, amount = -3_000, payee = "Split").copy(isSplit = true),
                        entry(12, accountN = 1, amount = -100, payee = "Fee").copy(feeTransferId = "t2"),
                        entry(42, accountN = 1, amount = -700, kind = "transfer", payee = null).copy(transferId = "t2"),
                        entry(43, accountN = 2, amount = 700, kind = "transfer", payee = null).copy(transferId = "t2"),
                    ),
                    categories = listOf(syncCategory(20, "Food"), syncCategory(22, "Salary", kind = "income")),
                ).toRows(Ledger),
                "c", Stamp,
            )
        }
    }

    @After
    fun close() = harness.close()

    private fun editor(writes: TagWrites = TagWrites(harness.writer(), MirrorStore(harness.database))): EditorViewModel {
        val database = harness.database
        val outbox = outboxFor(database, FakeWallClock(Instant.parse("2026-10-22T15:00:00Z")))
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        val sync = SyncCoordinator(harness.session, SyncRunner(engine, PushEngine(server, outbox, lock), FakeLookup(), choice, harness.session), engine, FakeScheduler(), choice, FakeClock())
        return EditorViewModel(
            database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, memory,
            FakeWallClock(Instant.parse("2026-10-22T15:00:00Z")), CategoryWrites(harness.writer(), MirrorStore(database)), writes,
            RateReads(harness.reader()),
        )
    }

    private suspend fun EditorViewModel.opened(target: EditorTarget, session: String = "s${++sessions}"): EditorState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private fun EditorViewModel.finished() = harness.until { !tagCreation.value.creating }

    @Test
    fun creatingSendsTheTrimmedNameAndChoosesTheTagForTheEntry() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("  Holiday ")
        editor.finished()
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals(TagsRoute, sent.target)
        assertEquals("""{"name":"Holiday"}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals("Bearer tok", harness.tokens.single())
        assertEquals(TagCreation(), editor.tagCreation.value)
        val state = editor.state.value!!
        assertEquals(listOf(id(32)), state.form.tagIds)
        assertTrue(state.tags.any { it.id == id(32) && it.label == "Holiday" })
        assertTrue(state.knownTags.any { it.id == id(32) })
        // The tag is in the mirror as well, so the Tags screen and every picker have it.
        assertTrue(harness.database.dao().allTags(Ledger).any { it.id == id(32) && it.name == "Holiday" })
    }

    @Test
    fun theNewTagJoinsTheOnesAlreadyChosenAndTheListStaysInOrder() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Alpha")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.update { it.copy(tagIds = listOf(id(30))) }
        editor.createTag("Alpha")
        editor.finished()
        val state = editor.state.value!!
        assertEquals(listOf(id(30), id(32)), state.form.tagIds)
        assertEquals(listOf("Alpha", "trip", "work"), state.tags.map { it.label })
    }

    @Test
    fun theListStaysInOrderIgnoringCase() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Zed")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Zed")
        editor.finished()
        assertEquals(listOf("trip", "work", "Zed"), editor.state.value!!.tags.map { it.label })
    }

    @Test
    fun aTagMadeWhileTheEntryFilledUpIsInTheListButNotChosen() = runBlocking {
        harness.delayMillis = 400
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        val ten = (1..MaxTagsPerEntry).map { n -> id(100 + n) }
        editor.update { it.copy(tagIds = ten) }
        editor.finished()
        val state = editor.state.value!!
        assertEquals(ten, state.form.tagIds)
        assertTrue(state.tags.any { it.id == id(32) })
        assertEquals(TagCreation(), editor.tagCreation.value)
    }

    @Test
    fun anIncomeAndANewTransferCanMakeATagToo() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New(EntryMode.Income))
        editor.createTag("Holiday")
        editor.finished()
        assertEquals(listOf(id(32)), editor.state.value!!.form.tagIds)
        editor.opened(EditorTarget.New(EntryMode.Transfer))
        harness.route(TagsRoute) { answer(created(34, "Gift")) }
        editor.createTag("Gift")
        editor.finished()
        assertEquals(listOf(id(34)), editor.state.value!!.form.tagIds)
    }

    @Test
    fun aSavedTransferWithAFeeCanMakeATagToo() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        val state = editor.opened(EditorTarget.Transfer("t2"))
        assertNull(state.readOnly)
        editor.createTag("Holiday")
        editor.finished()
        assertEquals(listOf(id(32)), editor.state.value!!.form.tagIds)
    }

    @Test
    fun theNewTagIsSavedWithTheEntry() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.update { it.copy(amount = "4.50", categoryId = id(20)) }
        editor.createTag("Holiday")
        editor.finished()
        editor.save()
        withTimeout(5_000) { editor.state.first { it?.done == true } }
        // Saving writes the outbox and the sync sends it at once, so what the server received is what was saved.
        harness.until { server.requests.isNotEmpty() }
        val sent = server.requests.single().mutations.single().body
        assertEquals("""["${id(32)}"]""", sent["tagIds"].toString().replace(" ", ""))
    }

    @Test
    fun aNameThatBreaksTheRulesSendsNothing() = runBlocking {
        val editor = editor()
        editor.opened(EditorTarget.New())
        for (name in listOf("", "   ", "x".repeat(41), "a,b", "a;b", "a\u0007b")) editor.createTag(name)
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertEquals(TagCreation(), editor.tagCreation.value)
        assertEquals(emptyList<String>(), editor.state.value!!.form.tagIds)
    }

    @Test
    fun aNameAnotherTagHasSendsNothing() = runBlocking {
        val editor = editor()
        val opened = editor.opened(EditorTarget.New())
        // Every tag is known to the editor, the archived one too, though the picker offers only the live ones.
        assertEquals(listOf("old" to true, "trip" to false, "work" to false), opened.knownTags.map { it.label to it.archived }.sortedBy { it.first })
        assertEquals(listOf("trip", "work"), opened.tags.map { it.label })
        editor.createTag("WORK ")
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertNull(editor.tagCreation.value.error)
    }

    @Test
    fun anArchivedTagsNameSendsNothingAndSaysWhy() = runBlocking {
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Old")
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertEquals(TagCreation(creating = false, error = WriteError.Rejected(TakenSentence)), editor.tagCreation.value)
    }

    @Test
    fun anEntryAlreadyAtTheMostTagsMakesNoMore() = runBlocking {
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.update { it.copy(tagIds = (1..MaxTagsPerEntry).map { n -> id(100 + n) }) }
        editor.createTag("Holiday")
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun noTagIsMadeWhileTheEntryIsBeingSaved() = runBlocking {
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.update { it.copy(amount = "4.50", categoryId = id(20)) }
        editor.save()
        // Saving ends by putting back the state it began with, so a tag made meanwhile would be lost from the picker.
        assertTrue(editor.state.value!!.saving)
        editor.createTag("Holiday")
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
        assertEquals(TagCreation(), editor.tagCreation.value)
    }

    @Test
    fun anEntryThatCannotBeEditedMakesNoTag() = runBlocking {
        val editor = editor()
        editor.opened(EditorTarget.Entry(id(11)))
        editor.createTag("Holiday")
        assertTrue(harness.quiet())
        assertTrue(harness.recorded.isEmpty())
    }

    @Test
    fun noConnectionSaysSoAndChoosesNothing() = runBlocking {
        val editor = editor(TagWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database)))
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.finished()
        assertEquals(TagCreation(creating = false, error = WriteError.Offline), editor.tagCreation.value)
        assertEquals(emptyList<String>(), editor.state.value!!.form.tagIds)
        assertFalse(harness.database.dao().allTags(Ledger).any { it.name == "Holiday" })
    }

    @Test
    fun theServersSentenceIsShown() = runBlocking {
        harness.route(TagsRoute) { problem(409, TakenSentence) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.finished()
        assertEquals(WriteError.Rejected(TakenSentence), editor.tagCreation.value.error)
        assertEquals(emptyList<String>(), editor.state.value!!.form.tagIds)
    }

    @Test
    fun aViewerIsToldTheyMayNotChangeTheLedger() = runBlocking {
        harness.route(TagsRoute) { problem(403, "no") }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.finished()
        assertEquals(WriteError.Forbidden, editor.tagCreation.value.error)
    }

    @Test
    fun aTryAfterAFailureClearsTheErrorWhileItWorks() = runBlocking {
        harness.delayMillis = 300
        harness.route(TagsRoute) { harness.json(500, "{}") }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.finished()
        assertEquals(WriteError.Failed, editor.tagCreation.value.error)
        editor.createTag("Holiday")
        assertEquals(TagCreation(creating = true, error = null), editor.tagCreation.value)
        editor.finished()
    }

    @Test
    fun theSameNameKeepsItsKeyAfterAFailureAndAChangedNameGetsAnother() = runBlocking {
        harness.route(TagsRoute) { harness.json(500, "{}") }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.finished()
        editor.createTag("Holiday")
        harness.until { harness.recorded.size == 2 }
        editor.finished()
        editor.createTag("Holiday 2")
        harness.until { harness.recorded.size == 3 }
        editor.finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
        assertEquals(WriteError.Failed, editor.tagCreation.value.error)
    }

    @Test
    fun aKeyIsForgottenWhenTheEditorIsOpenedAgain() = runBlocking {
        harness.route(TagsRoute) { harness.json(500, "{}") }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.finished()
        editor.opened(EditorTarget.New())
        assertEquals(TagCreation(), editor.tagCreation.value)
        editor.createTag("Holiday")
        harness.until { harness.recorded.size == 2 }
        editor.finished()
        val keys = harness.recorded.map { it.idempotencyKey }
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun theTagIsChosenBeforeCreatingIsSeenDone() = runBlocking {
        // Anyone who sees the step done (a screen, or a test waiting for it) must also see the tag chosen; this spins to meet the gap every time.
        var early = 0
        repeat(30) { round ->
            // A name each round: a tag made in an earlier round is in the mirror, and its name is taken.
            harness.route(TagsRoute) { answer(created(32 + round * 2, "Holiday $round")) }
            val editor = editor()
            editor.opened(EditorTarget.New())
            editor.createTag("Holiday $round")
            val limit = System.nanoTime() + 5_000_000_000L
            while (editor.tagCreation.value.creating && System.nanoTime() < limit) { }
            if (editor.state.value!!.form.tagIds != listOf(id(32 + round * 2))) early++
        }
        assertEquals("times the tag was not yet chosen when the step was done", 0, early)
    }

    @Test
    fun aSecondTapWhileCreatingSendsNothingMore() = runBlocking {
        harness.delayMillis = 400
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        assertTrue(editor.tagCreation.value.creating)
        editor.createTag("Holiday")
        editor.createTag("Other")
        editor.finished()
        assertEquals(1, harness.recorded.size)
        assertEquals(listOf(id(32)), editor.state.value!!.form.tagIds)
    }

    @Test
    fun whatWasTypedWhileTheTagWasBeingMadeIsKept() = runBlocking {
        harness.delayMillis = 400
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.update { it.copy(amount = "4.50", note = "lunch") }
        editor.finished()
        val form = editor.state.value!!.form
        assertEquals("4.50", form.amount)
        assertEquals("lunch", form.note)
        assertEquals(listOf(id(32)), form.tagIds)
    }

    @Test
    fun aReplyAfterTheEditorWasReopenedDoesNotTouchTheNewOpening() = runBlocking {
        harness.delayMillis = 400
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        val editor = editor()
        editor.opened(EditorTarget.New())
        editor.createTag("Holiday")
        editor.opened(EditorTarget.New())
        harness.until { runBlocking { harness.database.dao().allTags(Ledger).any { it.id == id(32) } } }
        // The tag was made and is in the mirror, but the second opening has not been given it.
        assertEquals(TagCreation(), editor.tagCreation.value)
        assertEquals(emptyList<String>(), editor.state.value!!.form.tagIds)
    }

    private val tagBox = hasSetTextAction() and hasContentDescription("Search or add a tag")

    private fun showScreen(editor: EditorViewModel) {
        // A tall frame, as the other screen tests use, so the Tags row is on screen to be tapped.
        compose.setContent { Box(Modifier.requiredHeight(3000.dp)) { EditorScreen(EditorTarget.New(), "wiring", onClose = {}, viewModel = editor) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("+ Tag").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("+ Tag").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(tagBox).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(tagBox).performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
    }

    @Test
    fun theRealScreenMakesTheTagThroughTheRealViewModelAndClosesTheSheet() {
        harness.route(TagsRoute) { answer(created(32, "Holiday")) }
        showScreen(editor())
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Remove tag Holiday").fetchSemanticsNodes().isNotEmpty() }
        // The sheet closes in the frame after the chip appears, not in the same one: wait for it.
        compose.waitUntil(5_000) { compose.onAllNodes(tagBox).fetchSemanticsNodes().isEmpty() }
        compose.onNode(tagBox).assertDoesNotExist()
        assertEquals("""{"name":"Holiday"}""", harness.recorded.single().body)
    }

    @Test
    fun theRealScreenSaysWhyWhenThereIsNoConnectionAndKeepsTheName() {
        showScreen(editor(TagWrites(harness.writer(harness.closedOrigin()), MirrorStore(harness.database))))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Needs a connection.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(tagBox).assertExists()
        compose.onNodeWithText("Create tag “Holiday”").assertExists()
    }
}
