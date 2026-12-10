package app.sniff.capture

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationWorkQueueTest {

    @Test
    fun burstRunsTwoAtATimeAndDropsTheOldestWaiting() = runTest {
        val release = CompletableDeferred<Unit>()
        var running = 0
        var maxRunning = 0
        val handled = mutableListOf<Int>()
        val queue = NotificationWorkQueue<Int>(backgroundScope, workers = 2, capacity = 3) { i ->
            running++
            maxRunning = maxOf(maxRunning, running)
            release.await()
            handled += i
            running--
        }
        runCurrent() // workers wait for items
        repeat(10) { assertTrue(queue.submit(it)) }
        runCurrent()
        assertEquals(2, running)

        release.complete(Unit)
        runCurrent()
        assertEquals(2, maxRunning)
        // 0 and 1 went straight to the workers; of the rest only the newest three waited.
        assertEquals(listOf(0, 1, 7, 8, 9), handled.sorted())
    }

    @Test
    fun aFailingItemDoesNotStopTheWorkers() = runTest {
        val handled = mutableListOf<Int>()
        val errors = mutableListOf<Exception>()
        val queue = NotificationWorkQueue<Int>(backgroundScope, workers = 1, capacity = 8, onError = { errors += it }) { i ->
            if (i == 1) throw IllegalStateException("boom")
            handled += i
        }
        (0 until 4).forEach { queue.submit(it) }
        runCurrent()
        assertEquals(listOf(0, 2, 3), handled)
        assertEquals(1, errors.size)
    }
}
