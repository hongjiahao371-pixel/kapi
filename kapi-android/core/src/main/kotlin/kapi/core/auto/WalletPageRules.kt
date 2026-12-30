package kapi.core.auto

/** Single routing inventory for wallet scenes. Scene labels never authorize payment by themselves. */
object WalletPageRules {
    const val VERSION="wallet-20261222-r4"
    enum class Surface { COMPLETION, DETAIL, OTHER }
    enum class Scene { MERCHANT, AUTOMATIC_DEBIT, TRANSFER, RED_PACKET, REFUND, OWN_ACCOUNT, UNKNOWN }
    data class Decision(val verdict:PaymentGate.Verdict,val surface:Surface,val scene:Scene,val evidence:ReceiptEvidence.Assessment?=null)
    fun evaluate(pkg:String?,text:String):Decision {
        val evidence=if(pkg in WalletOcrPolicy.packages)ReceiptEvidence.evaluate(pkg,text) else null
        val gate=evidence?.gate ?: PaymentGate.screenVerdict(text,pkg)
        if(gate!=PaymentGate.Verdict.LooksLikePayment)return Decision(gate,Surface.OTHER,Scene.UNKNOWN,evidence)
        if (pkg in BankReceipt.packages) return Decision(gate,Surface.DETAIL,when {
            "退款" in text || "退货" in text -> Scene.REFUND
            "转账" in text || "转入" in text || "转出" in text -> Scene.TRANSFER
            "代扣" in text || "自动扣款" in text -> Scene.AUTOMATIC_DEBIT
            else -> Scene.MERCHANT
        })
        // A platform-specific completion adapter must verify recipient, amount and completion controls.
        val completion=WalletPaymentCompletion.read(pkg,text)
        if(completion!=null)return Decision(gate,Surface.COMPLETION,when(completion.kind){
            WalletPaymentCompletion.Kind.TRANSFER->Scene.TRANSFER
            WalletPaymentCompletion.Kind.REDPACKET->Scene.RED_PACKET
            WalletPaymentCompletion.Kind.MERCHANT_OR_SCAN->Scene.MERCHANT
        },evidence)
        val surface=if(PaymentPageIdentity.isDetail(text) || WalletRefundReceipt.read(text)!=null)Surface.DETAIL else Surface.OTHER
        val lines=ScreenFields.collapse(text.lines())
        val peer=if(pkg==WechatPaymentResult.PACKAGE)PeerPaymentReceipt.read(text) else null
        fun field(label:String)=lines.any {it==label || it.startsWith("$label：") || it.startsWith("$label:") || it.startsWith("$label ")}
        val scene=when {
            lines.any {it in setOf("退款详情","转账-退款","退款成功","已退款")}->Scene.REFUND
            peer?.kind==PeerPaymentReceipt.Kind.RED_PACKET->Scene.RED_PACKET
            peer?.kind==PeerPaymentReceipt.Kind.TRANSFER->Scene.TRANSFER
            pkg==AlipayPaymentResult.PACKAGE && surface==Surface.DETAIL && field("红包说明")->Scene.RED_PACKET
            pkg==AlipayPaymentResult.PACKAGE && surface==Surface.DETAIL && (field("对方账户") || field("转账备注"))->Scene.TRANSFER
            lines.any {it=="自动扣款成功" || it=="自动扣款" || it=="定时扣款成功"}->Scene.AUTOMATIC_DEBIT
            pkg==AlipayPaymentResult.PACKAGE && surface==Surface.DETAIL && "充值成功" in text &&
                ReceiptAmountBreakdown.read(evidence?.text ?: text)?.rechargeMerchant!=null->Scene.MERCHANT
            lines.any {it in setOf("还款成功","还款完成","提现成功","充值成功")}->Scene.OWN_ACCOUNT
            field("转账单号")->Scene.TRANSFER
            surface==Surface.DETAIL->Scene.MERCHANT
            else->Scene.UNKNOWN
        }
        return Decision(gate,surface,scene,evidence)
    }
}
