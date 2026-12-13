package kapi.core.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletReceiptRecognitionTest {
    private val wechat = "com.tencent.mm"
    private val alipay = "com.eg.android.AlipayGphone"

    @Test fun authoritativeFailureWinsOverSuccessHeadline() {
        val r = WalletReceiptRecognition.inspect(wechat, """
            支付成功
            示例茶社
            -￥23.50
            支付状态：支付失败
            交易单号：synthetic-failure-a
        """.trimIndent())
        assertEquals(WalletReceiptRecognition.State.FAILED, r.state)
        assertNotNull(r.state.blockReason)
    }

    @Test fun failureAndAmountMayShareAHeadline() {
        val r = WalletReceiptRecognition.inspect(alipay, "付款失败 ￥59.00\n收款方：示例商店")
        assertEquals(WalletReceiptRecognition.State.FAILED, r.state)
    }

    @Test fun failedMerchantNameInsideASettledPageIsNotAStatus() {
        val r = WalletReceiptRecognition.inspect(alipay, """
            账单详情
            支付成功科技有限公司
            ￥59.00
            交易状态：支付成功
            收款方全称：支付失败科技有限公司
        """.trimIndent())
        assertEquals(WalletReceiptRecognition.State.SETTLED, r.state)
        assertEquals("支付失败科技有限公司", r.merchant)
    }

    @Test fun confirmedPaymentRespectsExplicitPendingOrRefundState() {
        val status = mapOf("等待付款" to WalletReceiptRecognition.State.PENDING,
            "交易已关闭" to WalletReceiptRecognition.State.FAILED,
            "已退款" to WalletReceiptRecognition.State.REFUNDED)
        for (vendor in listOf(wechat, alipay)) for ((line, value) in status) {
            val r = WalletReceiptRecognition.inspect(vendor, "支付成功\n-￥59.00\n当前状态\n$line")
            assertEquals(value, r.state)
            assertNotNull(r.state.blockReason)
        }
    }

    @Test fun sideNarrativeDoesNotDisableSettledPayment() {
        val r = WalletReceiptRecognition.inspect(alipay,
            "备注\n待付款\n交易成功\n银行处理中\n实付：￥20.00\n收款方：示例商店")
        assertEquals(WalletReceiptRecognition.State.SETTLED, r.state)
        assertEquals("示例商店", r.merchant)
    }

    @Test fun unknownWalletAndUnknownTemplateStillUseExistingParser() {
        val r = WalletReceiptRecognition.inspect("other.app", "支付失败 ￥59.00\n商户名称：示例商店")
        assertEquals(WalletReceiptRecognition.State.UNKNOWN, r.state)
        assertEquals("原商户", r.preferMerchant("原商户"))
        val legacy = WalletReceiptRecognition.inspect(wechat, "交易详情\n付款方式：零钱\n￥59.00")
        assertEquals(WalletReceiptRecognition.State.UNKNOWN, legacy.state)
        assertEquals("原商户", legacy.preferMerchant("原商户"))
    }

    @Test fun wechatUsesTitleBeforeAmountOnlyWithSettlementAndDetailFields() {
        val txt = "账单详情\n示例溪桥咖啡\n-￥23.50\n当前状态：支付成功\n付款方式\n零钱"
        val r = WalletReceiptRecognition.inspect(wechat, txt)
        assertEquals("示例溪桥咖啡", r.preferMerchant("零钱"))
        assertNull(WalletReceiptRecognition.inspect(alipay, txt).preferMerchant("零钱"))
        assertNull(WalletReceiptRecognition.inspect(wechat, txt.replace("当前状态：支付成功", "处理进度")).merchant)
    }

    @Test fun alipayUsesPayeeRatherThanProductValuesInEitherOrder() {
        val parts = listOf("商品说明\n示例生日蛋糕", "收款方全称\n示例谷风烘焙", "付款方式：银行卡")
        for (ordered in listOf(parts, parts.reversed())) {
            val txt = "支付成功\n￥49.00\n" + ordered.joinToString("\n")
            val r = WalletReceiptRecognition.inspect(alipay, txt)
            assertEquals("示例谷风烘焙", r.preferMerchant("示例生日蛋糕"))
        }
    }

    @Test fun merchantLabelIsPerWalletAndDoesNotReadFundingParty() {
        val txt = "交易成功\n￥23.50\n收款方全称：示例谷风烘焙\n付款账户：信用卡\n付款方：示例用户"
        assertEquals("示例谷风烘焙", WalletReceiptRecognition.inspect(alipay, txt).merchant)
        assertNull(WalletReceiptRecognition.inspect(wechat, txt).merchant)
        assertEquals("示例谷风烘焙", WalletReceiptRecognition.inspect(alipay, txt).preferMerchant("信用卡"))
    }

    @Test fun conflictsRemainUnknownInsteadOfPickingAProductOrMerchant() {
        val text = "支付成功\n￥20.00\n收款方全称：示例商家一\n商户名称：示例商家二\n商品说明：蛋糕"
        val r = WalletReceiptRecognition.inspect(alipay, text)
        assertTrue(r.ambiguousMerchant)
        assertNull(r.preferMerchant("示例商家一"))
    }

    @Test fun explicitMatchingMerchantIsNotInvalidatedByItsTitleBeingRepeated() {
        val text = "支付成功\n￥20.00\n收款方：示例商家\n商户名称：示例商家\n商品说明：示例商家"
        assertEquals("示例商家", WalletReceiptRecognition.inspect(alipay, text).preferMerchant("其他文本"))
    }

    @Test fun oneMetadataValueCannotCreateMerchantEvidence() {
        val r = WalletReceiptRecognition.inspect(alipay, "支付成功\n￥20.00\n商品说明\n合成饮品\n付款方式：零钱")
        assertNull(r.merchant)
        assertNull(r.preferMerchant("合成饮品"))
        assertNull(r.preferMerchant("零钱"))
        assertEquals("原商家", r.preferMerchant("原商家"))
    }
}
