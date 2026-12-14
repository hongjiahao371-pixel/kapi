package kapi.core.auto

import kapi.core.llm.*
import org.junit.Assert.*
import org.junit.Test

class CurrencyRecognitionTest {
    private fun receipt(money:String,extra:String="")="交易详情\n测试咖啡店\n$money\n当前状态 支付成功\n支付时间 2026-10-23 10:11:12\n支付方式 信用卡\n$extra"
    @Test fun supportedCurrencyNamesCodesSymbolsAndSplitFieldsAgree() {
        val cases=mapOf("USD" to listOf("US$12.34","12.34美元","USD 12.34","US$-12.34","USD -12.34"),"HKD" to listOf("HK$12.34","12.34港币","港幣12.34"),
            "EUR" to listOf("€12.34","12.34EUR"),"GBP" to listOf("£12.34","英镑12.34"),
            "JPY" to listOf("JPY 1,000","1,000円","JP¥1,000","JPY ¥1,000","JPY ¥-1,000","¥1,000 JPY","日元1000","1000日圓"),
            "KRW" to listOf("₩1,000","￦1000","KRW 1000"),"AUD" to listOf("A$12.34","AU$12.34"),
            "CAD" to listOf("C$12.34","CA$12.34"),"SGD" to listOf("S$12.34","SG$12.34"),
            "THB" to listOf("฿12.34","12.34泰铢"),"TWD" to listOf("NT$12.34","TW$12.34","新臺幣12.34"),
            "MOP" to listOf("MOP$12.34","MO$12.34","澳門元12.34","澳门元12.34"))
        for((code,forms) in cases)for(form in forms) {
            val parsed=ForeignReceipt.read(receipt(form));assertNotNull(form,parsed);assertEquals(form,code,parsed!!.currency)
            assertEquals(form,0L,parsed.preview().amountMinor)
        }
        for(form in listOf("¥1,000\n币种 日元","¥1,000\n币种\nJPY","JPY\n1000","1000\n币种 JPY"))
            {val result=ForeignReceipt.read(receipt(form));assertEquals(form,"JPY",result?.currency);assertEquals(form,"测试咖啡店",result?.preview()?.merchant)}
    }
    @Test fun reversedNativeNodeOrderKeepsMerchantAndCurrency() {
        val reversed=receipt("JPY 1000").lines().reversed().joinToString("\n")
        val parsed=ForeignReceipt.review(reversed)!!
        assertEquals("JPY",parsed.currency);assertEquals("测试咖啡店",parsed.preview().merchant)
    }
    @Test fun yenAndDollarStayUnresolvedWithoutExplicitCurrency() {
        for(form in listOf("¥1,000","￥1000","$12.34")) {
            val parsed=ForeignReceipt.read(receipt(form))!!
            assertNull(parsed.currency);assertTrue(parsed.candidates.size>1);assertEquals(0L,parsed.preview().amountMinor)
        }
        assertTrue(ForeignReceipt.read(receipt("US$+12.34"))!!.income)
        assertEquals(listOf("CNY","JPY"),ForeignReceipt.read(receipt("¥1000"))!!.candidates)
        for(form in listOf("¥1000\n币种 人民币","人民币1000","CNY 1000","RMB 1000"))assertNull(form,ForeignReceipt.read(receipt(form)))
        assertNull(ForeignReceipt.read(receipt("¥1000\nUSD 50")))
        val refund=ForeignReceipt.review(receipt("¥1000").replace("支付成功","退款成功"))!!
        assertTrue(refund.income);assertEquals(0L,refund.preview().amountMinor)
        assertNull(ForeignReceipt.review(receipt("¥1000")+"\n退款成功"))
    }
    @Test fun nonPaymentsRefundsChatsAndSecondAmountsCannotBecomeCurrencyReview() {
        val base=receipt("¥1000")
        for(text in listOf(base.replace("支付成功","待付款"),base.replace("支付成功","退款成功"),base+"\n退款成功",base+"\n+20.00",base+"\nUSD 20.00","聊天记录\n"+base,"账单列表\n"+base,"日元1000\n完成",base.replace("交易详情","商品详情").replace("支付成功","立即支付")))
            assertNull(text,ForeignReceipt.read(text))
    }
    @Test fun explicitCnyConfirmationIsFrozenAndCannotHideConversion() {
        val cny=ForeignMoney.identifiedCny("1000","2026-10-23")
        assertEquals(100000L,cny.baseAmountMinor);assertEquals("IDENTIFIED",cny.kind);assertEquals(cny,CurrencyConversion.decode(cny.encode())?.validate())
        assertTrue(runCatching {cny.copy(rateToCny="2").validate()}.isFailure)
        assertTrue(runCatching {cny.copy(currency="JPY").validate()}.isFailure)
        assertEquals(4870L,ForeignMoney.reference("JPY","1000","0.0487","2026-10-23","test").baseAmountMinor)
    }
    @Test fun fullSettledPrecisionAndCurrencyFieldsResolveOnlyCompatibleEvidence() {
        for(form in listOf("¥24.87","￥0.10","-¥12.30")) {
            val text=receipt(form)
            assertEquals(form,"CNY",ForeignReceipt.inspect(text)?.currency)
            assertNotNull(form,ForeignReceipt.automaticCny(text))
            assertNull(form,ForeignReceipt.review(text))
            assertNull(ForeignReceipt.automaticCny(text.replace("支付成功","待付款")))
            assertNull(ForeignReceipt.automaticCny("商品详情\n"+form))
        }
        for(extra in listOf("币种\n日元","结算币种 JPY","支付币种：日元(JPY)","currency: JPY")) {
            for(reverse in listOf(false,true)) {
                var text=receipt("¥1000",extra)
                if(reverse)text=text.lines().reversed().joinToString("\n")
                assertEquals(text,"JPY",ForeignReceipt.inspect(text)?.currency)
                assertNull(ForeignReceipt.automaticCny(text))
            }
        }
        for(extra in listOf("币种 USD","币种 CNY\n结算币种 JPY","币种 ABC")) {
            val text=receipt("¥24.87",extra)
            assertNull(text,ForeignReceipt.inspect(text)?.currency)
            assertNull(text,ForeignReceipt.automaticCny(text))
        }
        assertNull(ForeignReceipt.automaticCny(receipt("$24.87")))
        for(value in listOf("¥1000","¥1000.00"))assertNull(ForeignReceipt.automaticCny(receipt(value)))
    }
}
