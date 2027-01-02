package kapi.core.auto

import kapi.core.llm.Direction
import kapi.core.llm.Money
import kapi.core.llm.ScreenshotBillParser
import java.text.Normalizer

/** Recover a reversed accessibility subtree, never reconstruct a transaction
 * from arbitrary sorted cells. Keep all business fields (including conflicts).
 * The visible heading and the two independent amount readings must agree. */
object AlipayNativeRows {
    private val titles=setOf("账单详情","交易详情")
    private val methods=setOf("付款方式","支付方式")
    private val debit=Regex("""(?:支出|-)\s*[¥￥]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?元?""")
    private val otherAmount=Regex("""(?:支出|收入|[+−-])?\s*[¥￥]?[\d,]+(?:\.\d+)?元?""")
    private val credit=Regex("""(?:收入|\+)\s*[¥￥]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?元?""")
    private val personalPayee=Regex("""\*{1,6}([\p{IsHan}]{1,3})[(（]个人[)）]""")
    private val person=Regex("""[\p{IsHan}]{2,6}""")
    private val maskedAccount=Regex("""([\p{IsHan}]{2,6})\s+1\d{2}\*{4,6}\d{2,4}""")
    private val timestamp=Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")
    private val unrelated=listOf("非本人","本人账户","我自己","他人账单","代付","代收","已撤销","待确认收款","待领取","等待对方")
    private val incompatible=listOf("转账","红包","退款","对方账户","收款方式","加载中",
        "商户名称","商家名称","收款商户","店铺名称","门店名称","消费门店","优惠","立减","返现","补贴")
    private fun navigation(row:String)=row=="返回" || row=="关闭" ||
        (row.length==1 && row[0] in '\uE000'..'\uF8FF')

    /** An incoming transfer can skip a screenshot ONLY for a manual review.
     * The time is a creation timestamp and the counterparty is not a shop. */
    fun verifiedIncomingTransfer(text:String,geometry:String,now:Long):Boolean {
        if (text.length !in 60..4096 || geometry.length !in 60..4096 ||
            "对方账户" !in text || "收款方式" !in text || "转账备注" !in text ||
            unrelated.any(text::contains)) return false
        val lines=text.lines().map(String::trim).filter(String::isNotBlank)
        val title=lines.singleOrNull { it in titles } ?: return false
        val rows=lines.filterNot { it==title || navigation(it) }.asReversed()
        if (rows.size<15 || !person.matches(rows[0]) || !credit.matches(rows[1]) ||
            rows[2]!="交易成功" || rows[3]!="创建时间" || !timestamp.matches(rows[4]) ||
            rows[5]!="收款方式" || rows[6]!="账户余额" ||
            rows[7]!="转账备注" || !ScreenFields.isUsableValue(rows[8]) || rows[9]!="对方账户" ||
            maskedAccount.matchEntire(rows[10])?.groupValues?.get(1)!=rows[0] ||
            rows[11]!="更多" || rows[12]!="账单管理" || rows.count { it=="账单分类" }!=1 ||
            rows.getOrNull(rows.indexOf("账单分类")+1)!="转账红包" ||
            MerchantName.isInterfaceLabel(rows.first()) || OwnAccount.isOwnWallet(rows.first()) ||
            OwnAccount.judge(lines)!=OwnAccount.Verdict.NotSelfTransfer ||
            rows.count(PaymentGate::isSettledStatusLine)!=1 ||
            rows.indices.any { it!=1 && (PaymentGate.hasAmount(rows[it]) || otherAmount.matches(rows[it])) }) return false
        val created=TransactionTime.timestamp(rows[4]) ?: return false
        val amount=Money.parse(rows[1])?.minor?.takeIf { it>0 } ?: return false
        val ordered=(listOf(title)+rows).joinToString("\n")
        if (!visibleBody(ordered,geometry) || "转账红包" !in geometry ||
            ScreenshotBillParser.displayHeading(geometry,amount)!=rows.first()) return false
        val pkg=AlipayPaymentResult.PACKAGE
        val native=ReceiptEvidence.evaluate(pkg,text,now)
        if (native.verdict!=ReceiptEvidence.Verdict.REVIEW || !native.detail || native.completion ||
            native.parsed?.direction!=Direction.INCOME || native.parsed.best?.amountMinor!=amount ||
            native.parsed.merchant!=null || native.identity!=null ||
            native.time?.source!="CREATION" || native.time.createdAt!=created ||
            native.time.requiresReview || native.time.precision!="SECOND" || native.time.paidAt!=null ||
            native.reviewFields!=setOf(ReceiptEvidence.Field.PAYMENT_TIME) ||
            native.fact(ReceiptEvidence.Field.ACCOUNT).value!="账户余额") return false
        val forward=ReceiptEvidence.evaluate(pkg,ordered,now)
        return forward.verdict==native.verdict && forward.detail && !forward.completion &&
            forward.parsed?.direction==Direction.INCOME && forward.parsed.best?.amountMinor==amount &&
            forward.time==native.time && forward.fields==native.fields && forward.reviewFields==native.reviewFields
    }

    // XRiver exposes the child nodes last-to-first on some devices. Accept
    // the reversal only if the entire bill body is independently visible,
    // with the same heading, status, signed amount, time and funding method.
    private fun deliveryBill(text:String,geometry:String,now:Long):String? {
        val rows=text.lines().map(String::trim).filterNot { it.isBlank() || navigation(it) }
        if (rows.firstOrNull()!="账单详情" || rows.size !in 9..120 ||
            !AlipayEscrow.deliveryStatus(rows[rows.lastIndex-2]) ||
            rows[rows.lastIndex-3] !in setOf("支付时间","付款时间")) return null
        val ordered=listOf("账单详情")+rows.drop(1).asReversed()
        val pkg=AlipayPaymentResult.PACKAGE
        val body=ordered.joinToString("\n")
        if (!AlipayEscrow.paid(pkg,ordered) || !visibleBody(body,geometry)) return null
        val e=ReceiptEvidence.evaluate(pkg,body,now)
        val amount=e.parsed?.best?.amountMinor ?: return null
        return body.takeIf { e.canPrompt && e.detail && !e.completion && e.parsed.direction==Direction.EXPENSE &&
            e.time?.source=="PAYMENT" && !e.time.requiresReview && e.time.precision=="SECOND" &&
            e.parsed.merchant==ordered[1] && ScreenshotBillParser.displayHeading(geometry,amount)==ordered[1] }
    }

    fun verified(text:String,geometry:String,now:Long):String? {
        if (text.length !in 32..4096 || geometry.length !in 1..8192 || "商户全称" in text) return null
        if ("收货" in text) deliveryBill(text,geometry,now)?.let { return it }
        val breakdown="订单金额" in text || "商品金额" in text || "原价" in text
        if (!breakdown && ("收款方全称" !in text || "交易成功" !in text)) return null
        val lines=text.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
        val title=lines.singleOrNull { it in titles } ?: return null
        val data=lines.filterNot { it==title || navigation(it) }
        if (data.size<8 || data[data.size-3] !in setOf("交易成功","支付成功","付款成功") ||
            data.count { it in methods } != 1 || data.count { it=="支付时间" || it=="付款时间" } != 1) return null
        // A stale subtree behind a partially loaded layer must not be promoted.
        val visible=geometry.lines().map(String::trim)
        if (data[data.size-3] !in visible || methods.none { it in geometry } ||
            ("支付时间" !in geometry && "付款时间" !in geometry)) return null
        if (!breakdown) return singleDebit(text,title,data.asReversed(),visible,now)
        val proof=ReceiptAmountBreakdown.read(text) ?: return null
        if(proof.adjustmentsMinor.isEmpty() || proof.utilityHeading!=null || proof.rechargeMerchant!=null) return null
        val heading=ScreenshotBillParser.displayHeading(geometry,proof.paidMinor) ?: return null
        if (data.last()!=heading) return null
        val ordered=(listOf(title)+data.asReversed()).joinToString("\n")
        if (WalletReceiptRecognition.status(AlipayPaymentResult.PACKAGE,ordered.lines()).blocked) return null
        val check=ReceiptAmountBreakdown.read(ordered) ?: return null
        if (proof.paidMinor!=check.paidMinor || proof.originalMinor!=check.originalMinor ||
            proof.adjustmentsMinor.sorted()!=check.adjustmentsMinor.sorted()) return null
        val pkg=AlipayPaymentResult.PACKAGE
        if (ScreenshotBillParser.confirmedDisplayHeading(ordered,geometry,pkg,now)!=heading) return null
        val result="商户全称：$heading\n$ordered"
        val e=ReceiptEvidence.evaluate(pkg,result,now)
        return result.takeIf { e.verdict==ReceiptEvidence.Verdict.READY && e.detail &&
            e.parsed?.merchant==heading && e.parsed.best?.amountMinor==proof.paidMinor &&
            e.time?.source=="PAYMENT" && e.time.precision=="SECOND" }
    }

    // A signed debit in a reversed tree places the store AFTER the amount. Merely
    // prepending a store label there can manufacture a conflict with the legal
    // payee. Require the visible receipt and the complete traversal to agree.
    private fun singleDebit(text:String,title:String,rows:List<String>,visible:List<String>,now:Long):String? {
        if (rows.size<10 || rows[2]!="交易成功" || !debit.matches(rows[1]) ||
            rows[3] !in setOf("支付时间","付款时间") || rows[5] !in methods ||
            rows.count(PaymentGate::isSettledStatusLine)!=1 || incompatible.any(text::contains) || unrelated.any(text::contains) ||
            rows.indices.any { it!=1 && (PaymentGate.hasAmount(rows[it]) || otherAmount.matches(rows[it])) }) return null
        val payee=rows.indices.singleOrNull { rows[it]=="收款方全称" } ?: return null
        val company=Normalizer.normalize(rows.getOrNull(payee+1) ?: return null,Normalizer.Form.NFKC)
        val heading=rows.first()
        if (payee<7 || rows.indexOf("账单管理")<=payee+1 ||
            !MerchantName.isFundingValue(rows[6].removeSuffix("查看扣款顺序").trim())) return null
        if ("收钱码收款" in text || "个人" in text) {
            // A personal code's display name is not a store category. Only
            // use the wallet name if its visible suffix agrees with the payee.
            val suffix=personalPayee.matchEntire(company)?.groupValues?.get(1) ?: return null
            if (payee!=9 || rows[7]!="商品说明" || rows[8]!="收钱码收款" ||
                !person.matches(heading) || !heading.endsWith(suffix) || !CategoryRules.personalCode(text) ||
                rows.count { it=="商品说明" }!=1 || rows.count { it=="账单分类" }!=1 ||
                !ScreenFields.isUsableValue(rows.getOrNull(rows.indexOf("账单分类")+1) ?: return null)) return null
        } else if (!MerchantConsensus.specific(heading) || !MerchantConsensus.specific(company) ||
            !(company.endsWith("公司") || company.endsWith("个体工商户"))) return null
        val ordered=(listOf(title)+rows).joinToString("\n")
        if (!visibleBody(ordered,visible.joinToString("\n"))) return null
        val pkg=AlipayPaymentResult.PACKAGE
        val before=ReceiptEvidence.evaluate(pkg,text,now)
        if (before.verdict!=ReceiptEvidence.Verdict.READY || !before.detail || before.completion ||
            before.parsed?.direction!=Direction.EXPENSE || before.parsed.merchant !in setOf(heading,company) ||
            before.time?.source!="PAYMENT" || before.time.precision!="SECOND" || before.time.requiresReview ||
            before.fact(ReceiptEvidence.Field.ACCOUNT).confidence!=ReceiptEvidence.Confidence.VERIFIED ||
            ScreenshotBillParser.confirmedDisplayHeading(ordered,visible.joinToString("\n"),pkg,now)!=heading) return null
        val result="商户全称：$heading\n$ordered"
        val after=ReceiptEvidence.evaluate(pkg,result,now)
        return result.takeIf { after.verdict==ReceiptEvidence.Verdict.READY && after.detail && !after.completion &&
            after.parsed?.direction==Direction.EXPENSE && after.parsed.merchant==heading &&
            after.parsed.best?.amountMinor==before.parsed.best?.amountMinor && after.time==before.time &&
            after.identity==before.identity && after.fields-ReceiptEvidence.Field.MERCHANT==before.fields-ReceiptEvidence.Field.MERCHANT }
    }

    // A QR display name need not share a suffix with the masked legal name.
    // Only after the screenshot has passed the normal wallet gates: reconcile
    // its original title with BOTH the visual heading and the reversed tree.
    // Never splice an amount, an ID or a date from another payment.
    internal fun verifiedCodeReceipt(tree:String, receipt:String, checks:WalletOcrPolicy.FrameChecks):String? {
        if(checks.pkg!=AlipayPaymentResult.PACKAGE || tree.length !in 60..4096 ||
            !CategoryRules.personalCode(receipt) || MerchantConsensus.OCR_REVIEW in receipt ||
            !tree.startsWith("商户全称") || incompatible.any(tree::contains) || unrelated.any(tree::contains))return null
        val image=checks.evidence(receipt)
        val native=checks.evidence(tree)
        if(!native.canPrompt || !native.detail || native.reviewFields.any {it!=ReceiptEvidence.Field.MERCHANT} ||
            !image.detail || image.verdict!=ReceiptEvidence.Verdict.READY || image.completion || native.completion ||
            image.identity!=null || native.identity!=null || image.parsed?.direction!=Direction.EXPENSE ||
            native.parsed?.direction!=Direction.EXPENSE || image.time?.source!="PAYMENT" ||
            image.time.precision!="SECOND" || image.time.requiresReview || image.time.selectedAt!=native.time?.selectedAt ||
            native.time.source!="PAYMENT" || native.time.precision!="SECOND" || native.time.requiresReview)return null
        val nodes=tree.lines().map(String::trim).filter(String::isNotBlank)
        val header=nodes.first().removePrefix("商户全称").trimStart(':','：',' ')
        val rows=nodes.drop(1).filterNot {navigation(it) || it in titles}.asReversed()
        if(nodes.count {it in titles}!=1 || nodes.count {it.startsWith("商户全称")}!=1 ||
            rows.size<15 || rows[0]!=header || !debit.matches(rows[1]) || rows[2]!="交易成功" ||
            rows[3] !in setOf("付款时间","支付时间") || !timestamp.matches(rows[4]) ||
            rows[5] !in methods || rows[7]!="商品说明" || rows[8]!="收钱码收款" ||
            rows.count(PaymentGate::isSettledStatusLine)!=1 ||
            rows.indices.any {it!=1 && (PaymentGate.hasAmount(rows[it]) || otherAmount.matches(rows[it]))})return null
        val payee=rows.indices.singleOrNull {rows[it]=="收款方全称"} ?: return null
        if(payee!=9 && !(payee==11 && rows[9]=="支付奖励" && rows[10].matches(Regex("(?:立即领取|已领取)[0-9]{1,5}积分"))))return null
        val mask=Normalizer.normalize(rows.getOrNull(payee+1) ?: return null,Normalizer.Form.NFKC)
        val tail=rows.drop(payee+2)
        if(!personalPayee.matches(mask) || tail.take(2)!=listOf("更多","账单管理") ||
            tail.any {token->unsafeTail.any(token::contains)} || rows.count {it=="账单分类"}!=1)return null
        val categoryIndex=tail.indices.singleOrNull {tail[it]=="账单分类"} ?: return null
        val category=tail.getOrNull(categoryIndex+1) ?: return null
        if(!category.matches(Regex("[一-鿿]{2,8}")))return null
        val name=image.fact(ReceiptEvidence.Field.MERCHANT).value ?: return null
        fun agrees(a:String,b:String)=a==b || kapi.core.llm.OcrNameConsensus.similarName(a,b)
        if(!agrees(header,name) || !header.matches(Regex("[一-鿿a-zA-Z·]{2,30}")) ||
            MerchantName.isInterfaceLabel(header) || MerchantName.isMetadataRow(header) ||
            MerchantName.isFundingValue(header) || PaymentGate.hasStrongVerb(header))return null
        val lines=image.text.lines()
        fun cell(key:String)=lines.singleOrNull {it.startsWith(key+" ")}?.drop(key.length)?.trim()
            ?.trimStart('|','丨')?.trimEnd('>','›','〉',' ')
        if(cell("收款方全称")!=mask || cell("商品说明") !in setOf("收钱码收款","收线码收款") ||
            !agrees(category,cell("账单分类") ?: return null) ||
            lines.count {it=="交易成功"}!=1 || lines.getOrNull(lines.indexOf("交易成功")-2)!=name)return null
        val method=image.fact(ReceiptEvidence.Field.ACCOUNT).value?.trimEnd('>','›','〉',' ') ?: return null
        if(rows[6]!=method && !(rows[6]=="余额宝" && method.matches(Regex("余[额领颖颜颧]宝"))))return null
        if(!MerchantName.isFundingValue(rows[6]) || image.fact(ReceiptEvidence.Field.CURRENCY).value!="CNY" ||
            image.fact(ReceiptEvidence.Field.ORIGINAL_AMOUNT).value!=null ||
            image.fact(ReceiptEvidence.Field.PAID_AMOUNT).value!=native.fact(ReceiptEvidence.Field.PAID_AMOUNT).value ||
            image.fact(ReceiptEvidence.Field.STATUS).value!=native.fact(ReceiptEvidence.Field.STATUS).value)return null
        val result=(listOf("账单详情","商户全称："+header)+rows).joinToString("\n")
        val after=checks.evidence(result)
        return result.takeIf {after.verdict==ReceiptEvidence.Verdict.READY && after.detail && !after.completion &&
            after.identity==null && after.parsed?.merchant==header && after.parsed.direction==Direction.EXPENSE &&
            after.time?.selectedAt==image.time.selectedAt && after.time.source=="PAYMENT" &&
            after.fields-ReceiptEvidence.Field.MERCHANT==native.fields-ReceiptEvidence.Field.MERCHANT &&
            ReceiptEvidence.conflict(after,image)==null}
    }

    // A real receipt ends above the management toolbar. Its buttons may be
    // clipped or reordered in a grid. Never drop this tail from the gate, and
    // never tolerate an extra financial field there, even on the visible side.
    private val unsafeTail=listOf("详情","时间","金额","支付","交易","付款","收款方式","收款方全称",
        "商品","订单号","单号","状态","转账备注","对方账户","商户","退款","失败","取消","处理中",
        "加载中","账单列表","筛选","聊天记录","发送给朋友","验证","未成功","待收","待付","撤销","收入","支出",
        "收款账户","付款人","收款人","收款码","账单记录","本人")
    private val toolbar=setOf("查看往来记录","往来流水证明","AA收款","申请电子回单","对此订单有疑问",
        "转账给TA","联系收款方","联系商家","开关")
    private fun visibleBody(ordered:String,geometry:String):Boolean {
        fun tokens(s:String)=s.split(' ','\n').filterNot { it.isBlank() || navigation(it) }
        val shown=tokens(ScreenshotBillParser.normalize(geometry))
        val expected=tokens(ScreenshotBillParser.normalize(ordered))
        val end=expected.indices.singleOrNull { expected[it]=="账单管理" } ?: return false
        if (shown.indices.singleOrNull { shown[it]=="账单管理" }!=end ||
            expected.take(end)!=shown.take(end)) return false
        val a=expected.drop(end+1).filterNot { it in toolbar }
        val b=shown.drop(end+1).filterNot { it in toolbar }
        return a==b && a.count { it=="账单分类" }<=1 &&
            a.none { t -> unsafeTail.any(t::contains) || PaymentGate.hasAmount(t) || otherAmount.matches(t) }
    }
}
