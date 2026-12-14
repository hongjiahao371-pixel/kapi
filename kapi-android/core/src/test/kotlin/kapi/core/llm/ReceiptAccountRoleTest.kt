package kapi.core.llm

import kapi.core.auto.*
import org.junit.Assert.*
import org.junit.Test

class ReceiptAccountRoleTest {
    private fun text(income:Boolean,kind:String)=listOf("账单详情","返回","对此订单有疑问","发红包","为您推荐","转账红包","账单分类","我的消费图鉴","账单管理","更多",
        if(income) "收到${kind}红包" else "发${kind}红包","红包说明",if(income) "账户余额" else "中国银行储蓄卡(0000)",
        if(income) "收款方式" else "付款方式","2026-08-07 21:59:31","创建时间","交易成功","1.58元","测试朋友").joinToString("\n")
    @Test fun accountRolesOutrankNearbyKeywordsInBothTraversalOrders() {
        for(income in listOf(false,true))for(kind in listOf("普通","口令"))for(raw in listOf(text(income,kind),text(income,kind).lines().reversed().joinToString("\n"))) {
            val p=LocalTextParser.parse(raw,0)!!.best!!
            assertEquals(158L,p.amountMinor);assertEquals(if(income)Direction.INCOME else Direction.EXPENSE,p.direction)
            assertEquals(if(income) "红包" else "人情/红包",CategoryRules.classify(p.merchant,raw,income)?.text)
        }
    }
    @Test fun signedPeerHeaderOutranksPaymentAndNoteWords() {
        val raw="账单详情\n测试朋友\n+1.58\n交易成功\n创建时间 2026-08-07 21:59:31\n收款方式 账户余额\n红包说明 收到口令红包\n为您推荐 发红包+"
        assertEquals(Direction.INCOME,LocalTextParser.parse(raw,0)!!.direction)
        assertNotNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw))
    }
    @Test fun recommendationOrProductTextCannotManufactureAnAccountRole() {
        val raw="账单详情\n测试商店\n-1.58\n交易成功\n支付时间 2026-08-07 21:59:31\n付款方式 余额宝\n商品说明 收款方式与红包说明的使用教程\n为您推荐 收到口令红包"
        assertEquals(Direction.EXPENSE,LocalTextParser.parse(raw,0)!!.direction)
    }
}
