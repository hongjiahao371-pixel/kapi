package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class PaymentPageIdentityTest {
    @Test fun monthlyListEndsVisitOnlyWithNavigationEvidence() {
        val bar="筛选交易\n查找交易\n收支统计"
        val row="2026年12月 支出￥10 收入￥22\n便利店 -10.00"
        for (list in listOf("账单\n$bar", "$bar\n$row", "账 单\n筛 选 交 易 查找交易")) {
            assertTrue(PaymentPageIdentity.isKnownNonDetail(list))
            assertFalse(PaymentPageIdentity.keepsReceiptSession(list,WechatPaymentResult.PACKAGE))
        }
        for (partial in listOf("账单\n加载中","账单\n查找交易",row,bar,"账单详情\n$bar\n$row",
            "交易 详情\n$bar\n$row","付款成功\n$bar\n$row","$bar\n$row\n支付时间 2026年12月14日")) {
            assertFalse(PaymentPageIdentity.isKnownNonDetail(partial))
        }
    }
    @Test fun receiptSessionSurvivesLoadingButEndsOnRealListsAndOtherApps() {
        val alipay="com.eg.android.AlipayGphone"
        assertTrue(PaymentPageIdentity.keepsReceiptSession("",alipay))
        assertTrue(PaymentPageIdentity.keepsReceiptSession("加载中\n返回",alipay))
        assertTrue(PaymentPageIdentity.keepsReceiptSession("账单详情\n交易成功",alipay))
        assertFalse(PaymentPageIdentity.keepsReceiptSession("账单\n全部\n支出\n收入\n搜索交易记录",alipay))
        assertFalse(PaymentPageIdentity.keepsReceiptSession("", "com.example.shop"))
    }
    private val bill="账单详情\n测试云盘\n支出25元\n交易成功\n支付时间\n2026-10-06 07:44:46\n付款方式\n测试银行卡\n商品说明\n网盘会员"
    @Test fun unrelatedRecommendationRedrawKeepsTheSession() {
        assertEquals(PaymentPageIdentity.key(bill,1000),PaymentPageIdentity.key(bill+"\n为您推荐\n游戏充值\n立即领取积分",5000))
    }
    @Test fun differentPaymentAmountsAndTimesStartDifferentSessions() {
        assertNotEquals(PaymentPageIdentity.key(bill,1000),PaymentPageIdentity.key(bill.replace("25元","26元"),1000))
        assertNotEquals(PaymentPageIdentity.key(bill,1000),PaymentPageIdentity.key(bill.replace("07:44:46","07:44:47"),1000))
    }
    @Test fun originalTransactionIdsRemainAuthoritative() {
        val a=bill+"\n交易号\n2026100622001234567890123456"
        val b=bill+"\n交易号\n2026100622001234567890123457"
        assertNotEquals(PaymentPageIdentity.key(a,1000),PaymentPageIdentity.key(b,1000))
    }
    @Test fun knownListIsDifferentFromAHalfLoadedDetail() {
        assertTrue(PaymentPageIdentity.isKnownNonDetail("账单\n全部\n支出\n收入\n搜索交易记录"))
        assertTrue(PaymentPageIdentity.isKnownNonDetail("全部\n支出\n转账\n退款\n订单\n搜索交易记录"))
        assertFalse(PaymentPageIdentity.isKnownNonDetail("加载中"))
        assertFalse(PaymentPageIdentity.isKnownNonDetail(bill))
    }
}
