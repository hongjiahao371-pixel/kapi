package kapi.core.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuiltinPrecisionTest {
    @Test fun mixedItemsRequireChoiceAndKeepOnlyDistinctPurchases() {
        for (separator in listOf("＋", "+", " + ", "、", "；")) {
            val raw=listOf("蓝牙耳机","猫粮","猫粮").joinToString(separator,prefix="商品：")
            assertNull(CategoryRules.classify("京东",raw,false))
            assertEquals(listOf("购物/数码","宠物/口粮"),CategoryRules.candidates("京东",raw,false).map { it.text })
        }
        assertEquals(listOf("餐饮","餐饮/咖啡茶饮","餐饮/正餐"),
            CategoryRules.candidates("美团","商品：奶茶＋牛肉面",false).map { it.text })
    }

    @Test fun accountAndPromotionsNeverSupplyTheProduct() {
        for (method in listOf("招商银行信用卡","微信零钱通","余额宝","外卖联名卡")) {
            val raw="商品：普通收款\n付款方式：$method\n商家小程序 咖啡\n为您推荐\n商品：游戏充值"
            assertNull(CategoryRules.classify("某商家",raw,false))
            assertEquals(emptyList<CategoryRules.Path>(),CategoryRules.candidates("某商家",raw,false))
        }
    }
}
