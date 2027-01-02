package kapi.core.auto

import kapi.core.llm.Direction
import kapi.core.llm.LocalTextParser
import kapi.core.llm.Money
import kapi.core.llm.ReceiptOcrScript
import kapi.core.llm.ScreenshotBillParser

/** One field-level decision for native text, local OCR, routing and the review UI.
 * Values are private evidence. Only enum names/counts belong in diagnostics. */
object ReceiptEvidence {
    const val VERSION="receipt-evidence-20261222-r9"
    const val STATUS_REVIEW_TAG = "支付状态文字待核对"
    const val AMOUNT_REVIEW_TAG = "证据金额待核对\n"
    enum class Field { PAID_AMOUNT, ORIGINAL_AMOUNT, CURRENCY, STATUS, MERCHANT, PAYMENT_TIME, PAYMENT_ID, ACCOUNT, DIRECTION }
    enum class Confidence { VERIFIED, REFERENCE, MISSING, UNVERIFIED, CONFLICT }
    enum class Verdict { READY, REVIEW, WAIT, REJECT }
    enum class Reason { COMPLETE, FIELDS_NEED_REVIEW, LOADING, EMPTY, NOT_WALLET, WRONG_PAGE,
        AUTHENTICATION, NOT_SETTLED, STATUS_UNVERIFIED, MULTIPLE_PAYMENTS, AMOUNT_UNVERIFIED,
        SETTLEMENT_CONFLICT, IDENTITY_CONFLICT, AMOUNT_CONFLICT, DIRECTION_CONFLICT, CURRENCY_CONFLICT }
    data class Fact(val value:String?,val confidence:Confidence,val label:String?=null)
    // Keep existing durable stamp bytes; changing this format would orphan old captures.
    data class Identity(val provider:String,val direction:String) {val key get()=provider+if(direction=="INCOME")"/INCOME" else ""}
    fun identity(text:String,direction:String)=PaymentId.importIdentity(text)?.let {Identity(it,direction)}
    fun captureIdentity(text:String,direction:String)=PaymentId.authoritative(text)?.key?.let {Identity(it,direction)}
    data class Assessment(val packageName:String?,val text:String,val verdict:Verdict,val reason:Reason,
        val fields:Map<Field,Fact>,val parsed:LocalTextParser.LocalParseResult?,
        val time:TransactionTime.Evidence?,val identity:Identity?,val detail:Boolean,val completion:Boolean,
        val reviewFields:Set<Field>,val strictDetailProof:Boolean=false,val merchantProof:MerchantConsensus.Proof?=null) {
        val canPrompt get()=verdict in setOf(Verdict.READY,Verdict.REVIEW)
        val requiresReview get()=verdict==Verdict.REVIEW
        val gate:PaymentGate.Verdict get()=if(canPrompt)PaymentGate.Verdict.LooksLikePayment else PaymentGate.Verdict.NotPayment("账单证据：${reason.name}")
        val reviewMessage:String? get()=reviewFields.takeIf {it.isNotEmpty()}?.joinToString("、") {when(it) {
            Field.MERCHANT->"商户名称";Field.PAYMENT_TIME->"交易时间";Field.CURRENCY->"币种与人民币金额"
            Field.ACCOUNT->"收付款账户";Field.STATUS->if(AlipayRefundReceipt.REVIEW in text)"退款到账情况和时间" else if("部分退款" in text)"部分退款，按原支出核对，退款到账另记" else "交易状态";Field.PAID_AMOUNT->"实付金额"
            Field.PAYMENT_ID->"交易凭证";Field.ORIGINAL_AMOUNT->"原币金额";Field.DIRECTION->"收支方向"
        }}?.let {"请核对：$it"}
        fun fact(field:Field)=fields[field] ?: Fact(null,Confidence.MISSING)
    }
    fun normalize(raw:String)=ScreenFields.collapse(ScreenshotBillParser.normalize(ReceiptOcrScript.normalize(raw)).lines()).joinToString("\n")
    private val walletPackages=setOf(WechatPaymentResult.PACKAGE,AlipayPaymentResult.PACKAGE,UnionPayReceipt.PACKAGE)
    private val negative=setOf("支付失败","付款失败","交易失败","待付款","等待付款","未支付","未付款","支付处理中","付款处理中","交易关闭","已关闭","已取消","取消支付","退款处理中","待收款")
    private val statusLabels=listOf("当前状态","交易状态","退款状态")
    private val methods=listOf("付款方式","支付方式","收款方式","退款方式")
    private val adjacentLabels=ScreenFields.FIELD_LABELS+listOf("退款方式","交易号","微信支付交易单号","支付宝交易号","交易状态","付款时间")
    // When OCR loses a payment-method value the neighbouring row can
    // contain a label AND its value. Neither acquirer nor ID is an account.
    private fun usableMethod(value:String)=ScreenFields.isUsableValue(value) &&
        adjacentLabels.none { key -> value==key || value.startsWith(key) && value[key.length] in " :：" }

    private val signed=Regex("^[+\\-−]\\s*(?:[¥￥]\\s*)?(\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?)\\s*元?$")
    fun evaluate(pkg:String?,raw:String,now:Long=0):Assessment {
        val body=MerchantConsensus.withoutReview(raw)
        val disputed=body!=raw
        val normalized=normalize(AlipayRefundReceipt.canonical(pkg,body) ?: body)
        val collection=AlipayCollectionReceipt.read(pkg,normalized)
        val text=collection?.text ?: normalized
        val lines=ScreenFields.collapse(text.lines())
        val order=ScreenFields.orientation(lines)
        val fields=linkedMapOf<Field,Fact>();val reviews=linkedSetOf<Field>()
        var merchantProof:MerchantConsensus.Proof?=null
        fun result(verdict:Verdict,reason:Reason,p:LocalTextParser.LocalParseResult?=null,t:TransactionTime.Evidence?=null,
            id:Identity?=null,detail:Boolean=false,completion:Boolean=false,proof:Boolean=false)=
            Assessment(pkg,MerchantConsensus.carryReview(text,disputed),verdict,reason,fields.toMap(),p,t,id,detail,completion,reviews.toSet(),proof,merchantProof)
        if(pkg !in walletPackages)return result(Verdict.REJECT,Reason.NOT_WALLET)
        if(text.isBlank())return result(Verdict.WAIT,Reason.EMPTY)
        PaymentGate.hardBoundaryProblem(raw)?.let {why->
            return result(Verdict.REJECT,if(why.startsWith("流水列表"))Reason.MULTIPLE_PAYMENTS else Reason.NOT_SETTLED)
        }
        if(!PaymentGate.hasAmount(text) && lines.any {it.contains("加载中")})return result(Verdict.WAIT,Reason.LOADING)
        if(text.length>8000)return result(Verdict.REJECT,Reason.WRONG_PAGE)
        if(PaymentGate.authenticationPending(text))return result(Verdict.REJECT,Reason.AUTHENTICATION)
        if(PaymentPageIdentity.isKnownNonDetail(text) || lines.any {it in setOf("聊天记录","账单列表","按住说话","选择联系人","选择聊天","发送给朋友")})
            return result(Verdict.REJECT,Reason.WRONG_PAGE)
        if(ReceiptSettlement.problem(text)!=null)return result(Verdict.REJECT,Reason.SETTLEMENT_CONFLICT)
        // A failed reconciliation must not fall through to a bare debit, even
        // when an incomplete frame currently shows no coupon amounts.
        if (pkg == AlipayPaymentResult.PACKAGE && ReceiptAmountBreakdown.hasOrderPanel(lines) &&
            ReceiptAmountBreakdown.read(text)?.rechargeMerchant == null)
            return result(Verdict.REJECT,Reason.SETTLEMENT_CONFLICT)
        val wallet=WalletReceiptRecognition.status(pkg,lines)
        if(wallet.blocked)return result(Verdict.REJECT,Reason.NOT_SETTLED)
        val partial=wallet.partialRefund && WalletReceiptRecognition.originalPayment(text)!=null
        if(wallet.partialRefund && !partial)return result(Verdict.REJECT,Reason.SETTLEMENT_CONFLICT)
        if(partial)reviews+=Field.STATUS
        val peer=if(pkg==WechatPaymentResult.PACKAGE)PeerPaymentReceipt.read(text) else null
        val refund=if(pkg==WechatPaymentResult.PACKAGE)WalletRefundReceipt.read(text) else null
        val completed=WalletPaymentCompletion.read(pkg,text)
        val statuses=if(pkg in WalletPaymentCompletion.packages)listOfNotNull(wallet.settled,if(wallet.refunded)"退款成功" else null)
            else statusLabels.flatMap {ScreenFields.valuesNear(lines,it,order)}+
            lines.filter {PaymentGate.isSettledStatusLine(it) || it in negative}
        val nonsettled=statuses.firstOrNull {it.trim() in negative}
        if(nonsettled!=null && peer==null && refund==null) {
            fields[Field.STATUS]=Fact(nonsettled,Confidence.VERIFIED)
            return result(Verdict.REJECT,Reason.NOT_SETTLED)
        }
        val bank=if(pkg==UnionPayReceipt.PACKAGE)UnionPayReceipt.read(text) else null
        if(pkg==UnionPayReceipt.PACKAGE && bank==null && UnionPayReceipt.hasTitle(text))
            return result(Verdict.REJECT,Reason.SETTLEMENT_CONFLICT)
        val settled=partial || AlipayEscrow.paid(pkg,lines) || bank!=null || peer!=null || refund!=null || completed!=null || statuses.any(PaymentGate::isSettledStatusLine)
        fields[Field.STATUS]=Fact(statuses.firstOrNull(PaymentGate::isSettledStatusLine) ?: if(settled)"SETTLED" else statuses.firstOrNull(),
            if(STATUS_REVIEW_TAG in lines)Confidence.UNVERIFIED else if(settled)Confidence.VERIFIED else if(statuses.isEmpty())Confidence.MISSING else Confidence.UNVERIFIED)
        val foreign=ForeignReceipt.review(text,now)
        val candidate=refund?.text ?: completed?.canonicalText ?: peer?.text ?: text
        val shape=PaymentShape.inspect(candidate.lines().map {PaymentShape.Node(it)})
        val initial=if(foreign!=null)foreign.preview().let {LocalTextParser.LocalParseResult(listOf(it.amountMinor),it.direction,it.merchant,it.occurredAt,it.confidence)}
            else LocalTextParser.parse((shape as? PaymentShape.Verdict.OneTransaction)?.text ?: candidate,now)
        val provider=PaymentId.importIdentity(text)
        val detail=PaymentPageIdentity.isDetail(text) || peer!=null || refund!=null || bank!=null ||
            (provider!=null && statusLabels.any(text::contains) && methods.any(text::contains))
        val amount=initial?.best?.amountMinor
        val resolveMerchant=pkg in WalletPaymentCompletion.packages && settled && foreign==null &&
            peer==null && refund==null && completed==null && initial?.direction==Direction.EXPENSE &&
            !(pkg==WechatPaymentResult.PACKAGE && lines.any(WechatQrCounterparty::isLabel) &&
                WechatQrCounterparty.hasPeerHeading(text)) &&
            lines.none { row->listOf("对方账户","转账备注","红包说明","转账单号","还款到").any { row.startsWith(it) } }
        val resolved=if(resolveMerchant && amount!=null)
            WalletReceiptRecognition.merchant(pkg,lines,null,amount) else null
        val choice=WalletMerchantEvidence.choose(pkg,lines,order,settled,detail,initial,completed,peer,refund)
        // Preserve verified storefronts from reversed Alipay nodes and OCR. Do not
        // promote an arbitrary parser fallback or a peer nickname to a store.
        val primary=when {
            bank!=null -> WalletMerchantEvidence.Choice(bank.merchant,Confidence.VERIFIED,"收款方")
            choice.label=="个人交易" -> choice
            resolved?.conflict==true -> WalletMerchantEvidence.Choice(null,Confidence.CONFLICT)
            resolved?.name!=null -> WalletMerchantEvidence.Choice(resolved.name,Confidence.VERIFIED,"账单商户")
            else -> choice
        }
        val merchantEvidence=if(collection!=null) {
            if(initial?.direction!=Direction.INCOME || collection.amount!=amount || initial.amountConflict ||
                wallet.refunded || partial || foreign!=null || completed!=null)
                return result(Verdict.REJECT,Reason.AMOUNT_UNVERIFIED)
            reviews+=Field.MERCHANT
            merchantProof=MerchantConsensus.Proof(MerchantConsensus.Grade.WEAK,"付款人姓名已脱敏，请核对",true)
            WalletMerchantEvidence.Choice(collection.payer,Confidence.UNVERIFIED,"收钱码付款人")
        } else if(resolveMerchant && detail && amount!=null && primary.label!="个人交易" &&
            !wallet.refunded && !partial) {
            val (selected,proof)=MerchantConsensus.assess(lines,text,amount,primary,
                provider!=null && (primary.name!=null || pkg==WechatPaymentResult.PACKAGE && lines.any {it=="交易详情"}))
            if(disputed) {
                reviews+=Field.MERCHANT
                val suggestion=selected.name?.takeIf {selected.confidence==Confidence.VERIFIED &&
                    it==ScreenshotBillParser.displayHeading(text,amount)}?.let {MerchantConsensus.reviewSuggestion(lines,it)}
                val why=if(suggestion==null)"商户文字识别结果不一致" else "商品与收款方提示的候选商户，请核对"
                merchantProof=MerchantConsensus.Proof(MerchantConsensus.Grade.WEAK,why,true)
                if(selected.confidence==Confidence.VERIFIED)selected.copy(name=suggestion ?: selected.name,confidence=Confidence.UNVERIFIED)
                else selected
            } else {
                merchantProof=proof
                if(proof.retry && selected.name!=null && selected.confidence==Confidence.UNVERIFIED)
                    reviews+=Field.MERCHANT
                selected
            }
        } else primary
        // Keep only a structured outgoing transfer label for display and
        // matching. It is not evidence of a shop or of a spending category.
        val party = if (merchantEvidence.label=="个人交易" && refund==null &&
            initial?.direction==Direction.EXPENSE) {
            peer?.merchant ?: initial.merchant?.takeIf { completed?.kind==WalletPaymentCompletion.Kind.TRANSFER }
        } else null
        val p=initial?.copy(merchant=merchantEvidence.name ?: party)
        if(wallet.refunded && p?.direction==Direction.EXPENSE)return result(Verdict.REJECT,Reason.NOT_SETTLED)
        val direction=p?.direction ?: Direction.UNKNOWN
        val time=TransactionTime.resolve(candidate,now,direction.name)
        val identity=provider?.let {Identity(it,direction.name)}
        fields[Field.PAYMENT_ID]=Fact(provider,if(provider!=null)Confidence.VERIFIED else Confidence.MISSING)
        val merchant=merchantEvidence.name
        fields[Field.MERCHANT]=merchantEvidence.fact()
        fields[Field.PAYMENT_TIME]=Fact(time.selectedAt.takeIf {time.source in setOf("PAYMENT","REFUND") && !time.requiresReview}?.toString(),
            if(time.source in setOf("PAYMENT","REFUND") && !time.requiresReview)Confidence.VERIFIED else Confidence.UNVERIFIED,time.source)
        val method=bank?.card ?: methods.firstNotNullOfOrNull {label->ScreenFields.valueNear(lines,label,order,::usableMethod)}
        fields[Field.ACCOUNT]=Fact(method,if(method!=null)Confidence.VERIFIED else Confidence.MISSING)
        if(foreign!=null && settled) {
            fields[Field.PAID_AMOUNT]=Fact(null,Confidence.UNVERIFIED)
            fields[Field.ORIGINAL_AMOUNT]=Fact(foreign.amount,Confidence.VERIFIED)
            fields[Field.CURRENCY]=Fact(foreign.currency,if(foreign.currency!=null)Confidence.VERIFIED else Confidence.UNVERIFIED)
            reviews+=Field.CURRENCY
            if(merchant==null && merchantEvidence.label!="个人交易")reviews+=Field.MERCHANT
            if(detail && fields[Field.PAYMENT_TIME]?.confidence!=Confidence.VERIFIED)reviews+=Field.PAYMENT_TIME
            return result(Verdict.REVIEW,Reason.FIELDS_NEED_REVIEW,p,time,identity,detail,completed!=null)
        }
        val headers=ReceiptCurrency.maskReferences(PaymentShape.withoutAdjustmentRows(candidate)).lines()
            .map(String::trim).mapNotNull {signed.matchEntire(it)?.groupValues?.get(1)?.let {n->Money.parse(n)?.minor}}
        val unique=p!=null && (p.amountsMinor.size==1 || (headers.size==1 && headers.single()==amount))
        fields[Field.PAID_AMOUNT]=Fact(amount?.toString(),if(unique && amount!=null && amount>0)Confidence.VERIFIED else Confidence.CONFLICT)
        fields[Field.CURRENCY]=Fact(if(!ReceiptCurrency.unsupportedSettlement(text))"CNY" else null,
            if(!ReceiptCurrency.unsupportedSettlement(text))Confidence.VERIFIED else Confidence.UNVERIFIED)
        if(amount!=null && amount>0)ForeignReceipt.fromSettlement(text,amount,time.selectedAt)?.let {fx->
            fields[Field.ORIGINAL_AMOUNT]=Fact(fx.currency+" "+fx.originalAmount,Confidence.REFERENCE,"原价")}
        if(shape is PaymentShape.Verdict.ManyTransactions)return result(Verdict.REJECT,if(PaymentGate.hasAmount(text))Reason.MULTIPLE_PAYMENTS else Reason.AMOUNT_UNVERIFIED,p,time,identity,detail,completed!=null)
        if(p!=null && amount!=null && amount>0 && (p.amountConflict || direction==Direction.UNKNOWN)) {
            val actualProof = settled && detail && shape is PaymentShape.Verdict.OneTransaction &&
                PaymentId.authoritative(text)!=null && (method!=null || fields[Field.PAYMENT_TIME]?.confidence==Confidence.VERIFIED) &&
                PaymentGate.screenVerdict(candidate,pkg)==PaymentGate.Verdict.LooksLikePayment
            if(actualProof && (p.amountConflict || unique)) {
                fields[Field.DIRECTION]=Fact(null,Confidence.UNVERIFIED)
                reviews+=Field.DIRECTION
                if(p.amountConflict) {
                    fields[Field.PAID_AMOUNT]=Fact(null,Confidence.CONFLICT)
                    reviews+=Field.PAID_AMOUNT
                }
                return result(Verdict.REVIEW,if(p.amountConflict)Reason.AMOUNT_CONFLICT else Reason.DIRECTION_CONFLICT,p,time,identity,detail,completed!=null)
            }
        }
        if(!unique || amount==null || amount<=0 || direction==Direction.UNKNOWN)return result(Verdict.REJECT,Reason.AMOUNT_UNVERIFIED,p,time,identity,detail,completed!=null)
        if(!settled)return result(if(lines.any {it.contains("加载中")})Verdict.WAIT else Verdict.REJECT,
            if(lines.any {it.contains("加载中")})Reason.LOADING else Reason.STATUS_UNVERIFIED,p,time,identity,detail,completed!=null)
        // A transaction ID, one debit/credit, explicit paid status and a real account
        // can support review even when its merchant/date cell is still missing.
        // No price, short success caption, created-time-only order or unknown status qualifies.
        val proof=detail && provider!=null && (merchant!=null || fields[Field.PAYMENT_TIME]?.confidence==Confidence.VERIFIED) && (method!=null ||
            (fields[Field.PAYMENT_TIME]?.confidence==Confidence.VERIFIED &&
                listOf("当前状态","交易状态","支付时间","付款时间","转账时间","收款时间","交易单号","交易号","转账单号").count(text::contains)>=3)) &&
            PaymentGate.verdict(candidate)==PaymentGate.Verdict.LooksLikePayment
        val gate=PaymentGate.screenVerdict(candidate,pkg)
        if(gate!=PaymentGate.Verdict.LooksLikePayment && !proof)return result(Verdict.REJECT,Reason.WRONG_PAGE,p,time,identity,detail,completed!=null)
        if(merchant==null && merchantEvidence.label!="个人交易")reviews+=Field.MERCHANT
        if(detail && fields[Field.PAYMENT_TIME]?.confidence!=Confidence.VERIFIED)reviews+=Field.PAYMENT_TIME
        if(AlipayRefundReceipt.REVIEW in text || STATUS_REVIEW_TAG in lines)reviews+=Field.STATUS
        return result(if(reviews.isEmpty())Verdict.READY else Verdict.REVIEW,
            if(reviews.isEmpty())Reason.COMPLETE else Reason.FIELDS_NEED_REVIEW,p,time,identity,detail,completed!=null,proof)
    }

    /** Only compare two observations whose same foreground window was checked by the caller. */
    fun conflict(a:Assessment,b:Assessment):Reason? {
        if(a.reason in setOf(Reason.AUTHENTICATION,Reason.NOT_SETTLED,Reason.SETTLEMENT_CONFLICT))return a.reason
        if(b.reason in setOf(Reason.AUTHENTICATION,Reason.NOT_SETTLED,Reason.SETTLEMENT_CONFLICT))return b.reason
        if(!a.canPrompt || !b.canPrompt)return null
        if(a.identity!=null && b.identity!=null && a.identity.provider!=b.identity.provider)return Reason.IDENTITY_CONFLICT
        if(a.packageName==b.packageName && a.identity==null && b.identity==null) {
            val first=PeerTransferEvidence.digest(a.packageName,a.text)
            val second=PeerTransferEvidence.digest(b.packageName,b.text)
            if(first!=null && second!=null && first!=second)return Reason.IDENTITY_CONFLICT
        }
        if (a.packageName == AlipayPaymentResult.PACKAGE && b.packageName == a.packageName &&
            "充值号码" in a.text && "充值号码" in b.text) {
            val first = ReceiptAmountBreakdown.rechargeSection(a.text)
            val second = ReceiptAmountBreakdown.rechargeSection(b.text)
            if (first != null && second != null && first != second) return Reason.IDENTITY_CONFLICT
        }
        if(a.parsed?.direction!=null && b.parsed?.direction!=null && a.parsed.direction!=b.parsed.direction)return Reason.DIRECTION_CONFLICT
        if(a.fact(Field.PAID_AMOUNT).confidence==Confidence.VERIFIED && b.fact(Field.PAID_AMOUNT).confidence==Confidence.VERIFIED &&
            a.fact(Field.PAID_AMOUNT).value!=b.fact(Field.PAID_AMOUNT).value)return Reason.AMOUNT_CONFLICT
        val ac=a.fact(Field.CURRENCY);val bc=b.fact(Field.CURRENCY)
        if(ac.confidence==Confidence.VERIFIED && bc.confidence==Confidence.VERIFIED && ac.value!=bc.value)return Reason.CURRENCY_CONFLICT
        if(a.fact(Field.ORIGINAL_AMOUNT).confidence==Confidence.VERIFIED && b.fact(Field.ORIGINAL_AMOUNT).confidence==Confidence.VERIFIED &&
            a.fact(Field.ORIGINAL_AMOUNT).value!=b.fact(Field.ORIGINAL_AMOUNT).value)return Reason.AMOUNT_CONFLICT
        return null
    }
}
