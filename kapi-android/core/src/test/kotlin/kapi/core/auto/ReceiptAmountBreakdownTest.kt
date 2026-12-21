package kapi.core.auto

import kapi.core.llm.LocalTextParser
import org.junit.Assert.*
import org.junit.Test

class ReceiptAmountBreakdownTest {
    private val utility = """账单详情
全部账单
示例水务集团
-125.80
交易成功
订单金额
130.80
红包
-5.00
创建时间
2026-01-12 16:02:03
付款方式
余额宝
缴费说明
水费-示例公司
户号
测试甲
支付奖励
立即领取8积分
更多
账单管理
账单分类
充值缴费
为您推荐
游戏充值
计入收支"""

    @Test fun utilityBreakdownKeepsOneDebitAndReviewsOnlyTheCreationTime() {
        val pkg=AlipayPaymentResult.PACKAGE
        for (variant in listOf(utility, utility.replace("-125.80","支出125.80元"),
            utility.replace("红包","商家优惠券"), utility.replace("红包\n-5.00","专属补贴\n-1.00\n红包\n-4.00"),
            utility.replace("水务","电力").replace("水费","电费"),
            utility.replace("订单金额\n","订单金额 ").replace("红包\n","红包 ").replace("创建时间\n","创建时间 ")
                .replace("付款方式\n","付款方式 "))) {
            for(raw in listOf(variant,variant.lines().reversed().joinToString("\n"))) {
                val breakdown=checkNotNull(ReceiptAmountBreakdown.read(raw))
                assertEquals(13080L,breakdown.originalMinor)
                assertEquals(500L,breakdown.adjustmentsMinor.sum())
                assertEquals(12580L,breakdown.paidMinor)
                val decision=WalletPageRules.evaluate(pkg,raw)
                assertEquals(WalletPageRules.Scene.MERCHANT,decision.scene)
                val result=checkNotNull(decision.evidence)
                assertEquals(ReceiptEvidence.Verdict.REVIEW,result.verdict)
                assertEquals(setOf(ReceiptEvidence.Field.PAYMENT_TIME),result.reviewFields)
                assertEquals("CREATION",result.time?.source)
                assertNull(result.time?.paidAt)
                assertEquals("EXPENSE",result.parsed?.direction?.name)
                assertEquals(listOf(12580L),result.parsed?.amountsMinor)
                assertEquals(variant.lines()[2],result.parsed?.merchant)
                assertEquals(CategoryRules.Path("居住","水电燃气"),CategoryRules.classify(result.parsed?.merchant,raw,false))
            }
        }
        val paid=ReceiptEvidence.evaluate(pkg,utility.replace("创建时间","支付时间"))
        assertEquals("PAYMENT",paid.time?.source)
        assertEquals(ReceiptEvidence.Verdict.READY,paid.verdict)
    }

    @Test fun utilityAmountMustBeVisibleAndExactAndBelongToOneCompletedDebit() {
        for (bad in listOf(utility.replace("130.80","130.81"),utility.replace("-5.00","+5.00"),
            utility.replace("-125.80\n",""),utility.replace("交易成功","交易失败"),
            utility.replace("交易成功","等待付款"),utility.replace("余额宝\n",""),
            utility.replace("水费-示例公司\n",""),utility.replace("交易成功","退款成功"),
            utility.replace("创建时间","创建日期"),utility.replace("01-12","02-30"),
            utility.replace("红包","红包说明"),utility.replace("户号","对方账户"),
            utility.replace("余额宝","美元账户"),"账单列表\n筛选\n"+utility,
            utility+"\n另一笔\n-5.00",utility+"\n交易成功\n-10.00")) {
            assertNull(bad,ReceiptAmountBreakdown.read(bad))
            assertFalse(bad,ReceiptEvidence.evaluate(AlipayPaymentResult.PACKAGE,bad).canPrompt)
        }
    }

    @Test fun ocrAndNativeKeepTheSameSectionAndIgnoreOnlyDecoration() {
        val pkg=AlipayPaymentResult.PACKAGE
        val image=utility.replace("账单详情\n全部账单","く账单详惰 全部账单")
            .replace("订单金额\n","订单金颜 ").replace("红包\n","红包 ").replace("创建时间\n","创建时间 ")
            .replace("付款方式\n余额宝","付款方式 余领宝>").replace("缴费说明\n","缴费说明 ")
            .replace("户号\n","户号 ").replace("支付奖励\n立即领取8积分","支付奖励 已领取")
        val window="com.alipay.mobile.nebulax.xriver.activity.XRiverActivity"
        val frame=WalletOcrPolicy.inspectForWindow(pkg,window,"",image,true)
        assertTrue(frame.reason.name,frame.accepted)
        assertEquals("余额宝",frame.evidence.fact(ReceiptEvidence.Field.ACCOUNT).value)
        val section=checkNotNull(ReceiptAmountBreakdown.utilitySection(utility))
        assertEquals(section,ReceiptAmountBreakdown.utilitySection(utility.lines().reversed().joinToString("\n")))
        assertEquals(section,ReceiptAmountBreakdown.utilitySection(frame.evidence.text))
        assertNotEquals(section,ReceiptAmountBreakdown.utilitySection(utility.replace("测试甲","测试乙")))
        assertNotEquals(section,ReceiptAmountBreakdown.utilitySection(utility.replace("余额宝","账户余额")))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,"ImageGallery","",image,true))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,window,"",image.replace("130.80","130.88"),true))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,window,"",image.replace("户号","其他"),true))
    }

    @Test fun repeatedCompanyTextCanOnlyCorroborateAnIdenticalCustomer() {
        val page=utility.replace("示例公司","示例****测试股份有限公司")
            .replace("测试甲","测试甲****测试股份有限公司")
        val misread=page.replaceFirst("股份有限公司","服份有限\n公司")
        val key=checkNotNull(ReceiptAmountBreakdown.utilitySection(page))
        assertEquals(key,ReceiptAmountBreakdown.utilitySection(misread))
        assertNotEquals(key,ReceiptAmountBreakdown.utilitySection(misread.replace("测试甲","测试乙")))
        assertNotEquals(key,ReceiptAmountBreakdown.utilitySection(misread.replaceFirst("测试服","其他服")))
        assertNotEquals(key,ReceiptAmountBreakdown.utilitySection(misread.replace("测试股份有限公司","测试服份有限公司")))
    }

    @Test fun familiarDiscountLabelsNeverHideAnotherDebitWithTheSameValue() {
        for(label in listOf("支付遇财神","优惠","立减金","品牌补贴")) {
            val raw=receipt(label)+"\n另一条\n-0.08"
            assertNull(raw,ReceiptAmountBreakdown.read(raw))
            assertTrue(raw,PaymentShape.inspect(raw.lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.ManyTransactions)
        }
    }
    private fun receipt(campaign:String="支付遇财神")="账单详情\n全部账单\n嫂子饺子店\n支出140.92元\n交易成功\n管理极速付款\n极速付款\n订单金额\n141.00\n$campaign\n-0.08\n支付时间\n2026-10-28 13:47:36\n付款方式\n余额宝\n商品说明\n盘龙区嫂子饺子店（个体工商户）-支付宝\n支付奖励\n立即领取9积分\n收款方全称\n盘龙区嫂子饺子店（个体工商户）"
    @Test fun renamedCampaignNeedsIndependentExactReconciliationInBothOrders() {
        for(name in listOf("支付遇财神\ue601","商家让利","品牌专享补贴","随机立享金"))for(text in listOf(receipt(name),receipt(name).lines().reversed().joinToString("\n"))) {
            assertEquals(14092L,ReceiptAmountBreakdown.read(text)?.paidMinor)
            assertTrue(PaymentShape.inspect(text.lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.OneTransaction)
            assertEquals(listOf(14092L),LocalTextParser.parse(text)?.amountsMinor)
            assertTrue(PaymentGate.screenVerdict(text,AlipayPaymentResult.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
        }
    }
    @Test fun screenshotRowsUseSameReconciledAmount() {
        val raw=receipt().replace("账单详情\n全部账单","账单详情 全部账单").replace("支出140.92元","-140.92")
            .replace("订单金额\n141.00","订单金额 141.00").replace("支付遇财神\n-0.08","支付遇财神 -0.08")
            .replace("支付时间\n2026","支付时间 2026")
        assertNotNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw))
        assertEquals(14092L,LocalTextParser.parse(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw))?.best?.amountMinor)
    }
    @Test fun inconsistentOrIncompleteEvidenceNeverMakesADiscount() {
        val good=receipt()
        for(bad in listOf(good.replace("-0.08","-0.09"),good.replace("141.00","142.00"),good.replace("交易成功","等待付款"),good.replace("支付时间","创建日期"),good.replace("订单金额","相关金额"),good.replace("-0.08","+0.08"),"聊天记录\n"+good,good+"\n另一笔\n支出20.00元\n交易成功",good+"\n-22.00",good+"\n另一条\n-0.08",good.replace("余额宝","USD 美元账户")))assertNull(bad,ReceiptAmountBreakdown.read(bad))
        assertTrue(PaymentShape.inspect(good.replace("-0.08","-0.09").lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.ManyTransactions)
    }
}
