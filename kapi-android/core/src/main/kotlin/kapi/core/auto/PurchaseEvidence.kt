package kapi.core.auto

/**
 * Classification projection only. Never change the receipt, payee shown to the user,
 * account matching or transaction identity. A route must be a whole field or an
 * explicitly delimited prefix, never a substring of a shop or an item.
 */
internal object PurchaseEvidence {
    private val route = Regex("""(?:微信支付|微信|财付通|支付宝支付|支付宝|云闪付|银联在线|银联)(?:快捷支付|快捷|支付|消费|扫码付款)?""")
    private val boundary = Regex("""\s*(?:[·|｜]|[-－*:：]+)\s*""")
    private val neutral = Regex("""(?:(?:普通|日常|商户|商品|订单|二维码|线上|线下|网上|网络|快捷|特约|POS|网联|银联|银行卡|第三方|扫码|协议|小额|无卡|跨行)?(?:消费|支付|付款|扣款|代扣)|支付成功|交易成功|交易完成|支出|收入|支付交易|消费交易|消费支出|消费扣款|快捷支付消费)""", RegexOption.IGNORE_CASE)
    private val tracking = Regex("""(?:快递单号|运单号|订单号|交易单号|商户单号)\s*[:：#]?\s*[a-zA-Z]{0,4}\d{6,32}""")
    private val rejectedIncome = Regex("""(?:工资|薪资|奖金|报销|代发|转账|汇款)(?:已)?(?:退回|冲正|退汇|撤回|撤销|失败)|工资卡|薪资卡|基金会|收益率""")
    private val transfer = Regex("""转账|(?:跨行|行内|他行|本行|银行|网银)?(?:转入|转出|汇入|汇出|汇款)""")
    private val fee = Regex("""(?:跨行|行内|网银|手机银行|银行)?(?:转账|汇款|提现|跨行转账)?(?:手续费|服务费)""")
    private val earnings = Regex("""工资|薪资|薪水|月薪|发薪|奖金|年终奖|报销|理赔|劳务费|稿费|结息|利息收入|存款利息|基金分红|现金分红""")
    private val productLabels = setOf("商品说明","商品","缴费说明","商品名称","交易商品","消费内容","扣款说明")
    private val productField = Regex("""^(?:${productLabels.joinToString("|")})[ ：:]+(.+)$""")
    private val metadata = Regex("""^(?:交易渠道|交易性质经用户核对|原分类|手续费|计入预算|计入收支|分摊明细|所属账本|支付渠道|付款渠道|交易类型|交易类别|受理网络|卡号|付款卡号|银行卡号|交易卡号|付款银行|扣款账户|付款账户|支付账户|付款方式|支付方式|优惠信息|支付奖励|优惠券|交易流水号|订单号)(?:[ ：:].*)?$""")

    private fun irrelevant(s:String) = route.matches(s) || neutral.matches(s) || tracking.matches(s)

    fun payee(value:String?):String {
        var name=value?.trim().orEmpty()
        repeat(2) {
            val separator=boundary.find(name) ?: return@repeat
            if (route.matches(name.substring(0,separator.range.first)))
                name=name.substring(separator.range.last+1).trim()
        }
        return if (irrelevant(name)) "" else name
    }

    fun purpose(value:String?):String? {
        if (value.isNullOrBlank()) return null
        val v=value.trim()
        if (irrelevant(v) || (metadata.matches(v) && v != "手续费")) return null
        // Preserve punctuation inside an item. Only peel off isolated payment labels.
        if (!boundary.containsMatchIn(v)) return v
        val parts=boundary.split(v)
        val first=parts.indexOfFirst { it.isNotBlank() && !irrelevant(it) }
        if (first<0) return null
        val last=parts.indexOfLast { it.isNotBlank() && !irrelevant(it) }
        if (first==0 && last==parts.lastIndex) return v
        val separators=boundary.findAll(v).toList()
        val start=if(first==0) 0 else separators[first-1].range.last+1
        val end=if(last==parts.lastIndex) v.length else separators[last].range.first
        return v.substring(start,end)
    }

    fun incomeTitle(value:String) = if(rejectedIncome.containsMatchIn(value)) "" else value

    fun bank(memo:String?, direction:String):String? {
        if(memo.isNullOrBlank()) return null
        val value=purpose(memo) ?: return null
        if(direction=="INCOME") {
            if("退款" in value || "退货" in value) return "退款到账"
            if(incomeTitle(value).isEmpty()) return "对方账户"
            // Keep the actual purpose: e.g. 工资代发·年终奖 is a bonus.
            if ("结息" in value || "利息收入" in value) return "利息"
            if(earnings.containsMatchIn(value)) return "商品说明 $value"
        }
        // A separate fee debit is not the principal. Never classify the latter by a
        // fee amount mentioned in its detail. The bank reader can prefix 转账 itself.
        val charge=value.removePrefix("转账 · ")
        if(direction=="EXPENSE" && fee.matches(charge) && charge!="服务费") return "商品说明 $charge"
        if(transfer.containsMatchIn(value)) return "对方账户"
        return "商品说明 $value"
    }

    fun product(text:String):String? {
        if (UnionPayReceipt.APP_TITLE in text) return purpose(UnionPayReceipt.read(text)?.product)
        val first=purpose(NoteComposer.productText(text))
        if ('\n' !in text) return first ?: productField.matchEntire(text)?.groupValues?.get(1)?.let(::purpose)
        // Multiple explicit purchase rows must be evaluated together. Ignore duplicate
        // accessibility/OCR lines. Never promote the adjacent funding bank to an item.
        val lines=ScreenFields.collapse(text.lines())
        val step=when(ScreenFields.orientation(lines)) {
            ScreenFields.Orientation.VALUE_AFTER_LABEL -> 1
            ScreenFields.Orientation.VALUE_BEFORE_LABEL -> -1
            null -> null
        }
        val rows=lines.mapIndexedNotNull { i,line ->
            if (step!=null && line in productLabels)
                lines.getOrNull(i+step)?.takeIf {v -> v !in productLabels && ScreenFields.isUsableValue(v) &&
                    ScreenFields.FIELD_LABELS.none {v.startsWith("$it ") || v.startsWith("$it：") || v.startsWith("$it:")}
                }?.let(::purpose)
            else productField.matchEntire(line)?.groupValues?.get(1)?.let(::purpose)
        }.distinct().toList()
        if(rows.size>1) return rows.joinToString("；")
        return first ?: rows.singleOrNull()
    }
}
