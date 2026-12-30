package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class CourierEvidenceTest {
    private val route = CategoryRules.Path("通讯", "快递")
    private fun receipt(item:String) = "交易详情\n当前状态 支付成功\n商品 $item\n支付方式 邮政储蓄银行储蓄卡(1234)"
    @Test fun feeEvidenceWorksAcrossCarriersAndPaymentChannels() {
        for ((name, product) in listOf("顺丰速运" to "运单费", "顺丰速递" to "寄件费",
            "顺丰速运有限公司" to "运费", "菜鸟裹裹" to "闲鱼寄件-寄件费_LP00836496",
            "中通快递" to "运单支付-123456", "吉祥物流" to "快递服务费", "圆通速递" to "寄件运费",
            "淘宝" to "顺丰寄件运费", "中国邮政速递物流" to "邮费", "京东物流" to "物流费",
            "丰巢" to "快递费", "韵达快递" to "寄件", "极兔速递" to "运费支付")) {
            assertEquals(name, route, CategoryRules.classify(name,receipt(product),false))
            assertEquals(name, route, CategoryRules.classify(name,"$product\n商品说明",false))
            assertNotEquals(name, route, CategoryRules.classify(name,receipt(product),true))
        }
    }
    @Test fun unambiguousCarrierWithoutAnotherPurchase() {
        for(name in listOf("顺丰速运","顺丰速递","京东物流","圆通速递","顺丰速运有限公司"))
            assertEquals(name,route,CategoryRules.classify(name,"账单详情\n$name\n-18.00\n当前状态 支付成功",false))
        assertEquals(route, CategoryRules.classify("顺丰速运","账单详情\n顺丰速运\n支付方式 邮政储蓄银行储蓄卡(1234)",false))
        assertEquals(listOf(route), CategoryRules.candidates("海山物流",receipt("快递服务费"),false))
        assertNotEquals(route,CategoryRules.classify("顺丰","账单详情",false))
        assertNotEquals(route,CategoryRules.classify("顺丰速运",receipt("未知代付商品"),false))
    }

    @Test fun deliveryWordsOutsideThePurchasedServiceCannotTakeOver() {
        for ((merchant, raw) in listOf("顺丰优选" to receipt("苹果"), "顺丰同城" to receipt("外卖送餐"),
            "中国邮政储蓄银行" to receipt("银行卡服务"), "淘宝" to receipt("退货运费险"),
            "圆通速递" to receipt("运费保险"), "春晖商场" to receipt("无花果 包邮顺丰发货"),
            "茶叶店" to receipt("商品含快递费"), "超市" to receipt("今日免快递费"),
            "京东" to receipt("快递纸箱"), "书店" to receipt("包邮免运费"), "店铺" to receipt("发货后查快递"),
            "顺丰速运" to "微信红包-来自朋友\n红包说明 微信红包\n商品 寄件费",
            "顺丰速运" to "转账-转给快递\n商品 寄件费",
            "顺丰速运" to "扫二维码付款-给顺丰速运\n商品 寄件费",
            "顺丰速运" to "收钱码收款\n收款人 顺丰速运(个人)\n商品 寄件费")) {
            assertNotEquals(raw,route,CategoryRules.classify(merchant,raw,false))
            assertFalse(raw,route in CategoryRules.candidates(merchant,raw,false))
        }
        assertEquals("服饰",CategoryRules.classify("淘宝",receipt("短袖T恤包邮顺丰发货"),false)?.minor)
    }

    @Test fun courierTopUpIsOnlyASuggestionAndOnlyForTheSpecificCardProduct() {
        for (name in listOf("顺丰速运","顺丰速递","中通快递","圆通速递")) {
            assertNull(CategoryRules.classify(name,receipt("卡充值"),false))
            assertEquals(listOf(route),CategoryRules.candidates(name,receipt("卡充值"),false))
            for (item in listOf("余额充值","会员卡充值","储值卡充值"))
                assertTrue(CategoryRules.candidates(name,receipt(item),false).isEmpty())
        }
        for (name in listOf("顺丰优选","顺丰同城","海山速运","青山餐饮","快递测试商行"))
            assertTrue(CategoryRules.candidates(name,receipt("卡充值"),false).isEmpty())
    }
}
