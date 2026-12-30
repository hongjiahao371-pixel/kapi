package kapi.core.auto

import kapi.core.llm.LocalTextParser

/** Identity for the current page session, never a persistent transaction deduplication key. */
object PaymentPageIdentity {
    fun key(raw: String, now: Long): String {
        val text=PeerPaymentReceipt.read(raw)?.text ?: raw
        ReceiptEvidence.captureIdentity(text,LocalTextParser.parse(text,now)?.direction?.name ?: "EXPENSE")?.let {return it.key}
        val lines = ScreenFields.collapse(text.lines())
        // Without an explicit timestamp the parser uses the event clock, which changes on redraw.
        val date = Regex("""\d{4}[-/年]\d{1,2}[-/月]\d{1,2}""")
        val orientation = ScreenFields.orientation(lines)
        val dated = listOf("支付时间", "付款时间", "交易时间", "收款时间", "到账时间", "退款时间", "转账时间", "创建时间")
            .any { label -> ScreenFields.valueNear(lines,label,orientation) { date.containsMatchIn(it) } != null }
        if (UnionPayReceipt.APP_TITLE in lines) UnionPayReceipt.read(text)?.orderFingerprint()?.let { return it }
        if (dated) {
            LocalTextParser.parse(text,now)?.let { p ->
                val merchant = AutoBook.receiptCounterpartyKey(MerchantLearning.key(p.merchant) ?: p.merchant.orEmpty())
                // Amount + direction + merchant + actual event time ignores recommendation/menu redraws.
                return "page/${p.direction}/${p.amountsMinor.first()}/$merchant/${p.occurredAt}"
            }
        }
        return AutoBook.exactFingerprint(AutoBook.CaptureChannel.A11Y,text)
    }

    fun isDetail(text: String): Boolean = ScreenFields.collapse(text.lines()).any {
        it in setOf("账单详情","交易详情","转账详情","退款详情","红包详情","收款详情",UnionPayReceipt.TITLE,UnionPayReceipt.APP_TITLE)
    }

    /** Partial wallet trees and covering cards are not evidence of leaving a receipt. */
    fun keepsReceiptSession(text:String,pkg:String):Boolean = pkg in WalletOcrPolicy.packages && !isKnownNonDetail(text)

    // The WeChat monthly statement uses these controls even when there is
    // no "全部" tab. An isolated word, loading header or mixed detail is insufficient.
    private val statementMonth = Regex("""20\d{2}年(?:0?[1-9]|1[012])月""")
    private fun monthlyStatement(text: String): Boolean {
        val top=text.lineSequence().take(16).joinToString("").filterNot(Char::isWhitespace).take(210)
        if (listOf("筛选交易","查找交易","收支统计").count(top::contains) < 2) return false
        if (listOf("账单详情","交易详情","转账详情","退款详情","红包详情","收款详情",
                "支付时间","交易时间","支付成功","付款成功","交易成功","支付完成").any(top::contains)) return false
        return "账单" in top || (statementMonth.containsMatchIn(top) && "支出" in top && "收入" in top)
    }

    /** A half-loaded detail tree is not proof that the user navigated away. */
    // On the WeChat Pay message feed, "交易详情" is a link on a message.
    // Require the service header plus navigation or daily-report controls, never just a link or an
    // amount. Mixed frames with settlement fields must keep the old session.
    private fun wechatPaymentFeed(text:String):Boolean {
        if (!text.contains("支付服务") && !text.contains("我的账单") && !text.contains("记账日报")) return false
        val compact=text.filterNot { it.isWhitespace() }
        if ("微信支付" !in compact.take(40)) return false
        if (listOf("当前状态","交易状态","商户全称","交易单号","商户单号","支付时间","付款时间","交易时间",
                "到账时间","退款时间","账单详情","支付成功","付款成功","支付完成","交易成功","转账详情","退款详情","红包详情",
                "收款详情","加载中","请输入密码","验证码").any(compact::contains)) return false
        val footer=compact.takeLast(36)
        val menu=listOf("我的账单","支付服务","优惠").count(footer::contains)
        val daily="记账日报" in compact && "昨日支出" in compact && "昨日入账" in compact
        // Tall displays can lose the bottom menu when the gesture bar is cropped.
        // The report and its controls are separate from the payment card.
        val reportControls="本月统计" in compact || "日报设置" in compact || "查看明细" in compact
        return (menu>=2 && ("交易详情" in compact || daily)) ||
            (daily && reportControls && "交易详情" in compact)
    }

    // Alipay search exposes one compact accessibility description per result.
    // It may have neither the usual statement tabs nor a search field. A single
    // date or a partially loaded detail must never end the current receipt.
    private val resultTime = Regex("""(?:0?[1-9]|1[0-2])月(?:0?[1-9]|[12]\d|3[01])日(?:[01]?\d|2[0-3])点[0-5]?\d分""")
    private val resultAmount = Regex("""\d[\d,]*\.\d{2}(?!\d)""")
    private val detailFields = listOf("账单详情","交易详情","转账详情","退款详情","红包详情","收款详情",
        "收款方全称","商户全称","交易单号","支付时间","交易时间","付款时间","收款时间",
        "交易成功","支付成功","付款成功","支付完成","请输入密码","验证码")
    private fun statementRows(text:String):Boolean {
        if ('点' !in text || '月' !in text || '分' !in text) return false
        // Require separate rows. Even identical orders may be genuine results.
        return text.lineSequence().filter { row ->
            row.length <= 200 && resultTime.containsMatchIn(row) && resultAmount.containsMatchIn(row)
        }.take(2).count()==2 && detailFields.none(text::contains)
    }

    /** Activity comes from the *visible* wallet window, never a previous event. */
    fun isStatementNavigation(pkg:String, activity:String, text:String):Boolean {
        if(pkg!=AlipayPaymentResult.PACKAGE) return false
        if(activity=="com.alipay.android.phone.businesscommon.globalsearch.ui.MainSearchActivity" ||
            activity=="com.alipay.mobile.bill.list.ui.BillDateSelectionActivity")
            return detailFields.none(text::contains)
        return statementRows(text)
    }

    fun isKnownNonDetail(text: String): Boolean {
        if (statementRows(text)) return true
        if (wechatPaymentFeed(text)) return true
        val lines=ScreenFields.collapse(text.lines()).toSet()
        if (isDetail(text)) return false
        if (monthlyStatement(text)) return true
        if ("搜索我的订单" in lines && "全部" in lines && "待付款" in lines) return true
        return ("全部" in lines && "支出" in lines && ("转账" in lines || "收入" in lines)) ||
            ("账单" in lines && ("全部" in lines || "全部账单" in lines || "搜索交易记录" in lines)) ||
            ("钱包" in lines && "零钱" in lines) ||
            ("我的" in lines && "首页" in lines) ||
            ("我" in lines && "通讯录" in lines) ||
            ("总资产" in lines && "余额" in lines)
    }
}
