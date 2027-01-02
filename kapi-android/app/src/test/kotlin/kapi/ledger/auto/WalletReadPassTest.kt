package kapi.ledger.auto

import kapi.core.auto.MerchantConsensus
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.WalletOcrPolicy
import kapi.core.auto.WechatPaymentResult
import org.junit.Assert.*
import org.junit.Test

class WalletReadPassTest {
    private val transferId="132100005020105202610211234567890123456"
    private val packetId="1000039801202610170000000000001"
    private fun refundPage(title:String="转账-退款",number:String=transferId)="""
        X
        $title
        +0.10
        退款状态 已退款
        退款时间 2025年06月01日 10:20:24
        退款方式 中国银行储蓄卡(0000)
        退款单号 $number
        原订单 查看原订单
        本服务由财付通提供
    """.trimIndent()

    @Test fun independentRefundKeepsItsOwnIdentityAndMerchantReview() {
        for((page,id) in listOf(
            refundPage() to transferId,
            refundPage().replace(transferId,transferId.take(31)+"\n"+transferId.drop(31)) to transferId,
            refundPage("微信红包-退款",packetId) to packetId,
            refundPage("微信红包退款",packetId).replace("中国银行储蓄卡(0000)","零钱通") to packetId
        )) {
            val checks=WalletOcrPolicy.FrameChecks(WechatPaymentResult.PACKAGE)
            assertTrue(page,WalletReadPass.isClearRefund(page,checks))
            val result=checks.evidence(requireNotNull(checks.acceptedText(page)))
            assertEquals("WECHAT_TXN:$id",result.identity?.provider)
            assertEquals("INCOME",result.identity?.direction)
            assertEquals("10",result.fact(ReceiptEvidence.Field.PAID_AMOUNT).value)
            assertEquals("REFUND",result.time?.source)
            assertEquals(setOf(ReceiptEvidence.Field.MERCHANT),result.reviewFields)
        }
    }

    @Test fun refundQuickReadDeclinesReturnedOriginalMixedAndUncertainFrames() {
        val page=refundPage()
        val debit="转账-转给测试\n-0.10\n退款记录 已退款￥0.10\n当前状态 过期已退还\n转账说明 微信转账"
        for(frame in listOf(debit, "$debit\n$page", "$page\n$debit","$page\n$page",
            page.replace(transferId,transferId.dropLast(1)),page.replace(transferId,packetId),
            page.replace("转账-退款","微信红包-退款"),page.replace("10:20:24","10:20"),
            page.replace("10:20:24","25:20:24"),page.replace("已退款","处理中"),
            page.replace("已退款","已退歉"),page.replace("中国银行储蓄卡(0000)","未知"),
            page.replace("+0.10","-0.10"),page.replace("+0.10","+0.00"),page.replace("+0.10","+0.10\n+0.10"),
            page.replace("原订单 查看原订单",""),page.replace("退款时间","交易时间"),
            "$page\n付款方式 零钱","$page\n实付￥0.50","$page\n0.11","$page\n交易单号 $packetId",
            "$page\n"+MerchantConsensus.OCR_REVIEW,"$page\n加载中")) {
            assertFalse(frame,WalletReadPass.isClearRefund(frame,WalletOcrPolicy.FrameChecks(WechatPaymentResult.PACKAGE)))
        }
        assertFalse(WalletReadPass.isClearRefund(page,WalletOcrPolicy.FrameChecks("com.eg.android.AlipayGphone")))
    }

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

    @Test fun onlyAnOtherwiseIdenticalPaymentCanResolveDamagedWalletAtFullSize() {
        val checks=WalletOcrPolicy.FrameChecks(WechatPaymentResult.PACKAGE)
        val noisy=raw.replace("零钱","零戈通")
        val clean=raw.replace("零钱","零钱通")
        assertFalse(WalletReadPass.unclearPayment(clean,checks))
        assertTrue(WalletReadPass.unclearPayment(noisy,checks))
        assertTrue(WalletReadPass.verifiedPaymentRead(noisy,clean,checks))
        for(other in listOf(raw,clean.replace("零钱通","招商银行储蓄卡(1234)"),
            clean.replace("39.90","39.91"),clean.replace("10:15:23","10:15:24"),
            clean.replace(id,id.dropLast(1)+"2"),clean.replace("淘宝","京东"),
            clean.replace("支付成功","待付款"),clean+"\n退款中")) {
            assertFalse(other,WalletReadPass.verifiedPaymentRead(noisy,other,checks))
        }
    }

    @Test fun uncertainCellsCannotShortCircuitTheFullRead() {
        val original=proof(raw)
        assertFalse(WalletReadPass.needsOriginalCells(original))
        for (noisy in listOf("零钱线通","零钱通①","零戈通","零线通(0","零钱通(O","零钱线通(0")) {
            assertTrue(WalletReadPass.needsOriginalCells(proof(raw.replace("零钱",noisy))))
        }
        val store=proof(raw.replace("淘宝","青山茶饮").replace("商品 商户单号\n$ref","商品 青山茶饮123456店"))
        assertTrue(WalletReadPass.needsOriginalCells(store))
        assertFalse(WalletReadPass.needsOriginalCells(store.copy(completion=true)))
        assertFalse(WalletReadPass.needsOriginalCells(store.copy(packageName="other")))
        assertFalse(WalletReadPass.needsOriginalCells(store.copy(
            merchantProof=MerchantConsensus.Proof(MerchantConsensus.Grade.CORROBORATED,"标题与商品"))))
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
