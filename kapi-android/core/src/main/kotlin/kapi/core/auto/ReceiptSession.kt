package kapi.core.auto

import kapi.core.llm.LocalTextParser
import java.text.Normalizer
import java.util.UUID

/** One processing lifecycle for a receipt visit. Recognition text is evidence, not its lifecycle ID. */
class ReceiptSession(private val nextId:()->String = { UUID.randomUUID().toString() },
    private val clock:()->Long = { System.nanoTime()/1_000_000 }) {
    enum class Phase { UNREAD, CAPTURING, RETRY_WAIT, FAILED, SKIPPED, PENDING, EDITING, CONFIRMED, DISMISSED }
    data class Snapshot(val id:String,val phase:Phase,val draftId:String?,val txnId:String?,val attempt:Int=0,val retryAt:Long=0)
    private data class Visit(val id:String,val scope:String,val financial:String,
        var provider:String?,var nativeAliases:Set<String>,var ocrAliases:Set<String>,
        var merchantOrder:String?=null,var rechargeKey:String?=null,
        var paidAt:Long?=null,var timeSpan:Long=Long.MAX_VALUE,
        var phase:Phase=Phase.UNREAD,var draftId:String?=null,var txnId:String?=null,
        var attempt:Int=0,var retryAt:Long=0)
    private var current:Visit?=null

    @Synchronized fun detail(pkg:String,windowId:Int,text:String,now:Long,screenshot:Boolean):String? {
        if(pkg !in WalletOcrPolicy.packages || windowId<0)return null
        val evidence=ReceiptEvidence.evaluate(pkg,text,now)
        if(!evidence.canPrompt)return null
        val receiptText=WalletRefundReceipt.read(text)?.text ?: text
        val parsed=evidence.parsed ?: return null
        val amount=parsed.best?.amountMinor ?: return null
        val time=TransactionTime.resolve(receiptText,now,parsed.direction.name)
        if(amount<=0)return null
        val actual=time.source in setOf("PAYMENT","REFUND") && !time.malformed && time.precision in setOf("SECOND","MINUTE","DATE")
        // A genuine detail can need time review. Its reading clock must never become
        // a receipt identity; later paid-time metadata enriches the same visit.
        if(!actual && !PaymentPageIdentity.isDetail(text))return null
        val paidAt=time.selectedAt.takeIf {actual}
        val span=when(time.precision) {"SECOND"->1000L;"MINUTE"->60000L;"DATE"->86400000L;else->Long.MAX_VALUE}
        val scope="$pkg/$windowId";val financial="$amount/${parsed.direction}"
        val provider=PaymentId.importIdentity(receiptText)
        val rechargeKey=ReceiptAmountBreakdown.rechargeKey(pkg,evidence.text)
        val lines=ScreenFields.collapse(receiptText.lines());val order=ScreenFields.orientation(lines)
        fun normal(value:String)=Normalizer.normalize(value,Normalizer.Form.NFKC).replace(Regex("\\s+"),"").trim('|','丨','>','〉','›','»')
        val names=(listOf("商户全称","收款方全称","商户名称","商家名称").flatMap { ScreenFields.valuesNear(lines,it,order) }+
            listOfNotNull(parsed.merchant)).map(::normal).filter(String::isNotBlank).toSet()
        val old=current
        val merchantOrder=if(screenshot && pkg==WechatPaymentResult.PACKAGE)
            PaymentId.ofKind(receiptText,PaymentId.Kind.MERCHANT_ORDER)?.value?.takeIf {it.length>=16} else null
        // A late screenshot retry may duplicate one date digit. Only coalesce
        // this visit, with an independent order number and the exact paid second.
        val sameRetry=merchantOrder!=null && merchantOrder==old?.merchantOrder &&
            paidAt!=null && span==1000L && old.timeSpan==span && old.paidAt==paidAt &&
            old.financial==financial && WalletOcrPolicy.wechatDateRetry(provider,old.provider)
        val sameProvider=provider!=null && old?.provider==provider && old.financial.substringAfterLast('/')==parsed.direction.name
        val changed=old==null || old.scope!=scope || (!sameProvider && old.financial!=financial) ||
            (provider!=null && old.provider!=null && provider!=old.provider && !sameRetry) ||
            (!sameProvider && rechargeKey!=null && old.rechargeKey!=null && rechargeKey!=old.rechargeKey) ||
            (!sameProvider && paidAt!=null && old.paidAt!=null && (paidAt>=old.paidAt!!+old.timeSpan || old.paidAt!!>=paidAt+span)) ||
            (old.phase in setOf(Phase.UNREAD,Phase.RETRY_WAIT,Phase.FAILED,Phase.SKIPPED) && !screenshot && old.nativeAliases.isNotEmpty() && names.isNotEmpty() && old.nativeAliases.intersect(names).isEmpty())
        val visit=if(changed) Visit(nextId(),scope,financial,provider,emptySet(),emptySet()).also { current=it } else requireNotNull(old)
        if(provider!=null && (!sameRetry || changed))visit.provider=provider
        if(merchantOrder!=null)visit.merchantOrder=merchantOrder
        if(rechargeKey!=null)visit.rechargeKey=rechargeKey
        if(paidAt!=null && (visit.paidAt==null || span<visit.timeSpan)) {visit.paidAt=paidAt;visit.timeSpan=span}
        if(screenshot)visit.ocrAliases=visit.ocrAliases+names else visit.nativeAliases=visit.nativeAliases+names
        return visit.id
    }

    /** Native cashier adapters already supply an opaque visit that distinguishes identical new payments. */
    @Synchronized fun opaque(pkg:String,key:String):String {
        val scope="opaque/$pkg/$key"
        if(current?.scope!=scope)current=Visit(nextId(),scope,"",null,emptySet(),emptySet())
        return requireNotNull(current).id
    }
    @Synchronized fun claim(id:String):Boolean {
        val v=current?.takeIf { it.id==id && (it.phase==Phase.UNREAD ||
            (it.phase==Phase.RETRY_WAIT && clock()>=it.retryAt)) } ?: return false
        v.attempt++;v.phase=Phase.CAPTURING;return true
    }
    @Synchronized fun isAttempt(id:String,attempt:Int):Boolean = current?.let {
        it.id==id && it.attempt==attempt && it.phase==Phase.CAPTURING } == true
    /** Only infrastructure failures retry. Rejections, confirmations and dismissals never rearm. */
    @Synchronized fun failed(id:String,attempt:Int,retryable:Boolean):Long? {
        val v=current?.takeIf {isAttempt(id,attempt)} ?: return null
        if(!retryable || attempt>=3){v.phase=Phase.FAILED;return null}
        val wait=if(attempt==1)500L else 1500L
        v.phase=Phase.RETRY_WAIT;v.retryAt=clock()+wait;return wait
    }
    @Synchronized fun skipped(id:String,attempt:Int) {
        current?.takeIf {isAttempt(id,attempt)}?.phase=Phase.SKIPPED
    }
    @Synchronized fun cancel(id:String) {
        current?.takeIf {it.id==id && it.phase in setOf(Phase.CAPTURING,Phase.RETRY_WAIT)}?.phase=Phase.FAILED
    }
    @Synchronized fun pending(id:String,draftId:String,attempt:Int?=null):Boolean {
        val v=current?.takeIf { it.id==id && it.phase==Phase.CAPTURING && (attempt==null || it.attempt==attempt) } ?: return false
        v.draftId=draftId;v.phase=Phase.PENDING;return true
    }
    @Synchronized fun editing(draftId:String) {current?.takeIf {it.draftId==draftId && it.phase==Phase.PENDING}?.phase=Phase.EDITING}
    @Synchronized fun confirmed(draftId:String,txnId:String) {
        current?.takeIf {it.draftId==draftId}?.let {it.phase=Phase.CONFIRMED;it.txnId=txnId}
    }
    @Synchronized fun existing(id:String,txnId:String) {current?.takeIf {it.id==id}?.let {it.phase=Phase.CONFIRMED;it.txnId=txnId}}
    @Synchronized fun dismissed(draftId:String) {current?.takeIf {it.draftId==draftId}?.phase=Phase.DISMISSED}
    @Synchronized fun isCurrent(id:String)=current?.id==id
    @Synchronized fun snapshot():Snapshot?=current?.let {Snapshot(it.id,it.phase,it.draftId,it.txnId,it.attempt,it.retryAt)}
    @Synchronized fun leave() {current=null}
}
