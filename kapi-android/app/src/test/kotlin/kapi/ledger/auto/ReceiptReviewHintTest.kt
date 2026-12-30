package kapi.ledger.auto

import kapi.core.auto.WechatPaymentResult
import kapi.ledger.data.AutoDraftEntity
import org.junit.Assert.*
import org.junit.Test

class ReceiptReviewHintTest {
    private val sample = AutoDraftEntity(
        id = "sample", ledgerId = "test", amountMinor = 30200, direction = "EXPENSE",
        occurredAt = 1793689328000, createdAt = 1793790000000, merchant = "样本商户",
        source = "A11Y", fingerprint = "fixture", sources = "A11Y",
    )

    @Test fun topUpExplainsTheHoldButNeverSupersedesDuplicateOrMerchantChecks() {
        val topUp=sample.copy(merchant="顺丰速运",accountId="A4",originPackage=WechatPaymentResult.PACKAGE,
            rawText="账单详情\n顺丰速运\n-302.00\n当前状态 支付成功\n支付时间 2026-11-03 12:42:08\n商品 卡充值\n商户全称 顺丰速运有限公司\n支付方式 零钱通\n交易单号 4500000000202611030000000001")
        val hint=ReceiptReviewHint.queue(topUp)
        assertTrue(CaptureEntryPolicy.requiresQueue(topUp))
        assertTrue(hint.message, "快递卡充值" in hint.message && "重复" in hint.message)
        assertEquals("核对重复",ReceiptReviewHint.queue(topUp.copy(likelyDuplicateOf="earlier")).compact)
        val uncertain=topUp.copy(sources="A11Y,MERCHANT_OCR_DISPUTED", merchant="不确定商户")
        assertFalse("快递" in ReceiptReviewHint.queue(uncertain).message)
        val other=topUp.copy(merchant="小店",rawText=topUp.rawText!!.replace("顺丰速运","小店"))
        assertFalse("快递" in ReceiptReviewHint.queue(other).message)
    }

    @Test fun ownWalletTransferAsksForAccountsAndCreationTimeWithoutMerchant() {
        val transfer = sample.copy(
            originPackage = kapi.core.auto.AlipayPaymentResult.PACKAGE,
            merchant = "账户余额 → 余额宝", direction = TransferDraftReview.DIRECTION, accountId = "A9",
            rawText = "账单详情\n转账收款到余额宝\n-302.00\n交易成功\n付款方式\n账户余额\n创建时间\n2026-11-03 12:42:08",
        )
        val hint = ReceiptReviewHint.queue(transfer)
        assertEquals("核对划转", hint.compact)
        assertTrue("创建时间" in hint.message && "划转时间" in hint.message)
        assertTrue("转出和转入账户" in hint.message && "商户" !in hint.message)
        assertTrue(CaptureEntryPolicy.requiresQueue(transfer))
        val paid = transfer.copy(rawText = transfer.rawText!!.replace("创建时间", "交易时间"))
        assertFalse("创建时间" in ReceiptLiveNotification.queueMessage(paid))
    }

    @Test fun ownWalletHintsKeepDuplicateAndIncompleteAmountWarnings() {
        val transfer = sample.copy(
            direction = TransferDraftReview.DIRECTION, amountMinor = 0, likelyDuplicateOf = "earlier",
            rawText = kapi.core.auto.ReceiptEvidence.STATUS_REVIEW_TAG,
            sources = "A11Y,MERCHANT_OCR_DISPUTED",
        )
        val hint = ReceiptReviewHint.queue(transfer)
        assertEquals("核对重复", hint.compact)
        assertTrue("重复" in hint.message && "划转金额" in hint.message && "交易状态" in hint.message)
        assertFalse("商户" in hint.message)
        assertTrue(CaptureEntryPolicy.needsIndividualReview(transfer))
    }

    @Test fun disputedMerchantDoesNotCallAmountOrDirectionIntoQuestion() {
        val dispute = sample.copy(sources = "A11Y,MERCHANT_OCR_DISPUTED")
        val hint = ReceiptReviewHint.queue(dispute)
        assertEquals("核对商户", hint.compact)
        assertEquals(hint.message, ReceiptLiveNotification.queueMessage(dispute))
        assertTrue("商户" in hint.message)
        assertFalse(listOf("样本商户", "金额", "收支", "时间").any(hint.message::contains))
        val chosen = dispute.copy(sources = dispute.sources + ",MANUAL_MERCHANT")
        assertFalse("分歧" in ReceiptReviewHint.queue(chosen).message)
    }

    @Test fun platformAndDuplicateHintsDoNotTurnIntoNewPostingActions() {
        val platform = sample.copy(merchant = "淘宝平台商户", sources = "A11Y,MERCHANT_REVIEW")
        val message = ReceiptLiveNotification.queueMessage(platform)
        assertTrue("平台" in message && "金额" !in message)
        val duplicate = platform.copy(likelyDuplicateOf = "another")
        val hint = ReceiptReviewHint.queue(duplicate)
        assertTrue("重复" in hint.message && "商户" in hint.message)
        assertEquals("核对重复", hint.compact)
        assertTrue(CaptureEntryPolicy.requiresQueue(duplicate))
    }

    @Test fun directionAndAmountRemainIndependentWithoutStoredText() {
        val direction = ReceiptReviewHint.queue(sample.copy(direction = "UNKNOWN"))
        assertEquals("核对收支", direction.compact)
        assertFalse("金额" in direction.message)
        val amount = ReceiptReviewHint.queue(sample.copy(amountMinor = 0))
        assertEquals("核对金额", amount.compact)
        assertFalse("收支" in amount.message)
        val both = ReceiptReviewHint.queue(sample.copy(direction = "UNKNOWN", amountMinor = 0))
        assertTrue("收支" in both.message && "金额" in both.message)
    }

    @Test fun missingPaymentTimeUsesTheEvidenceAndKeepsOtherWarnings() {
        val draft = sample.copy(originPackage = WechatPaymentResult.PACKAGE, rawText = """
            交易详情
            商户全称 样本商户
            -302.00
            当前状态 支付成功
            支付时间 尚未读清
            支付方式 测试银行储蓄卡(0000)
            交易单号 4500000000202611030000000001
        """.trimIndent())
        val missing = ReceiptReviewHint.queue(draft)
        assertTrue("账户" in missing.message && "交易时间" in missing.message)
        val hint = ReceiptReviewHint.queue(draft.copy(accountId="selected-card"))
        assertEquals("核对时间", hint.compact)
        assertTrue("交易时间" in hint.message && "商户" !in hint.message)
        val mixed = ReceiptReviewHint.queue(draft.copy(sources = "A11Y,MERCHANT_OCR_DISPUTED,POSSIBLE_NEARBY_RECEIPT"))
        assertTrue("重复" in mixed.message && "商户" in mixed.message && "交易时间" in mixed.message)
        assertFalse("金额" in mixed.message)
    }
}
