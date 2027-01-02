package kapi.ledger.llm

import kapi.ledger.llm.OcrRecognizer.OcrLine
import kapi.ledger.llm.ReceiptLineReader.Read
import org.junit.Assert.*
import org.junit.Test

class FundingCellRetryTest {
    private val old="招商银衍储蓄卡(0123)"
    private val bank="招商银行储蓄卡(0123)"
    private fun strong(text:String)=Read(text,.998f,.987f)
    private fun vote(original:String,a:String,b:String=a,ali:Boolean=false)=
        FundingCellRetry.verified(original,ali,strong(a),strong(b))
    private val amount=OcrLine("-22.10",400,310,600,372)
    private fun row(text:String,y:Int,x:Int=50)=OcrLine(text,x,y,x+text.length*40,y+40)
    private fun target(ali:Boolean,s:String=old,vararg more:OcrLine):FundingCellRetry.Target? {
        val lines=listOf(amount,row(if(ali)"交易成功" else "支付成功",450,450),
            row("支付时间",530),row("2026年10月20日 12:30:25",530,330),
            row(if(ali)"付款方式" else "支付方式",620), row(s,620,330),
            row(if(ali)"商品说明" else "交易单号",820),row("123456789",820,330)) +
            (if(ali)emptyList() else listOf(row("当前状态",450))) + more
        return FundingCellRetry.target(lines,1440,amount,lines.joinToString("\n"){it.text})
    }

    @Test fun onlyAnUnreadableSuffixNeedsNewPixels() {
        for(ali in listOf(true,false)) {
            assertEquals(old,target(ali)?.value?.text)
            assertEquals(bank,vote(old,bank,"招商銀行儲蓄卡（0123）",ali))
            for(s in listOf(bank,"地区银行储蓄卡(0123)","平安银行储蓄卡(0123)",
                "招行储蓄卡(0123)","招商银衍储蓄卡(0I23)","招商银衍储蓄卡(123)","招商银衍卡(0123)","零钱通","花呗","余额宝")) {
                assertNull(target(ali,s))
                assertNull(vote(s,bank,ali=ali))
            }
        }
    }

    @Test fun noDigitRepairOrGuessingOnDisagreement() {
        for(s in listOf("招商银行储蓄卡(0124)","招商银行信用卡(0123)","招商银行借记卡(0123)",
            "地区银行储蓄卡(0123)","银行储蓄卡(0123)","招商银行储蓄卡(0123)+零钱", "零钱")) {
            assertNull(vote(old,s))
            assertNull(vote(old,bank,s))
        }
        assertNull(vote("地区银衍储蓄卡(0123)","地区银行储蓄卡(0123)"))
        val a=strong(bank)
        for(low in listOf(a.copy(weakest=.87f),a.copy(mean=.93f),a.copy(weakest=Float.NaN),a.copy(mean=1.1f))) {
            assertNull(FundingCellRetry.verified(old,true,a,low))
            assertNull(FundingCellRetry.verified(old,false,low,a))
        }
    }

    @Test fun refundMixedSplitAndDuplicateFundingRowsAreNotTouched() {
        for(ali in listOf(true,false))for(extra in listOf(row("组合支付",900),row("退款",900),row("尾号1234",720,380),
            row("余额宝",620,940),row("付款方式",920),row("收款账户",920)))assertNull(target(ali,old,extra))
    }

    @Test fun alipayWalletTyposRequireTwoConsistentStrongReads() {
        for((bad,good) in listOf("余领宝" to "余额宝","账尸余额" to "账户余额","花贝" to "花呗")) {
            assertNotNull(target(true,bad))
            assertNull(target(false,bad))
            assertEquals(good,vote(bad,good,ali=true))
            assertNull(vote(bad,good,ali=false))
            assertNull(vote(bad,good,bad,true))
        }
        for(s in listOf("余额+花呗","卡余额","花呗分期","余额宝123","余额宝+银行卡","余01"))
            assertNull(target(true,s))
    }
}
