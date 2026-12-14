package kapi.core.auto

/** Original prices and conversion rates describe a receipt, not additional payments.
 * Keep source text/IDs intact; only the amount-candidate view masks these fields.
 */
object ReceiptCurrency {
    private const val number = """(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,8})?"""
    private const val foreign = """(?:US\$|HK\$|AU\$|A\$|CA\$|C\$|SG\$|S\$|NT\$|TW\$|MOP\$|MO\$|JP[¥￥]|USD|HKD|EUR|GBP|JPY|KRW|AUD|CAD|SGD|THB|TWD|MOP|美元|美金|港币|港元|欧元|英镑|日元|韩元|澳元|加元|新加坡元|泰铢|新台币|澳门元|港幣|歐元|英鎊|澳門元|台币|臺幣|新元|新币|円|YEN|₩|￦|฿|\$|€|£)"""
    private const val currency = """(?:人民币|CNY|RMB|[¥￥]|US\$|HK\$|AU\$|A\$|CA\$|C\$|SG\$|S\$|NT\$|TW\$|MOP\$|MO\$|JP[¥￥]|USD|HKD|EUR|GBP|JPY|KRW|AUD|CAD|SGD|THB|TWD|MOP|美元|美金|港币|港元|欧元|英镑|日元|韩元|澳元|加元|新加坡元|泰铢|新台币|澳门元|港幣|歐元|英鎊|澳門元|台币|臺幣|新元|新币|円|YEN|₩|￦|฿|\$|€|£)"""
    private const val atom = "(?:$number\\s*$currency|$currency\\s*$number)"
    private val value = Regex("^(?:$atom|[（(]\\s*$atom\\s*[）)]|$atom\\s*[（(]\\s*$atom\\s*[）)])$",RegexOption.IGNORE_CASE)
    private val rate = Regex("^$atom\\s*[=＝]\\s*$atom$",RegexOption.IGNORE_CASE)
    private val label = Regex("^(原价|标价|原币金额|商品原价|汇率)\\s*[:：]?\\s*(.*)$")
    private val foreignAmount = Regex("(?:[+\\-−]?\\s*$number\\s*$foreign|$foreign\\s*[+\\-−]?\\s*$number)",RegexOption.IGNORE_CASE)
    private val currencyField = Regex("(?:币种\\s*[:：]?\\s*$foreign|^$foreign$)",setOf(RegexOption.IGNORE_CASE,RegexOption.MULTILINE))
    private val rmbAmount = Regex("(?:$number\\s*(?:人民币|CNY|RMB)|(?:人民币|CNY|RMB|[¥￥])\\s*$number)",RegexOption.IGNORE_CASE)
    private val cnyRate = Regex("^$number\\s*$foreign\\s*[=＝]\\s*$number\\s*(?:人民币|CNY|RMB)$",RegexOption.IGNORE_CASE)
    private val signedAmount = Regex("^[+\\-−]\\s*(?:[¥￥]\\s*)?$number(?:\\s*元)?$")

    fun referenceRows(lines:List<String>):Set<Int> {
        val out=mutableSetOf<Int>()
        val orientation=ScreenFields.orientation(lines)
        for(i in lines.indices) {
            val match=label.matchEntire(lines[i].trim()) ?: continue
            val exchange=match.groupValues[1]=="汇率"
            val rest=match.groupValues[2]
            val accepts:(String)->Boolean=if(exchange)({rate.matches(it.trim())}) else ({value.matches(it.trim())})
            if(rest.isNotBlank()) {
                if(accepts(rest))out+=i
                continue
            }
            // Field direction comes from the labelled timestamp. If unknown, only
            // one side may qualify; never swallow a second currency amount on the other side.
            val directions=when(orientation) {
                ScreenFields.Orientation.VALUE_AFTER_LABEL->listOf(1)
                ScreenFields.Orientation.VALUE_BEFORE_LABEL->listOf(-1)
                null->listOf(1,-1)
            }
            val groups=directions.map {step->
                (1..if(exchange)1 else 2).map {i+it*step}
                    .takeWhile {it in lines.indices && accepts(lines[it])}
            }.filter {it.isNotEmpty()}
            if(groups.size==1)out+=groups.single()
        }
        return out
    }

    fun maskReferences(text:String):String {
        val lines=text.lines();val refs=referenceRows(lines)
        // Preserve offsets for direction and merchant selection in LocalTextParser.
        return lines.mapIndexed {i,line->if(i in refs)" ".repeat(line.length) else line}.joinToString("\n")
    }

    /** Automatic capture currently targets CNY accounts. A bare USD amount must
     * never be relabelled as CNY; conversion uses the displayed settled amount only.
     */
    fun unsupportedSettlement(text:String):Boolean {
        val lines=text.lines().map(String::trim);val refs=referenceRows(lines)
        val paid=lines.filterIndexed {i,_->i !in refs}.joinToString("\n")
        if(foreignAmount.containsMatchIn(paid) || currencyField.containsMatchIn(paid))return true
        if(!foreignAmount.containsMatchIn(text))return false
        if(rmbAmount.containsMatchIn(paid) || refs.any {
            val fieldValue=label.matchEntire(lines[it])?.groupValues?.get(2) ?: lines[it]
            rmbAmount.containsMatchIn(fieldValue) && !rate.matches(fieldValue)
        })return false
        // WeChat cross-border receipts show a signed CNY debit without a symbol,
        // plus a labelled foreign original price and an explicit conversion to CNY.
        // A conversion rate alone, a catalogue, or an unsigned price is insufficient.
        val cnyConversion=refs.any {i->cnyRate.matches(lines[i]) || label.matchEntire(lines[i])?.groupValues?.get(2)?.let(cnyRate::matches)==true}
        val time=TransactionTime.resolve(text,0,"EXPENSE")
        val status=ScreenFields.valueNear(lines,"当前状态",ScreenFields.orientation(lines))
        val settled=lines.any(PaymentGate::isSettledStatusLine) || status?.let(PaymentGate::isSettledStatusLine)==true
        val labelledId=PaymentId.authoritative(text)
        val walletId=labelledId?.kind in setOf(PaymentId.Kind.WECHAT_TXN,PaymentId.Kind.ALIPAY_TXN,PaymentId.Kind.PDD_TXN)
        val actualTime=time.paidAt!=null && !time.requiresReview
        val method=ScreenFields.valueNear(lines,"支付方式",ScreenFields.orientation(lines))
            ?: ScreenFields.valueNear(lines,"付款方式",ScreenFields.orientation(lines))
        // A missing/cropped page heading is not a missing receipt. Its replacement
        // requires independent provider ID, actual payment time and account fields.
        val preamble=lines
        val misleadingPreamble=preamble.any {line->
            listOf("商品介绍","商品详情","图文详情","立即购买","加入购物车","确认订单","确认付款").any(line::startsWith) ||
                (listOf("交易详情","账单详情").any(line::contains) && line !in setOf("交易详情","账单详情"))
        }
        // OCR may mark the date unreadable. Keep the settled amount reviewable
        // only with an independent merchant order and acquirer in addition to the
        // wallet ID, funding method, signed debit and original price.
        val degradedDate=time.malformed && lines.any {it.matches(Regex("^支付时间[ :：]+日期未读清$"))} &&
            refs.any {i->lines[i].startsWith("标价") || lines[i].startsWith("原币金额")} &&
            lines.count {it.startsWith("支付时间")}==1 && lines.any {it.startsWith("-") && signedAmount.matches(it)} &&
            labelledId?.kind in setOf(PaymentId.Kind.WECHAT_TXN,PaymentId.Kind.ALIPAY_TXN) &&
            !ScreenFields.valueNear(lines,"收单机构",ScreenFields.orientation(lines)).isNullOrBlank() &&
            PaymentId.ofKind(text,PaymentId.Kind.MERCHANT_ORDER)?.let {it.value!=labelledId?.value}==true
        val identifiedDetail=walletId && (actualTime || degradedDate) && !method.isNullOrBlank() && !misleadingPreamble &&
            !PaymentPageIdentity.isKnownNonDetail(text) &&
            listOf("按住说话","聊天记录","发送给朋友","选择聊天","选择联系人","输入支付密码","输入短信验证码").none(text::contains)
        return !(cnyConversion && lines.count(signedAmount::matches)==1 &&
            (lines.any {it in setOf("交易详情","账单详情")} || identifiedDetail) && settled &&
            listOf("当前状态","支付时间","支付方式").all(text::contains) &&
            ((time.paidAt!=null && !time.requiresReview) || PaymentId.authoritative(text)!=null))
    }
}
