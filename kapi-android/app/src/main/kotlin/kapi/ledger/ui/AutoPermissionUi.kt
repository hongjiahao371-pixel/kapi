package kapi.ledger.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kapi.ledger.auto.AutoPermissions
import kapi.ledger.auto.AutoPermissionState
import kapi.ledger.auto.KapiAccessibilityService
import kapi.ledger.diagnostics.DiagnosticLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/** Re-sample on foreground return, permission changes and actual binding callbacks.
 * Observe only while resumed; no timer, background polling or payment-page reads. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
internal fun rememberAutoPermissions(): State<AutoPermissionState> {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val initial = remember(context) { AutoPermissions.read(context) }
    return produceState(initial, context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            combine(AutoPermissions.changes(context), KapiAccessibilityService.connectionState) { _, _ -> Unit }
                .mapLatest { withContext(Dispatchers.IO) { AutoPermissions.read(context) } }
                .collect { state ->
                    if (value != state) DiagnosticLog.i("KapiPermissions",
                        "状态=${state.status} master=${state.masterEnabled} secure=${state.secureServiceEnabled} " +
                            "manager=${state.managerServiceEnabled} connected=${state.accessibilityConnected} " +
                            "other_installation=${state.otherInstallationEnabled} errors=${state.queryErrors}")
                    value = state
                }
        }
    }
}
