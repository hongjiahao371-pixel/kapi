package kapi.ledger.auto

import kapi.core.auto.MerchantConsensus
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.WalletOcrPolicy
import kapi.core.auto.WechatPaymentResult
import org.junit.Assert.*
import org.junit.Test

class WalletReadPassTest {
    private val ref = "TEST1234567890123456"
    private val id = "4500000000202612190000000001"
    private val raw = """
        淘宝
        -39.90
        当前状态 支付成功
        支付时间 2026年12月19日 10:15:23
        商品 商户单号
        $ref
        收单机构 测试支付机构
        支付方式 零钱
        交易单号 $id
        商户单号 $ref
    """.trimIndent()

    private fun proof(text: String): ReceiptEvidence.Assessment {
        val checks=WalletOcrPolicy.FrameChecks(WechatPaymentResult.PACKAGE)
        return checks.evidence(checkNotNull(checks.acceptedText(text)))
    }

    @Test fun duplicateOrderHasNoStoreToRecoverButStillRequiresMerchantReview() {
        for (page in listOf(raw,raw.replace("淘宝","京东"),raw.replace("单号\n","单号 "))) {
            val result=proof(page)
            assertTrue(WalletReadPass.onlyOrderReference(result))
            assertEquals(MerchantConsensus.Grade.WEAK,result.merchantProof?.grade)
            assertEquals(true,result.merchantProof?.retry)
        }
    }

    @Test fun damagedConflictingOrAdditionalFieldsNeverSuppressTheFullRead() {
        val original=proof(raw)
        for (page in listOf(raw.replaceFirst(ref,"ABC1234567890123456"), raw.substringBeforeLast("商户单号"),
            raw.replace("商品 商户单号","商品 青山书店-淘宝App-"), raw.replace("收单机构","青山分店\n收单机构"),
            raw+"\n门店名称 青山书店", raw+"\n"+MerchantConsensus.OCR_REVIEW)) {
            assertFalse(WalletReadPass.onlyOrderReference(original.copy(text=page)))
        }
        val identity=checkNotNull(original.identity)
        assertFalse(WalletReadPass.onlyOrderReference(original.copy(identity=identity.copy(provider=identity.provider.dropLast(1)))))
        assertFalse(WalletReadPass.onlyOrderReference(original.copy(verdict=ReceiptEvidence.Verdict.REVIEW)))
        assertFalse(WalletReadPass.onlyOrderReference(original.copy(strictDetailProof=false)))
    }
}
