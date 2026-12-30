package kapi.core.auto

import kapi.core.llm.Direction
import kapi.core.llm.LocalTextParser
import org.junit.Assert.*
import org.junit.Test

class PeerPaymentReceiptTest {
    private val received="微信红包\n测试家人的红包\n恭喜发财，大吉大利\n26.00\n元\n已存入零钱，可直接消费"
    private val sent="微信红包\n红包已发出\n¥26.00\n发给测试朋友\n完成"
    private val outgoing="转账详情\n转账-转给测试朋友\n-26.00\n当前状态\n等待对方确认收钱\n转账时间\n2026年10月17日 09:00:00\n转账备注\n生活费用"
    private val incoming="转账详情\n转账-来自测试朋友\n+26.00\n当前状态\n已收款\n转账时间\n2026年10月17日 09:00:00\n收款时间\n2026年10月17日 09:01:00"
    @Test fun transferEvidencePreservesEveryFieldAndRejectsIncompleteDetail() {
        val wx=WechatPaymentResult.PACKAGE
        val ali=AlipayPaymentResult.PACKAGE
        val transfer="账单详情\n测试朋友\n支出0.1元\n交易成功\n创建时间 2026-10-01 09:00:00\n付款方式 余额\n转账备注 转账\n对方账户 测试朋友 139******00\n订单号 20261001200040011100000000000001"
        for((pkg,raw) in listOf(wx to outgoing,wx to incoming,ali to transfer,ali to transfer.replace("订单号 ","订单号\n"))) {
            val key=requireNotNull(PeerTransferEvidence.digest(pkg,raw))
            assertEquals(key,PeerTransferEvidence.digest(pkg,raw.lines().asReversed().joinToString("\n")))
            assertNotEquals(key,PeerTransferEvidence.digest(pkg,raw.replace("09:00:00","09:00:01")))
            assertNotEquals(key,PeerTransferEvidence.digest(pkg,raw.replace("测试朋友","另一位朋友")))
        }
        for (bad in listOf(transfer.substringBefore("\n订单号"), transfer.replace("创建时间 ",""),
            transfer.replace("交易成功","交易关闭"),transfer.replace("09:00:00","09:00"),
            transfer.replace("转账备注 转账","转账备注"),transfer+"\n订单号 123456789123456789",
            transfer.replace("付款方式 余额","付款方式"), transfer.dropLast(24))) {
            assertNull(PeerTransferEvidence.digest(ali,bad))
        }
        fun check(text:String)=ReceiptEvidence.evaluate(ali,text,1796198400000L)
        val first=check(transfer)
        val slow=transfer+"\n网络连接较慢"
        assertEquals(PeerTransferEvidence.digest(ali,transfer),PeerTransferEvidence.digest(ali,slow))
        assertNull(ReceiptEvidence.conflict(first,check(slow)))
        val noNote=transfer.replace("转账备注 转账\n","")
        assertNull(PeerTransferEvidence.digest(ali,noNote))
        assertNotEquals(PeerTransferEvidence.screenDigest(ali,noNote),PeerTransferEvidence.screenDigest(ali,noNote.dropLast(1)+"2"))
        assertNotNull(PeerTransferEvidence.digest(ali,transfer.replace("交易成功","当前状态：交易成功")))
        assertNotEquals(PeerTransferEvidence.digest(ali,transfer),PeerTransferEvidence.digest(ali,transfer.replace("转账备注 转账","转账备注 网络连接较慢")))
        assertEquals(setOf(ReceiptEvidence.Field.PAYMENT_TIME),first.reviewFields)
        assertNull(ReceiptEvidence.conflict(first,check(transfer.lines().reversed().joinToString("\n"))))
        assertEquals(ReceiptEvidence.Reason.IDENTITY_CONFLICT,ReceiptEvidence.conflict(first,check(transfer.dropLast(1)+"2")))
        assertNull(PaymentId.authoritative(transfer))
    }
    @Test fun receivedPacketKeepsOnlyMyCreditedAmount() {
        val group=received+"\n已领取3/3个，共100.00元\n其他人\n50.00元\n另一个人\n24.00元"
        val receipt=PeerPaymentReceipt.read(group)!!
        assertEquals(2600L,receipt.amountMinor);assertEquals(Direction.INCOME,receipt.direction)
        assertEquals("测试家人",receipt.merchant);assertFalse(receipt.text.contains("50.00"))
        assertEquals(receipt,PeerPaymentReceipt.read(receipt.text))
        assertEquals(PaymentPageIdentity.key(received,1),PaymentPageIdentity.key(group,2))
    }
    @Test fun outgoingPacketIsExpenseAndCanonicalRoundTrips() {
        val r=PeerPaymentReceipt.read(sent)!!
        assertEquals(Direction.EXPENSE,r.direction);assertEquals(2600L,r.amountMinor)
        assertEquals(r,PeerPaymentReceipt.read(r.text))
        assertEquals(Direction.EXPENSE,LocalTextParser.parse(r.text,1)!!.direction)
    }
    @Test fun nativeTransfersUseDirectionAndSettledStatus() {
        for((text,direction) in listOf(outgoing to Direction.EXPENSE,incoming to Direction.INCOME)) {
            val r=PeerPaymentReceipt.read(text)!!
            assertEquals(direction,r.direction);assertEquals(2600L,r.amountMinor)
            assertEquals(direction,LocalTextParser.parse(text,1)!!.direction)
            assertTrue(PaymentGate.screenVerdict(text,WechatPaymentResult.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
        }
    }
    @Test fun unknownCounterpartyDoesNotInventAName() {
        assertNull(PeerPaymentReceipt.read(sent.replace("发给测试朋友\n",""))!!.merchant)
    }
    @Test fun pendingIncomingPaymentAndUnopenedPacketsAreRejected() {
        for(text in listOf(received.replace("已存入零钱，可直接消费","领取红包"),
            incoming.replace("已收款","确认收款"),incoming.replace("已收款","待你确认收款"),
            sent.replace("红包已发出","塞钱进红包"),outgoing.replace("等待对方确认收钱","等待付款")))
            assertNull(text,PeerPaymentReceipt.read(text))
    }
    @Test fun chatsSelectorsUnfinishedAndMultipleAmountsAreRejected() {
        for(text in listOf("按住说话\n$received","选择聊天\n$sent","全部会话\n$incoming",
            sent.replace("完成",""),sent+"\n¥26.00",sent.replace("26.00","0.00"),
            received.replace("26.00","26.001"),received.replace("测试家人的红包","测试家人的红包\n其他人的红包")))
            assertNull(text,PeerPaymentReceipt.read(text))
    }
    @Test fun shapesAndScreenGatesAdmitCreditedPacketsWithNoOrderId() {
        for(text in listOf(received,sent)) {
            assertTrue(PaymentGate.verdict(text) is PaymentGate.Verdict.LooksLikePayment)
            assertTrue(PaymentShape.isRedPacketPage(text))
            val shape=PaymentShape.inspect(text.lines().map {PaymentShape.Node(it)})
            assertTrue(shape.toString(),shape is PaymentShape.Verdict.OneTransaction)
            assertTrue(PaymentGate.screenVerdict(text,WechatPaymentResult.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
            val parsed=LocalTextParser.parse((shape as PaymentShape.Verdict.OneTransaction).text,1)!!
            assertEquals(listOf(2600L),parsed.amountsMinor)
        }
    }
    @Test fun walletFallbackAllowsDedicatedPeerWindowsButNotChats() {
        for(activity in listOf("LuckyMoneyDetailUI","LuckyMoneyBusiDetailUI","RemittanceResultNewUI"))
            assertTrue(WalletOcrPolicy.candidate(WechatPaymentResult.PACKAGE,"com.tencent.mm.$activity",""))
        assertFalse(WalletOcrPolicy.candidate(WechatPaymentResult.PACKAGE,"com.tencent.mm.ui.chatting.ChattingUI",received,true))
        assertEquals(PeerPaymentReceipt.read(received)!!.text,WalletOcrPolicy.accepted(WechatPaymentResult.PACKAGE,received))
        assertEquals(PeerPaymentReceipt.read(sent)!!.text,WalletOcrPolicy.accepted(WechatPaymentResult.PACKAGE,sent))
        assertNull(WalletOcrPolicy.accepted(WechatPaymentResult.PACKAGE,"按住说话\n$received"))
    }
    @Test fun explicitPacketEvidenceWinsOverAContactNickname() {
        assertEquals(CategoryRules.Path("红包"),CategoryRules.classify("星巴克",received.replace("测试家人","星巴克"),true))
        assertEquals(CategoryRules.Path("人情","红包"),CategoryRules.classify("测试朋友",sent,false))
        assertNull(CategoryRules.classify("转账-来自星巴克",incoming.replace("测试朋友","星巴克"),true))
        assertTrue(CategoryRules.candidates("转账-来自星巴克",incoming,true).isEmpty())
    }
    @Test fun canonicalPacketsRetainRealTransactionIdAndTime() {
        val source=received+"\n交易单号：4200000000202610171234567890\n领取时间：2026-10-17 09:02:03"
        val canonical=PeerPaymentReceipt.read(source)!!.text
        assertEquals(PaymentId.authoritative(source),PaymentId.authoritative(canonical))
        assertTrue(canonical.contains("2026-10-17 09:02:03"))
        assertEquals(PeerPaymentReceipt.read(source),PeerPaymentReceipt.read(canonical))
        assertEquals(1792198923000L,TransactionTime.resolve(canonical,0,"INCOME",java.time.ZoneId.of("Asia/Shanghai")).selectedAt)
    }

    private val syntheticSentBill=listOf("本服务由财付通提供","对订单有疑惑","账单服务",
        "1000000000000000000000000000001","商户单号","100000000000000000000000000000000001","交易单号",
        "零钱","支付方式","2025年06月07日 10:15:30","支付时间","查看","红包详情","支付成功","当前状态","-0.10","微信红包-发给加油示例用户甲")
    @Test fun syntheticSentPacketBillIsNotACouponInEitherNodeOrder() {
        for(lines in listOf(syntheticSentBill,syntheticSentBill.reversed())) {
            val raw=lines.joinToString("\n");val receipt=PeerPaymentReceipt.read(raw)!!
            assertEquals(10L,receipt.amountMinor);assertEquals(Direction.EXPENSE,receipt.direction)
            assertEquals(PaymentId.authoritative(raw),PaymentId.authoritative(receipt.text))
            assertTrue(PaymentShape.isRedPacketPage(raw))
            assertTrue(PaymentGate.verdict(raw) is PaymentGate.Verdict.LooksLikePayment)
            assertTrue(PaymentGate.screenVerdict(raw,WechatPaymentResult.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
            assertTrue(PaymentShape.inspect(lines.map {PaymentShape.Node(it)}) is PaymentShape.Verdict.OneTransaction)
            val p=LocalTextParser.parse(raw,0)!!;assertEquals(listOf(10L),p.amountsMinor)
            assertEquals(CategoryRules.Path("人情","红包"),CategoryRules.classify(p.merchant,raw,false))
            assertEquals(TransactionTime.timestamp("2025-06-07 10:15:30"),p.occurredAt)
        }
    }
    @Test fun packetBillNeedsPositiveEvidenceAndNeverUnblocksCouponsChatsOrAnotherAmount() {
        val raw=syntheticSentBill.joinToString("\n")
        for(text in listOf(raw.replace("支付成功","支付失败"),raw.replace("支付时间","时间"),
            raw.replace("微信红包-发给加油示例用户甲","测试商户"),"按住说话\n$raw",raw+"\n-20.00"))
            assertNull(text,PeerPaymentReceipt.read(text))
        assertFalse(PaymentShape.isRedPacketPage("账单详情\n测试商户\n红包优惠\n-0.10\n支付成功"))
    }

}
