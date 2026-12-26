package kapi.ledger.auto

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Main-thread coordinator. Android alone owns the binding. Check only on lifecycle
 * transitions, never on event silence. Only a live callback can restart the reader.
 */
internal class ReaderRecovery(
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val ensureBoundReader: () -> Boolean,
    private val status: suspend () -> AutoPermissionState.Status,
    private val report: (State) -> Unit = {},
) {
    enum class State { IDLE, WAITING, NEEDS_ATTENTION }
    private val current = MutableStateFlow(State.IDLE)
    val state = current.asStateFlow()
    private var check: Job? = null

    private fun show(next: State) {
        if (current.value == next) return
        current.value = next
        report(next)
    }

    fun stop() {
        check?.cancel()
        check = null
        show(State.IDLE)
    }

    fun inspect() {
        if (!enabled() || ensureBoundReader()) return stop()
        if (check?.isActive == true) return
        check = scope.launch {
            for (wait in listOf(0L, 700L, 1_800L, 3_500L, 4_000L)) {
                delay(wait)
                if (!enabled() || ensureBoundReader()) return@launch show(State.IDLE)
                val selected = try { status() }
                    catch (e: CancellationException) { throw e }
                    catch (_: RuntimeException) { AutoPermissionState.Status.UNKNOWN }
                // A binder query can finish after a new bind, opt-out or manual pause.
                currentCoroutineContext().ensureActive()
                if (!enabled() || ensureBoundReader() || selected != AutoPermissionState.Status.DISCONNECTED)
                    return@launch show(State.IDLE)
                if (current.value != State.NEEDS_ATTENTION) show(State.WAITING)
            }
            show(State.NEEDS_ATTENTION)
        }
    }
}

/** One foreground bootstrap per live session. Only missing windows are retried.
 * Never replay stored events, captured text, screenshots or a prior payment. */
internal suspend fun restoreForeground(
    active: () -> Boolean,
    foreground: () -> String?,
    onConnected: (String?) -> Unit,
    onVisible: (String) -> Unit,
) {
    fun query(): String? = try { foreground() }
        catch (e: CancellationException) { throw e }
        catch (_: RuntimeException) { null }
    if (!active()) return
    val original = query()
    currentCoroutineContext().ensureActive()
    if (!active()) return
    onConnected(original)
    for (pause in listOf(800L, 600L, 1_200L)) {
        delay(pause)
        if (!active()) return
        val visible = query() ?: continue
        currentCoroutineContext().ensureActive()
        if (active() && (original == null || original == visible)) onVisible(visible)
        return
    }
}
