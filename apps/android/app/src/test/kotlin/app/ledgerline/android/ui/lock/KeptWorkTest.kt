package app.ledgerline.android.ui.lock

import app.ledgerline.android.session.SessionEnd
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeTokenProtector
import app.ledgerline.api.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** What runs when a session ends, and that every screen holding typed work says what that is (ADR 0056). */
@OptIn(ExperimentalCoroutinesApi::class)
class KeptWorkTest {
    private val session = SessionManager(FakeTokenProtector(stored = SessionToken("tok")), FakeClock())
    private var cleared = 0

    @Before
    fun open() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun close() = Dispatchers.resetMain()

    private fun unlocked() = runBlocking { session.unlock() }

    @Test
    fun itIsLockedOnlyWhileTheSessionIs() {
        val kept = KeptWork(session)
        assertTrue(kept.locked)
        unlocked()
        assertFalse(kept.locked)
        session.endSession(null)
        assertFalse(kept.locked)
    }

    @Test
    fun nothingIsClearedByALockOrAnUnlock() {
        val kept = KeptWork(session)
        unlocked()
        kept.onSignOut("a") { cleared += 1 }
        session.lock()
        unlocked()
        assertEquals(0, cleared)
    }

    @Test
    fun aSessionThatEndsClearsOnceWhatWasKeptWhileUnlockedOrLocked() {
        val kept = KeptWork(session)
        unlocked()
        kept.onSignOut("a") { cleared += 1 }
        kept.onSignOut("b") { cleared += 10 }
        session.lock()
        session.endSession(SessionEnd.Expired)
        assertEquals(11, cleared)
        session.signedIn(SessionToken("next"))
        session.endSession(null)
        assertEquals(11, cleared)
    }

    private fun source(path: String) = File("src/main/kotlin/app/ledgerline/android", path).readText()

    @Test
    fun theAppProvidesTheLockAndKeepsThePlace() {
        val activity = source("MainActivity.kt")
        assertTrue(activity.contains("private val kept: KeptWork by viewModels()"))
        assertTrue(activity.contains("LocalLockHold provides kept"))
        assertTrue(Regex("""KeptPlace\(state\) \{ current ->""").containsMatchIn(activity))
    }

    @Test
    fun everyScreenThatOnlyKeepsItsWorkInMemoryClearsItAtASignOut() {
        val clears = mapOf(
            "ui/accounts/AccountsScreen.kt" to listOf("closeForm", "closeMenu", "dismissArchiveAsk", "dismissDeleteAsk", "dismissNotice"),
            "ui/categories/CategoriesScreen.kt" to listOf("closeForm", "closeMenu", "dismissAsk", "dismissDeleteAsk", "dismissNotice"),
            "ui/tags/TagsScreen.kt" to listOf("closeForm", "closeMenu", "dismissDeleteAsk", "dismissNotice"),
            "ui/currencies/CurrenciesScreen.kt" to listOf("closeSheet", "closeForm", "dismissDelete", "dismissNotice"),
            "ui/recurring/RecurringScreen.kt" to listOf("viewModel.close", "formModel.close"),
            "ui/home/SignedInScreen.kt" to listOf("budgets.closeLimit"),
        )
        clears.forEach { (path, calls) ->
            val block = Regex("""OnSignOut \{([^}]*)\}""").find(source(path))?.groupValues?.get(1)
            assertTrue("$path says what a sign-out clears", block != null)
            calls.forEach { call -> assertTrue("$path clears with $call", Regex("""\b${Regex.escape(call)}\(\)""").containsMatchIn(block!!)) }
        }
    }
}
