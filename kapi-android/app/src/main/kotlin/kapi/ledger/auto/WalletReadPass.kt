package kapi.ledger.auto

import kapi.core.auto.MerchantConsensus
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.ReceiptEvidence.Confidence
import kapi.core.auto.ReceiptEvidence.Field
import kapi.core.auto.WechatPaymentResult

/** Whether a higher resolution could add a missing shop. This never approves a
 * payment or upgrades a merchant. The original weak proof still requires review. */
internal object WalletReadPass {
    private val transaction = Regex("""WECHAT_TXN:4[0-9]{27}""")
    private val order = Regex("""商户单号[: ]*([A-Za-z0-9_-]{12,64})""")
    private val shopFields = listOf("门店","店铺","商家名称","商户名称","商品名称","商品说明","收款方")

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
