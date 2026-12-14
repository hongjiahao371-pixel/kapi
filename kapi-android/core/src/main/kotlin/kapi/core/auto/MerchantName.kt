package kapi.core.auto

/** Standalone navigation labels are not evidence of a payment counterparty. */
object MerchantName {
    private val chrome = setOf("服务", "会员", "发现", "首页", "主页", "更多", "账单服务", "交易服务",
        "账单管理", "支付管理", "支付设置", "联系商家", "商家电话", "公众号",
        "留言","返回","关闭","完成","联系客服","在线客服","客服","发起群收款","二维码收款","返回商家",
        "查看详情","查看订单","更多服务","零钱","零钱通","余额宝","账户余额","花呗","京东白条",
        "账单详情","交易详情","订单详情","支付详情","转账详情","退款详情","红包详情","收款详情","银联交易详情")
    private val card = Regex("^.{2,45}(?:银行|信用社).*(?:储蓄卡|借记卡|信用卡|银行卡)\\s*[（(\\[](?:尾号)?\\d{4}[）)\\]]$")
    private val metadata=setOf("商品","商品说明","商品名称","收款方备注","付款方备注","支付方式","付款方式","收款方式",
        "当前状态","备注","收单机构","交易类别","账单分类","受理网络","优惠信息","支付时间","付款时间","交易时间","转账时间","收款时间")
    // A whole navigation row can be one OCR item, including its icon. Keep this
    // anchored so shop names containing 服务/会员/主页 remain legitimate names.
    private val detailTabs=Regex("^(?:(?:主页|首页)\\s+)?[。0oO〇◯○]?\\s*交易详[情惰婧清信]$")
    private val memberTabs=Regex("^服务\\s+会员\\s+[。0oO〇◯○]?\\s*交易详[情惰婧清信]$")
    fun isDetailNavigationRow(value:String):Boolean = value.trim().trimStart('|','丨','く','〈','‹','<',' ').let {
        detailTabs.matches(it) || memberTabs.matches(it)
    }
    fun isInterfaceLabel(value: String?): Boolean {
        val v=value?.trim()?.trimEnd(':','：') ?: return false
        val tokens=v.split(Regex("\\s+")).filter(String::isNotEmpty)
        return v in chrome || isDetailNavigationRow(v) || card.matches(v) || v in ScreenFields.FIELD_LABELS ||
            (tokens.size>1 && tokens.all {it in chrome})
    }
    /** A product, funding account or status value cannot become the merchant just
     * because it happens to be next to the amount. Follow the page's field order. */
    fun belongsToMetadata(lines:List<String>,index:Int):Boolean {
        fun label(i:Int)=lines.getOrNull(i)?.trim()?.trimEnd(':','：') in metadata
        return when(ScreenFields.orientation(lines)) {
            ScreenFields.Orientation.VALUE_AFTER_LABEL -> label(index-1)
            ScreenFields.Orientation.VALUE_BEFORE_LABEL -> label(index+1)
            null -> label(index-1) || label(index+1)
        }
    }

    /** Only recover a platform explicitly retained in a captured payment note. */
    fun platformFromNote(note: String?): String? = Regex(
        "^(美团|拼多多|淘宝|天猫|京东|闲鱼|饿了么|抖音|盒马|飞猪|携程|12306|小红书)平台消费(?:[·…]|$)"
    ).find(note.orEmpty().trim())?.groupValues?.get(1)
}
