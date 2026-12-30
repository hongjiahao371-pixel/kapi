package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class BankReceiptTest {
    private val ccb="com.chinamworld.main"
    private val debit="""交易详情
        |交易金额：-￥1,023.50
        |交易时间
        |2026年12月01日
        |12:34:56
        |交易账户：建设银行储蓄卡(1234)
        |对方户名：示例超市
        |摘要 微信支付-示例超市
        |账户余额
        |￥88,888.66
        |银行流水号 X123456789012"""
        .trimMargin()
    private fun read(raw:String)=BankReceipt.read(ccb,raw)

    private val boc="com.chinamworld.bocmbci"
    private val bocAt="2026/12/29 18:44:52"
    private val bocDebit="""明细
        |支出金额人民币元
        |1
        |对方名称
        |支付宝-示例咖啡有限公司
        |对方账号
        |23***45
        |查看账号
        |交易时间
        |$bocAt
        |记账时间
        |$bocAt
        |交易类型
        |网上快捷支付
        |交易后余额
        |人民币元
        |125.44
        |交易渠道/场所
        |在线交易网关
        |附言
        |支付宝-示例咖啡有限公司""".trimMargin()

    @Test fun bocSplitDetailUsesOneYuanAndOnePaymentTimeWithoutRetainingBalanceOrPeerAccount() {
        val r=requireNotNull(BankReceipt.read(boc,bocDebit))
        assertEquals("中国银行",r.issuer)
        assertEquals(100L,r.paidMinor)
        assertEquals("EXPENSE",r.direction)
        assertTrue("示例咖啡有限公司" in r.merchant.orEmpty())
        assertEquals(TransactionTime.timestamp(bocAt),r.paidAt)
        assertNull(r.tail)
        assertNull(r.cardKind)
        assertNull(BankReceipt.storedIdentity(r.text))
        for (privateField in listOf("交易后余额","125.44","对方账号","23***45","查看账号"))
            assertFalse(privateField,privateField in r.text)
        assertEquals(1,r.text.lines().count { it.startsWith("交易时间 ") })
        assertFalse("记账时间" in r.text)
        assertEquals(r,BankReceipt.read(boc,r.text))
        assertEquals(r,BankReceipt.read(boc,bocDebit.replace("125.44","982.01")))
        assertEquals(WalletPageRules.Surface.DETAIL,WalletPageRules.evaluate(boc,bocDebit).surface)
        assertEquals(WalletPageRules.Surface.DETAIL,WalletPageRules.evaluate(boc,r.text).surface)
        assertNull(BankReceipt.read("com.example",bocDebit))
        assertNull(BankReceipt.read(ccb,r.text))
    }

    @Test fun bocIncomeUsesTheCreditLabelAndRejectsContradictoryDirections() {
        val credit=bocDebit.replace("支出金额人民币元\n1","收入金额人民币元\n39.26")
            .replace("网上快捷支付","消费退款")
        val r=requireNotNull(BankReceipt.read(boc,credit))
        assertEquals(3926L,r.paidMinor)
        assertEquals("INCOME",r.direction)
        assertEquals(TransactionTime.timestamp(bocAt),r.paidAt)
        assertEquals(r,BankReceipt.read(boc,r.text))
        assertNull(BankReceipt.read(boc,credit.replace("39.26","-39.26")))
        assertNull(BankReceipt.read(boc,bocDebit.replace("\n1\n","\n+1\n")))
        assertNull(BankReceipt.read(boc,"$bocDebit\n收支方向\n收入"))
    }

    @Test fun bocRejectsAmbiguousAmountsPendingListsAndMismatchedCurrencies() {
        val balanceOnly=bocDebit.replace("支出金额人民币元\n1\n","")
        for (text in listOf(
            "$bocDebit\n支出金额人民币元\n2.00",
            "$bocDebit\n收入金额人民币元\n1",
            bocDebit.replace("\n1\n","\n1\n2.50\n"),
            bocDebit.replace("\n1\n","\n"),
            bocDebit.replace("\n1\n","\n0\n"),
            balanceOnly,
            balanceOnly.replace("125.44","-125.44"),
            "$bocDebit\n交易状态\n待处理",
            "$bocDebit\n明细列表\n筛选",
            "$bocDebit\n$bocDebit",
            "$bocDebit\n记账币种\n港币",
            bocDebit.replace("支出金额人民币元","支出金额美元"),
            bocDebit.replace("交易后余额\n人民币元","交易后余额\n美元")
        )) {
            assertNull(text,BankReceipt.read(boc,text))
            assertTrue(text,PaymentGate.screenVerdict(text,boc) is PaymentGate.Verdict.NotPayment)
        }
    }

    @Test fun bocBookingTimeCannotPrecedeOrReplaceTheTransactionOrHideAdditionalEvents() {
        val booking="记账时间\n$bocAt"
        val later=bocDebit.replace(booking,"记账时间\n2026/12/29 18:45:22")
        val r=requireNotNull(BankReceipt.read(boc,later))
        assertEquals(TransactionTime.timestamp(bocAt),r.paidAt)
        assertEquals(r,BankReceipt.read(boc,r.text))
        for (text in listOf(
            bocDebit.replace(booking,"记账时间\n2026/12/29 18:44:51"),
            bocDebit.replace(booking,"记账时间\n2026/12/31 18:44:52"),
            bocDebit.replace("交易时间\n$bocAt\n",""),
            bocDebit.replace(booking,"交易时间\n$bocAt"),
            "$bocDebit\n记账时间\n$bocAt",
            "$bocDebit\n交易时间\n2026/12/29 18:45:12",
            "$bocDebit\n2026/12/29 18:45:12"
        )) assertNull(text,BankReceipt.read(boc,text))
    }

    @Test fun scopedToKnownBankWithSingleTransactionAndNoBalance() {
        val r=requireNotNull(read(debit))
        assertEquals(102350L,r.paidMinor)
        assertEquals("EXPENSE",r.direction)
        assertEquals("示例超市",r.merchant)
        assertEquals("微信支付-示例超市",r.memo)
        assertEquals("1234",r.tail)
        assertEquals("DEBIT",r.cardKind)
        assertEquals("建设银行",r.issuer)
        assertEquals(TransactionTime.timestamp("2026-12-01 12:34:56"),r.paidAt)
        assertFalse(r.text.contains("88,888.66"))
        assertEquals(r,read(r.text))
        assertEquals("BANK_TXN:建设银行:X123456789012",BankReceipt.storedIdentity(r.text))
        assertEquals(r.fingerprint(),read(debit.replace("88,888.66","0.00"))?.fingerprint())
        assertNotEquals(r.fingerprint(),read(debit.replace("X123456789012","X123456789013"))?.fingerprint())
        assertEquals(WalletPageRules.Surface.DETAIL,WalletPageRules.evaluate(ccb,r.text).surface)
        assertNull(PaymentGate.hardBoundaryProblem(r.text))
        assertNull(ReceiptSettlement.problem(r.text))
        assertNull(BankReceipt.read("com.example",debit))
    }
    @Test fun everyRegisteredBankUsesSameStrictGateAndRequiresAnAccount() {
        assertTrue(BankReceipt.packages.containsAll(setOf("cmb.pb", "com.cmbchina.ccd.pluto.cmbActivity",
            "com.icbc", "com.chinamworld.bocmbci", "com.bankcomm.Bankcomm")))
        assertFalse("com.cmb.ubank.UBUI" in BankReceipt.packages)
        BankReceipt.packages.forEach { pkg ->
            assertTrue(PaymentAccountPolicy.requiresExplicitAccount(pkg))
            assertEquals(PaymentGate.Verdict.LooksLikePayment, PaymentGate.screenVerdict(debit,pkg))
            assertTrue(PaymentGate.screenVerdict("支付成功\n￥30.00\n收款方 商家\n完成",pkg) is PaymentGate.Verdict.NotPayment)
        }
    }
    @Test fun noListsPendingFormsSelfTransfersOrForeignCurrencies() {
        listOf("交易处理中","交易失败","待入账","请输入支付密码","验证码","确认转账","定期转存","还款成功","本人账户转账",
            "交易币种 HKD","币种 澳大利亚元","日元","筛选","合计 200.00","收入金额 100.00元","收支方向 收入",
            "交易时间 2026-12-01 12:34:57","银行应用 com.icbc","银证转账","付款人 李某\n收款人 李某","-￥19.50","交易详情","交易状态 未知","付款待确认").forEach {
            assertNull(it,read("$debit\n$it"))
        }
        assertNull(read(debit.replace("交易详情","银行卡查询")))
        assertNull(read(debit.replace("12:34:56","")))
        assertNull(read(debit.replace("12:34:56","24:59:00")))
        assertNull(read(debit.replace("交易金额：-￥1,023.50","")))
        assertNull(read(debit.replace("交易金额：-￥1,023.50","账面余额(元)\n-100.00")))
        assertNull(read(debit.replace("-￥1,023.50","1.222")))
        assertNull(read(debit.replace("-￥1,023.50","0.00")))
        assertNull(read(debit.replace("-￥1,023.50","1,023.50")))
    }
    private fun income(label:String)="""活期明细
        |交易金额 500.25元
        |交易时间 2026/12/1 08:01:19
        |收款账户 建设银行借记卡(4433)
        |付款账户 招商银行信用卡(0000)
        |付款人 示例公司
        |交易摘要 $label""".trimMargin()
    @Test fun incomingUsesOnlyOwnCardAndActualPayer() {
        listOf("代发工资","活期结息","消费退款","跨行转入","退款到账").forEach {
            val r=requireNotNull(read(income(it)))
            assertEquals("INCOME",r.direction)
            assertEquals("4433",r.tail)
            assertEquals("示例公司",r.merchant)
            assertNull(BankReceipt.storedIdentity(r.text))
            assertEquals(r,read(r.text))
        }
        assertNull(read(income("转账")))
        assertNull(read(income("工资").replace("500.25","-500.25")))
    }
    @Test fun noProviderIdInferredFromGenericSerialOrCounterparty() {
        val txn="""转账详情
            |转账状态 转账成功
            |交易时间 2026-12-01 12:10
            |−23.99
            |对方账号 6221234567899876
            |收款人 示例商家
            |交易号 12345678901234567890""".trimMargin()
        val r=requireNotNull(read(txn))
        assertNull(r.tail)
        assertNull(BankReceipt.storedIdentity(r.text))
        assertFalse(r.text.contains("6221234567899876"))
        assertEquals("示例商家",r.merchant)
        assertEquals("WECHAT_TXN:4200000123456789012345678901",BankReceipt.storedIdentity(
            requireNotNull(read("$txn\n微信支付交易单号 4200000123456789012345678901")).text))
        assertNull(read("$txn\n支付宝交易号 202612010100123456789\n微信支付交易单号 4200000123456789012345678901"))
    }
    @Test fun onlyOwnUnambiguousCardMaySuggestAccount() {
        assertNull(read(debit.replace("建设银行","中国银行"))?.tail)
        assertNull(read(debit.replace("建设银行","工行"))?.tail)
        assertNull(read(debit.replace("示例超市","财付通支付科技有限公司"))?.merchant)
        assertNull(read(debit.replace("示例超市","零钱通"))?.merchant)
        assertNull(read("$debit\n本方卡号 尾号9898")?.tail)
        val r=requireNotNull(read(debit.replace("建设银行储蓄卡(1234)","6222123456781234")))
        assertEquals("1234",r.tail)
        assertNull(r.cardKind)
        assertFalse(r.text.contains("6222123456781234"))
    }

    @Test fun reversedSplitFieldsAndPaymentAmountUnitUseOnlyTheDebit() {
        val split="交易详情\n支付金额(元)\n11.50\n付款时间\n2026-02-24 12:13:14\n交易状态\n支付成功\n商户名称\n紫苑餐厅\n余额\n112.65"
        val r=requireNotNull(read(split))
        assertEquals(1150L,r.paidMinor)
        assertEquals(r,read(split.lines().reversed().joinToString("\n")))
        assertEquals(r,read(r.text))
        assertNull(ForeignReceipt.review(r.text,r.paidAt))
        assertEquals("PAYMENT",TransactionTime.resolve(r.text,r.paidAt,r.direction).source)
    }

    @Test fun settledIncomeCategoriesAndTransferNamesAreKeptDistinct() {
        fun category(raw:String):String? {
            val r=requireNotNull(read(raw))
            assertEquals(r,read(r.text))
            return CategoryRules.classify(r.merchant,BankReceipt.categoryEvidence(r.memo,r.direction),r.direction=="INCOME")?.major
        }
        assertEquals("理财",category(income("活期结息")))
        assertEquals("工资",category(income("代发工资")))
        assertEquals("退款",category(income("消费退款")))
        assertNull(category(income("跨行转入").replace("示例公司","红包朋友")))
        assertNull(category(debit.replace("交易详情","转账详情").replace("示例超市","加油站朋友")))
    }
}
