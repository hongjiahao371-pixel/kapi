package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class PaymentPageIdentityTest {
    @Test fun searchReturnEndsOnlyTheOldVisitEvenWithoutStatementTabs() {
        val pkg=AlipayPaymentResult.PACKAGE
        val search="com.alipay.android.phone.businesscommon.globalsearch.ui.MainSearchActivity"
        val picker="com.alipay.mobile.bill.list.ui.BillDateSelectionActivity"
        val receipt="账单详情\n合成小店\n-16.00\n交易成功\n支付时间 2026-07-15 10:11:05\n付款方式 余额"
        val one="扫收钱码付款-给某某1,234.00生活服务08月15日11点12分"
        val rows="$one\n早餐店8.50餐饮08月15日9点08分"
        for (owner in listOf(search,picker)) {
            assertTrue(PaymentPageIdentity.isStatementNavigation(pkg,owner,""))
            assertTrue(PaymentPageIdentity.isStatementNavigation(pkg,owner,one))
            assertFalse(WalletOcrPolicy.candidate(pkg,owner,one,true))
            assertNull(WalletOcrPolicy.acceptedForWindow(pkg,owner,one,receipt))
            assertFalse(PaymentPageIdentity.isStatementNavigation(pkg,owner,receipt))
            assertFalse(PaymentPageIdentity.isStatementNavigation(WechatPaymentResult.PACKAGE,owner,one))
        }
        assertTrue(PaymentPageIdentity.isStatementNavigation(pkg,"",rows))
        assertTrue(PaymentPageIdentity.isKnownNonDetail(rows))
        assertFalse(PaymentPageIdentity.keepsReceiptSession(rows,pkg))
        for (fragment in listOf(one,"正在加载","付款码","$receipt\n$rows","$one\n今天09月12日11点15分")) {
            assertFalse(PaymentPageIdentity.isStatementNavigation(pkg,"",fragment))
            assertFalse(PaymentPageIdentity.isKnownNonDetail(fragment))
        }
        assertFalse(PaymentPageIdentity.isStatementNavigation(pkg,"other.MainSearchActivity",one))
    }

    @Test fun wechatPaymentFeedDetailLinkIsNotAnOpenReceipt() {
        val menu="我的账单 支付服务 优惠"
        val link="微信支付\n合成商家\n使用零钱支付\n￥10.00\n交易详情"
        val feed="$link\n$menu"
        val daily="微信支付\n记账日报\n昨日支出\n昨日入账\n本月统计\n日报设置"
        assertTrue(PaymentPageIdentity.isKnownNonDetail("$daily\n商家\n交易详情"))
        assertFalse(PaymentPageIdentity.isKnownNonDetail(daily))
        assertFalse(PaymentPageIdentity.isKnownNonDetail("$daily\n交易详情\n当前状态 支付成功"))
        assertTrue(PaymentPageIdentity.isKnownNonDetail(feed))
        assertTrue(PaymentPageIdentity.isKnownNonDetail("微信支付\n记账日报\n昨日支出\n昨日入账\n$menu"))
        assertFalse(PaymentPageIdentity.keepsReceiptSession(feed,WechatPaymentResult.PACKAGE))
        assertNull(WalletOcrPolicy.accepted(WechatPaymentResult.PACKAGE,feed))
        for(partial in listOf(link,menu,"$link\n支付服务","微信支付\n$menu",
            "$feed\n交易单号 1234","$feed\n当前状态 支付成功","$feed\n支付时间 12:35",
            "$feed\n加载中","$feed\n退款详情","$feed\n$bill")) {
            assertFalse(PaymentPageIdentity.isKnownNonDetail(partial))
        }
    }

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
