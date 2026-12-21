package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class ReceiptHeaderEvidenceTest {
    private val pkg = AlipayPaymentResult.PACKAGE
    private val web = "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity"
    private val bill = """く账单详羊惰
示例供电集团
-42.50
交易成功
订单金额 48.00
活动补贴 -5.00
抵扣券 -0.50
创建时间 2026-05-12 08:26:49
付款方式 余额宝
缴费说明 电费
户号 测试甲
支付奖励 已领取
账单管理
账单分类 充值缴费"""

    @Test fun splitTitleRequiresIndependentSingleDebitProofAndPreservesCreationClock() {
        val normal = WalletOcrPolicy.inspectForWindow(pkg, web, "", bill.replace("く账单详羊惰", "账单详情"), true)
        assertTrue(normal.accepted)
        for (title in listOf("く账单详羊惰", "〈账单详青情 全部账单", "账单详忄清")) {
            val sample = bill.replace("く账单详羊惰", title).replace("订单金额", "订单金颜")
            val view = WalletOcrPolicy.inspectForWindow(pkg, web, "", sample, true)
            assertTrue(title, view.accepted)
            assertEquals(normal.text, view.text)
            assertEquals(4250L, view.evidence.parsed?.best?.amountMinor)
            assertEquals(setOf(ReceiptEvidence.Field.PAYMENT_TIME), view.evidence.reviewFields)
            assertEquals("CREATION", view.evidence.time?.source)
            assertNull(view.evidence.time?.paidAt)
            assertEquals(ReceiptAmountBreakdown.utilitySection(normal.evidence.text),
                ReceiptAmountBreakdown.utilitySection(view.evidence.text))
            assertNull(WalletOcrPolicy.acceptedForWindow(pkg, "ImageGallery", "", sample, true))
        }
    }

    @Test fun orderWithVerifiedSettlementCanRecoverTheSameNavigationError() {
        val shop = bill.replace("示例供电集团", "示例文具店")
            .replace("缴费说明 电费", "商品说明 笔记本")
            .replace("户号 测试甲", "收款方全称 示例文具店")
            .replace("创建时间", "支付时间")
            .replace("充值缴费", "日用百货")
        val fixed = ReceiptAmountBreakdown.recoverDetailHeader(shop.lines())
        assertEquals("账单详情", fixed.first())
        assertEquals(shop.lines().drop(1), fixed.drop(1))
        val window = WalletOcrPolicy.inspectForWindow(pkg, web, "", shop, true)
        assertTrue(window.accepted)
        assertEquals(4250L, window.evidence.parsed?.best?.amountMinor)
        val missing = shop.replace("支付时间", "创建时间").lines()
        assertSame(missing, ReceiptAmountBreakdown.recoverDetailHeader(missing))
    }

    @Test fun unrelatedAndAmbiguousHeadersStayBlocked() {
        for (bad in listOf(
            "聊天记录\n$bill", "账单列表\n$bill", "$bill\n另一笔\n-0.50",
            "$bill\n账单详情\n-8.00\n交易成功", "$bill\n交易失败",
            bill.replace("羊惰", "细表"), bill.replace("账单管理", "账户余额"),
            bill.replace("交易成功", "支付处理中"), bill.replace("订单金额", "未付金额"),
            bill.replace("户号", "更多"), bill.replace("48.00", "48.02"),
            bill.replace("付款方式", "收款方式"), bill.replace("05-12", "02-30"),
            bill.replace("抵扣券 -0.50", "另一笔 -0.50"),
        )) {
            val rows = bad.lines()
            assertSame(bad, rows, ReceiptAmountBreakdown.recoverDetailHeader(rows))
            assertFalse(bad, WalletOcrPolicy.inspectForWindow(pkg, web, "", bad, true).accepted)
        }
    }
}
