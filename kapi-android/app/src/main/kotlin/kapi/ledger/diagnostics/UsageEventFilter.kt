package kapi.ledger.diagnostics

import kapi.core.auto.CaptureTimeline
import java.security.MessageDigest

/** Strict metadata allowlist: never copy arbitrary log messages into the daily monitor. */
internal object UsageEventFilter {
    data class Event(val name:String,val fields:Map<String,String> = emptyMap()) {
        fun line()=name+fields.entries.joinToString("") {" ${it.key}=${it.value}"}
    }
    private fun number(text:String,key:String)=Regex("(?:^|[ ,])$key=(\\d{1,9})(?=$|[ ,])").find(text)?.groupValues?.get(1)
    private fun bool(text:String,key:String)=Regex("(?:^|[ ,])$key=(true|false)(?=$|[ ,])").find(text)?.groupValues?.get(1)
    private fun token(text:String,key:String)=Regex("(?:^|[ ,])$key=([A-Z_]+)(?=$|[ ,])").find(text)?.groupValues?.get(1)
    private fun platform(message:String)=when {
        message.contains("com.tencent.mm")->"wechat"
        message.contains("com.eg.android.AlipayGphone") || message.contains("com.alipay.")->"alipay"
        message.contains("com.xunmeng.pinduoduo")->"pinduoduo"
        message.contains("com.unionpay")->"unionpay"
        else->"unknown"
    }
    fun fromLog(level:String,tag:String,message:String,error:Throwable?):Event? {
        if(tag=="ReceiptFieldRead") {
            val kind=token(message,"kind")?.takeIf {it in setOf("STATUS","DATE","AMOUNT","ORIGINAL_AMOUNT","EXCHANGE_RATE")} ?: return null
            val result=token(message,"result")?.takeIf {it in setOf("AGREED","UNRESOLVED")} ?: return null
            return Event("RECEIPT_FIELD_READ",mapOf("kind" to kind,"result" to result))
        }
        if(tag=="ReceiptEvidence") {
            val decision=token(message,"decision")?.takeIf {s->kapi.core.auto.ReceiptEvidence.Verdict.entries.any {it.name==s}} ?: return null
            val reason=token(message,"reason")?.takeIf {s->kapi.core.auto.ReceiptEvidence.Reason.entries.any {it.name==s}} ?: return null
            val fields=linkedMapOf("decision" to decision,"reason" to reason)
            token(message,"platform")?.takeIf {it in setOf("WECHAT","ALIPAY","UNIONPAY","OTHER")}?.let {fields["platform"]=it}
            token(message,"source")?.takeIf {it in setOf("NATIVE","OCR","PIPELINE")}?.let {fields["source"]=it}
            for(key in listOf("verified","reviewCount"))number(message,key)?.let {fields[key]=it}
            return Event("RECEIPT_EVIDENCE",fields)
        }
        if(tag=="CaptureTrace") {
            val stage=token(message,"stage")?.takeIf {s->CaptureTimeline.Stage.entries.any {it.name==s}} ?: return null
            val reason=token(message,"reason")?.takeIf {s->CaptureTimeline.Reason.entries.any {it.name==s}} ?: "NONE"
            val fields=linkedMapOf("stage" to stage,"reason" to reason)
            number(message,"elapsedMs")?.let {fields["elapsed_ms"]=it}
            Regex("(?:^| )trace=([A-Za-z0-9_-]{1,80})(?=$| )").find(message)?.groupValues?.get(1)?.let {
                fields["trace"]=MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).take(6).joinToString(""){b->"%02x".format(b)}
            }
            return Event("CAPTURE_STAGE",fields)
        }
        if(tag=="Diagnostics" && message.startsWith("应用启动"))return Event("PROCESS_STARTED")
        if(tag=="KapiA11y") {
            val fields=linkedMapOf("platform" to platform(message))
            val kind=when {
                message=="无障碍服务已连接"->"SERVICE_CONNECTED"
                message.startsWith("无障碍服务被系统解绑")->"SERVICE_UNBOUND"
                message=="无障碍服务已销毁"->"SERVICE_DESTROYED"
                message=="无障碍服务被中断"->"SERVICE_INTERRUPTED"
                message=="屏幕已锁定"->"SCREEN_LOCKED"
                message=="屏幕已解锁"->"SCREEN_UNLOCKED"
                message.startsWith("事件 ") && message.contains("：type=")->"PAGE_EVENT"
                message.startsWith("钱包截图识别 capture-start")->"OCR_CAPTURE_STARTED"
                message.startsWith("钱包截图识别 local-ocr ") || message.startsWith("钱包截图识别 visual-recovery ")->"OCR_RESULT"
                message.startsWith("钱包截图识别 capture-failed") || message.startsWith("钱包截图识别 local-ocr-failed") || message.startsWith("钱包截图识别 visual-recovery-failed")->"OCR_FAILED"
                message.contains("钱包截图未启动：页面资格不符")->"PAGE_EXCLUDED"
                message.contains("忽略被覆盖窗口的页面状态")->"BACKGROUND_WINDOW_IGNORED"
                message.contains("屏幕上没有可读文字") || message.contains("无字段")->"NATIVE_TEXT_EMPTY"
                message.contains("窗口还没切完")->"WINDOW_TRANSITION"
                message.startsWith("同一页面已读过") || message.startsWith("账单处理会话已消费")->"DUPLICATE_GUARD"
                message.startsWith("派发捕获 pageKey=") || message.startsWith("派发捕获，文本长度=")->"CAPTURE_DISPATCHED"
                message.contains("不是一笔支付")->"PAGE_REJECTED"
                else->null
            }
            if(kind!=null) {
                if(kind=="PAGE_REJECTED") fields["reason"]=when {
                    message.contains("独立条目")->"MULTIPLE_AMOUNTS"
                    message.contains("没有任何金额") || message.contains("没有金额")->"NO_AMOUNT"
                    message.contains("账户状态或促销位")->"ACCOUNT_OR_PROMOTION"
                    message.contains("加载中")->"LOADING"
                    message.contains("会话") || message.contains("消息预览") || message.contains("列表")->"CHAT_OR_LIST"
                    else->"OTHER_GUARD"
                }
                for(k in listOf("elapsedMs","chars","attempt","nodeChars","type","reviewCount"))number(message.replace('：',' '),k)?.let {fields[if(k=="elapsedMs")"elapsed_ms" else k]=it}
                token(message,"decision")?.takeIf {s->kapi.core.auto.ReceiptEvidence.Verdict.entries.any {it.name==s}}?.let {fields["decision"]=it}
                token(message,"reason")?.takeIf {s->kapi.core.auto.ReceiptEvidence.Reason.entries.any {it.name==s}}?.let {fields["reason"]=it}
                for(k in listOf("accepted","loading","opaque"))bool(message,k)?.let {fields[k]=it}
                return Event(kind,fields)
            }
        }
        if(level=="W" || level=="E")return Event("APP_WARNING",mapOf(
            "component" to when(tag){"KapiA11y"->"accessibility";"KapiSync","SyncCoordinator"->"sync";"BillOverlay"->"card";"Crash"->"crash";else->"app"},
            "severity" to level,"exception" to (error?.javaClass?.simpleName?.takeIf {it.matches(Regex("[A-Za-z0-9_]{1,64}"))} ?: "none")))
        return null
    }
}
