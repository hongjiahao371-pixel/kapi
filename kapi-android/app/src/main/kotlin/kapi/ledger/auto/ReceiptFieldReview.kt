package kapi.ledger.auto

import kapi.core.auto.AlipayPaymentResult
import kapi.core.auto.MerchantName
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.ScreenFields
import kapi.core.auto.TransactionTime
import kapi.core.auto.WalletOcrPolicy
import kapi.ledger.data.AutoDraftEntity

/** Derived from the receipt; no schema migration or rewriting of old evidence. */
internal object ReceiptFieldReview {
    /** Only offer a comparison on a previously matched receipt. Never write a newer OCR result automatically. */
    fun merchantDifference(original:kapi.ledger.data.TxnEntity, evidence:ReceiptEvidence.Assessment):String? {
        if(original.deleted || original.toAccountId!=null || original.refundOfId!=null ||
            original.currencyConversionJson!=null || original.direction!="EXPENSE" ||
            !evidence.detail || evidence.completion || !evidence.canPrompt ||
            evidence.parsed?.best?.amountMinor!=original.amountMinor || evidence.parsed?.direction?.name!=original.direction) return null
        val merchant=evidence.fact(ReceiptEvidence.Field.MERCHANT)
        if(merchant.label=="个人交易")return null
        val name=merchant.value ?: return null
        // A platform title and its restaurant usually have no characters in
        // common. Suggest a correction only for a matching product suffix on
        // the exact WeChat payment. This branch never edits the stored row.
        val platform=kapi.core.auto.MerchantName.platform(original.merchant)
        val store=platform!=null && evidence.packageName==kapi.core.auto.WechatPaymentResult.PACKAGE &&
            evidence.strictDetailProof && evidence.identity?.provider?.startsWith("WECHAT_TXN:")==true &&
            evidence.reviewFields.all { it==ReceiptEvidence.Field.MERCHANT } &&
            evidence.merchantProof?.grade in setOf(kapi.core.auto.MerchantConsensus.Grade.SINGLE,kapi.core.auto.MerchantConsensus.Grade.CORROBORATED) &&
            MerchantName.matchesPlatformProduct(evidence.text,platform,name)
        val timestamp=evidence.time ?: return null
        if(timestamp.requiresReview || timestamp.source!="PAYMENT" || timestamp.precision!="SECOND" ||
            timestamp.selectedAt/1000!=original.occurredAt/1000)return null
        val key=evidence.identity?.provider
        val saved=kapi.ledger.data.LedgerDedupe.identity(original.externalKey,original.note)
        if(saved!=key)return null
        // Only when both IDs are absent can an already matched receipt rely on
        // the old product note and corroborated current storefront for review.
        if(original.source in setOf("A11Y","OCR","LOCAL_FALLBACK") &&
            (key!=null || (original.externalKey.isNullOrBlank() && kapi.core.auto.PaymentId.extract(evidence.text)==null)) &&
            kapi.core.auto.MerchantConsensus.corroboratedStoreUpdate(original.merchant,original.note,evidence))return name
        if(original.source in setOf("A11Y","OCR","LOCAL_FALLBACK","LLM") &&
            (key!=null || original.externalKey.isNullOrBlank() && kapi.core.auto.PaymentId.extract(evidence.text)==null) &&
            kapi.core.auto.MerchantConsensus.damagedCompanyUpdate(original.merchant,evidence,original.note))return name
        if(key==null)return null
        if(!store && (evidence.verdict!=ReceiptEvidence.Verdict.READY ||
            merchant.confidence!=ReceiptEvidence.Confidence.VERIFIED ||
            !kapi.core.auto.MerchantConsensus.possibleStoreTypo(original.merchant,name)))return null
        return name
    }

    data class ManualReview(
        val assessment: ReceiptEvidence.Assessment?,
        val creationTime: TransactionTime.Evidence?,
        val requiresTimeConfirmation: Boolean,
    ) {
        val reviewFields = assessment?.reviewFields.orEmpty().let {
            if (creationTime == null) it else it - ReceiptEvidence.Field.PAYMENT_TIME
        }
        val message get() = assessment?.copy(reviewFields = reviewFields)?.reviewMessage
    }

    private val creationLabel = Regex("""^(?:交易)?创建时间(?:[ :：]+(.+))?$""")
    private val fullDateTime = Regex("""^\d{4}[-/.年]\s*\d{1,2}[-/.月]\s*\d{1,2}日?[ T]+\d{1,2}[:：]\d{2}(?:[:：]\d{2})?$""")

    fun forManualConfirmation(draft: AutoDraftEntity): ManualReview = DraftReview(draft).manualConfirmation

    fun forManualConfirmation(review: DraftReview): ManualReview {
        val draft = review.draft
        val receipt = review.assessment
        val creationTime = receipt?.let { completeAlipayCreationTime(draft, it) }
        val raw = draft.rawText.orEmpty()
        val hasUnconfirmedCreationTime = draft.originPackage == AlipayPaymentResult.PACKAGE &&
            (receipt?.time ?: TransactionTime.resolve(raw, draft.createdAt, draft.direction)).source == "CREATION"
        val needsTime = creationTime == null && (hasUnconfirmedCreationTime ||
            ReceiptEvidence.Field.PAYMENT_TIME in receipt?.reviewFields.orEmpty() ||
            TransactionTime.historyNeedsReview(raw, draft.direction, draft.createdAt))
        return ManualReview(receipt, creationTime, needsTime)
    }

    // Only explicitly labeled manual confirmation may accept the creation clock.
    // Automatic posting and batch confirmation still use assessment() unchanged.
    private fun completeAlipayCreationTime(
        draft: AutoDraftEntity,
        receipt: ReceiptEvidence.Assessment,
    ): TransactionTime.Evidence? {
        val time = receipt.time ?: return null
        if (draft.originPackage != AlipayPaymentResult.PACKAGE || draft.direction != "EXPENSE" ||
            !receipt.detail || receipt.completion ||
            ReceiptEvidence.Field.PAYMENT_TIME !in receipt.reviewFields ||
            receipt.fact(ReceiptEvidence.Field.PAID_AMOUNT).confidence != ReceiptEvidence.Confidence.VERIFIED ||
            time.source != "CREATION" || time.requiresReview ||
            time.selectedAt != draft.occurredAt || time.selectedAt !in 946684800000L..draft.createdAt
        ) return null

        val rows = ScreenFields.collapse(receipt.text.lines())
        val index = rows.indices.singleOrNull { creationLabel.matches(rows[it]) } ?: return null
        val inline = creationLabel.matchEntire(rows[index])?.groupValues?.get(1).orEmpty()
        val values = if (inline.isNotBlank()) listOf(inline)
            else listOfNotNull(rows.getOrNull(index - 1), rows.getOrNull(index + 1))
        val value = values.singleOrNull(fullDateTime::matches) ?: return null
        val visible = TransactionTime.resolve("创建时间\n$value", draft.createdAt, draft.direction)
        return time.takeIf { visible.source == "CREATION" && !visible.requiresReview && visible.selectedAt == time.selectedAt }
    }

    fun assessment(draft:AutoDraftEntity):ReceiptEvidence.Assessment? = DraftReview(draft).assessment

    fun assessment(review: DraftReview):ReceiptEvidence.Assessment? {
        val draft = review.draft
        if (draft.originPackage in kapi.core.auto.BankReceipt.packages) {
            val raw=draft.rawText.orEmpty()
            val r=kapi.core.auto.BankReceipt.read(draft.originPackage,raw) ?: return null
            val missing=buildSet {
                if(draft.accountId.isNullOrBlank())add(ReceiptEvidence.Field.ACCOUNT)
                if(draft.merchant.isNullOrBlank())add(ReceiptEvidence.Field.MERCHANT)
            }
            return ReceiptEvidence.Assessment(draft.originPackage,raw,
                if(missing.isEmpty()) ReceiptEvidence.Verdict.READY else ReceiptEvidence.Verdict.REVIEW,
                if(missing.isEmpty()) ReceiptEvidence.Reason.COMPLETE else ReceiptEvidence.Reason.FIELDS_NEED_REVIEW,
                emptyMap(),null,TransactionTime.resolve(raw,draft.createdAt,r.direction),
                kapi.core.auto.BankReceipt.storedIdentity(raw)?.let {ReceiptEvidence.Identity(it,r.direction)},
                detail=true,completion=false,reviewFields=missing)
        }
        if(draft.originPackage !in WalletOcrPolicy.packages)return null
        val e=review.evidence
        if(!e.canPrompt)return null
        val selections=draft.sources.split(',').map(String::trim)
        // Later, clearer reads cannot silently confirm a disputed merchant. The cached
        // text may predate the dispute or be truncated, so also consult the draft tag.
        val proof = if (CaptureEntryPolicy.needsIndividualReview(draft))
            review.manualProof else null
        // Full merchant evidence is only used by one-at-a-time review. Keep
        // needsIndividualReview true for both automatic and batch entry.
        val checkAccount = CaptureEntryPolicy.accountNeedsSelection(draft,e,proof)
        if (proof != null) return e.copy(merchantProof=proof,
            reviewFields=if (checkAccount) setOf(ReceiptEvidence.Field.ACCOUNT) else emptySet(),
            verdict=if(checkAccount) ReceiptEvidence.Verdict.REVIEW else ReceiptEvidence.Verdict.READY)
        val needsMerchantCheck=CaptureEntryPolicy.merchantDisputed(draft) ||
            (ReceiptEvidence.Field.MERCHANT in e.reviewFields && e.merchantProof?.retry==true)
        val fields=if(needsMerchantCheck)e.reviewFields+ReceiptEvidence.Field.MERCHANT else e.reviewFields
        val required=if(checkAccount) fields+ReceiptEvidence.Field.ACCOUNT else fields
        val pending=required.filterNot {field->
            (field==ReceiptEvidence.Field.CURRENCY && draft.currencyConversionJson!=null) ||
                (field==ReceiptEvidence.Field.MERCHANT && !draft.merchant.isNullOrBlank() &&
                    !MerchantName.isInterfaceLabel(draft.merchant) &&
                    (CaptureEntryPolicy.merchantChosen(draft) || (!needsMerchantCheck && e.fact(field).confidence != ReceiptEvidence.Confidence.CONFLICT))) ||
                (field==ReceiptEvidence.Field.DIRECTION && CaptureEntryPolicy.standard(draft.direction) &&
                    CaptureEntryPolicy.CHOSEN_BY_USER in selections) ||
                (field==ReceiptEvidence.Field.PAID_AMOUNT && draft.amountMinor>0 &&
                    draft.rawText.orEmpty().startsWith(ReceiptEvidence.AMOUNT_REVIEW_TAG) && "MANUAL_AMOUNT" in selections)
        }.toSet()
        return e.copy(reviewFields=pending,verdict=if(pending.isEmpty())ReceiptEvidence.Verdict.READY else ReceiptEvidence.Verdict.REVIEW)
    }
    fun needsMerchant(draft:AutoDraftEntity)=ReceiptEvidence.Field.MERCHANT in assessment(draft)?.reviewFields.orEmpty()
    fun message(draft:AutoDraftEntity)=assessment(draft)?.reviewMessage
    fun needsReview(draft:AutoDraftEntity):Boolean {
        val evidence=assessment(draft)
        return evidence?.requiresReview==true || (draft.originPackage==AlipayPaymentResult.PACKAGE &&
            TransactionTime.resolve(draft.rawText.orEmpty(),draft.createdAt,draft.direction).source=="CREATION")
    }
}
