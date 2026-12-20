package kapi.ledger.auto

import kapi.ledger.data.AutoDraftEntity
import org.junit.Assert.*
import org.junit.Test

class ReceiptLiveCardTest {
    private val draft = AutoDraftEntity(
        id="r", ledgerId="l", amountMinor=100, direction="EXPENSE", occurredAt=1,
        merchant="合成餐馆", source="A11Y", fingerprint="f", createdAt=1,
    )

    @Test fun disputedNameDoesNotLookConfirmedOnDuplicateCard() {
        val d = draft.copy(sources="A11Y,${CaptureEntryPolicy.DISPUTED_MERCHANT},${CaptureEntryPolicy.WEAK_REVIEW_SOURCE}")
        assertEquals("商户待核对", ReceiptLiveNotification.reviewMerchant(d))
        val text = ReceiptLiveNotification.queueMessage(d)
        assertTrue(text.contains("相似账单") && text.contains("商户"))
        assertEquals("合成餐馆", ReceiptLiveNotification.reviewMerchant(
            d.copy(sources=d.sources + "," + CaptureEntryPolicy.MERCHANT_CHOSEN_BY_USER)))
    }

    @Test fun interfaceAndMultilineLabelsNeverBecomeTitle() {
        for (name in listOf("支付方式", "账单详情", "合成银行储蓄卡(1234)", "会员\n下一条")) {
            assertEquals("商户待核对", ReceiptLiveNotification.reviewMerchant(draft.copy(merchant=name)))
        }
        assertEquals(draft.merchant, ReceiptLiveNotification.reviewMerchant(draft))
    }

    @Test fun bankRefundTakesPriorityOverPossibleDuplicate() {
        val refund = draft.copy(originPackage=kapi.core.auto.AlipayPaymentResult.PACKAGE,
            rawText=kapi.core.auto.AlipayRefundReceipt.REVIEW, sources=CaptureEntryPolicy.WEAK_REVIEW_SOURCE)
        assertTrue(ReceiptLiveNotification.queueMessage(refund).contains("实际到账"))
    }

    @Test fun onlyMatchingWechatPeerDetailCanExplainAnEmptyMerchant() {
        val raw = """商家转账-来自测试平台
+1.00
付款商家 测试科技有限公司
收款方式 零钱
转账时间 2026年10月28日10:12:13
付款单号 1200000000020261028010000000000000000001
付款备注 打开应用，领更多现金红包"""
        val d = draft.copy(merchant=null, rawText=raw, originPackage=kapi.core.auto.WechatPaymentResult.PACKAGE,
            direction="INCOME", sources="A11Y")
        assertEquals("商家转账-来自测试平台", ReceiptLiveNotification.reviewMerchant(d))
        val sep=AutoCapturePipeline.RAW_SEPARATOR
        assertEquals("商家转账-来自测试平台",ReceiptLiveNotification.reviewMerchant(d.copy(rawText=listOf(raw,raw,raw).joinToString(sep))))
        for (other in listOf(raw.replace("测试平台","另一平台"),raw.replace("00001","00002"),raw.dropLast(1))) {
            assertNotEquals(raw,other)
            assertEquals("商户待核对",ReceiptLiveNotification.reviewMerchant(d.copy(rawText=raw+sep+other)))
        }
        assertNull(d.merchant)
        assertEquals("已选择收款方", ReceiptLiveNotification.reviewMerchant(d.copy(merchant="已选择收款方")))
        for (bad in listOf(d.copy(amountMinor=101), d.copy(direction="EXPENSE"),
            d.copy(originPackage=kapi.core.auto.AlipayPaymentResult.PACKAGE), d.copy(source="NOTIFY"),
            d.copy(sources="A11Y,MANUAL_MERCHANT"), d.copy(sources="A11Y,MERCHANT_OCR_DISPUTED"),
            d.copy(rawText=raw.substringBefore("付款单号")), d.copy(rawText=raw+"\n转账-来自另一个人"),
            d.copy(rawText=raw.replace("测试平台","支付方式")))) {
            assertEquals("商户待核对", ReceiptLiveNotification.reviewMerchant(bad))
        }
    }

    @Test fun systemPaymentCardCanTakeTheFrontSlot() {
        val state = ReceiptLiveCapability(ReceiptPhoneFamily.OPPO, true, true, true, false)
        assertTrue(state.explanation().contains("其他卡片"))
        assertFalse(state.copy(promotionAllowed=false).explanation().contains("其他卡片"))
    }
}
