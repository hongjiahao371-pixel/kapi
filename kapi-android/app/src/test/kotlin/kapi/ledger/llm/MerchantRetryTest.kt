package kapi.ledger.llm

import kapi.ledger.llm.MerchantRetry.Reason
import kapi.ledger.llm.ReceiptLineReader.Read
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MerchantRetryTest {
    private val original="江南茶官"
    private val other="江南茶馆"
    private val small=Read(other,.975f,.82f)
    private val strong=Read(other,.997f,.993f)
    private val same=strong.copy(text=original)
    private val weak=same.copy(weakest=.62f)
    private fun decide(a:Read,b:Read,allow:Boolean=true,frame:MerchantRetry.Frame=MerchantRetry.Frame(),
                       name:String=original,load:suspend ()->Pair<Read,Read>?={error("unexpected Medium")})=
        runBlocking {MerchantRetry.decide(name,a,b,allow,frame,load)}

    @Test fun marketplaceSeparatorDoesNotOverrideStoreOrPlatformConflict() {
        val original="山川茶饮-美团App-"
        assertTrue(MerchantRetry.sameProduct(original,strong.copy(text="山川茶饮-美团APP")))
        assertFalse(MerchantRetry.sameProduct(original,weak.copy(text=original)))
        for (bad in listOf("山川茶馆-美团App-","山川茶饮-淘宝App-","山川茶饮-美团","山川茶饮-美团App-1"))
            assertFalse(MerchantRetry.sameProduct(original,strong.copy(text=bad)))
    }
    @Test fun ordinaryMerchantsNeverLoadMedium() {
        assertTrue(MerchantRetry.confirmed(original,same))
        assertFalse(MerchantRetry.confirmed(original,weak))
        assertEquals(Reason.KEEP,decide(same,same).reason)
        assertEquals(Reason.KEEP,decide(weak,same).reason)
        assertEquals(other,decide(strong,strong).replacement)
        assertEquals(Reason.AGREED,decide(strong,strong).reason)
    }
    @Test fun twoWeakReadsOrConflictEscalateAtMostOnceAcrossResolutions() {
        val frame=MerchantRetry.Frame()
        var called=0
        assertEquals(other,decide(small,weak,true,frame) { called++;strong to strong }.replacement)
        assertEquals(Reason.REVIEW,decide(small,weak,true,frame).reason)
        assertEquals(1,called)
        assertEquals(Reason.RECHECKED,decide(weak,weak) { same to same }.reason)
        assertEquals(Reason.RECHECKED,decide(small,small) { strong to strong }.reason)
    }
    @Test fun noInventedNamesNoSingleCropAndNoOverrulingAConfidentConflict() {
        val novel=strong.copy(text="江南茶宫")
        for(pair in listOf(strong to novel,novel to novel,strong to weak,strong to strong.copy(mean=Float.NaN),null)) {
            assertEquals(Reason.REVIEW,decide(small,weak) {pair}.reason)
        }
        assertEquals(Reason.REVIEW,decide(small,same) {strong to strong}.reason)
        assertEquals(Reason.REVIEW,decide(weak,weak) {strong to strong}.reason)
        assertNull(decide(small,weak) {same to same}.replacement)
    }
    @Test fun blockedPagesMetadataAndPaymentNumbersCannotInvokeMedium() {
        assertNull(decide(small,weak,false).replacement)
        for(name in listOf("零钱通","支付宝","支付方式","转账给张某","扫二维码付款-给王姐","张*茶庄","ABC233"))
            assertNull(decide(weak.copy(text=name),weak.copy(text=name),name=name).replacement)
        for(bad in listOf("江南茶官2","江南茶官3店","西湖餐馆","退款成功","江南茶*","江南茶…",""))
            assertNull(decide(weak,small.copy(text=bad)).replacement)
        for(n in listOf(Float.NaN,Float.POSITIVE_INFINITY,-1f,1.01f))
            assertNull(decide(small.copy(weakest=n),weak).replacement)
    }
    @Test fun sharedSmallSpellingErrorNeedsAnIndependentReader() {
        val tentative=Read(other,.979f,.90f)
        assertEquals(Reason.REVIEW,decide(tentative,tentative){null}.reason)
        assertNull(decide(tentative,tentative){same to same}.replacement)
        assertEquals(other,decide(tentative,tentative){strong to strong}.replacement)
        assertEquals(Reason.REVIEW,decide(tentative,tentative){strong to same}.reason)
    }

    @Test fun shortNamesNeedExtraConfidence() {
        val x=Read("蓝山馆",.99f,.95f)
        val y=Read("蓝山官",.97f,.71f)
        val z=x.copy(weakest=.995f)
        assertEquals(Reason.REVIEW,decide(x,y,name=y.text) { x to x }.reason)
        assertEquals(x.text,decide(x,y,name=y.text) { z to z }.replacement)
    }
}
