package app.ledgerline.android.testing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [TestMain] against work of the kind a view model leaves behind: started on Main and not finished when the test ends. */
@OptIn(ExperimentalCoroutinesApi::class)
class TestMainTest {
    private val main = TestMain()

    /** Scoped as a view model's work is. */
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Test
    fun anAnswerThatComesAfterResetFindsNothingWaitingForIt() {
        main.set()
        val answer = CompletableDeferred<Unit>()
        var answered = false
        val waiting = scope().launch {
            answer.await()
            answered = true
        }
        main.reset()
        assertTrue(waiting.isCompleted)
        answer.complete(Unit)
        assertEquals(false, answered)
    }

    @Test
    fun workThatCannotBeCutShortIsWaitedFor() {
        main.set()
        val started = CountDownLatch(1)
        var finished = false
        scope().launch {
            withContext(Dispatchers.IO + NonCancellable) {
                started.countDown()
                Thread.sleep(200)
                finished = true
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        main.reset()
        assertTrue(finished)
    }

    @Test
    fun workStartedWhileTheRestIsBeingStoppedIsStoppedToo() {
        main.set()
        val scope = scope()
        var second: kotlinx.coroutines.Job? = null
        scope.launch {
            try {
                CompletableDeferred<Unit>().await()
            } finally {
                second = scope.launch { CompletableDeferred<Unit>().await() }
            }
        }
        main.reset()
        assertTrue(second!!.isCompleted)
    }

    @Test
    fun aDelayOnMainStillRunsOnTheTestsOwnClock() {
        val clock = TestCoroutineScheduler()
        main.set(UnconfinedTestDispatcher(clock))
        var done = false
        scope().launch {
            delay(60_000)
            done = true
        }
        clock.advanceTimeBy(60_001)
        assertTrue(done)
        main.reset()
    }
}
