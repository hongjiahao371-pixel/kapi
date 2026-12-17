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
    @Test fun aPartialReadOfTheStatusCannotPromoteAReversalOrUnpaidBill() {
        for(status in listOf("支付已取消","交易退款中","已全额退款","部分退款成功","支付中","订单已关闭","待支付","付款中","未付款","对方已退回"))
            assertEquals(status,ReceiptFieldConsensus.status(status,listOf("支付成功","支付成功")))
        assertNull(ReceiptFieldConsensus.status("支付咸功",listOf("支付成功","支付失败")))
        assertNull(ReceiptFieldConsensus.status("支付咸功",listOf("支付成功")))
        assertEquals("支付成功",ReceiptFieldConsensus.status("支付咸功",listOf("支付成功","支付成功")))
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

    @Test fun noSignRepairWhenDigitsOrDirectionConflict() {
        assertEquals("-100.00",ReceiptFieldConsensus.recoverSign("一100.00",listOf("-100.00","−100.00")))
        for(reads in listOf(listOf("-10.00","-10.00"),listOf("-100.00","+100.00"),listOf("-100.00")))
            assertNull(ReceiptFieldConsensus.recoverSign("一100.00",reads))
        assertNull(ReceiptFieldConsensus.recoverSign("+100.00",listOf("-100.00","-100.00")))
    }
    @Test fun uncertainOrTruncatedReferencesCannotOverrideAFullLengthId() {
        val original="0012345678901234567890123456"
        val other=original.dropLast(1)+"9"
        for(reads in listOf(listOf(other),listOf(other,original),List(2){other.drop(1)},
            List(2){other+"7"}, List(2){"B"+other.drop(1)}, List(2){"1"+other.drop(1)}))
            assertEquals(original,ReceiptFieldConsensus.verifiedId(original,reads))
        assertEquals(other,ReceiptFieldConsensus.verifiedId(original,listOf(other,other)))
    }
    @Test fun exactSecondCanStopEarlyButCannotBeInventedOrChanged() {
        val stamp="2026-11-03 15:02:08"
        val minute=stamp.dropLast(3)
        val changed=minute+":09"
        assertEquals(stamp,ReceiptFieldConsensus.verifiedTime(stamp,listOf("2026年11月03日 15:02:08")))
        assertNull(ReceiptFieldConsensus.verifiedTime(stamp,listOf(changed,changed)))
        assertNull(ReceiptFieldConsensus.verifiedTime(stamp,listOf(minute,minute)))
        assertEquals(minute,ReceiptFieldConsensus.verifiedTime(minute,listOf(minute,minute)))
        assertNull(ReceiptFieldConsensus.verifiedTime(minute,listOf(minute,minute+":00")))
    }
    @Test fun merchantTieBreakRequiresTwoMatchingReadings() {
        val raw="晨光利技有限公司"
        val right="晨光科技有限公司"
        val other="晨先科技有限公司"
        assertEquals(raw,OcrNameConsensus.choose(raw,listOf(right,other)))
        assertEquals(right,OcrNameConsensus.choose(raw,listOf(right,other,right)))
        assertEquals(raw,OcrNameConsensus.choose(raw,listOf(right,other,"辰先科技有限公司")))
    }
    @Test fun nameRefinementCannotSubstitutePaymentFields() {
        for((before,after) in listOf("支付成坊" to "支付成功","支付方试" to "支付方式",
            "零浅" to "零钱","商户甲" to "商户*","收款方金称" to "收款方全称"))
            assertEquals(before,OcrNameConsensus.choose(before,listOf(after,after)))
        val qr="扫二维码付款-给支付成坊"
        assertEquals(qr,OcrNameConsensus.qrHeading(qr,List(2){"扫二维码付款-给支付成功"}))
    }
}
