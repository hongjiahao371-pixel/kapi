package kapi.ledger.auto

import kapi.core.auto.AlipayPaymentResult
import kapi.core.auto.MerchantName
import kapi.core.auto.PaymentLink
import kapi.core.auto.ReceiptEvidence.Field
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.TransactionTime
import kapi.ledger.data.AutoDraftEntity

/** Display only. Never infer eligibility from the message, or put a disputed candidate on the lock screen. */
internal data class ReceiptReviewHint(val message: String, val compact: String) {
    companion object {
        fun queue(draft: AutoDraftEntity): ReceiptReviewHint = DraftReview(draft).queueHint

        fun queue(review: DraftReview): ReceiptReviewHint {
            val draft = review.draft
            if (CaptureEntryPolicy.bankRefund(draft))
                return ReceiptReviewHint("银行已处理，请核对实际到账时间和金额", "核对退款")
            val duplicate = CaptureEntryPolicy.weakMatch(draft) || draft.likelyDuplicateOf != null ||
                PaymentLink.needsReview(draft.rawText)
            val raw = draft.rawText.orEmpty()
            val collection = draft.direction == "INCOME" && draft.originPackage == AlipayPaymentResult.PACKAGE &&
                "收钱码收款" in raw && "创建时间" in raw && "收款方式" in raw &&
                "到账时间" !in raw && "收款时间" !in raw && "支付时间" !in raw
            if (collection) return if (duplicate)
                ReceiptReviewHint("收钱码收入，请核对重复记录和到账时间", "核对重复")
            else ReceiptReviewHint("收钱码收入，仅有创建时间，请核对付款人和到账时间", "核对收款")

            val evidence = review.assessment
            // A transfer's merchant column stores a route, not a payee. Keep other
            // review warnings and leave the actual transfer checks to confirmOne.
            if (draft.direction == TransferDraftReview.DIRECTION) {
                val stamp = evidence?.time ?: TransactionTime.resolve(raw, draft.createdAt, draft.direction)
                val fields = evidence?.reviewFields.orEmpty()
                val checks = buildList {
                    if (draft.amountMinor <= 0 || Field.PAID_AMOUNT in fields) add("划转金额")
                    if (Field.ORIGINAL_AMOUNT in fields) add("原币金额")
                    if (Field.CURRENCY in fields) add("币种")
                    if (Field.STATUS in fields || ReceiptEvidence.STATUS_REVIEW_TAG in raw) add("交易状态")
                    if (Field.PAYMENT_ID in fields) add("交易凭证")
                    if (Field.DIRECTION in fields) add("划转方向")
                    add("转出和转入账户")
                    if (stamp.source != "PAYMENT" || stamp.requiresReview || Field.PAYMENT_TIME in fields) add("划转时间")
                }
                val message = buildString {
                    if (duplicate) append("发现相似划转，请先排除重复。")
                    if (stamp.source == "CREATION") append("仅有创建时间，")
                    append("请核对").append(checks.joinToString("、"))
                }
                return ReceiptReviewHint(message, if (duplicate) "核对重复" else "核对划转")
            }
            val tags = draft.sources.split(',').map(String::trim)
            val chosen = CaptureEntryPolicy.merchantChosen(draft)
            val fields = evidence?.reviewFields.orEmpty().toMutableSet()
            if (!chosen && evidence?.merchantProof?.grade!=kapi.core.auto.MerchantConsensus.Grade.CORROBORATED &&
                (review.merchantNeedsCheck ||
                    CaptureEntryPolicy.WEAK_MERCHANT in tags || CaptureEntryPolicy.HISTORY in tags))
                fields += Field.MERCHANT
            if (draft.direction == "UNKNOWN") fields += Field.DIRECTION
            if (draft.amountMinor <= 0 && Field.CURRENCY !in fields) fields += Field.PAID_AMOUNT
            val list = evidence?.copy(reviewFields = fields)?.reviewMessage
                ?: if (fields.isEmpty()) null else fallbackFields(fields)
            if (duplicate) return ReceiptReviewHint(
                if (list == null) "发现相似账单，请核对是否重复" else "发现相似账单，请先排除重复\n$list", "核对重复"
            )
            if (fields.singleOrNull() == Field.MERCHANT) {
                val reason = when {
                    CaptureEntryPolicy.merchantDisputed(draft) -> "识别结果有分歧，请核对商户名称"
                    CaptureEntryPolicy.HISTORY in tags -> "近期有更正记录，请核对商户名称"
                    MerchantName.platform(draft.merchant) != null -> "只识别到平台，请核对商户名称"
                    else -> "请核对商户名称"
                }
                return ReceiptReviewHint(reason, "核对商户")
            }
            if (fields.singleOrNull()==Field.ACCOUNT) return ReceiptReviewHint(
                if(draft.direction=="INCOME")"请选择实际收款账户" else "请选择实际付款账户", "核对账户")
            if(fields.isEmpty() && draft.originPackage in kapi.core.auto.BankReceipt.packages)
                return ReceiptReviewHint("请核对银行明细和账户后入账", "核对明细")
            // A top-up is deliberately review-only. Explain why without promising
            // a specific ledger category or displacing a higher priority warning.
            if (fields.isEmpty() && draft.direction == "EXPENSE" &&
                kapi.core.auto.WechatMerchantLayout.storedValue(raw)) {
                val courier = kapi.core.auto.CategoryRules.candidates(raw, false, null, draft.merchant)
                    .singleOrNull() == kapi.core.auto.CategoryRules.Path("通讯", "快递")
                return if (courier) ReceiptReviewHint("请核对快递卡充值\n避免与卡内运费重复记账", "核对充值")
                else ReceiptReviewHint("请核对充值金额，避免与后续消费重复记账", "核对充值")
            }
            val compact = when (fields.singleOrNull()) {
                Field.PAYMENT_TIME -> "核对时间"
                Field.CURRENCY -> "核对币种"
                Field.PAID_AMOUNT, Field.ORIGINAL_AMOUNT -> "核对金额"
                Field.DIRECTION -> "核对收支"
                Field.ACCOUNT -> "核对账户"
                Field.STATUS -> "核对状态"
                Field.PAYMENT_ID -> "核对凭证"
                else -> "去核对"
            }
            val fallback = when {
                chosen -> "商户已核对，请单笔确认"
                else -> "请在待确认中查看这笔账单"
            }
            return ReceiptReviewHint(list ?: fallback, compact)
        }

        // A legacy draft can retain its review tags but have no parseable receipt.
        private fun fallbackFields(fields: Set<Field>) = "请核对" + fields.joinToString("、") {
            when (it) {
                Field.DIRECTION -> "收支方向"
                Field.PAID_AMOUNT -> "实付金额"
                Field.MERCHANT -> "商户名称"
                else -> "账单信息"
            }
        }
    }
}
