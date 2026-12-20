package kapi.core.auto

import kapi.core.llm.Direction
import org.junit.Assert.*
import org.junit.Test

class AlipayCollectionReceiptTest {
    private val pkg=AlipayPaymentResult.PACKAGE
    private val web="com.alipay.mobile.nebulax.xriver.activity.XRiverActivity"
    private val receipt="""く账单详羊惰
**甲
+1,234.00
交易戌功
创建时间 2025-12-18 09:10:11
收款方式 账户余颜>
商品说明 收线码收款
服务详情
支付宝商家服务-收款记录
查看详情
收款明细|顾客画像|有奖励
更多
账单管理 我的消费图鉴少
账单分类 |收入>
标签 请选摔>
¥使用记账本,查看自定义分类、标签统计
计入收支
备注 添加>"""
    private fun accept(raw:String)=WalletOcrPolicy.acceptedForWindow(pkg,web,"",raw,true)
    @Test fun qrCreditIsOnlyReviewableAndPreservesPayerAndCreationClock() {
        val clean=receipt.replace("详羊惰","详情").replace("交易戌功","交易成功")
            .replace("余颜","余额").replace("收线码","收钱码")
        for(raw in listOf(receipt,clean)) {
            val result=accept(raw)
            assertNotNull(raw,result)
            val e=ReceiptEvidence.evaluate(pkg,result!!)
            assertTrue(e.requiresReview)
            assertEquals(Direction.INCOME,e.parsed!!.direction)
            assertEquals(123400L,e.parsed!!.best!!.amountMinor)
            assertEquals("**甲",e.parsed!!.merchant)
            assertEquals("CREATION",e.time!!.source)
            assertNull(e.time!!.paidAt)
            assertTrue(e.reviewFields.containsAll(listOf(ReceiptEvidence.Field.MERCHANT,ReceiptEvidence.Field.PAYMENT_TIME)))
            assertEquals(ReceiptEvidence.Confidence.UNVERIFIED,e.fact(ReceiptEvidence.Field.MERCHANT).confidence)
            assertNull(CategoryRules.classify("**工资",result,true))
            assertEquals(result,accept(result))
        }
        assertEquals(accept(clean),accept(receipt))
        val small=accept(receipt.replace("1,234.00","12.03").replace("**甲","*山"))!!
        assertEquals(1203L,ReceiptEvidence.evaluate(pkg,small).parsed!!.best!!.amountMinor)
    }
    @Test fun partialAndConflictingScreensCannotUseMerchantCreditRecovery() {
        for(remove in listOf("交易戌功","收线码收款","支付宝商家服务","收款明细","账单分类","收入","创建时间","收款方式","**甲"))
            assertNull(remove,accept(receipt.replace(remove,"")))
        for(change in listOf(receipt.replace("+","-"),receipt.replace("+",""),receipt.replace("1,234","5,00"),
            receipt.replace("交易戌功","交易失败"),receipt.replace("交易戌功","交易处理中"),
            receipt.replace("收入","支出"),receipt.replace("12-18","13-18"),receipt.replace("**甲","游戏商城")))
            assertNull(change,accept(change))
        for(extra in listOf("已退款","交易失败","当前状态 待收款","付款方式 信用卡","+120.00","收款方式 银行卡","账单列表","发送给朋友"))
            assertNull(extra,accept(receipt+"\n"+extra))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,web,"",receipt,false))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,"ImageGallery","",receipt,true))
        assertNull(WalletOcrPolicy.accepted(WechatPaymentResult.PACKAGE,receipt))
    }
}
