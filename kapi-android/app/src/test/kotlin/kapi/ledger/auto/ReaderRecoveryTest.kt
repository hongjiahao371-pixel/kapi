package kapi.ledger.auto

import kapi.ledger.auto.AutoPermissionState.Status
import kapi.ledger.auto.ReaderRecovery.State
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderRecoveryTest {
    @Test fun repeatedChecksShareOneBoundedWaitBeforeShowingHelp() = runTest {
        val times = mutableListOf<Long>()
        val reports = mutableListOf<State>()
        val recovery = ReaderRecovery(this, { true }, { false }, {
            times += currentTime
            Status.DISCONNECTED
        }, { reports += it })
        repeat(5) { recovery.inspect() }
        advanceTimeBy(9_999)
        recovery.inspect()
        assertEquals(State.WAITING, recovery.state.value)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(State.NEEDS_ATTENTION, recovery.state.value)
        advanceUntilIdle()
        assertEquals(listOf(0L, 700L, 2_500L, 6_000L, 10_000L), times)
        assertEquals(listOf(State.WAITING, State.NEEDS_ATTENTION), reports)
    }

    @Test fun liveBindingEndsWaitAndClearsPersistentWarning() = runTest {
        var bound = false
        var probes = 0
        val recovery = ReaderRecovery(this, { true }, { bound }, { probes++; Status.DISCONNECTED })
        recovery.inspect()
        runCurrent()
        bound = true
        advanceUntilIdle()
        assertEquals(State.IDLE, recovery.state.value)
        assertEquals(1, probes)
        bound = false
        recovery.inspect()
        advanceUntilIdle()
        assertEquals(State.NEEDS_ATTENTION, recovery.state.value)
        bound = true
        recovery.inspect()
        assertEquals(State.IDLE, recovery.state.value)
    }

    @Test fun deniedPausedOrUnknownIsNeverTreatedAsRecoverableDisconnection() = runTest {
        for (status in listOf(Status.NOT_GRANTED, Status.SYSTEM_PAUSED, Status.UNKNOWN, null)) {
            var probes = 0
            val recovery = ReaderRecovery(this, { true }, { false }, {
                probes++
                status ?: throw SecurityException()
            }, { fail("Unexpected state change for $status") })
            recovery.inspect()
            advanceUntilIdle()
            assertEquals(1, probes)
            assertEquals(State.IDLE, recovery.state.value)
        }
    }

    @Test fun pauseOrPrivacyWithdrawalStopsAllFurtherProbesAndRestarts() = runTest {
        var enabled = true
        var probes = 0
        val recovery = ReaderRecovery(this, { enabled }, {
            assertTrue(enabled)
            false
        }, { probes++; Status.DISCONNECTED })
        recovery.inspect()
        runCurrent()
        enabled = false
        advanceUntilIdle()
        recovery.inspect()
        advanceUntilIdle()
        assertEquals(1, probes)
        assertEquals(State.IDLE, recovery.state.value)
    }

    @Test fun lateSystemReplyCannotUndoAStopOrReplaceTheNextCheck() = runTest {
        var first = true
        val reports = mutableListOf<State>()
        val recovery = ReaderRecovery(this, { true }, { false }, {
            if (first) {
                first = false
                withContext(NonCancellable) { delay(500) }
                Status.DISCONNECTED
            } else Status.NOT_GRANTED
        }, { reports += it })
        recovery.inspect()
        runCurrent()
        recovery.stop()
        recovery.inspect()
        advanceUntilIdle()
        assertTrue(reports.isEmpty())
        assertEquals(State.IDLE, recovery.state.value)
    }

    @Test fun liveBindingWhileQueryIsInFlightWinsOverItsDisconnectedReply() = runTest {
        var bound = false
        val recovery = ReaderRecovery(this, { true }, { bound }, {
            delay(300)
            Status.DISCONNECTED
        }, { fail("Stale query must not show a warning") })
        recovery.inspect()
        runCurrent()
        bound = true
        advanceUntilIdle()
        assertEquals(State.IDLE, recovery.state.value)
    }

    @Test fun ensureIsIdempotentAndOldEventsCannotReachANewBinding() = runTest {
        val consumed = mutableListOf<Int>()
        val released = mutableListOf<Int>()
        val loop = ReaderLoop<Int>(backgroundScope, { released += it }) { event, _, current ->
            try {
                if (event == 1) withContext(NonCancellable) { delay(200) }
                if (current()) consumed += event
            } finally { released += event }
        }
        loop.ensure()
        loop.offer(1)
        runCurrent()
        loop.offer(2)
        loop.stop()
        loop.offer(3)
        loop.ensure()
        loop.offer(4)
        repeat(5) { loop.ensure() }
        loop.offer(5)
        advanceTimeBy(300)
        assertTrue(loop.running)
        loop.stop()
        assertFalse(loop.running)
        assertEquals(listOf(4, 5), consumed)
        assertEquals((1..5).toList(), released.sorted())
    }

    @Test fun exitedWorkerCanRestartWithoutReplayingItsLastEvent() = runTest {
        val consumed = mutableListOf<Int>()
        val loop = ReaderLoop<Int>(backgroundScope, {}) { event, _, _ ->
            if (event == 1) throw CancellationException()
            consumed += event
        }
        loop.ensure()
        loop.offer(1)
        runCurrent()
        assertFalse(loop.running)
        loop.ensure()
        loop.offer(2)
        runCurrent()
        assertEquals(listOf(2), consumed)
        loop.stop()
    }

    @Test fun stableWalletOrOrdinaryPageBootstrapsAtMostOnce() = runTest {
        for (pkg in listOf("wallet", "launcher")) {
            val connected = mutableListOf<String?>()
            val visible = mutableListOf<String>()
            restoreForeground({ true }, { pkg }, { connected += it }, { visible += it })
            assertEquals(listOf(pkg), connected)
            assertEquals(listOf(pkg), visible)
        }
    }

    @Test fun unavailableWindowIsRetriedOnlyUntilFirstVisiblePackage() = runTest {
        var reads = 0
        val visible = mutableListOf<String>()
        restoreForeground({ true }, {
            when (++reads) {
                1 -> null
                2 -> throw IllegalStateException()
                3 -> null
                else -> "wallet"
            }
        }, { assertNull(it) }, { visible += it })
        assertEquals(4, reads)
        assertEquals(listOf("wallet"), visible)
        reads = 0
        restoreForeground({ true }, { reads++; null }, {}, { fail("No window") })
        assertEquals(4, reads)
    }

    @Test fun changedForegroundOrInvalidatedSessionNeverDispatches() = runTest {
        var pkg = "wallet"
        restoreForeground({ true }, { pkg }, { pkg = "other" }, { fail("Switched app") })
        var active = true
        restoreForeground({ active }, { "wallet" }, { active = false }, { fail("Paused") })
        restoreForeground({ false }, { error("Should not query") }, { fail() }, { fail() })
        val pending = launch {
            restoreForeground({ true }, { "wallet" }, {}, { fail("Old binding") })
        }
        runCurrent()
        pending.cancel()
        advanceUntilIdle()
    }
}
