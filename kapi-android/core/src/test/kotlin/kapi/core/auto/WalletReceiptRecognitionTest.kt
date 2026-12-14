package kapi.core.auto

import kapi.core.llm.Direction
import org.junit.Assert.*
import org.junit.Test

class WalletReceiptRecognitionTest {
    private val wx=WechatPaymentResult.PACKAGE
    private val ali=AlipayPaymentResult.PACKAGE
    private val invoice="账单详情\n-20.00\n交易成功\n支付时间 2026-11-03 15:02:08\n付款方式 零钱\n交易号 2026110322000000000000000001"
    private val partial=invoice+"\n收款方全称 悦味餐厅\n交易状态：部分退款\n退款金额：￥5.00"

    @Test fun negativeStatusSurvivesSuccessTitleAmountAndBothFieldOrders() {
        for(pkg in listOf(wx,ali))for(status in listOf("待支付","付款失败","支付失败 ￥20.00","订单已关闭","交易已关闭","等待付款","交易处理中","未付款","已退款","全额退款")) {
            for(line in listOf("支付状态：$status","当前交易状态 $status","交易状态\n$status","$status\n状态")) {
                val raw=invoice+"\n商户名称 悦味餐厅\n"+line
                assertEquals(raw,ReceiptEvidence.Reason.NOT_SETTLED,ReceiptEvidence.evaluate(pkg,raw).reason)
                assertNull(raw,WalletOcrPolicy.accepted(pkg,raw))
            }
        }
    }
    @Test fun namesAndNotesDoNotBecomePaymentStates() {
        for(line in listOf("备注\n待支付","商品说明 支付失败","处理进度 银行处理中","备注：待付款")) {
            val raw=invoice+"\n收款方全称：支付失败科技有限公司\n"+line
            val e=ReceiptEvidence.evaluate(ali,raw)
            assertTrue(line,e.canPrompt)
            assertEquals("支付失败科技有限公司",e.parsed?.merchant)
        }
        assertFalse(ReceiptEvidence.evaluate(ali,invoice.replace("交易成功","备注\n支付成功")).canPrompt)
    }
    @Test fun paymentAndSeparateRefundKeepDifferentDirectionsAndTimes() {
        val refund="退款详情\n+0.10\n当前状态：退款成功\n商户全称：微信转账退款\n退款时间：2026-10-02 14:20:22\n退款方式：零钱\n微信支付交易单号：123456789012345678"
        val e=ReceiptEvidence.evaluate(wx,refund)
        assertTrue(e.toString(),e.canPrompt);assertEquals(Direction.INCOME,e.parsed?.direction)
        assertEquals(10L,e.parsed?.best?.amountMinor);assertEquals("REFUND",e.time?.source)
        assertEquals("退款",CategoryRules.classify(e.parsed?.merchant,e.text,true)?.text)
        assertFalse(ReceiptEvidence.evaluate(wx,refund.replace("+0.10","-0.10")).canPrompt)
        assertFalse(ReceiptEvidence.evaluate(wx,refund.replace("退款成功","退款处理中")).canPrompt)
    }
    @Test fun partialRefundRetainsGrossDebitForManualReviewOnly() {
        for(raw in listOf(partial,partial.lines().reversed().joinToString("\n"),
            partial.replace("交易成功\n",""),partial.replace("退款金额：￥5.00","退款金额\n5.00"))) {
            val e=ReceiptEvidence.evaluate(ali,raw)
            assertTrue(e.toString(),e.canPrompt);assertTrue(e.requiresReview)
            assertEquals(Direction.EXPENSE,e.parsed?.direction);assertEquals(2000L,e.parsed?.best?.amountMinor)
            assertEquals("PAYMENT",e.time?.source);assertTrue(ReceiptEvidence.Field.STATUS in e.reviewFields)
            assertEquals(ReceiptEvidence.evaluate(ali,invoice).identity,e.identity)
            assertNotNull(WalletOcrPolicy.accepted(ali,raw))
        }
    }
    @Test fun neverInferPartialFromUnrelatedOrConflictingValues() {
        for(bad in listOf(partial+"\n-6.00",partial+"\n+5.00",partial.replace("￥5.00","￥25.00"),
            partial.replace("￥5.00","￥20.00"),partial.replace("退款金额","预计退款"),partial.replace("-20.00","+20.00"),
            partial.replace("支付时间","创建时间"),partial+"\n交易状态 待支付",partial+"\n退款金额 2.00")) {
            assertFalse(bad,ReceiptEvidence.evaluate(ali,bad).canPrompt)
        }
    }
    @Test fun labelsCanBeReversedAndFundingAndProductAreNotMerchants() {
        val body="交易成功\n-20.00\n示例公司\n收款方全称\n零钱\n付款方式"
        assertEquals("示例公司",WalletReceiptRecognition.merchant(ali,body.lines(),"零钱",2000).name)
        val raw="账单详情\n-20.00\n交易成功\n支付时间\n2026-11-03 15:02:08\n商品说明\n蛋糕\n收款方全称\n示例公司\n付款方式\n零钱"
        for(t in listOf(raw,raw.lines().reversed().joinToString("\n"))) {
            val e=ReceiptEvidence.evaluate(ali,t)
            assertTrue(e.canPrompt);assertEquals("示例公司",e.parsed?.merchant)
        }
    }
    @Test fun navigationIsNotAFoodMerchantButServiceInARealNameIsValid() {
        val raw=invoice.replace("账单详情","交易详情\n悦味餐厅")+"\n商户名称：服务"
        assertEquals("悦味餐厅",ReceiptEvidence.evaluate(wx,raw).parsed?.merchant)
        val missing=ReceiptEvidence.evaluate(wx,raw.replace("悦味餐厅\n",""))
        assertNull(missing.parsed?.merchant);assertTrue(missing.requiresReview)
        assertEquals("悦味餐饮服务有限公司",ReceiptEvidence.evaluate(wx,invoice+"\n商户名称：悦味餐饮服务有限公司").parsed?.merchant)
    }
    @Test fun conflictingNamesDoNotSilentlyPickTheFirst() {
        val raw=invoice+"\n收款方全称：示例餐厅\n商户名称：示例超市"
        val e=ReceiptEvidence.evaluate(ali,raw)
        assertNull(e.parsed?.merchant);assertTrue(e.requiresReview)
        assertEquals(ReceiptEvidence.Confidence.CONFLICT,e.fact(ReceiptEvidence.Field.MERCHANT).confidence)
        assertEquals("示例餐厅",ReceiptEvidence.evaluate(ali,raw.replace("示例超市","示例餐厅")).parsed?.merchant)
    }
    @Test fun statusOnTheFourthLineAndARealStoreTitleSurviveOcr() {
        val raw=invoice.replace("账单详情","账单详情\n悦味餐厅")+"\n收款方全称：示例餐饮有限公司"
        val ocr=requireNotNull(WalletOcrPolicy.accepted(ali,raw))
        assertEquals("悦味餐厅",ReceiptEvidence.evaluate(ali,ocr).parsed?.merchant)
    }
    @Test fun failureMustNotHijackAnotherPackageOrCreateASession() {
        assertFalse(WalletReceiptRecognition.status("other",listOf("待支付")).blocked)
        val session=ReceiptSession()
        assertNull(session.detail(ali,1,invoice+"\n支付状态 待支付",0,false))
        assertNull(WalletOcrPolicy.acceptedForWindow(ali,"AlipayBillActivity",invoice+"\n支付状态 待支付",invoice))
    }

    @Test fun visibleHeadingAndLegalNameCoexistButRepeatedDifferentStoresConflict() {
        val raw=invoice.replace("账单详情","交易详情\n面包店(东街店)")+"\n商户全称 东街食品有限公司"
        val text=requireNotNull(WalletOcrPolicy.accepted(wx,raw))
        assertEquals("面包店(东街店)",ReceiptEvidence.evaluate(wx,text).parsed?.merchant)
        assertTrue(WalletReceiptRecognition.hasMerchantConflict(invoice+"\n商户名称 悦味餐厅\n商户名称 示例超市"))
        assertFalse(ReceiptEvidence.evaluate(ali,invoice.replace("-20.00","20.00").replace("交易成功","已退款")).canPrompt)
        assertNull(WalletReceiptRecognition.originalPayment(partial.replace("交易状态：部分退款","备注\n部分退款")))
    }

    @Test fun degradedDateStillNeedsAnIndependentWalletDebitRateAndPrice() {
        val raw="示例商城\n-302.00\n标价 45.16 USD\n汇率 1美元=6.68733人民币\n当前状态 支付成功\n支付时间 日期未读清\n支付方式 零钱\n交易单号 4500000000202611030000000001\n收单机构 支付服务公司\n商户单号 XP12345678901234"
        val e=ReceiptEvidence.evaluate(wx,raw)
        assertEquals(e.reason.name,ReceiptEvidence.Verdict.REVIEW,e.verdict)
        assertTrue(ReceiptEvidence.Field.PAYMENT_TIME in e.reviewFields)
        assertEquals(30200L,e.parsed?.best?.amountMinor)
        for(bad in listOf(raw.substringBefore("交易单号"),raw.substringBefore("商户单号"),raw.replace("收单机构","说明"),raw.replace("-302","302"),raw.replace("支付成功","待支付"),
            raw.replace("汇率 1美元=6.68733人民币",""),raw.replace("支付方式 零钱",""),"商品详情\n"+raw))
            assertFalse(bad,ReceiptEvidence.evaluate(wx,bad).canPrompt)
    }

    @Test fun standaloneStatusBeforeMethodDoesNotBelongToTheMethod() {
        assertTrue(WalletReceiptRecognition.status(ali,listOf("交易成功","待支付","付款方式","余额")).blocked)
        assertEquals("交易成功",WalletReceiptRecognition.status(ali,listOf("交易成功","付款方式","余额")).settled)
    }

    @Test fun transferRefundWithOcrSpacesAndWrapKeepsItsEntireIdentity() {
        val id="132100005020261021012345678901234567890"
        val screen="X 账单\n转账-退款\n+0.10\n退款状态 已退款\n退款时间 2026年10月21日 19:54:24\n退款方式 中国银行储蓄卡(0000)\n退款单号 $id\n原订单 查看原订单\n本服务由财付通提供"
        val broken=id.take(20)+" "+id.substring(20,31)+"\n"+id.drop(31)
        val web="com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI"
        for(n in listOf(id,broken,broken.replace(" ",""),"\n"+broken)) {
            val raw=screen.replace("单号 $id","单号"+(if(n.startsWith("\n"))n else " $n"))
            val text=requireNotNull(WalletOcrPolicy.acceptedForWindow(wx,web,"",raw,true))
            assertEquals("WECHAT_TXN:$id",PaymentId.importIdentity(text))
            assertEquals("微信转账退款",kapi.core.llm.LocalTextParser.parse(text)?.best?.merchant)
        }
        for(n in listOf("$id $id","$id\n$id","$id\n退款单号 ${id.dropLast(1)}1",broken+"X",broken+"\n123")) {
            assertNull(WalletRefundReceipt.read(screen.replace(id,n)))
        }
        assertNull(WalletRefundReceipt.read(screen.replace(id,broken).replace("原订单 查看原订单","余额")))
    }

    @Test fun reversedAlipayStoreAndServiceDoNotInheritLegalNameCategory() {
        val raw="账单详情\n返回\n开关\n计入收支\n游戏充值\n为您推荐\n请选择\n标签\n文化休闲\n账单分类\n账单管理\n更多\n示例数码科技有限公司\n收款方全称\n立即领取7积分\n支付奖励\n示例必火推广\n商品说明\n招商银行储蓄卡(0000)\n付款方式\n2026-12-13 10:26:29\n支付时间\n交易成功\n支出100元\n示例弹幕网"
        val parsed=ReceiptEvidence.evaluate(ali,raw)
        assertTrue(parsed.canPrompt)
        assertEquals("示例弹幕网",parsed.parsed?.merchant)
        val visual="商户全称：示例弹幕网\n$raw"
        assertEquals("示例弹幕网",ReceiptEvidence.evaluate(ali,visual).parsed?.merchant)
        assertFalse(WalletReceiptRecognition.hasMerchantConflict(visual))
        assertTrue(WalletReceiptRecognition.hasMerchantConflict("商户全称：另一家\n$raw"))
        for(name in listOf("示例弹幕网","示例数码科技有限公司")) {
            assertNull(CategoryRules.classify(name,raw,false))
            assertTrue(CategoryRules.candidates(name,raw,false).isEmpty())
        }
        assertEquals("示例数码科技有限公司",ReceiptEvidence.evaluate(ali,raw.replace("示例弹幕网","服务")).parsed?.merchant)
        assertEquals("数码",CategoryRules.classify("示例弹幕网",raw.replace("示例必火推广","手机壳"),false)?.minor)
    }

    @Test fun bankRefundProgressWithAnEstimateAndCreationTimeIsNotAnArrival() {
        val raw="账单详情\n退款进度\n提交银行处理\n银行处理中\n银行处理成功\n银行已受理，预计在2026年12月15日入账\n信用卡分期\n退款方式\n2026-12-13 16:44:43\n创建时间\n退款成功\n428.22元\n示例店"
        assertFalse(ReceiptEvidence.evaluate(ali,raw).canPrompt)
        assertNull(WalletOcrPolicy.accepted(ali,raw))
    }
}
