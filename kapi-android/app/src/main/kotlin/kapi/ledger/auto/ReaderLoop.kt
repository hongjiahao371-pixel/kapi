package kapi.ledger.auto

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** One channel per binding. A late batch cannot be consumed by a new binding.
 * Called on main, drained on the serial reader dispatcher. */
internal class ReaderLoop<T : Any>(
    private val scope: CoroutineScope,
    private val release: (T) -> Unit,
    private val consume: suspend (T, Channel<T>, () -> Boolean) -> Unit,
) {
    @Volatile private var queue: Channel<T>? = null
    @Volatile private var worker: Job? = null
    val running: Boolean get() = worker?.isActive == true

    fun ensure() {
        if (running) return
        stop()
        val channel = Channel(32, BufferOverflow.DROP_OLDEST, release)
        queue = channel
        worker = scope.launch {
            try {
                for (first in channel) {
                    if (queue === channel) consume(first, channel) { queue === channel } else release(first)
                    kotlinx.coroutines.yield()
                }
            } finally {
                channel.cancel()
            }
        }
    }

    fun offer(value: T) {
        if (queue?.trySend(value)?.isSuccess != true) release(value)
    }

    fun stop() {
        val old = queue
        queue = null
        worker?.cancel()
        worker = null
        old?.cancel()
    }
}
