package kapi.ledger.auto

import android.content.Context
import kapi.core.auto.PaymentGate
import kapi.core.auto.ScreenFields
import java.util.UUID

/** Opaque window IDs and random visit IDs only; no payment text or money is persisted. */
internal class NativePaymentVisits(context: Context, private val elapsed: () -> Long = android.os.SystemClock::elapsedRealtime) {
    private val prefs = context.applicationContext.getSharedPreferences("native_payment_visits", Context.MODE_PRIVATE)
    private var recoveryPackage: String? = null
    private var recoveryUntil = 0L
    init {
        val boot=android.provider.Settings.Global.getInt(context.contentResolver,"boot_count",-1)
        if(prefs.getInt("boot",Int.MIN_VALUE)!=boot)prefs.edit().clear().putInt("boot",boot).commit()
    }

    /** Window IDs are reassigned when the service reconnects. Recover only the receipt
     * already foreground at connection, with matching opaque hash, within eight seconds. */
    fun connected(pkg: String?) {
        recoveryPackage = pkg?.takeIf { it in kapi.core.auto.WalletOcrPolicy.packages }
        recoveryUntil = elapsed() + 8_000
    }

    fun observeCashier(text: String, editableAmount: Boolean) {
        val lines = ScreenFields.collapse(text.lines())
        if(listOf("按住说话","更多功能按钮","选择聊天").any { text.contains(it) })return
        if (editableAmount && !PaymentGate.hasStrongVerb(text) && lines.any { it == "金额" || it == "付款金额" } &&
            lines.any { it.startsWith("付款给") && it.length>3 }) {
            arm(kapi.core.auto.WechatPaymentResult.PACKAGE)
        }
    }
    /** Called only when the event's window is the actual foreground window.
     * These are preparation-only Activities; result/detail Activities never arm a payment. */
    fun observeCashierWindow(pkg:String,activity:String,window:Int) {
        if(pkg!=kapi.core.auto.WechatPaymentResult.PACKAGE || window<0 ||
            activity.substringAfterLast('.') !in setOf("RemittanceUI","LuckyMoneyNewPrepareUI"))return
        val key="$pkg/$window"
        if(prefs.getBoolean("cashier",false) && prefs.getString("cashier_package",null)==pkg && prefs.getString("cashier_window",null)==key)return
        arm(pkg,key)
    }

    fun observeAlipayCashier(text:String) {
        val lines=ScreenFields.collapse(text.lines())
        if(lines.size>40 || text.length>1200 || listOf("按住说话","更多功能按钮","选择聊天","账单详情","交易详情",
                "支付成功","付款成功","转账成功","交易成功","支付完成","处理中").any(text::contains))return
        val button=lines.any {it in setOf("付款","确认付款","立即付款")}
        val confirmation=text.contains("确认付款") || text.contains("立即付款")
        val recipient=Regex("向.+转账|付款给.+|收款方|商户全称").containsMatchIn(text)
        val method=listOf("付款方式","支付方式","储蓄卡","信用卡","余额宝","花呗","余额").any(text::contains)
        if(button && confirmation && recipient && method && PaymentGate.hasAmount(text)) {
            arm(kapi.core.auto.AlipayPaymentResult.PACKAGE)
        }
    }

    private fun arm(pkg:String,window:String?=null) {
        prefs.edit().putBoolean("cashier",true).putString("cashier_package",pkg).putString("cashier_window",window).apply()
    }

    private fun hash(value:String)=java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun receipt(window: Int, pkg: String, canonical: String): String {
        val entries = prefs.getStringSet("windows", emptySet()).orEmpty().toMutableSet()
        val armed = prefs.getBoolean("cashier", false) && prefs.getString("cashier_package",null)==pkg
        val identity = hash("$pkg\n$canonical")
        // A wallet can reuse a native window for a different completed payment.
        // Compare financial meaning, not OCR spelling or traversal order. Only an
        // opaque digest is persisted; a nickname OCR correction cannot create a visit.
        val parsed=kapi.core.llm.LocalTextParser.parse(canonical,0)
        val kind=kapi.core.auto.WalletPaymentCompletion.read(pkg,canonical)?.kind
        val shape=hash("${parsed?.best?.amountMinor}/${parsed?.direction}/$kind")
        val prefix = "$pkg/$window/$shape:"
        val old = entries.firstOrNull { it.startsWith(prefix) }
        val recovered = if (!armed && recoveryPackage == pkg && elapsed() <= recoveryUntil &&
            prefs.getString("receipt_hash_$pkg", null) == identity)
            prefs.getString("receipt_visit_$pkg", null) else null
        recoveryPackage = null
        val id = if (!armed && old != null) old.removePrefix(prefix) else recovered ?: UUID.randomUUID().toString()
        entries.removeAll { it.startsWith(prefix) }
        entries.add(prefix + id)
        val retained=entries.toList().takeLast(16).toSet()
        val edit=prefs.edit().putStringSet("windows",retained)
            .putString("receipt_hash_$pkg", identity).putString("receipt_visit_$pkg", id)
        if(armed)edit.putBoolean("cashier",false).remove("cashier_window").remove("cashier_package")
        edit.apply()
        return id
    }
}
