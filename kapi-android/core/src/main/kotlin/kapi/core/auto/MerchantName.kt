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
    private val detailTabs=Regex("""^(?:(?:服务|会员|小程序|主页|首页)[\s　|丨｜·]*){0,4}[。0oO〇◯○●]?\s*交\s*易\s*详\s*[情惰婧清信]$""")
    private val tokenBreak=Regex("\\s+")

    fun isDetailNavigationRow(value:String):Boolean = value.trim().trimStart('|','丨','く','〈','‹','<',' ').let {
        detailTabs.matches(it.trim('｜','丨','|',' '))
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

    // A branch in a marketplace item is useful only with the originating platform
    // suffix. Product names, remarks, mini-program banners and plain "xxx店" do not qualify.
    private val branch = Regex("""^([\p{L}0-9·&'’ .]{2,30}[(（][\p{L}0-9· .-]{1,24}店[)）])\s*[-－—]\s*(美团|饿了么|京东|淘宝|抖音|拼多多)(?:App|APP|外卖)?(?:[-－—]\d{6,40})?$""")
    private fun store(product:String, platform:String?):String? {
        val match=branch.matchEntire(product.trim()) ?: return null
        if(platform!=null && match.groupValues[2]!=platform)return null
        return match.groupValues[1].trim().takeUnless { isInterfaceLabel(it) || isMetadataRow(it) || it.startsWith("订单") }
    }
    fun branchFromNote(note:String?):String? {
        val platform=platformFromNote(note) ?: return null
        val product=note.orEmpty().substringAfter("平台消费·","")
        return store(product.removeSuffix("-").removeSuffix("－").removeSuffix("—"),platform)
    }

    internal fun branchFromProduct(lines:List<String>, merchant:String?):String? {
        val products=listOf("商品","商品说明","商品名称").flatMap {
            ScreenFields.valuesNear(lines,it,ScreenFields.orientation(lines))
        }.distinct()
        val item=products.singleOrNull() ?: return null
        // A long order number often wraps to the next OCR row. A line-ending
        // separator belongs to the platform suffix only when followed by digits.
        var linked=item
        val complete=if(item.lastOrNull() in listOf('-','－','—')) {
            val i=lines.indexOfFirst { it.endsWith(item) }
            if(i<0 || lines.getOrNull(i+1)?.matches(Regex("[0-9]{6,40}"))!=true)return null
            linked=item+lines[i+1]
            item.dropLast(1)
        } else item
        store(complete,merchant)?.let {return it}
        // A short storefront needs both the matching platform suffix and a full
        // order number. Do not turn generic products, services or SKU names into shops.
        if(merchant==null)return null
        val match=Regex("""^([一-鿿·]{1,24}(?:寿司|餐厅|饭店|咖啡馆|面馆|火锅店|药房|超市|便利店|书店|酒店))[-－—](美团|饿了么|京东|淘宝|抖音|拼多多)(?:App|APP)[-－—][0-9]{12,40}$""").matchEntire(linked)
            ?: return null
        return match.groupValues[1].takeIf {match.groupValues[2]==merchant && MerchantConsensus.specific(it) &&
            listOf("订单","套餐","外卖","优惠","代金","单人","双人","充值","商品").none(it::contains)}
    }

    /** Only recover a platform explicitly retained in a captured payment note. */
    fun platformFromNote(note: String?): String? = Regex(
        "^(美团|拼多多|淘宝|天猫|京东|闲鱼|饿了么|抖音|盒马|飞猪|携程|12306|小红书)平台消费(?:[·…]|$)"
    ).find(note.orEmpty().trim())?.groupValues?.get(1)
}
