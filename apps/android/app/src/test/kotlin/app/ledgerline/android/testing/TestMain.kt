package app.ledgerline.android.testing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * `Dispatchers.Main` for one test. It remembers every coroutine that runs on Main, and [reset] cancels them and waits for them
 * before Main goes back, so a test ends with nothing left to do there. Without that, a view model's request still on its way is
 * answered on Main while Main is being reset, which throws IllegalStateException in that test and in the next one.
 *
 * Every test sets and resets Main through this (`TestMainScanTest`); the online screens' tests get it from [OnlineHarness].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TestMain {
    private var tracked: Tracked? = null

    fun set(dispatcher: CoroutineDispatcher = UnconfinedTestDispatcher()) {
        tracked = Tracked(dispatcher).also { Dispatchers.setMain(it) }
    }

    /** Call it first in the teardown, before the server and the database are closed. */
    fun reset() {
        tracked?.stop()
        tracked = null
        Dispatchers.resetMain()
    }

    /** [inner] with a note of every job it is asked to run. Delays go on to [inner] too, so a test's virtual time still holds. */
    @OptIn(InternalCoroutinesApi::class)
    private class Tracked(private val inner: CoroutineDispatcher) : CoroutineDispatcher(), Delay by (inner as Delay) {
        private val jobs = ConcurrentHashMap.newKeySet<Job>()

        // Asked at every start and every resume, also by a dispatcher that then runs the work where it is.
        override fun isDispatchNeeded(context: CoroutineContext): Boolean {
            context[Job]?.let(jobs::add)
            return inner.isDispatchNeeded(context)
        }

        override fun dispatch(context: CoroutineContext, block: Runnable) = inner.dispatch(context, block)

        fun stop() = runBlocking {
            withTimeout(10_000) {
                // A cancelled coroutine may start another from its `finally`, so look again until none is left.
                while (true) {
                    val left = jobs.filterNot { it.isCompleted }
                    if (left.isEmpty()) break
                    left.forEach { it.cancel() }
                    left.joinAll()
                }
            }
        }
    }
}
