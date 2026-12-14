package kapi.core.llm

import kapi.core.auto.CategoryRules
import kapi.core.auto.PaymentGate
import kapi.core.auto.PaymentShape
import kapi.core.auto.NoteComposer
import org.junit.Assert.*
import org.junit.Test

class MerchantChromeRegressionTest {
    private val now = 1791723600000L
    @Test fun incompleteReceiptNeverStoresServiceOrMembershipAsMerchant() {
        for (label in listOf("服务", "会员", "账单服务")) {
            val text="$label\n-69.00\n当前状态\n支付成功\n支付时间\n2026年10月11日 12:00:00\n商品\n示例商家·牛排西餐厅-美团App"
            for (raw in listOf(text,text.lines().reversed().joinToString("\n"))) {
                assertNotEquals(label,LocalTextParser.parse(raw,now)!!.best!!.merchant)
                assertNotEquals(label,ScreenshotBillParser.parse(raw,now)!!.best!!.merchant)
            }
        }
    }
    @Test fun completeWechatReceiptKeepsMerchantInBothNodeOrders() {
        val text="美团\n-69.00\n当前状态\n支付成功\n支付时间\n2026年10月11日 12:00:00\n商品\n示例商家·牛排西餐厅-美团App\n支付方式\n中国银行储蓄卡(0000)\n账单服务\n本服务由财付通提供"
        for (raw in listOf(text,text.lines().reversed().joinToString("\n"))) {
            val draft=LocalTextParser.parse(raw,now)!!.best!!
            assertEquals("美团",draft.merchant);assertEquals(6900L,draft.amountMinor)
            assertEquals(Direction.EXPENSE,draft.direction)
        }
    }
    @Test fun merchantBrandsContainingChromeWordsRemainValid() {
        assertEquals("海底捞会员店",LocalTextParser.parse("海底捞会员店\n-69.00\n当前状态 支付成功",now)!!.best!!.merchant)
        assertEquals("美团服务中心",LocalTextParser.parse("美团服务中心\n-69.00\n当前状态 支付成功",now)!!.best!!.merchant)
    }
    @Test fun screenshotDecorationAndKnownBrandRequireIndependentEvidence() {
        val text="く账单详情\n哈逻出行>\n-2.50\n交易成功\n支付时间 2026-10-11 19:57:31\n付款方式 平安银行储蓄卡(5678)>\n|收款方全称 上海哈哩普惠科技有限公司\n交易详情\n2026-10-11 19:50 1助力车\n|共1件"
        assertEquals("哈啰出行",ScreenshotBillParser.parse(text,now)!!.best!!.merchant)
        val normalized=ScreenshotBillParser.normalize(text)
        assertEquals(PaymentGate.Verdict.LooksLikePayment,PaymentGate.screenVerdict(normalized))
        assertEquals(CategoryRules.Path("交通","共享单车"),CategoryRules.classify("哈啰出行",normalized,false))
        assertEquals("哈逻出行",ScreenshotBillParser.parse(text.replace("上海哈哩普惠科技有限公司","无关商户有限公司"),now)!!.best!!.merchant)
        assertEquals("哈逻出行",ScreenshotBillParser.parse(text.replace("1助力车","其他商品"),now)!!.best!!.merchant)
    }
    @Test fun helloReceiptWithRewardsAndRecommendationStillPassesGates() {
        val text="账单详情\n联系商家\n哈啰出行\n-2.50\n交易成功\n支付时间\n2026-10-11 19:57:31\n付款方式\n平安银行储蓄卡(5678)\n温馨提示\n对此订单有疑问，点击此处查询\n支付奖励\n立即领取2积分\n收款方全称\n上海哈啰普惠科技有限公司\n交易详情\n哈啰\n订单完成\n2026-10-11 19:50 助力车\n共1件\n2026-10-11 19:50:40\n更多\n账单管理\n账单分类\n交通出行\n标签\n请选择\n为您推荐\n共享单车\n骑行"
        for (raw in listOf(text,text.lines().reversed().joinToString("\n"))) {
            assertTrue(PaymentShape.inspect(raw.lines().map{PaymentShape.Node(it)}) is PaymentShape.Verdict.OneTransaction)
            assertEquals(PaymentGate.Verdict.LooksLikePayment,PaymentGate.screenVerdict(raw))
            val draft=LocalTextParser.parse(raw,now)!!.best!!
            assertEquals(250L,draft.amountMinor);assertEquals(Direction.EXPENSE,draft.direction)
        }
        for (raw in listOf(text, text.lines().reversed().joinToString("\n"), text.replace("助力车\n共1件", "助力车 共1件"))) {
            assertEquals("助力车", NoteComposer.productText(raw))
            assertEquals(CategoryRules.Path("交通","共享单车"),CategoryRules.classify("哈啰出行",raw,false))
        }
        assertEquals("上海哈啰普惠科技有限公司",LocalTextParser.parse(text,now)!!.best!!.merchant)
        assertEquals("哈啰出行",ScreenshotBillParser.parse(text,now)!!.best!!.merchant)
        assertEquals(CategoryRules.Path("交通","共享单车"),CategoryRules.classify("哈啰出行","商品说明\n助力车",false))
    }
}
