package kapi.ledger.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kapi.ledger.KapiApp
import kapi.ledger.privacy.PrivacyAccess

/** Upgrade may arrive before or after the system callback. Never open UI or request access. */
class ReaderUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED || !PrivacyAccess.allowed) return
        val app = context.applicationContext as KapiApp
        if (app.container.autoBookStore.accessibilityEnabled) {
            kapi.ledger.diagnostics.DiagnosticLog.i("KapiA11y", "安装更新后复核读屏连接")
            app.readerRecovery.inspect()
        }
    }
}
