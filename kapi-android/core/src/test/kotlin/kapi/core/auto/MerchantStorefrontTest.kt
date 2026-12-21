package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class MerchantStorefrontTest {
    private val ali=AlipayPaymentResult.PACKAGE
    private val page="账单详情\n青山精品果汇南门店\n-16.17\n交易成功\n支付时间 2026-03-18 10:40:22\n付款方式 支付宝余额\n商品说明 青山精品果汇南门店\n收款方全称 西街零售店(个体工商户)"
    private fun read(raw:String)=ReceiptEvidence.evaluate(ali,raw)
    @Test fun removeOnlyDetachedHeadingNoise() {
        val title="北街馅饼馆"
        val clean=page.substringBefore("收款方").replace("青山精品果汇南门店",title)
        for(noisy in listOf("|$title","｜$title","│ $title","$title┃")) {
            val raw=clean.replaceFirst(title,noisy)
            val e=read(raw)
            assertEquals(raw,title,e.parsed?.merchant)
            assertEquals(1617L,e.parsed?.best?.amountMinor)
            assertEquals(read(clean).time?.selectedAt,e.time?.selectedAt)
            assertTrue(e.text.contains(ReceiptEvidence.normalize(noisy)))
            assertFalse(read(raw.replace("交易成功","交易失败")).canPrompt)
        }
        for(legal in listOf("A|B咖啡","|Cafe","|青山|","青山·东门店","面包&咖啡","青山(南街店)","丨青山书屋")) {
            assertEquals(legal,MerchantName.storefrontText(legal))
        }
        assertNull(read(clean.replaceFirst(title,"|付款方式")).parsed?.merchant)
    }
    @Test fun similarBranchNamesAreNotTypoSuggestions() {
        assertTrue(MerchantConsensus.possibleStoreTypo("示例生折","示例生鲜"))
        assertFalse(MerchantConsensus.possibleStoreTypo("示例书房(南街店)","示例书房(北街店)"))
        assertFalse(MerchantConsensus.possibleStoreTypo("示例书房南街店","示例书房北街店"))
        assertFalse(MerchantConsensus.possibleStoreTypo("示例生鲜一店","示例生鲜二店"))
    }
    @Test fun corroboratedAbbreviationNeverProvidesPaymentIdentity() {
        val e=read(page)
        val shop="青山精品果汇南门店"
        val old="青山水果精品"
        assertNull(e.identity)
        assertTrue(MerchantConsensus.corroboratedStoreUpdate(old,shop,e))
        for(other in listOf("青山水果北店","青山精品街","青山数码中心","青山精品果汇北门店",shop,"自定义别名"))
            assertFalse(other,MerchantConsensus.corroboratedStoreUpdate(other,shop,e))
        assertFalse(MerchantConsensus.corroboratedStoreUpdate(old,null,e))
        assertFalse(MerchantConsensus.corroboratedStoreUpdate(old,shop,read(page.replace("商品说明","备注"))))
        assertFalse(MerchantConsensus.corroboratedStoreUpdate(old,shop,read(page.replaceFirst("南门店","北门店"))))
        assertFalse(MerchantConsensus.corroboratedStoreUpdate(old,shop,read(MerchantConsensus.carryReview(page,true))))
    }
}
