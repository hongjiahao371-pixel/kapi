package kapi.ledger.auto

import kapi.core.auto.MerchantConsensus
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.ReceiptEvidence.Confidence
import kapi.core.auto.ReceiptEvidence.Field
import kapi.core.auto.WalletOcrPolicy
import kapi.core.auto.WalletRefundReceipt
import kapi.core.auto.WechatPaymentResult
import kapi.core.auto.WechatMerchantLayout

/** Whether a higher resolution could add missing evidence. This never approves a
 * payment or upgrades a merchant. The original weak proof still requires review. */
internal object WalletReadPass {
    private val transaction = Regex("""WECHAT_TXN:4[0-9]{27}""")
    private val order = Regex("""商户单号[: ]*([A-Za-z0-9_-]{12,64})""")
    private val shopFields = listOf("门店","店铺","商家名称","商户名称","商品名称","商品说明","收款方")

    // Recognize the complete frame, BEFORE canonicalization removes other rows.
    // Split refund IDs are reassembled only by the normal receipt parser.
    private val standaloneRefund = Regex(
        """(?:[Xx×✕]\s*)?(?:账单\s+)?(微信红包|转账)[-－—]?退款\s+""" +
        """\+\s*[¥￥]?\s*\d{1,9}\.\d{2}\s+退款状态[\s:：]+(?:已退款|退款成功)\s+""" +
        """退款时间[\s:：]+\d{4}年\d{1,2}月\d{1,2}日\s*\d{1,2}[:：]\d{2}[:：]\d{2}\s+""" +
        """退款方式[\s:：]+(零钱通?|[\u4e00-\u9fff]{1,10}银行(?:储蓄卡|信用卡|借记卡)?(?:\(\d{4}\)|（\d{4}）))\s+""" +
        """退款单号[\s:：]+([\d\s]{31,48})\s+原订单\s*查看原订单(?:\s+本服务由财付通提供)?"""
    )
    private val refundFacts = listOf(Field.PAYMENT_ID,Field.PAYMENT_TIME,Field.ACCOUNT,
        Field.STATUS,Field.CURRENCY,Field.PAID_AMOUNT)

    fun isClearRefund(quick:String, checks:WalletOcrPolicy.FrameChecks):Boolean {
        if(checks.pkg!=WechatPaymentResult.PACKAGE || quick.length>512 || "退款单号" !in quick) return false
        val match=standaloneRefund.matchEntire(quick.trim()) ?: return false
        val refund=WalletRefundReceipt.read(quick) ?: return false
        val id=refund.refundId
        if(id!=match.groupValues[3].filterNot(Char::isWhitespace)) return false
        // Unknown formats and clipped IDs stay on the full-resolution route.
        if(match.groupValues[1]=="微信红包") {
            if(id.length!=31 || !id.startsWith("100")) return false
        } else if(id.length!=39 || !id.startsWith("132")) return false
        val accepted=checks.acceptedText(quick) ?: return false
        val proof=checks.evidence(accepted)
        return proof.strictDetailProof && proof.requiresReview && !proof.completion &&
            proof.reviewFields==setOf(Field.MERCHANT) &&
            proof.identity==ReceiptEvidence.Identity("WECHAT_TXN:$id","INCOME") &&
            proof.time?.source=="REFUND" && proof.time?.precision=="SECOND" &&
            refundFacts.all {proof.fact(it).confidence==Confidence.VERIFIED} &&
            proof.fact(Field.ACCOUNT).value==match.groupValues[2].replace('（','(').replace('）',')') &&
            proof.fact(Field.CURRENCY).value=="CNY" &&
            proof.fact(Field.PAID_AMOUNT).value==refund.amountMinor.toString() &&
            proof.fact(Field.ORIGINAL_AMOUNT).value==null
    }

    // An OCR "value" merely means that a non-empty cell was present.
    // An uncertain wallet name must not end the search. A brand repeated in
    // a product/mini-app can also lose its independent proof at 1920 px.
    private val outlet=Regex("""商品[ ：:]*[^ \n]{2,24}?[0-9]{3,9}(?:门?店)?""")
    fun needsOriginalCells(e:ReceiptEvidence.Assessment):Boolean {
        if(e.packageName!=WechatPaymentResult.PACKAGE || !e.detail || e.completion ||
            e.time?.source!="PAYMENT" || e.identity?.direction!="EXPENSE")return false
        val method=e.fact(Field.ACCOUNT).value ?: return true
        if(WechatMerchantLayout.unclearWallet(method))return true
        return e.merchantProof?.grade==MerchantConsensus.Grade.SINGLE &&
            e.text.lineSequence().any {it.startsWith("商家小程序") || outlet.matches(it)}
    }

    // A damaged nonempty cell can pass the receipt-level check.
    fun unclearPayment(ocr:String, checks:WalletOcrPolicy.FrameChecks):Boolean {
        if(checks.pkg!=WechatPaymentResult.PACKAGE || "零" !in ocr)return false
        val e=checks.evidence(checks.acceptedText(ocr) ?: return false)
        return e.detail && !e.completion && e.strictDetailProof && e.time?.source=="PAYMENT" &&
            e.identity?.direction=="EXPENSE" && e.identity?.provider?.let(transaction::matches)==true &&
            e.fact(Field.ACCOUNT).value?.let(WechatMerchantLayout::unclearWallet)==true
    }

    // Select the whole read only if nothing else changed, including review flags.
    fun verifiedPaymentRead(first:String, high:String, checks:WalletOcrPolicy.FrameChecks):Boolean {
        if(!unclearPayment(first,checks))return false
        val a=checks.evidence(checks.acceptedText(first) ?: return false)
        val b=checks.evidence(checks.acceptedText(high) ?: return false)
        val old=a.fact(Field.ACCOUNT).value ?: return false
        val method=b.fact(Field.ACCOUNT).value ?: return false
        if(method !in setOf("零钱","零钱通") || method=="零钱" && old.filterNot(Char::isWhitespace).length>2 ||
            !b.strictDetailProof || !b.canPrompt || a.identity!=b.identity || a.time!=b.time ||
            a.reviewFields!=b.reviewFields || a.merchantProof!=b.merchantProof ||
            b.fact(Field.ACCOUNT).confidence!=Confidence.VERIFIED)return false
        val field=Regex("""(?m)^((?:支付方式|付款方式)[ \t:：\n]+)"""+Regex.escape(old)+"""(?=\s*$)""")
        return field.findAll(first).take(2).count()==1 && field.replace(first){it.groupValues[1]+method}==high
    }

    // Spend another full-frame read only when it can improve the evidence.
    // Return the existing frame verbatim: never upgrade confidence here.
    fun corroboratedDetail(proof:ReceiptEvidence.Assessment):Boolean {
        if(proof.packageName!=WechatPaymentResult.PACKAGE ||
            proof.identity?.provider?.let(transaction::matches)!=true ||
            proof.merchantProof?.grade!=MerchantConsensus.Grade.WEAK) return false
        val name=proof.fact(Field.MERCHANT).value ?: return false
        return WechatMerchantLayout.corroboration(proof,name)!=null
    }

    // A dispute is sticky across passes on one frame. With a complete ID
    // clearerRead cannot repair a prefix, and preferSecond cannot replace the
    // disputed merchant. Still require the normal-resolution verification.
    fun keepDisputedDetail(raw:String,checks:WalletOcrPolicy.FrameChecks):Boolean {
        if(checks.pkg!=WechatPaymentResult.PACKAGE || MerchantConsensus.OCR_REVIEW !in raw)return false
        val accepted=checks.acceptedText(raw) ?: return false
        val proof=checks.evidence(accepted)
        return MerchantConsensus.OCR_REVIEW in proof.text &&
            proof.reviewFields==setOf(Field.MERCHANT) && proof.requiresReview &&
            proof.merchantProof?.retry==true && corroboratedDetail(proof) &&
            checks.evidence(raw).let { it.identity==proof.identity && it.canPrompt && it.merchantProof?.retry==true }
    }

    fun onlyOrderReference(proof: ReceiptEvidence.Assessment): Boolean {
        val id = proof.identity ?: return false
        if (proof.packageName != WechatPaymentResult.PACKAGE || !proof.strictDetailProof ||
            proof.verdict != ReceiptEvidence.Verdict.READY || proof.time?.source != "PAYMENT" ||
            id.direction != "EXPENSE" || !transaction.matches(id.provider) ||
            proof.merchantProof?.grade != MerchantConsensus.Grade.WEAK ||
            proof.fact(Field.CURRENCY).confidence != Confidence.VERIFIED ||
            proof.fact(Field.ORIGINAL_AMOUNT).value != null ||
            MerchantConsensus.OCR_REVIEW in proof.text || shopFields.any(proof.text::contains)) return false
        val lines = proof.text.lines()
        val item = lines.indexOfFirst { it.startsWith("商品") }
        if (item < 0 || lines.count { it.startsWith("商品") } != 1) return false
        // OCR sometimes wraps the order value onto the next row. Require the
        // entire product cell to equal a second, independently labelled order.
        val next = (item+1 until lines.size).firstOrNull {
            lines[it].startsWith("收单机构") || lines[it].startsWith("支付方式") || lines[it].startsWith("付款方式")
        } ?: return false
        if (next-item > 3) return false
        val product = lines.subList(item,next).joinToString("").removePrefix("商品").trimStart(' ',':')
        val reference = order.matchEntire(product)?.groupValues?.get(1) ?: return false
        val repeated = lines.drop(next).singleOrNull { it.startsWith("商户单号") } ?: return false
        return reference.any(Char::isDigit) && order.matchEntire(repeated)?.groupValues?.get(1) == reference
    }
}
