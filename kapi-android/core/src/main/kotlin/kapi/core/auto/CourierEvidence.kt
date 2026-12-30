package kapi.core.auto

/** A paid shipping service is different from a goods title mentioning delivery.
 * Match the purchased item only, never a funding bank, recommendation or tracking status. */
internal object CourierEvidence {
    val path = CategoryRules.Path("通讯", "快递")

    private val carrier = Regex(
        """(?:顺丰(?:速运|速递|快递)?|(?:圆通|申通|中通|百世|极兔|韵达|德邦|京东)(?:快递|速递|速运|物流|快运)|菜鸟裹裹|中国邮政速递物流|邮政EMS|EMS)(?:(?:集团|股份|有限责任|有限)*公司)?""",
        RegexOption.IGNORE_CASE,
    )
    private val incidental = Regex(
        "顺丰优选|顺丰同城|邮政储蓄|邮政银行|邮储银行|送餐|外卖|包邮|发货|(?:免|含|减免)(?:快递费|邮费|运费|寄件费)|运费险|运费保险|运费补贴|运费券|快递券|免邮|赠送|赠品|赠寄件费|保费|会员卡|储值卡|充值|代收货款|货到付款",
    )
    private val fee = Regex("""寄件(?:服务|运)?费|运单(?:服务|运)?费|快递(?:服务|运)?费|快运费|快件运费|物流(?:服务|运)?费|邮寄(?:服务|运)?费|寄递费|寄件邮费|寄快递|上门寄件|快递寄件|寄件订单""")
    private val carrierCharge = Regex("""(?:寄件|运费|邮费|到付运费|寄付运费|速运费|快递服务|快递支付|运单支付|运费支付|运费补差)(?:[-_：:#]?[A-Za-z0-9-]+)?""")
    private val peer = Regex("""(?:微信|支付宝)?(?:红包|转账)(?:[-－：:\s]|给|成功|$)|个人收款码|个人码付款""")

    private fun compact(value: String) = value.filterNot(Char::isWhitespace)

    fun charge(merchant: String, value: String, raw: String): Boolean {
        if (value.isBlank() || value.length > 180 || '\n' in value ||
            incidental.containsMatchIn(merchant) || incidental.containsMatchIn(value) || peer.containsMatchIn(raw)) return false
        val item = compact(value)
        if (fee.containsMatchIn(item)) return true
        val carrierTitle = carrier.matches(compact(merchant))
        if (carrierTitle && carrierCharge.matches(item)) return true
        val prefix = carrier.matchAt(item, 0) ?: return false
        return carrierCharge.matches(item.drop(prefix.value.length).trimStart('·','-','_','：',':'))
    }

    // Only the complete, independently obtained payee name can stand in for
    // a missing product. Never use a mention in the page as the merchant.
    fun carrierOnly(merchant: String, product: String?, raw: String, purchase: String): Boolean {
        val name = compact(merchant)
        if (name.length < 3 || !carrier.matches(name) || peer.containsMatchIn(raw) ||
            MerchantConsensus.OCR_REVIEW in raw || incidental.containsMatchIn(purchase) ||
            raw.lineSequence().any { !it.startsWith("优惠信息") && !it.startsWith("支付奖励") &&
                !it.startsWith("付款方式") && !it.startsWith("支付方式") && incidental.containsMatchIn(it) }) return false
        val value = compact(product.orEmpty())
        return value.isEmpty() || value == name || value in setOf("商户消费","快递","快递服务","物流服务","快件服务")
    }

    /** "卡充值" at a courier can suggest a category but does not document a shipment. */
    fun courierCard(merchant: String?, product: String?, raw: String): Boolean =
        merchant != null && product != null && compact(product) == "卡充值" &&
            carrier.matches(compact(merchant)) && !peer.containsMatchIn(raw)
}
