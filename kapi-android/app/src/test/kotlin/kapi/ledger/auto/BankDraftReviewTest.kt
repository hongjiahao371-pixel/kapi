package kapi.ledger.auto

import kapi.core.auto.BankReceipt
import kapi.core.auto.ReceiptEvidence.Field
import kapi.ledger.data.AutoDraftEntity
import org.junit.Assert.*
import org.junit.Test

class BankDraftReviewTest {
    private val receipt=requireNotNull(BankReceipt.read("com.icbc",
        "交易详情\n交易金额 +55.20元\n交易时间 2026-08-09 14:12:59\n交易状态 已入账\n摘要 活期结息"))
    private val draft=AutoDraftEntity("d","L1",receipt.paidMinor,receipt.direction,receipt.paidAt,note=receipt.memo,
        source="A11Y",fingerprint=receipt.fingerprint(),createdAt=receipt.paidAt+5000,
        originPackage=receipt.packageName,rawText=receipt.text)

    @Test fun noQuickPostingEvenWhenCardAndMerchantAreKnown() {
        assertTrue(AutoBookStore.DEFAULT_PACKAGES.containsAll(BankReceipt.packages))
        val initial=DraftReview(draft)
        assertTrue(initial.requiresQueue)
        assertTrue(initial.queueCard)
        assertEquals(setOf(Field.MERCHANT,Field.ACCOUNT),initial.manualConfirmation.reviewFields)
        assertFalse(initial.manualConfirmation.requiresTimeConfirmation)
        val missingCard=DraftReview(draft.copy(merchant="示例银行"))
        assertEquals(setOf(Field.ACCOUNT),missingCard.manualConfirmation.reviewFields)
        assertEquals("请选择实际收款账户",missingCard.queueHint.message)
        val filled=DraftReview(missingCard.draft.copy(accountId="A2"))
        assertTrue(filled.requiresQueue)
        assertTrue(filled.queueCard)
        assertTrue(filled.manualConfirmation.reviewFields.isEmpty())
        assertEquals("利息",CaptureEntryPolicy.categoryText(filled))
        assertFalse(DraftReview(draft.copy(rawText="余额 55.20元")).queueCard)
        assertEquals("核对重复",DraftReview(filled.draft.copy(sources=CaptureEntryPolicy.WEAK_REVIEW_SOURCE)).queueHint.compact)
    }
}
