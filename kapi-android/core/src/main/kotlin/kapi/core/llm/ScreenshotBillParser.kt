package kapi.core.llm

import java.text.Normalizer
import kapi.core.auto.ScreenFields
import kapi.core.auto.TransactionTime

/** Screenshot-only cleanup. Never replace ambiguous O/0 or invent missing decimal points. */
object ScreenshotBillParser {
    data class Line(val text:String,val left:Int,val top:Int,val right:Int,val bottom:Int)
    /** Padding helps OCR see glyphs, but adjacent rows/columns are not part of a cell. */
    fun cellText(lines:List<Line>,target:Line):String {
        if(target.right<=target.left || target.bottom<=target.top)return ""
        val slack=maxOf(2,(target.bottom-target.top)/4)
        return lines.filter {line->
            val center=(line.top+line.bottom)/2
            val overlap=minOf(line.right,target.right)-maxOf(line.left,target.left)
            center>=target.top-slack && center<=target.bottom+slack && overlap>0 &&
                overlap*2>=minOf(line.right-line.left,target.right-target.left)
        }.sortedBy {it.left}.joinToString(" ") {it.text}
    }
    private val labels=ScreenFields.FIELD_LABELS.filter{it.length>=3}.sortedByDescending{it.length}
    private val chromeLabels=labels+listOf("账单详情","交易详情","商品","原价","标价","汇率","支付时闻","当前狀态","付歆方式","付款歆方式","支付万式","商户金称","收款方金称")
    private val splitDate=Regex("^((?:(?:创建时间|交易创建时间|支付时间|付款时间|转账时间|收款时间|领取时间|退款时间|退款成功时间)[ :：]+)?)(\\d{4})([-/.年])\\s*(\\d(?:[ \\t]*\\d)?)([-/.月])\\s*(\\d(?:[ \\t]*\\d)?)(日?)([ \\t]+\\d{1,2}:\\d{2}(?::\\d{2})?)?$")

    private val numericSpacing=Regex("(?<=\\d)[ \\t]*([.:])[ \\t]*(?=\\d)")
    private val itemCount=Regex("^共\\d+件$")
    private val sentTransfer=Regex("^转账转给.{1,45}$")
    private val receivedTransfer=Regex("^转账来自.{1,45}$")
    private val packetPrefix=Regex("^微信红包(发给|来自).{1,45}$")
    private val waitingStatus=Regex("^当前状态[ :：]+等侍对方确认收[钱款]$")
    private val billTitle=Regex("^[く〈‹< ]*账单详[情惰婧清](?:\\s+全[部都]账单)?$")
    private val billTabs=Regex("^账单详情\\s+全部账单$")
    private val dateSpaces=Regex("[ \\t]")
    private val dateRow=Regex(".*\\d{4}[-/.年]\\s*\\d{1,2}[-/.月]\\s*\\d{1,2}日?$")
    private val clockRow=Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$")
    private val idStart=Regex("^\\d{12,69}$")
    private val idTail=Regex("^\\d{1,11}$")
    private val currencyGlyph=Regex("[¥￥]")
    private val splitDigits=Regex("^\\s+\\d")
    private val mobilityCompany=Regex("上海哈[\\p{IsHan}]普惠科技有限公司")
    private val damagedMobilityCompany=Regex("""上海哈[啰哩逻四]普惠料技有限公司""")
    private val mobilityOrder=Regex("""^[A-Za-z,， ]{0,3}哈[啰逻罗哩喽][》〉>› ]*订单完成$""")
    private val mobilityItem=Regex("""^\d{4}[-/.]\d{1,2}[-/.]\d{1,2}\s+\d{1,2}:\d{2}(?::\d{2})?\s+[|丨1 ]*助[力カ]车$""")
    // If the legal suffix itself is damaged, require a branded fulfilment row
    // and a dated ride next to its quantity, before recommendations start.
    private fun rideOrder(lines:List<String>):Int? {
        val i=lines.indices.singleOrNull { mobilityOrder.matches(lines[it]) } ?: return null
        val payee=lines.indices.singleOrNull { lines[it].startsWith("收款方全称") } ?: return null
        if(payee !in 4 until i || lines.take(payee).count {it=="交易成功"}!=1 ||
            lines.getOrNull(i-1) !in setOf("交易详情","交易洋情") ||
            lines.take(i).any { it.startsWith("为您推荐") || it.startsWith("账单管理") } ||
            !mobilityItem.matches(lines.getOrNull(i+1).orEmpty()) ||
            !itemCount.matches(lines.getOrNull(i+2).orEmpty()))return null
        return i+1
    }
    internal fun normalizeMobilityProduct(value:String):String {
        if ("助カ车" !in value) return value
        if (mobilityCompany.containsMatchIn(value)) return value.replace("助カ车", "助力车")
        val lines=value.lines()
        val i=rideOrder(lines) ?: return value
        val company=ScreenFields.valueNear(lines,"收款方全称",ScreenFields.orientation(lines))
        if (company?.matches(damagedMobilityCompany)!=true) return value
        return lines.toMutableList().apply { set(i, lines[i].replace("助カ车","助力车")) }.joinToString("\n")
    }
    private val headingAmount=Regex("^(?:支出|收入)?[+-]?[¥￥]?\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)\\s*元?$")
    private val nonHeading=Regex("[¥￥:：]|https?://|\\d{4}[-/年]")

    fun normalize(text:String):String {
        val lines=Normalizer.normalize(text,Normalizer.Form.NFKC)
            .replace('−','-').replace('﹣','-').replace('\u00a0',' ')
            .lines().map { raw ->
                var line=raw.trim().replace(numericSpacing,"$1")
                // Strip only known field chrome BEFORE repairing glyphs. A decorated
                // alias (e.g. |当前狀态) must not depend on a second normalization pass.
                val undecorated=line.trimStart('|','丨','<','く','〈','‹',' ')
                if(undecorated != line && (chromeLabels.any { undecorated==it || undecorated.startsWith("$it ") || undecorated.startsWith("$it：") || undecorated.startsWith("$it:") } ||
                    itemCount.matches(undecorated))) line=undecorated
                // Known label glyph confusions from real screenshots; amounts are never repaired.
                if(line=="付歆方式" || line.startsWith("付歆方式 ")) line=line.replaceFirst("付歆方式", "付款方式")
                if(line=="付款歆方式" || line.startsWith("付款歆方式 ")) line=line.replaceFirst("付款歆方式", "付款方式")
                if(line=="支付万式" || line.startsWith("支付万式 ")) line=line.replaceFirst("支付万式", "支付方式")
                if(line=="当前狀态" || line.startsWith("当前狀态 ")) line=line.replaceFirst("当前狀态","当前状态")
                if(line=="支付时闻" || line.startsWith("支付时闻 ")) line=line.replaceFirst("支付时闻","支付时间")
                if(line=="当前状态 已转入零线通") line="当前状态 已转入零钱通"
                if(line=="退款状态 已退歉") line="退款状态 已退款"
                // Observed WeChat receipt OCR: dropped heading separator and 待/侍.
                // Repair only the known heading/labelled status; never names, money or IDs.
                if(sentTransfer.matches(line)) line=line.replaceFirst("转账转给","转账-转给")
                if(receivedTransfer.matches(line)) line=line.replaceFirst("转账来自","转账-来自")
                if(packetPrefix.matches(line)) line=line.replaceFirst("微信红包","微信红包-")
                if(waitingStatus.matches(line))
                    line=line.replaceFirst("等侍对方","等待对方")
                if(line.startsWith("订单全额 ")) line=line.replaceFirst("订单全额", "订单金额")
                if(line.startsWith("商户金称 ")) line=line.replaceFirst("商户金称", "商户全称")
                if(line.startsWith("收款方金称 ")) line=line.replaceFirst("收款方金称", "收款方全称")
                if(billTitle.matches(line)) line="账单详情"
                if(line=="交易详信") line="交易详情"
                if(billTabs.matches(line)) line="账单详情"
                // WeChat renders its two tabs on one baseline; OCR includes the small green icon.
                if(kapi.core.auto.MerchantName.isDetailNavigationRow(line)) line="交易详情"
                // OCR can split a date digit (2026-1 0-01). Join only a whole date
                // or labelled timestamp, with a valid calendar date; never monetary digits.
                splitDate.matchEntire(line)?.let {m->
                    val g=m.groupValues;val month=g[4].replace(dateSpaces,"");val day=g[6].replace(dateSpaces,"")
                    if(runCatching {java.time.LocalDate.of(g[2].toInt(),month.toInt(),day.toInt())}.isSuccess)
                        line=g[1]+g[2]+g[3]+month+g[5]+day+g[7]+g[8]
                }
                val label=labels.firstOrNull{line.startsWith(it)}
                if(label!=null && line.length>label.length && line[label.length] !in " :：") line=label+" "+line.substring(label.length)
                if(line.startsWith("付款方式 ") || line.startsWith("支付方式 "))
                    line=line.replace("账戶系额", "账户余额")
                line
            }.filter{it.isNotBlank()}
        val out=mutableListOf<String>();var i=0
        while(i<lines.size) {
            if(dateRow.matches(lines[i]) && clockRow.matches(lines.getOrNull(i+1).orEmpty())) {
                out+=lines[i]+" "+lines[i+1];i+=2
            } else {out+=lines[i];i++}
        }
        // A labelled transaction number can wrap onto a short numeric continuation.
        // Preserve the whole identity, rather than deduplicating on the truncated prefix.
        val idLabels=listOf("付款单号","交易单号","转账单号","微信支付单号","支付宝交易号","商户单号")
        var j=1
        while(j<out.size) {
            val previous=out[j-1]
            val same=idLabels.firstOrNull { previous.startsWith("$it ") }
            val value=if(same!=null)previous.removePrefix(same).trim() else previous
            val labelled=same!=null || out.getOrNull(j-2) in idLabels
            if(labelled && idStart.matches(value) && idTail.matches(out[j]) && value.length+out[j].length<=80) {
                out[j-1]=previous+out.removeAt(j)
            } else j++
        }
        return kapi.core.auto.ReceiptAmountBreakdown.repairOrderHeader(out).joinToString("\n")
    }
    /** Align left/right fields by actual vertical overlap, not by the taller item's half-height. */
    fun rows(lines:List<Line>,fallback:String=""):String {
        if(lines.isEmpty())return normalize(fallback)
        val rows=mutableListOf<MutableList<Line>>()
        for(line in lines.filter{it.bottom>it.top && it.right>it.left}.sortedWith(compareBy<Line>{(it.top+it.bottom)/2}.thenBy{it.left})) {
            val row=rows.lastOrNull();val anchor=row?.firstOrNull()
            val overlap=if(anchor==null)0 else minOf(anchor.bottom,line.bottom)-maxOf(anchor.top,line.top)
            if(anchor!=null && overlap*2>=minOf(anchor.bottom-anchor.top,line.bottom-line.top) &&
                kotlin.math.abs((anchor.top+anchor.bottom)-(line.top+line.bottom))<=minOf(anchor.bottom-anchor.top,line.bottom-line.top))row+=line
            else rows+=mutableListOf(line)
        }
        return normalize(rows.joinToString("\n"){row->row.sortedBy{it.left}.joinToString(" "){it.text}})
    }
    private val validMoney=Regex("^[+-]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?(?![\\d.,A-Za-z])")
    private val primary=Regex("(?:实付|实收|付款金额|支付金额|交易金额|消费金额)")
    fun parse(text:String,now:Long=System.currentTimeMillis()):LocalTextParser.LocalParseResult? {
        val normalized=normalize(text)
        val cleaned=mutableListOf<String>()
        for(line in normalized.lines()) {
            var invalid=false
            for(m in currencyGlyph.findAll(line)) {
                val rest=line.substring(m.range.last+1).trimStart()
                val money=validMoney.find(rest)
                if(money==null || splitDigits.containsMatchIn(rest.substring(money.range.last+1)))invalid=true
            }
            if(invalid && (primary.containsMatchIn(line) || line.trimStart().startsWith("¥") || line.trimStart().startsWith("￥")))return null
            if(!invalid)cleaned+=line
        }
        val parsed=LocalTextParser.parse(cleaned.joinToString("\n"),now) ?: return null
        if(kapi.core.auto.WechatQrCounterparty.hasConflictingRecipients(normalized))return parsed.copy(merchant=null)
        // Detail pages show a store heading immediately above the isolated main amount.
        // Prefer that name to the legal company in lower metadata; do not infer brands from a similar name alone.
        val heading=verifiedHeading(cleaned.joinToString("\n"),parsed.amountsMinor.firstOrNull() ?: return parsed)
        val qrRecipient=kapi.core.auto.WechatQrCounterparty.read(normalized)
        return if(qrRecipient!=null)parsed.copy(merchant=qrRecipient)
            else if(heading!=null)parsed.copy(merchant=heading) else parsed
    }

    fun verifiedHeading(normalized:String,amountMinor:Long):String? {
        val title=displayHeading(normalized,amountMinor) ?: return null
        if(title !in setOf("哈逻出行","哈罗出行","哈喽出行","哈哩出行"))return title
        val cleaned=normalized.lines()
        // A known OCR confusion is corrected only with an independent legal counterparty AND product.
        // Never rename a similarly spelled business without both pieces of evidence.
        val company=ScreenFields.valueNear(cleaned,"收款方全称",ScreenFields.orientation(cleaned))
        return if(
            (company?.matches(mobilityCompany)==true ||
                company?.matches(damagedMobilityCompany)==true && rideOrder(cleaned)!=null) &&
            kapi.core.auto.NoteComposer.productText(normalized)?.contains("助力车")==true) "哈啰出行" else title
    }

    /** Visible heading immediately above the main amount; native speech may say 支出2000元. */
    fun displayHeading(text:String,amountMinor:Long):String? {
        val cleaned=normalize(text).lines()
        val indices=cleaned.indices.filter { i -> headingAmount.matchEntire(cleaned[i])?.groupValues?.get(1)?.let{Money.parse(it)?.minor}==amountMinor }
        if(indices.size!=1)return null
        if(kapi.core.auto.MerchantName.belongsToMetadata(cleaned,indices.single()-1))return null
        return cleaned.getOrNull(indices.single()-1)?.trimEnd('>','〉','›','»',' ','　')?.takeIf {
            it.length in 2..50 && it.any{c->c.isLetter()} &&
                !kapi.core.auto.MerchantName.isInterfaceLabel(it) &&
                !kapi.core.auto.MerchantName.isMetadataRow(it) && !kapi.core.auto.MerchantName.isFundingValue(it) &&
                ScreenFields.FIELD_LABELS.none{label->it.contains(label)} &&
                listOf("账单","支付成功","付款成功","交易成功","收款成功","转账成功","扣款成功","消费成功","退款成功","加载","失败","等待","取消","关闭","处理中","交易详情","支付详情","订单详情","完成","收入","支出","优惠","余额","当前状态","人民币","金额","收支").none{word->it.contains(word)} &&
                !nonHeading.containsMatchIn(it)
        }
    }
    /** Shared by native capture and device acceptance: a heading needs independent
     * paid-detail and payment-time evidence, not just a nearby merchant-like word. */
    fun confirmedDisplayHeading(native:String,geometry:String,pkg:String,now:Long):String? {
        if(kapi.core.auto.WechatQrCounterparty.hasConflictingRecipients(native))return null
        if(pkg==kapi.core.auto.UnionPayReceipt.PACKAGE)return kapi.core.auto.UnionPayReceipt.read(native)?.merchant
        if(!kapi.core.auto.PaymentPageIdentity.isDetail(native) ||
            kapi.core.auto.PaymentGate.screenVerdict(native,pkg)!=kapi.core.auto.PaymentGate.Verdict.LooksLikePayment)return null
        val parsed=LocalTextParser.parse(native,now) ?: return null
        val amount=parsed.best?.amountMinor ?: return null
        if(TransactionTime.resolve(native,now,parsed.direction.name).source!="PAYMENT")return null
        kapi.core.auto.WechatQrCounterparty.read(native)?.let {return it}
        return displayHeading(geometry,amount)
    }
    /** Missing business fields and competing amounts merit a clearer pass, even when amount is usable. */
    fun needsRefinement(parsed:LocalTextParser.LocalParseResult?,text:String):Boolean {
        val best=parsed?.best ?: return true
        if(!best.isUsable || best.merchant.isNullOrBlank() || best.direction==Direction.UNKNOWN || parsed.amountsMinor.size>1)return true
        val evidence=TransactionTime.resolve(text,best.occurredAt,best.direction.name)
        return evidence.requiresReview || evidence.source=="READ_TIME"
    }
    fun quality(parsed:LocalTextParser.LocalParseResult?,text:String):Int {
        val best=parsed?.best ?: return 0
        if(!best.isUsable)return 0
        var score=10
        if(parsed.amountsMinor.size==1)score+=2
        if(best.direction!=Direction.UNKNOWN)score+=2
        if(!best.merchant.isNullOrBlank())score+=2
        val evidence=TransactionTime.resolve(text,best.occurredAt,best.direction.name)
        if(!evidence.requiresReview && evidence.source!="READ_TIME")score+=3
        return score
    }
    /** Selected images may be ordinary receipts. Better text completeness alone
     * cannot replace previously readable money, currency, ID or a paid timestamp. */
    fun clearerRead(first:String,sharper:String):String {
        val a=normalize(first);val b=normalize(sharper)
        val low=parse(a,0);val high=parse(b,0) ?: return first
        val before=low?.best;val after=high.best ?: return first
        if(before?.isUsable==true && (before.amountMinor!=after.amountMinor ||
            (before.direction!=Direction.UNKNOWN && before.direction!=after.direction)))return first
        if(listOfNotNull(kapi.core.auto.PaymentId.importIdentity(a),kapi.core.auto.PaymentId.importIdentity(b)).distinct().size>1)return first
        if(kapi.core.auto.ReceiptCurrency.unsupportedSettlement(a)!=kapi.core.auto.ReceiptCurrency.unsupportedSettlement(b))return first
        val ta=TransactionTime.resolve(a,0);val tb=TransactionTime.resolve(b,0)
        if(ta.paidAt!=null && tb.paidAt!=null && !ta.requiresReview && !tb.requiresReview && ta.paidAt!=tb.paidAt)return first
        val pkg=kapi.core.auto.WechatPaymentResult.PACKAGE
        if(kapi.core.auto.ReceiptEvidence.conflict(kapi.core.auto.ReceiptEvidence.evaluate(pkg,a),
                kapi.core.auto.ReceiptEvidence.evaluate(pkg,b))!=null)return first
        return if(quality(high,b)>quality(low,a))sharper else first
    }
}
