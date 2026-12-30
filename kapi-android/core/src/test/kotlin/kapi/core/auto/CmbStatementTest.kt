package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class CmbStatementTest {
    private val pkg = "cmb.pb"
    private val payment = listOf(
        "示例超市", "支出", "￥112.58", "跳转交易存疑",
        "交易卡号", "信用卡 0000********2468",
        "交易时间", "2026-12-22 09:00:01", "入账时间", "2026-12-23",
        "交易渠道", "支付宝", "支付宝", "国家或地区", "中国", "银行交易类型", "消费",
    ).joinToString("\n")
    private val screen = payment + "\n" + listOf(
        "开启“心愿攒”", "按目标自动攒，攒得住看得见",
        "分类", "购物", "请选择分类购物", "分类选择弹框",
        "所属账本", "示例个人账本", "请选择账本示例个人账本", "账本选择弹框",
        "不计入本月收支", "计入本月收支", "备注", "添加图片",
        "返回，按钮", "交易详情", "咨询，按钮", "更多,有99条未读消息，按钮", "99",
    ).joinToString("\n")

    @Test fun postedPurchaseKeepsOnlyMerchantDebitPaymentClockChannelAndCardTail() {
        val safe = requireNotNull(CmbStatement.normalize(screen.lines()))
        assertFalse("银行应用" in safe)
        assertNull(CmbStatement.normalize(safe.lines()))
        val r = requireNotNull(BankReceipt.read(pkg, safe))
        assertEquals(r, BankReceipt.read(pkg, screen))
        assertEquals(r, BankReceipt.read(pkg, r.text))
        assertEquals(11258L, r.paidMinor)
        assertEquals("EXPENSE", r.direction)
        assertEquals(TransactionTime.timestamp("2026-12-22 09:00:01"), r.paidAt)
        assertEquals("招商银行", r.issuer)
        assertEquals("CREDIT", r.cardKind)
        assertEquals("2468", r.tail)
        assertEquals("示例超市", r.merchant)
        assertTrue("支付宝" in r.memo.orEmpty())
        assertNull(BankReceipt.storedIdentity(r.text))
        for (s in listOf("0000", "****", "2026-12-23", "心愿攒", "购物", "账本", "备注", "99"))
            assertFalse(s, s in safe || s in r.text)
    }

    @Test fun controlsAndHarmlessOffersAreOptionalAndCannotChangeTheReceipt() {
        val expected = requireNotNull(BankReceipt.read(pkg, screen))
        val withActivity = screen.replace("添加图片", "添加图片\n该笔交易相关活动\n查看活动详情")
            .replace("2026-12-23", "2026-12-22").replace("99", "17")
        assertEquals(expected, BankReceipt.read(pkg, withActivity))
        assertEquals(expected, BankReceipt.read(pkg, "$payment\n交易详情"))
        assertEquals(expected, BankReceipt.read(pkg, payment.replace("跳转交易存疑\n", "") + "\n交易详情"))
        assertNull(BankReceipt.read("com.cmbchina.ccd.pluto.cmbActivity", screen))
        for (channel in listOf("支付宝", "微信支付", "财付通", "银联", "云闪付")) {
            val text = payment.replace("支付宝\n支付宝", channel).replace("￥112.58", "¥1,112.58")
            val r = requireNotNull(BankReceipt.read(pkg, "$text\n交易详情"))
            assertEquals(111258L, r.paidMinor)
            assertEquals("消费 · $channel", r.memo)
            assertEquals(r, BankReceipt.read(pkg, r.text))
        }
    }

    private fun reject(vararg variants: String) {
        for (text in variants) {
            assertNotEquals(screen, text)
            assertNull(text, CmbStatement.normalize(text.lines()))
            assertNull(text, BankReceipt.read(pkg, text))
        }
    }

    @Test fun rejectIncompleteConflictingAndUnsettledEvidence() {
        reject(
            screen.replace("支出", "收入"),
            screen.replace("示例超市", "支付宝"),
            screen.replace("示例超市", "示例理财"),
            screen.replace("￥112.58", "￥0.00"),
            screen.replace("￥112.58", "￥112.58\n￥12.58"),
            screen.replace("￥112.58", "USD112.58"),
            screen.replace("中国", "美国"),
            screen.replace("信用卡 0000********2468", "信用卡 0000000000002468"),
            screen.replace("信用卡 0000********2468", "他行信用卡 0000********2468"),
            screen.replace("09:00:01", "24:01:00"),
            screen.replace("2026-12-23", "2026-02-30"),
            screen.replace("2026-12-23", "2026-12-21"),
            screen.replace("2026-12-23", "未入账"),
            screen.replace("入账时间\n2026-12-23\n", ""),
            screen.replace("支付宝\n支付宝", "支付宝\n微信支付"),
            screen.replace("支付宝\n支付宝", "境外支付"),
            screen.replace("银行交易类型\n消费", "银行交易类型\n转账给本人"),
            screen.replace("银行交易类型\n消费", "银行交易类型\n还款"),
        )
    }

    @Test fun rejectListsEditsAndConflictsAnywhereInTheFooter() {
        reject(payment, screen.replace("交易详情", "交易列表"), "$screen\n$screen")
        for (bad in listOf("编辑备注", "保存修改", "交易金额 ￥1.00", "100.00", "待入账", "订单号",
            "理财", "转账", "2026-12-22 09:01:20", "交易详情", "交易失败", "待结算", "待支付",
            "支付成功", "退款", "12月22日", "1美元")) {
            reject(screen.replace("添加图片", "添加图片\n该笔交易相关活动\n$bad"), "$screen\n$bad")
        }
    }
}
