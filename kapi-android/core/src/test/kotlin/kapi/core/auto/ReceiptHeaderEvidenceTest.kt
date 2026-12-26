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
    private val compactRide = """く账单详羊情
哈喂 o联系商家
哈哩出行>
-2.50
交易成功
|支付时间 2026-10-11 19:57:31
付款方式 示例银行储蓋卡(0000) >
温馨提示 对此订单有疑问,点击此处查询〉
|支付奖励 立即领取2积分
收款方全称 上海哈四普惠料技有限公司
交易洋情
e,哈逻》 订单完成
2026-10-11 19:50 1助カ车
|共1件
2026-10-11 19:50:40
更多、
账单管理 已解锁"市內交通"贴组纸,去兑换好礼
账单分类 交通出行>
标签 请选择 >
为您推荐 共享单车 + 高骑行+"""

    @Test fun collapsedRidePreservesOnlyThePaymentTimestampAndMatchesTheCleanReceipt() {
        val clean = compactRide.replace("く账单详羊情", "账单详情")
        val expected = requireNotNull(WalletOcrPolicy.accepted(pkg, clean))
        val frame = WalletOcrPolicy.inspectForWindow(pkg, web, "", compactRide, true)
        assertTrue(frame.reason.name, frame.accepted)
        assertEquals(expected, frame.text)
        assertEquals(250L, frame.evidence.parsed?.best?.amountMinor)
        assertEquals("PAYMENT", frame.evidence.time?.source)
        assertEquals(1791719851000L, frame.evidence.time?.selectedAt)
        val item = kapi.core.llm.LocalTextParser.parse(frame.text!!)!!.best!!
        assertEquals("哈啰出行", item.merchant)
        assertEquals("交通/共享单车", CategoryRules.classify(item.merchant, frame.text, false)?.text)
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg, "ImageGallery", "", compactRide, true))
    }

    @Test fun singleDebitRecoveryDoesNotDependOnRideKeywords() {
        val shop = """〈账单详青情
联系商家
测试书店
-78.30
交易成功
支付时间 2026-10-11 19:57:31
付款方式 余额宝
商品说明 故事书
收款方全称 测试图书有限公司
账单管理
账单分类 文化教育"""
        for (raw in listOf(shop, shop.replace("联系商家\n", ""))) {
            val accepted = requireNotNull(WalletOcrPolicy.accepted(pkg, raw)) { raw }
            assertEquals(WalletOcrPolicy.accepted(pkg, raw.replace("〈账单详青情", "账单详情")), accepted)
        }
        for (bad in listOf(
            shop.replace("联系商家", "一段聊天"), shop.replace("测试书店", "交易详情"),
            shop.replace("交易成功", "交易失败"), shop.replace("支付时间", "创建时间"),
            shop.replace("19:57:31", "19:57"), shop.replace("付款方式 余额宝", "付款方式"),
            shop.replace("收款方全称 测试图书有限公司", "收款方全称"),
            shop.replace("账单管理", "账户余额"), shop.replace("账单分类", "类别"),
            shop.replace("账单分类 文化教育", "账单分类"), shop.replace("测试图书有限公司", "商品说明 故事书"),
            shop.replace("交易成功", "交易成功\n订单金额 88.30"), "$shop\n-5.00", "$shop\n另一笔 5.00",
            "$shop\n商家名称 测试二店", "$shop\n聊天记录", "$shop\n退款成功", "$shop\n请输入支付密码"
        )) {
            val rows = bad.lines()
            assertSame(bad, rows, ReceiptAmountBreakdown.recoverDetailHeader(rows))
            assertNull(bad, WalletOcrPolicy.accepted(pkg, bad))
        }
    }

    @Test fun corruptedLegalSuffixNeedsAnIndependentRideAndOrderBeforeAnyRecommendation() {
        for (other in listOf(
            compactRide.replace("上海哈四普惠料技有限公司", "无关商户有限公司"),
            compactRide.replace("e,哈逻》 订单完成", "别的品牌 订单完成"),
            compactRide.replace("1助カ车", "普通商品"),
            compactRide.replace("交易洋情", "为您推荐")
        )) {
            val raw = kapi.core.llm.ScreenshotBillParser.normalize(other)
            val normalized = kapi.core.llm.ScreenshotBillParser.normalizeMobilityProduct(raw)
            assertEquals("哈哩出行", kapi.core.llm.ScreenshotBillParser.verifiedHeading(normalized,250))
        }
    }
}
