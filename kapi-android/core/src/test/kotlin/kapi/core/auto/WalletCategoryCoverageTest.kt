package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

/** Categories come from the actual goods, not the payment platform or its recommendations. */
class WalletCategoryCoverageTest {
    @Test fun jdPhoneTopupIsCommunicationRatherThanShopping() {
        val text="交易详情\n京东\n-160.00\n当前状态 支付成功\n支付时间 2026年10月12日 12:00:00\n商品：京东-手机充值订单123456789012\n支付方式 中国银行储蓄卡(0000)"
        assertEquals("通讯/话费",CategoryRules.classify("京东",text,false)?.text)
    }
    @Test fun identifiedChickenRestaurantIsAMeal() {
        val text="交易详情\n-26.43\n当前状态 支付成功\n商品：美团收银123456789012\n商户全称：某某示例煸鸡食品有限公司\n支付方式 零钱通"
        assertEquals("餐饮/正餐",CategoryRules.classify("某某示例煸鸡食品有限公司",text,false)?.text)
    }
    @Test fun phoneTopupKeywordsDoNotConsumeUnrelatedProductsOrNavigation() {
        for(product in listOf("手机充值订单","手机话费充值","移动话费充值","流量包")) {
            assertEquals("通讯/话费",CategoryRules.classify("京东","商品：$product",false)?.text)
        }
        assertEquals("购物/数码",CategoryRules.classify("京东","商品：蓝牙耳机\n支付奖励\n手机充值\n为您推荐\n话费充值",false)?.text)
        assertEquals("娱乐/游戏",CategoryRules.classify("京东","商品：Steam钱包充值",false)?.text)
        assertEquals("其他/软件服务",CategoryRules.classify("MiniMax","商品：API充值",false)?.text)
        assertNull(CategoryRules.classify("测试朋友","转账-转给测试朋友\n转账说明 手机充值",false))
    }
    @Test fun datedProductFieldRemainsContentWhileDateOnlyRowIsIgnored() {
        for (text in listOf("商品：2026-10-11 19:50 助力车", "商品\n2026-10-11 19:50 助力车", "2026-10-11 19:50 助力车\n商品")) {
            assertEquals("助力车",NoteComposer.productText(text))
            assertEquals("交通/共享单车",CategoryRules.classify("哈啰出行",text,false)?.text)
        }
        assertNull(NoteComposer.productText("商品：2026-10-11 19:50"))
    }
    @Test fun alipayActualOcrFieldGlyphConfusionsKeepBillAndCategory() {
        val raw="く账单详情\n哈逻出行>\n-2.50\n交易成功\n支付时间 2026-10-11 19:57:31\n付歆方式 平安银行储蓄卡(0000)>\n收款方全称 上海哈四普惠科技有限公司\n交易详信\n2026-10-11 19:50 助力车\n|共1件\n2026-10-11 19:50:40\n为您推荐 共享单车 + 骑行+"
        val accepted=WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw)
        assertNotNull(accepted)
        val parsed=kapi.core.llm.LocalTextParser.parse(accepted!!)!!
        assertEquals(250L,parsed.best!!.amountMinor)
        assertEquals("哈啰出行",parsed.merchant)
        assertEquals("交通/共享单车",CategoryRules.classify(parsed.merchant,accepted,false)?.text)
        assertNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,"按住说话\n"+raw))
        assertNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw.replace("交易成功","等待付款")))
    }
    @Test fun providerAndMenuCannotCreateFoodCategory() {
        assertNull(CategoryRules.classify("某某有限公司","商品：收款服务\n支付方式：煸鸡主题储蓄卡\n收单机构：煸鸡支付有限公司\n为您推荐\n煸鸡套餐",false))
        assertNull(CategoryRules.classify("朋友","交易详情\n扫一扫付款-给朋友\n转账时间 2026年10月13日 10:17:54\n支付方式 零钱",false))
    }
}
