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

    private val tokenBreak=Regex("\\s+")

    fun isDetailNavigationRow(value:String):Boolean = value.trim().trimStart('|','丨','く','〈','‹','<',' ').let {
        detailTabs.matches(it) || memberTabs.matches(it)
    }
    fun isInterfaceLabel(value: String?): Boolean {
        val v=value?.trim()?.trimEnd(':','：') ?: return false
        val tokens=v.split(tokenBreak).filter(String::isNotEmpty)
        return v in chrome || isDetailNavigationRow(v) || card.matches(v) || v in ScreenFields.FIELD_LABELS ||
            (tokens.size>1 && tokens.all {it in chrome})
    }
    private val formattedMetadata = Regex("""^(?:商品(?:说明|名称|详情)?|收单机构|支付服务商|支付渠道|受理机构|付款方备注|收款方备注|付款方式|支付方式|收款方式|退款方式|交易类型|交易类别|当前状态|退款状态|订单编号|商家订单号|备注)[:：\s]+.+$""")
    private val providerNames = setOf("财付通", "财付通支付", "财付通支付科技有限公司",
        "支付宝", "支付宝支付", "支付宝（中国）网络技术有限公司", "支付宝(中国)网络技术有限公司",
        "微信支付", "银联", "中国银联", "花呗", "余额", "余额宝", "零钱", "零钱通")
    private val funding = setOf("零钱", "零钱通", "余额", "余额宝", "花呗", "支付宝余额", "账户余额")
    private val fundingCard = Regex("""^.{1,40}(?:银行|信用社|储蓄卡|借记卡|信用卡|银行卡).{0,24}[（(]\d{4}[）)](?:\s.*)?$""")
    fun isFundingValue(value: String): Boolean = value in funding || fundingCard.matches(value)

    fun isMetadataRow(value: String): Boolean {
        val text=value.trim()
        return formattedMetadata.matches(text) || text in providerNames || card.matches(text)
    }

    /** A product, funding account or status value cannot become the merchant just
     * because it happens to be next to the amount. Follow the page's field order. */
    fun belongsToMetadata(lines:List<String>,index:Int):Boolean =
        belongsToMetadata(lines,index,ScreenFields.orientation(lines))

    fun belongsToMetadata(lines:List<String>,index:Int,orientation:ScreenFields.Orientation?):Boolean {
        fun label(i:Int)=lines.getOrNull(i)?.trim()?.trimEnd(':','：') in metadata
        return when(orientation) {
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
