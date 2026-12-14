package kapi.core.llm

import org.junit.Assert.*
import org.junit.Test

class ReceiptFieldConsensusTest {
    @Test fun unreadableStatusNeedsTwoActualAgreeingReads() {
        assertEquals("支付成功",ReceiptFieldConsensus.status("支付戌功",listOf("支付成功","支付成功")))
        for(reads in listOf(emptyList(),listOf("支付成功"),listOf("支付成功","支付失败"),listOf("未知状态","未知状态")))
            assertNull(ReceiptFieldConsensus.status("支付戌功",reads))
        for(status in listOf("支付失败","等待付款","交易关闭","退款处理中"))
            assertEquals(status,ReceiptFieldConsensus.status(status,listOf("支付成功","支付成功")))
    }
    @Test fun timestampIsReadFromPixelsNotDeviceDateOrOrderNumber() {
        assertEquals("2026-11-03 15:02:08",ReceiptFieldConsensus.date(listOf("2026年11月03日 15:02:08","2026年11月03日15:02:08")))
        for(reads in listOf(listOf("2026年1月03日15:02:08","2026年11月03日15:02:08"),listOf("2026年11月31日15:02:08","2026年11月31日15:02:08"),listOf("2026-11-03 15:02:08")))
            assertNull(ReceiptFieldConsensus.date(reads))
    }
    @Test fun moneyRequiresIndependentNumericSignsAndValues() {
        assertEquals("-302.00",ReceiptFieldConsensus.signedAmount(listOf("-302.00","−302.0")))
        assertEquals("+1.95",ReceiptFieldConsensus.signedAmount(listOf("+1.95","+1.95")))
        for(reads in listOf(listOf("一302.00","一302.00"),listOf("302.00","302.00"),listOf("-302.00","+302.00"),listOf("-302.00","-320.00"),listOf("-302.00")))
            assertNull(ReceiptFieldConsensus.signedAmount(reads))
    }
    @Test fun referenceCurrencyCannotBeGuessedFromItsRateOrAnAmbiguousSymbol() {
        assertEquals("45.16 USD",ReceiptFieldConsensus.referenceAmount(listOf("45.16美元","USD45.16")))
        for(reads in listOf(listOf("45.16姜元","45.16姜元"),listOf("$45.16","$45.16"),listOf("45.16美元","45.16欧元"),listOf("1美元=6.687200人民币","1美元=6.687200人民币")))
            assertNull(ReceiptFieldConsensus.referenceAmount(reads))
    }
    @Test fun exchangeRateMustActuallyContainAnEqualsSignAndUnambiguousCurrencies() {
        assertEquals("1 USD=6.6872 CNY",ReceiptFieldConsensus.exchangeRate(listOf("1美元=6.687200人民币","1USD＝6.6872CNY")))
        assertEquals("100 JPY=4.6 CNY",ReceiptFieldConsensus.exchangeRate(listOf("100日元=4.6人民币","100JPY=4.60CNY")))
        for(reads in listOf(listOf("1美元-6.68人民币","1美元-6.68人民币"),listOf("1美元=6.68人民币","1美元=6.86人民币"),
            listOf("1$=6.68人民币","1$=6.68人民币"),listOf("1美元=0人民币","1美元=0人民币"),listOf("1美元=6.68美元","1美元=6.68美元"),listOf("1美元=6.68人民币")))
            assertNull(ReceiptFieldConsensus.exchangeRate(reads))
    }

}
