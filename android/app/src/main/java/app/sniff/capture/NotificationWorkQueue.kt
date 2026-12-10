package app.sniff.capture

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Bounded work for the notification listener: at most [workers] items run at once and at most
 * [capacity] wait; when more arrive the oldest waiting one is dropped (a newer re-post of the
 * same chat usually carries the same text anyway). A burst of notifications therefore costs a
 * fixed amount of memory and at most [workers] concurrent backend calls. Android-free for tests.
 */
class NotificationWorkQueue<T>(
    scope: CoroutineScope,
    workers: Int = 2,
    capacity: Int = 8,
    private val onError: (Exception) -> Unit = {},
    private val handle: suspend (T) -> Unit,
) {
    private val channel = Channel<T>(capacity, BufferOverflow.DROP_OLDEST)

    init {
        require(workers > 0 && capacity > 0)
        repeat(workers) {
            scope.launch {
                for (item in channel) {
                    try {
                        handle(item)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onError(e)
                    }
                }
            }
        }
    }

    /** Queues [item]; never blocks. Returns false only after [close]. */
    fun submit(item: T): Boolean = channel.trySend(item).isSuccess

    /** Stops taking items; the workers finish what is queued and end. */
    fun close() {
        channel.close()
    }
}
