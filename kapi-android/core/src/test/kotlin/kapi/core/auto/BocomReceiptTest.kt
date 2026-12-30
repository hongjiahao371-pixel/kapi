package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class BocomReceiptTest {
    private val pkg = "com.bankcomm.Bankcomm"
    private val detail = listOf(
        "支付宝-示例商店", "￥", "18.30", "已入账", "信用卡", "交通银行信用卡 尾号 1234",
        "交易模式", "消费", "入账金额", "¥18.30", "积分", "18积分",
        "交易时间", "2025.04.01 12:34:56", "入账日期", "2025.04.02",
        "交易流水号", "1234567890123456789012345678901", "返回", "信用卡账单", "菜单"
    ).joinToString("\n")

    @Test fun postedCreditCardPurchaseIsOneDebit() {
        val receipt = requireNotNull(BankReceipt.read(pkg, detail))
        assertEquals("EXPENSE", receipt.direction)
        assertEquals("示例商店", receipt.merchant)
        assertTrue(receipt.text.contains("18.30"))
        assertFalse(receipt.text.contains("18积分"))
        assertEquals(receipt, BankReceipt.read(pkg, detail.replace("积分\n18积分\n", "")))
    }

    @Test fun rejectOtherOriginsUnsettledChargesAndUnrelatedNumbers() {
        assertNull(BankReceipt.read("cmb.pb", detail))
        listOf("已入账" to "待入账", "消费" to "退款", "消费" to "还款", "消费" to "预授权",
            "¥18.30" to "¥18.31", "¥18.30" to "USD18.30", "2025.04.02" to "2025.03.31",
            "2025.04.01" to "2025.02.30", "交易流水号" to "订单号",
            "支付宝-示例商店" to "支付宝", "示例商店" to "退货", "18积分" to "18.30", "信用卡账单" to "账单总额"
        ).forEach { (a, b) -> assertNull(b, BankReceipt.read(pkg, detail.replace(a, b))) }
        assertNull(BankReceipt.read(pkg, "$detail\n$detail"))
        assertNull(BankReceipt.read(pkg, "$detail\n筛选"))
    }
}
