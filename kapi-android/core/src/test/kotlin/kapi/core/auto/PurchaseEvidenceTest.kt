package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class PurchaseEvidenceTest {
    @Test fun routesAreNotGoodsOrMerchants() {
        for (prefix in listOf("财付通-","支付宝快捷支付：","微信支付*","银联·","云闪付-")) {
            val shop=prefix+"明月馄饨店"
            for (memo in listOf("扫码付款","支付成功","消费 · 支付宝","快捷支付","微信支付")) {
                assertEquals("餐饮/正餐",CategoryRules.classify(shop,BankReceipt.categoryEvidence(memo,"EXPENSE"),false)?.text)
                assertEquals("餐饮/正餐",CategoryRules.classify(shop,CategoryRules.importText(memo),false)?.text)
            }
        }
        assertNull(CategoryRules.classify("上海市慈善基金会","转入",true))
        assertNull(CategoryRules.classify("工资卡","入账",true))
        assertNull(CategoryRules.classify("工资卡",BankReceipt.categoryEvidence("工资退回","INCOME"),true))
        assertNull(CategoryRules.classify("加油站朋友",BankReceipt.categoryEvidence("转账 · 汇款","EXPENSE"),false))
        assertEquals("奖金",CategoryRules.classify("示例公司",BankReceipt.categoryEvidence("代发工资 · 年终奖","INCOME"),true)?.text)
        assertEquals("理财",CategoryRules.classify("某银行",BankReceipt.categoryEvidence("基金分红","INCOME"),true)?.text)
        assertEquals("其他/手续费",CategoryRules.classify("某银行",BankReceipt.categoryEvidence("转账手续费","EXPENSE"),false)?.text)
        assertNull(CategoryRules.classify("某银行",BankReceipt.categoryEvidence("转账 · 免手续费","EXPENSE"),false))
    }

    @Test fun importedMetadataDoesNotBecomeAnItemAndServiceOptionsRemainTogether() {
        assertEquals("宠物/宠物服务",CategoryRules.classify("某商家",
            "商品 猫洗澡｜基础洗护｜不接送不开结不去油",false)?.text)
        assertEquals("餐饮/正餐",CategoryRules.classify("小明馄饨店",
            CategoryRules.importText("支付宝快捷支付｜消费\n手续费：1.00\n标签：话费"),false)?.text)
        assertNull(CategoryRules.classify("普通商户",CategoryRules.importText("消费\n手续费：12.00"),false))
    }

    @Test fun contradictoryPurchasesDoNotWinByPosition() {
        for ((a,b) in listOf("蓝牙耳机" to "猫粮","猫粮" to "蓝牙耳机")) {
            val raw="商品说明 $a\n商品 $b\n支付方式 交通银行\n优惠信息 咖啡券"
            assertNull(CategoryRules.classify("京东",raw,false))
            assertEquals(setOf("购物","宠物"),CategoryRules.candidates("京东",raw,false).map { it.major }.toSet())
        }
        assertEquals("购物",CategoryRules.classify("淘宝","商品说明 手机壳\n商品 电饭煲",false)?.text)
        assertEquals("通讯/话费",CategoryRules.classify("京东","交易渠道 支付宝\n商品名称 手机充值",false)?.text)
        assertEquals("通讯/话费",CategoryRules.classify("京东","商品说明 话费充值\n商品说明 话费充值",false)?.text)
    }

    @Test fun channelsDoNotSuppressPurposeOrOverrideNegativeEvidence() {
        for (memo in listOf("消费","商户消费","扫码付款","快捷支付","运单号 SF123456789","支付宝快捷支付","微信支付 · 订单消费")) {
            assertEquals(memo,"通讯/快递",CategoryRules.classify("顺丰速运",BankReceipt.categoryEvidence(memo,"EXPENSE"),false)?.text)
        }
        for (product in listOf("顺丰包邮","免运费","货到付款","含运费险")) {
            assertNotEquals("通讯/快递",CategoryRules.classify("顺丰速运","交易详情\n$product\n付款方式 云闪付",false)?.text)
        }
        for (label in listOf(null,"其他","其他收入","消费","支付","扫码付款","支付宝快捷支付","云闪付","未分类","交易渠道：微信支付"))
            assertFalse(ImportCategoryHints.reusableLabel(label))
        assertTrue(ImportCategoryHints.reusableLabel("超市便利"))
    }
}
