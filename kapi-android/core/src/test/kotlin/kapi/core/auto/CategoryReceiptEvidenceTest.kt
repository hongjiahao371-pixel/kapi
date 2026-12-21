package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class CategoryReceiptEvidenceTest {
    private val shop="青城北路店"
    private val cash=listOf("商户全称：$shop",shop,"-22.00","当前状态 支付成功",
        "支付时间 2026-02-01 11:03:00","商品 收银银收款","商户全称 云河区陈记餐饮店(个体工商户户)",
        "收单机构 城南支付有限公司","支付方式 零钱通").joinToString("\n")

    @Test fun legalTradeOnlyFillsGenericRegisterReceipts() {
        assertEquals("餐饮",CategoryRules.classify(shop,cash,false)?.text)
        assertEquals("日用/便利店",CategoryRules.classify(shop,cash.replace("餐饮店","便利店"),false)?.text)
        assertEquals("购物/数码",CategoryRules.classify(shop,cash.replace("收银银收款","蓝牙耳机"),false)?.text)
        assertNull(CategoryRules.classify(shop,cash,true))
        val reversed=listOf("支付成功","当前状态","2026-02-01 11:03:00","支付时间",
            "收银收款","商品","示例区山河餐饮店（个体工商户）","商户全称","零钱","支付方式").reversed().joinToString("\n")
        assertEquals("餐饮",CategoryRules.classify(shop,reversed,false)?.text)
    }

    @Test fun neverTreatCompanyProcessorOrAmbiguousOperatorAsItem() {
        listOf(cash.replace("商户全称 云河","收单机构 云河"),
            cash.replace("餐饮店(个体工商户户)","餐饮管理有限公司"),
            cash.replace("收银银收款","无具体商品"),
            cash.replace("支付成功","待付款"),
            cash+"\n商户全称 山谷药房(个体工商户)",
            cash+"\n对方账户 李同学",
            cash+"\n"+MerchantConsensus.OCR_REVIEW
        ).forEach { assertNull(it,CategoryRules.classify(shop,it,false)) }
    }

    @Test fun nameOnPersonalPaymentCodeNeverSuppliesPurpose() {
        val name="阿木奶茶"
        val text="账单详情\n$name\n-9.90\n交易成功\n商品说明 收线码收款\n收款方全称 *木(个人)\n账单分类 生活服务>"
        assertNull(CategoryRules.classify(name,text,false))
        assertTrue(CategoryRules.candidates(name,text,false).isEmpty())
        val ruled=text.replace("生活服务","数码电器")
        assertEquals("购物/数码",CategoryRules.classify(name,ruled,false)?.text)
        val learned=CategoryIntelligence.Learning("drink","HISTORY","人工归类",listOf("drink"))
        val input=CategoryIntelligence.Input(name,text,"EXPENSE")
        assertNull(CategoryIntelligence.decide(input,emptyList(),learned,null,emptyList()).categoryId)
        val rule=CategoryIntelligence.Rule("1","MERCHANT_EXACT",name,"my","EXPENSE")
        assertEquals("my",CategoryIntelligence.decide(input,listOf(rule),learned,null,emptyList()).categoryId)
    }

    @Test fun linkedWarehouseReferenceOnlySuggestsBroadShopping() {
        val text="$shop\n-19.99\n当前状态 支付成功\n商品 12345678912345678\n-北路店仓库\n商户全称 青城电子科技有限公司"
        assertNull(CategoryRules.classify(shop,text,false))
        assertEquals(listOf(CategoryRules.Path("购物")),CategoryRules.candidates(shop,text,false))
        assertTrue(CategoryRules.candidates(shop,text.replace("北路店仓库","西路店仓库"),false).isEmpty())
        assertTrue(CategoryRules.candidates(shop,text.replace("商品","备注"),false).isEmpty())
    }

    @Test fun conflictingMerchantCanSuggestOnlyCorroboratedProductType() {
        val raw="商品说明 林明鲜味锅贴订单\n账单分类 餐饮美食\n"+MerchantConsensus.OCR_REVIEW
        assertEquals("餐饮/正餐",CategoryRules.disputedProductCandidate("林鸣鲜味锅贴(河口店)",raw)?.text)
        assertNull(CategoryRules.disputedProductCandidate("林鸣面包",raw))
        assertNull(CategoryRules.disputedProductCandidate("林鸣锅贴",raw.replace("餐饮美食","日用百货")))
        assertNull(CategoryRules.disputedProductCandidate("林鸣锅贴",raw+"\n扫二维码付款-给林鸣锅贴"))
    }
}
