package kapi.core.auto

import java.text.Normalizer

/** Single settled details from native nodes. No balance, account list or notification fallback. */
object BankReceipt {
    private val issuers = mapOf(
        "com.icbc" to "工商银行", "com.bankcomm.Bankcomm" to "交通银行",
        "com.chinamworld.bocmbci" to "中国银行", "cmb.pb" to "招商银行",
        "com.cmbchina.ccd.pluto.cmbActivity" to "招商银行", // 掌上生活
        "com.chinamworld.main" to "建设银行", "com.android.bankabc" to "农业银行",
        "com.cebbank.mobile" to "光大银行", "com.citic" to "中信银行",
        "com.cib.mobile" to "兴业银行", "com.pingan" to "平安银行",
    )
    val packages: Set<String> = issuers.keys
    data class Receipt(
        val packageName:String, val issuer:String, val paidMinor:Long, val paidAt:Long, val direction:String,
        val merchant:String?, val memo:String?, val tail:String?, val cardKind:String?, val serial:String?,
        val text:String,
    ) {
        // Unlike generic screen normalization, keep different long bank serials distinct.
        fun fingerprint():String {
            val key=storedIdentity(text) ?: text
            return "bank/"+java.util.UUID.nameUUIDFromBytes("$packageName/$direction/$key".toByteArray())
        }
    }
    private val titles = setOf("交易详情","交易明细","交易明细详情","明细详情","收支详情","活期明细","活期明细详情",
        "转账详情","账单详情","明细查询详情","信用卡交易详情","退款详情","交易记录详情","支付详情","消费详情","动账详情")
    private val blocked = Regex("验证码|密码|动态口令|人脸验证|加载中|筛选|查询条件|明细列表|交易列表|账单列表|本月支出|本月收入|收支汇总|合计|"+
        "预授权|待入账|未入账|待支付|未支付|待付款|待转账|待到账|未到账|未完成|待确认|待收款|待处理|确认转账|确认支付|立即支付|立即转账|"+
        "预约|受理中|待复核|申请已提交|申请成功|受理成功|未成功|不成功|待授权|待审核|等待付款|等待支付|进行中|处理中|交易中|转账中|支付中|退款中|申请中|审核|已受理|失败|撤销|冲正|退汇|已关闭|已取消|已失效|"+
        "还款|本人(?:账户|名下|转账|互转|卡|行内|跨行)|同名(?:账户|转账|划款)|自转账|行内互转|内部转账|账户互转|资金归集|划转|余额宝转入|零钱充值|提现|理财购买|定活互转|定期转存")
    private val foreign = Regex("""[$€£₩฿]|USD|HKD|JPY|EUR|GBP|AUD|CAD|KRW|TWD|SGD|THB|MOP|CHF|外币|外汇|美元|美金|港[元币]|日[元币]|欧元|英镑|韩[元币]|澳元|新台币|泰铢|原币|结汇|购汇""",RegexOption.IGNORE_CASE)
    private val amountLabels = listOf("交易金额","发生金额","发生额","转账金额","支付金额","收款金额","收入金额",
        "支出金额","消费金额","扣款金额","入账金额","到账金额","退款金额","消费支出","金额")
    private val timeLabels = listOf("交易时间","支付时间","转账时间","付款时间","发生时间","交易日期","交易日期时间","入账时间","记账时间","到账时间","退款时间","扣款时间","收款时间")
    private val peer = listOf("商户名称","商家名称","交易商户","商户全称","商户","对方户名","对方名称","对方账户名称","对方账号名称","交易对方","对方姓名")
    private val own = listOf("本方账号","本方账户","本方卡号","交易账户","交易卡号","交易账号","银行卡号","银行卡","卡号","账号","账户","信用卡号","储蓄卡号")
    private val pay = listOf("付款账号","付款账户","付款卡号","转出账户","扣款账户","支付方式","付款方式")
    private val receive = listOf("收款账号","收款账户","收款卡号","转入账户","到账账户","收款方式")
    private val payer = listOf("付款人姓名","付款人名称","付款人户名","付款人","付款户名")
    private val payee = listOf("收款人姓名","收款人名称","收款人户名","收款人","收款户名")
    private val purpose = listOf("摘要","交易摘要","交易类型","交易名称","业务类型","交易说明")
    private val serialLabels = listOf("交易流水号","交易流水","银行流水号","银行交易流水号","交易序号","流水号")
    private val statusLabels = listOf("交易状态","转账状态","支付状态","当前状态","交易结果","付款状态","退款状态","入账状态","状态")
    private val way = listOf("收支方向","收支类型","收支标志","交易方向","借贷标志","资金方向","收支")
    private val currency = listOf("交易币种","币种","结算币种","入账币种","记账币种")
    private val ids = mapOf("微信支付交易单号" to "WECHAT_TXN", "支付宝交易号" to "ALIPAY_TXN")
    private val accountAbbreviations = listOf("工行","交行","中行","招行","建行","农行","邮储","农商","浦发","广发","华夏","民生")
    private val labels = (amountLabels + timeLabels + peer + own + pay + receive + payer + payee + purpose +
        serialLabels + statusLabels + way + currency + ids.keys + listOf("对方账号","对方账户","对方卡号","对方开户行",
            "账户余额","可用余额","余额","交易后余额","手续费","银行应用","交易渠道")).sortedByDescending {it.length}
    private val amount = Regex("""^(?:人民币|CNY|RMB|¥)?([+-]?)(?:人民币|CNY|RMB|¥)?((?:\d{1,3}(?:,\d{3})+|\d{1,12})(?:\.\d{1,2})?)(?:元|人民币)?$""")
    private val date = Regex("""\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?""")
    private val clock = Regex("""\d{1,2}:\d{2}(?::\d{2})?""")
    private val serialValue = Regex("[0-9A-Za-z]{12,64}")
    private val success = Regex("^(?:交易|转账|支付|退款|入账|到账|扣款|收款|消费|汇款)?(?:成功|已完成|完成|已入账|已到账|到账|已支付|已收款|已记账)$")
    private val debit = Regex("支出|消费|转出|汇出|扣款|代扣|付款|支付成功|支付金额|取现|借方|^借$")
    private val credit = Regex("收入|转入|汇入|存入|收款|工资|薪资|结息|利息收入|退款|退货|贷方|^贷$")
    private val ownAction = Regex("余额宝转出|零钱通转[入出]|账户余额转[入出]|理财通[申赎]|购买理财通|证券转银行|银行转证券|银证转账|基金申购|基金赎回")
    private val sensitive = Regex("""(?:\d[\s-]*){7,}""")

    /** Preserve explicit purpose only. Names and settlement metadata are not purchase descriptions. */
    fun categoryEvidence(memo:String?,direction:String):String? = PurchaseEvidence.bank(memo,direction)

    /** A generic 交易号 is not a wallet order. Only use labelled provider numbers. */
    fun storedIdentity(text:String):String? {
        val lines=text.lines()
        val pkg=lines.singleOrNull { it.startsWith("银行应用 ") }?.substringAfter(' ') ?: return null
        if(pkg !in packages)return null
        val wallet=lines.mapNotNull { line ->
            val provider=ids[line.substringBefore(' ')] ?: return@mapNotNull null
            val value=line.substringAfter(' ',"").takeIf(serialValue::matches) ?: return@mapNotNull null
            "$provider:$value"
        }
        if(wallet.isNotEmpty())return wallet.singleOrNull()
        val serial=lines.singleOrNull { it.startsWith("银行流水号 ") }?.substringAfter(' ')?.takeIf(serialValue::matches) ?: return null
        return "BANK_TXN:"+issuers.getValue(pkg)+":"+serial
    }

    private fun label(line:String)=labels.firstOrNull { key ->
        line.startsWith(key) && (line.length==key.length || line[key.length] in " :=¥+-0123456789(" ||
            (key.length>=3 && key !in listOf("银行卡","对方账户","收款人","付款人")))
    }

    private val nonPurchaseName = Regex("退款|退货|转账|汇款|充值|理财|提现|还款|预授权|申购|赎回|未结清|未记账")

    // ICBC exposes the signed header twice (visible text and a spoken amount),
    // then the unsigned transaction and booking amounts. Never deduplicate
    // arbitrary equal numbers or take a balance as the purchase amount.
    private fun postedPurchase(lines: List<String>): String? {
        val fields = listOf("余额", "交易时间", "交易卡号", "业务摘要", "交易国家或地区简称",
            "交易场所", "交易金额", "记账金额", "记账币种", "交易卡余额", "对方账户", "对方户名", "对方账户行别")
        val start = lines.indexOf("明细详情")
        if (start < 0 || lines.take(start).any { it != "返回" }) return null
        var i = start + 1
        if (lines.getOrNull(i) == "保存到相册") i++
        fun money(value: String): Long? {
            val n = amount.matchEntire(value)?.groupValues?.get(2) ?: return null
            if (n.substringAfter('.', "").length != 2) return null
            return n.replace(",", "").replace(".", "").toLongOrNull()
        }
        val heading = lines.getOrNull(i++)?.takeIf { it.startsWith('-') } ?: return null
        val total = money(heading)?.takeIf { it > 0 } ?: return null
        if (lines.getOrNull(i) != fields.first()) {
            val spoken = lines.getOrNull(i++)?.removePrefix("负") ?: return null
            if ('+' in spoken || money(spoken) != total) return null
        }
        val data = mutableMapOf<String, String>()
        for (field in fields) {
            if (lines.getOrNull(i++) != field) return null
            val value = lines.getOrNull(i++) ?: return null
            if (value in fields) return null
            data[field] = value
            // Accessibility may spell card numbers digit by digit, or omit
            // thousands separators in the description of the same node.
            val secondary = lines.getOrNull(i) ?: continue
            when (field) {
                "交易卡号", "对方账户" -> if (secondary != fields[fields.indexOf(field)+1] &&
                    secondary.length in 12..96 && secondary.contains(' ') &&
                    secondary.all { it.isDigit() || it in " *零一二三四五六七八九幺星号" }) i++
                "余额", "交易金额", "记账金额", "交易卡余额" ->
                    if (',' in value && secondary == value.replace(",", "")) i++
            }
        }
        if (lines.drop(i).any { it !in setOf("查询完整交易卡号或账户","开关按钮,已关闭","对该笔订单有疑问?立即咨询") }) return null
        if (data["记账币种"] != "人民币" || data["业务摘要"] !in setOf("消费","快捷消费","网上消费","网络消费")) return null
        if (listOf("交易金额","记账金额").any { key ->
                val v = data.getValue(key)
                '+' in v || money(v) != total
            } || listOf("余额","交易卡余额").any { money(data.getValue(it)) == null }) return null
        val merchant = data.getValue("对方户名")
        val place = data.getValue("交易场所")
        val provider = place.substringBefore('-')
        val store = if (provider in setOf("财付通","支付宝","微信支付","银联")) place.substringAfter('-', "") else place
        if (store.length !in 2..64 || nonPurchaseName.containsMatchIn(store) || store in setOf("财付通","微信支付","支付宝","银联") ||
            store != merchant && !(provider in setOf("支付宝","财付通") && merchant.startsWith(provider) &&
                merchant.endsWith("有限公司") && "支付" in merchant)) return null
        val card = data.getValue("交易卡号")
        if (!Regex("""\d{2,8}\*{2,12}\d{4}""").matches(card)) return null
        val channel = provider.takeIf { it in setOf("财付通","支付宝","微信支付","银联") && '-' in place }
        return listOfNotNull("交易详情", "交易金额 $heading", "交易时间 ${data.getValue("交易时间")}",
            "交易账户 $card", "对方户名 $store", "摘要 消费",
            channel?.let { "交易渠道 $it" }).joinToString("\n")
    }

    // 收支 uses the same transaction for both collapsed and expanded views.
    // Keep its common, second-precision evidence stable across the two states.
    private fun spendingPurchase(rows: List<String>): String? {
        var i = 0
        fun take() = rows.getOrNull(i++)
        fun optional(value: String) { if (rows.getOrNull(i) == value) i++ }
        fun field(key: String) = if (take() == key) take() else null
        fun masked(key: String): String? {
            val number = field(key)?.takeIf { it.matches(Regex("""\d{2,8}\*{2,12}\d{4}""")) } ?: return null
            val voice = rows.getOrNull(i)?.replace(" ", "")?.replace('星','*')
            if (voice == number) i++
            return number
        }
        optional("返回")
        if (take() != "收支详情") return null
        optional("我的客服")
        optional("保存")
        val heading = take()?.takeIf { it.startsWith('-') } ?: return null
        val amountText = heading.drop(1)
        if (!Regex("""(?:\d{1,3}(?:,\d{3})+|\d{1,9})\.\d{2}""").matches(amountText)) return null
        val total = amountText.replace(",", "")
        if (',' in heading) optional("-$total")
        val balance = take()?.takeIf { it.startsWith("余额:") } ?: return null
        if (!amount.matches(balance.substringAfter(':').trim())) return null
        if (',' in balance) optional(balance.replace(",", ""))
        val card = masked("交易卡号") ?: return null
        masked("交易账户") ?: return null
        field("交易户名")?.takeIf { it.length in 1..64 && it.any(Char::isLetter) } ?: return null
        val time = field("交易时间")?.takeIf { it.count { c -> c == ':' } == 2 } ?: return null
        if (field("业务摘要") !in setOf("消费", "快捷消费", "网上消费", "网络消费")) return null
        val location = field("交易场所") ?: return null
        val provider = location.substringBefore('-')
        val namedChannel = provider in setOf("支付宝","财付通","微信支付","银联")
        val shop = if (namedChannel) location.substringAfter('-', "") else location
        if (shop.length !in 2..64 || shop.none(Char::isLetter) || nonPurchaseName.containsMatchIn(shop) ||
            sensitive.containsMatchIn(shop) || '*' in shop || shop in setOf("支付宝","财付通","微信支付","银联")) return null
        fun matching(key: String): Boolean {
            val value = field(key) ?: return false
            if (value != amountText && value != total) return false
            if (',' in value) optional(total)
            return true
        }
        if (!matching("交易金额")) return null
        if (rows.getOrNull(i) == "查看全部") {
            // Without a posted currency, accept only a domestic wallet purchase
            // with a named store. Unknown routes require opening the full view.
            if (!namedChannel || provider == "银联" || shop.none { it in '一'..'鿿' }) return null
            i++
        } else {
            if (field("交易国家或地区简称") !in setOf("CHN", "中国") ||
                !matching("记账金额") || field("记账币种") != "人民币") return null
            if (field("流水号")?.matches(serialValue) != true) return null
            masked("对方账户") ?: return null
            if (field("对方户名") != shop || field("对方账户行别").isNullOrBlank()) return null
            optional("查询完整交易卡号或账户")
            optional("查询完整交易卡号或账户开关按钮,已关闭,双击可开启")
            if (take() != "收起") return null
        }
        // Never use edit controls, a user note, bank categories or another
        // event as a counterparty. The counter below belongs to the note box.
        val footer = rows.drop(i)
        if (footer.isNotEmpty() && footer.first() != "详情设置") return null
        val note = footer.indexOf("备注")
        val controls = if (note < 0) footer else footer.take(note)
        if (controls.any { it !in setOf("详情设置","温馨提示","分类","订单咨询","不计入收支",
                "不计入收支开关,当前状态:关闭","标签") && !Regex("[一-鿿]{2,8}支出").matches(it) }) return null
        if (note >= 0 && footer.drop(note+1) !in listOf(emptyList(), listOf("0"), listOf("0","/50"), listOf("0","/50","斜线50")))
            return null
        return listOfNotNull("交易详情","交易金额 -$total","交易时间 $time","交易账户 $card",
            "对方户名 $shop","摘要 消费",if (namedChannel) "交易渠道 $provider" else null).joinToString("\n")
    }

    /** The credit-card header splits the currency and amount. Points and the posting
     * date are separately labelled. Neither is transaction evidence on its own. */
    private fun postedCardPurchase(lines: List<String>): String? {
        var i = 0
        fun next() = lines.getOrNull(i++)
        fun field(name: String) = if (next() == name) next() else null
        val heading = next() ?: return null
        if (heading.length !in 2..64 || heading.none(Char::isLetter) || sensitive.containsMatchIn(heading) ||
            heading.any { it in "*¥+" } || nonPurchaseName.containsMatchIn(heading)) return null
        if (next() != "¥") return null
        val price = next() ?: return null
        fun yuan(value: String) = value.takeIf { it.matches(Regex("""(?:\d{1,3}(?:,\d{3})+|\d{1,9})\.\d{2}""")) }
            ?.replace(",", "")
        val paid = yuan(price) ?: return null
        if (next() != "已入账") return null
        val card = field("信用卡") ?: return null
        val tail = Regex("""交通银行信用卡 *尾号 *(\d{4})""").matchEntire(card)?.groupValues?.get(1) ?: return null
        if (field("交易模式") != "消费") return null
        val booked = field("入账金额") ?: return null
        if (!booked.startsWith('¥') || yuan(booked.drop(1)) != paid) return null
        if (lines.getOrNull(i) == "积分" && field("积分")?.matches(Regex("""(?:[0-9,]+积分|--|无)""")) != true) return null
        val event = field("交易时间")?.replace('.', '-') ?: return null
        val posting = field("入账日期")?.replace('.', '-') ?: return null
        val day = runCatching { java.time.LocalDate.parse(event.substringBefore(" ")) }.getOrNull() ?: return null
        if (runCatching { java.time.LocalDate.parse(posting) }.getOrNull()?.isBefore(day) != false) return null
        val serial = field("交易流水号")?.takeIf(serialValue::matches) ?: return null
        if (lines.drop(i).any { it !in setOf("对此笔交易有疑问,","需要进一步处理 >","返回","信用卡账单","菜单","关闭","更多") }) return null
        val channel = heading.substringBefore('-').takeIf { it in setOf("支付宝","微信支付","财付通","云闪付") }
        val merchant = if (channel == null) heading else heading.substringAfter('-', "")
        if (merchant.length < 2 || merchant in setOf("财付通","支付宝","微信支付","云闪付")) return null
        return listOfNotNull("交易详情", "交易金额 -${paid}元", "交易时间 $event", "交易状态 已入账",
            "交易账户 交通银行信用卡($tail)", "对方户名 $merchant", "摘要 消费",
            channel?.let { "交易渠道 $it" }, "银行流水号 $serial").joinToString("\n")
    }

    fun read(pkg:String?,text:String):Receipt? {
        if(pkg==null || text.length !in 10..8192)return null
        val issuer=issuers[pkg] ?: return null
        val normal=Normalizer.normalize(text,Normalizer.Form.NFKC).replace('−','-').replace(Regex("[\\t\\p{Zs}]+")," ")
        val rows=normal.lines().map(String::trim).filter(String::isNotEmpty)
        // A plain 明细 title is also present on account lists. Accept it only on a
        // posted bank statement with one explicit debit/credit and a counterparty.
        val statement=rows.count {it=="明细"}==1
        if(rows.size>140 || rows.any { it.length>240 })return null
        // ICBC announces the privacy toggle next to "show full card number".
        // Only this exact control is exempt. A closed transaction still blocks the whole page.
        val statusText = if (pkg == "com.icbc" && ("明细详情" in rows || "收支详情" in rows) && "业务摘要" in rows)
            rows.filterIndexed { i, row ->
                row !in setOf("开关按钮,已关闭", "查询完整交易卡号或账户开关按钮,已关闭,双击可开启") ||
                    rows.getOrNull(i - 1) != "查询完整交易卡号或账户"
            }.joinToString("\n")
        else normal
        if(blocked.containsMatchIn(statusText) || foreign.containsMatchIn(normal) || ownAction.containsMatchIn(normal) ||
            ReceiptSettlement.problem(normal)!=null)return null
        if (pkg == "com.bankcomm.Bankcomm" && "信用卡账单" in rows) {
            if (rows.count { it=="信用卡账单" } != 1 || rows.any { it in titles }) return null
            val purchase = postedCardPurchase(rows) ?: return null
            return read(pkg, purchase)?.takeIf { it.merchant != null && it.direction == "EXPENSE" }
        }
        if(rows.count {it in titles || it=="明细"}!=1)return null
        if (pkg == "com.icbc" && "收支详情" in rows && rows.any { it in setOf("交易户名","业务摘要","交易场所","详情设置") }) {
            val purchase = spendingPurchase(rows) ?: return null
            return read(pkg, purchase)?.takeIf { it.merchant != null && it.direction == "EXPENSE" }
        }
        if (pkg == "com.icbc" && "明细详情" in rows && rows.any { it in setOf("业务摘要","记账金额","交易卡余额","交易场所") }) {
            val purchase = postedPurchase(rows) ?: return null
            return read(pkg, purchase)?.takeIf { it.merchant != null && it.direction == "EXPENSE" }
        }
        if (pkg == "cmb.pb" && (rows.any { it in setOf("银行交易类型", "跳转交易存疑", "分类选择弹框", "账本选择弹框") } ||
            ("交易卡号" in rows && "支出" in rows && "入账时间" in rows))) {
            val purchase = CmbStatement.normalize(rows) ?: return null
            return read(pkg, purchase)?.takeIf { it.merchant != null && it.direction == "EXPENSE" }
        }
        // Some WebViews emit values before labels. Reverse only if a separate date
        // value unambiguously anchors the orientation of the labelled transaction.
        val timeIndex=rows.indexOfFirst {it.trimEnd(':') in timeLabels}
        val reversed=timeIndex>0 && date.containsMatchIn(rows[timeIndex-1])
        val lines=if(reversed)rows.asReversed() else rows
        val entries=mutableListOf<Pair<String,String>>()
        val bare=mutableListOf<String>()
        var i=0
        while(i<lines.size) {
            val line=lines[i++]
            if(line in titles || line=="明细")continue
            val key=label(line)
            if(key==null) { bare.add(line);continue }
            var value=line.drop(key.length).trimStart(' ',':','=')
            if(key in amountLabels || key=="交易后余额") {
                value=value.removePrefix("(元)").removePrefix("(人民币元)").removePrefix("人民币元").trimStart(' ',':')
                if(value.isEmpty() && lines.getOrNull(i)=="人民币元")i++
            }
            if(value.isEmpty() && i<lines.size && label(lines[i])==null && lines[i] !in titles)value=lines[i++]
            if(key in timeLabels && date.matches(value) && i<lines.size && clock.matches(lines[i]))value+=" "+lines[i++]
            entries.add(key to value)
        }
        fun values(keys:Collection<String>)=entries.filter {it.first in keys}.map {it.second}.distinct()
        if(values(listOf("银行应用")).any {it!=pkg})return null
        if(values(currency).any {it.replace(" ","") !in setOf("CNY","RMB","人民币","人民币元","人民币(CNY)")})return null
        if(values(payer).any {it.isNotBlank() && it in values(payee)})return null
        val status=values(statusLabels)
        if(status.any { !success.matches(it) })return null
        val times=entries.filter { it.first in timeLabels }
        val booked=times.size==2 && times.map { it.first }.toSet()==setOf("交易时间","记账时间")
        if(!booked && times.size!=1 || date.findAll(normal).count()!=times.size)return null
        val event=if(booked)times.single { it.first=="交易时间" }.second else times.single().second
        if(!date.matches(event.substringBefore(' ')) || !clock.matches(event.substringAfter(' ',"")))return null
        val at=TransactionTime.timestamp(if(event.count {it==':'}==1)"$event:00" else event) ?: return null
        val named=entries.filter {it.first in amountLabels}
        if(booked) {
            // The posting clock is corroboration only, never another payment or the
            // timestamp used to compare this transaction with its wallet receipt.
            val posting=times.single { it.first=="记账时间" }.second
            if(!date.matches(posting.substringBefore(' ')) || !clock.matches(posting.substringAfter(' ',"")) ||
                named.size!=1 || event.count {it==':'}!=2 || posting.count {it==':'}!=2 ||
                (TransactionTime.timestamp(posting) ?: return null)-at !in 0L..86_400_000L)return null
        }
        if(statement && (!booked || named.singleOrNull()?.first !in setOf("支出金额","收入金额") ||
                entries.count {it.first in peer && it.second.isNotBlank()}!=1 || entries.count {it.first=="交易类型" && it.second.isNotBlank()}!=1 ||
                entries.singleOrNull {it.first=="交易后余额"}?.second?.replace(" ","")?.let(amount::matches)!=true ||
                rows.none { it.replace(" ","").startsWith(named.single().first+"人民币元") } ||
                bare.any { amount.matches(it.replace(" ","")) } ||
                rows.any { "列表" in it || "汇总" in it || "合计" in it }))return null
        val standalone=bare.map {it.replace(" ","")}.filter {s->amount.matches(s) && (s.contains('.') || s.any {it in "+-¥"})}
        if(named.size+standalone.size!=1)return null
        val price=named.firstOrNull()?.second?.replace(" ","") ?: standalone.single()
        if(named.isEmpty()) {
            if(price.none {it in "+-"})return null
            // Signed overdrafts and card limits are not the amount of this transaction.
            val position=lines.indexOfFirst {it.replace(" ","")==price}
            if(lines.getOrNull(position-1)?.let { "余额" in it || "额度" in it || "可用" in it || "合计" in it || "结余" in it }==true)return null
        }
        val match=amount.matchEntire(price) ?: return null
        val minor=match.groupValues[2].replace(",","").toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            ?.takeIf {it in 1..99_999_999_999L} ?: return null
        val memos=values(purpose).filter(String::isNotBlank)
        val cues=values(way) + named.map {it.first} + memos + status + bare.filter {success.matches(it) || it in setOf("支出","收入","消费","转出","转入","退款到账","退款成功")}
        val refund=cues.any { "退款" in it || "退货" in it } || "退款详情" in lines
        val transfer="转账详情" in lines || cues.any { "转账" in it || "转入" in it || "转出" in it || "汇入" in it || "汇出" in it }
        val outgoing=match.groupValues[1]=="-" || cues.any {debit.containsMatchIn(it) && !it.contains("退款") && !it.contains("退货")}
        val incoming=match.groupValues[1]=="+" || cues.any(credit::containsMatchIn)
        if(incoming==outgoing || (refund && !incoming))return null
        val direction=if(incoming)"INCOME" else "EXPENSE"
        val names=values(peer + if(incoming)payer else payee).filter {it.isNotBlank() && it !in setOf("--","无","未知")}
        val shop=names.singleOrNull()?.takeIf { it.length in 2..64 && it.any(Char::isLetter) && !it.contains('*') &&
            !sensitive.containsMatchIn(it) && !success.matches(it) && !MerchantName.isMetadataRow(it) &&
            !MerchantName.isInterfaceLabel(it) && it !in setOf("微信","银联在线支付","快捷支付","扫码支付","网络支付") }
        val serials=values(serialLabels)
        val walletIds=entries.filter {it.first in ids}
        if(serials.size>1 || walletIds.size>1)return null
        val serial=serials.singleOrNull()?.takeIf(serialValue::matches)
        val wallet=walletIds.singleOrNull()?.takeIf {serialValue.matches(it.second)}
        val accountLabels=own + if(incoming)receive else pay
        val account=entries.filter {it.first in accountLabels}.singleOrNull()
        val card=account?.second.orEmpty().replace(Regex("[ -]"),"")
        val ownIssuer=issuers.values.none { it!=issuer && it in card } && ("银行" !in card || issuer in card) &&
            accountAbbreviations.none { it in card } && "信用社" !in card && "钱包" !in card &&
            !("信用卡" in card && ("储蓄卡" in card || "借记卡" in card))
        val tail=if(!ownIssuer) null else Regex("""(?:^|尾号|卡|\(|\*|[0-9]{8,15})(\d{4})\)?$""").find(card)?.groupValues?.get(1)
        val kind=if(tail==null)null else when {
            "信用卡" in card || account?.first=="信用卡号" -> "CREDIT"
            "储蓄卡" in card || "借记卡" in card || account?.first=="储蓄卡号" -> "DEBIT"
            else -> null
        }
        val memo=buildList {
            if (refund && memos.none { "退款" in it })add("退款到账")
            if (transfer && memos.none { "转账" in it })add("转账")
            addAll(memos)
            addAll(values(listOf("交易渠道")).filter {it in setOf("微信支付","微信","财付通","支付宝","支付宝支付","云闪付","银联")})
        }.distinct().joinToString(" · ").replace(sensitive,"***").take(96).takeIf {it.isNotBlank()}
        if(shop==null && memos.isEmpty() && !refund)return null
        if(status.isEmpty() && bare.none(success::matches) && serial==null && wallet==null && tail==null &&
            (named.isEmpty() || shop==null || memos.isEmpty()))return null

        // Retain only review evidence. Never retain the original tree, balances, or full account numbers.
        val safe=buildList {
            add("交易详情")
            add("交易金额 "+(if(incoming)"+" else "-")+minor.toBigDecimal().movePointLeft(2).toPlainString()+"元")
            add("交易时间 $event")
            status.firstOrNull()?.let { add("交易状态 $it") } ?: bare.firstOrNull(success::matches)?.let {add("交易状态 $it")}
            if(tail!=null)add("交易账户 "+issuer+when(kind) {"DEBIT"->"储蓄卡";"CREDIT"->"信用卡";else->""}+"("+tail+")")
            if(shop!=null)add("对方户名 $shop")
            if(memo!=null)add("摘要 $memo")
            if(serial!=null)add("银行流水号 $serial")
            if(wallet!=null)add(wallet.first+" "+wallet.second)
            add("银行应用 $pkg")
        }.joinToString("\n")
        return Receipt(pkg,issuer,minor,at,direction,shop,memo,tail,kind,serial,safe)
    }
}
