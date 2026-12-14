package kapi.ledger.auto

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.UUID

/** Small, app-owned journal. No screen text, package history, screenshots or financial data. */
class ServiceHealthStore(context: Context) {
    private val prefs = runCatching { context.getSharedPreferences("auto_service_health", Context.MODE_PRIVATE) }.getOrNull()
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow(runCatching {
        val raw = prefs?.getString("timeline", null)?.takeIf { it.length <= 16_384 }
        if(raw == null) ServiceHealthTimeline() else json.decodeFromString<ServiceHealthTimeline>(raw)
            .let { it.copy(owner = null, marks = it.marks.takeLast(32)) }
    }.getOrDefault(ServiceHealthTimeline()))
    val state = mutable.asStateFlow()
    @Volatile var persistenceFailed: Boolean = prefs == null
        private set

    @Synchronized private fun update(transform: (ServiceHealthTimeline) -> ServiceHealthTimeline) {
        val before = mutable.value
        val after = transform(before)
        if (before == after) return
        mutable.value = after
        // Disk/cache failures must never interrupt accessibility callbacks or accounting.
        persistenceFailed = runCatching {
            checkNotNull(prefs).edit().putString("timeline", json.encodeToString(after)).apply()
        }.isFailure
    }
    fun started() = update { it.started(System.currentTimeMillis()) }
    fun connected(): String = UUID.randomUUID().toString().also { session ->
        update { it.connected(session, System.currentTimeMillis()) }
    }
    fun event(session: String?, at: Long) = update { it.event(session, at) }
    fun stopped(session: String?, kind: ServiceHealthTimeline.Kind) = update {
        it.stopped(session, System.currentTimeMillis(), kind)
    }
    @Synchronized fun clear() {
        mutable.value = ServiceHealthTimeline(owner = mutable.value.owner)
        persistenceFailed = runCatching { checkNotNull(prefs).edit().remove("timeline").apply() }.isFailure
    }
}
