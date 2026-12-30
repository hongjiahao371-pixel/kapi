package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class IcbcReceiptTest {
    private val pkg = "com.icbc"

    // One accessibility node can expose both the signed heading and its spoken amount.
    private fun detail(
        heading: String = "-36.20",
        description: String? = "36.20",
        amount: String = "36.20",
        summary: String = "消费",
    ) = listOfNotNull(
        "明细详情", heading, description,
        "余额", "2,123.45",
        "交易时间", "2025-05-14 15:26",
        "交易卡号", "0000****2468",
        "业务摘要", summary,
        "交易国家或地区简称", "中国",
        "交易场所", "支付宝-云杉示例超市",
        "交易金额", amount,
        "记账金额", amount,
        "记账币种", "人民币",
        "交易卡余额", "2123.45",
        "对方账户", "98****76",
        "对方户名", "支付宝支付科技有限公司",
        "对方账户行别", "示例支付机构",
    ).joinToString("\n")

    private val spending = listOf("返回","收支详情","我的客服","保存","-5.70","余额：7.52",
        "交易卡号","0000****2468","0 0 0 0 星星星星 2 4 6 8",
        "交易账户","1111****2468","1 1 1 1 星星星星 2 4 6 8","交易户名","示例持卡人",
        "交易时间","2025-09-10 12:34:56","业务摘要","消费","交易场所","财付通-示例馄饨店",
        "交易金额","5.70").joinToString("\n")
    private val collapsed = spending + "\n查看全部\n详情设置\n温馨提示\n分类\n其他支出\n订单咨询\n" +
        "不计入收支\n温馨提示\n不计入收支开关,当前状态：关闭\n标签\n备注\n0\n/50\n斜线50"
    private val expanded = spending + "\n交易国家或地区简称\nCHN\n记账金额\n5.70\n记账币种\n人民币\n" +
        "流水号\n1234567890123456\n对方账户\n1111****9999\n对方户名\n示例馄饨店\n对方账户行别\n示例银行\n" +
        "查询完整交易卡号或账户\n查询完整交易卡号或账户开关按钮，已关闭，双击可开启\n收起\n详情设置"

    @Test fun spendingModesSharePurchaseEvidenceWithoutAccountNameBalanceOrSettings() {
        val r = requireNotNull(BankReceipt.read(pkg, collapsed))
        assertEquals(r, BankReceipt.read(pkg, expanded))
        assertEquals(r, BankReceipt.read(pkg, r.text))
        assertEquals(570L, r.paidMinor)
        assertEquals("示例馄饨店", r.merchant)
        assertEquals("餐饮", CategoryRules.classify(r.merchant,BankReceipt.categoryEvidence(r.memo,r.direction),false)?.major)
        for (field in listOf("其他支出", "示例持卡人", "7.52", "9999", "备注", "1111"))
            assertFalse(field, field in r.text)
    }

    @Test fun inconsistentSpendingOrUnconfirmedTransactionMustNotPrompt() {
        for (t in listOf(spending,collapsed.replace("消费","理财"),collapsed.replace("财付通-",""),
            collapsed.replace("财付通-","银联-"),collapsed.replace("-5.70","-7.52"),
            collapsed.replace("查看全部","交易关闭"),collapsed+"\n交易金额\n5.70",
            expanded.replace("人民币","美元"),expanded.replace("CHN","JPN"),
            expanded.replace("对方户名\n示例馄饨店","对方户名\n其他商户"),
            expanded.replace("记账金额\n5.70","记账金额\n8.23"),expanded+"\n交易已关闭")) {
            assertNull(BankReceipt.read(pkg,t))
        }
    }

    @Test fun onePurchaseDespiteRepeatedAmountsAndProcessorName() {
        for ((text, minor) in listOf(
            detail() to 3620L,
            detail(description = null) to 3620L,
            detail("-1,236.20", "1236.20", "1236.20") to 123620L,
        )) {
            val r = requireNotNull(BankReceipt.read(pkg, text))
            assertEquals(minor, r.paidMinor)
            assertEquals("EXPENSE", r.direction)
            assertEquals(TransactionTime.timestamp("2025-05-14 15:26:00"), r.paidAt)
            assertEquals("云杉示例超市", r.merchant?.removePrefix("支付宝-"))
            for (field in listOf("余额", "2,123.45", "2123.45", "98****76"))
                assertFalse(field, field in r.text)
            assertEquals(r, BankReceipt.read(pkg, r.text))
        }
    }

    @Test fun channelSurvivesSameMinuteAndSameShopWithDifferentWallets() {
        val ali = requireNotNull(BankReceipt.read(pkg, detail()))
        val wx = requireNotNull(BankReceipt.read(pkg, detail().replace("支付宝", "财付通")))
        assertEquals(ali.merchant, wx.merchant)
        assertTrue("财付通" in wx.memo.orEmpty())
        assertNotEquals(ali.fingerprint(), wx.fingerprint())
        assertEquals(wx, BankReceipt.read(pkg, wx.text))
        for (label in listOf("理财申购", "账户充值", "转账", "退货"))
            assertNull(BankReceipt.read(pkg, detail().replace("云杉示例超市", label)))
    }

    @Test fun hiddenCardNumberToggleIsNotAClosedTransaction() {
        val text = "返回\n" + detail(description = "负36.20")
            .replace("明细详情", "明细详情\n保存到相册")
            .replace("0000****2468","0000****2468\n0 0 0 0 星 星 星 星 2 4 6 8") +
            "\n查询完整交易卡号或账户\n开关按钮，已关闭\n对该笔订单有疑问？立即咨询"
        val r = requireNotNull(BankReceipt.read(pkg, text))
        assertEquals(3620L, r.paidMinor)
        assertNull(BankReceipt.read(pkg, text.replace("开关按钮", "交易状态")))
        assertNull(BankReceipt.read(pkg, text.replace("查询完整交易卡号或账户\n", "")))
        assertNull(BankReceipt.read(pkg, text.replace("业务摘要\n消费","业务摘要\n理财")))
        assertNull(BankReceipt.read(pkg, text + "\n交易已关闭"))
    }

    @Test fun rejectUnsettledNonPurchaseOrDirectionlessDetails() {
        for (text in listOf(
            detail(summary = "理财"),
            detail(summary = "转账给本人"),
            detail() + "\n交易状态\n待入账",
            detail(heading = "36.20", description = null, summary = "其他"),
        )) assertNull(text, BankReceipt.read(pkg, text))
    }

    @Test fun rejectConflictingAmountsCurrenciesAndAdditionalEvents() {
        val text = detail()
        for (changed in listOf(
            detail(heading = "-36.21"),
            detail(description = "36.21"),
            text.replace("交易金额\n36.20", "交易金额\n36.21"),
            text.replace("记账金额\n36.20", "记账金额\n36.21"),
            text.replace("记账币种\n人民币", "记账币种\n美元"),
            text + "\n-18.90",
            text + "\n交易时间\n2025-05-15 15:26",
        )) assertNull(changed, BankReceipt.read(pkg, changed))
    }
}
