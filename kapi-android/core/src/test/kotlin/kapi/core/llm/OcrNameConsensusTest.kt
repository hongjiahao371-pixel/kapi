package kapi.core.llm

import org.junit.Assert.*
import org.junit.Test

class OcrNameConsensusTest {
    @Test fun twoSmallCropReadingsCanCorrectANameWithoutGuessingFromADictionary() {
        assertEquals("微信红包-发给橘月",OcrNameConsensus.choose("微信红包-发给橋月",listOf("微信红包发给橘月","微信红包-发给橘月")))
        assertEquals("悦味餐厅",OcrNameConsensus.choose("悦昧餐厅",listOf("悦味餐厅","悦味餐厅")))
    }
    @Test fun disagreementAndLargeRewritesKeepTheOriginal() {
        for(readings in listOf(listOf("悦味餐厅"),listOf("悦味餐厅","悦昧餐厅"),listOf("另一家公司","另一家公司")))
            assertEquals("悦昧餐厅",OcrNameConsensus.choose("悦昧餐厅",readings))
    }
    @Test fun digitsDirectionAmountsClippedAndUnreadableNamesCannotBeRewritten() {
        for((name,replacement) in listOf("便利店123" to "便利店128","微信红包-发给测试朋友" to "微信红包-来自测试朋友",
            "商户…" to "商户甲","测试商户" to "测试商?","测试商户" to "测试￥户"))
            assertEquals(name,OcrNameConsensus.choose(name,listOf(replacement,replacement)))
    }
    @Test fun qrRequiresTwoMatchingRecipientReadingsAndUnchangedDigits() {
        val old = "扫二维码付款-给晨光果园1"
        val new = "扫二维码付款-给晨光果圆1"
        assertEquals(new, OcrNameConsensus.qrHeading(old, listOf(new,new)))
        for (pair in listOf(listOf(new,old),listOf(new),List(2){new.replace("1","2")},
            List(2){new.replace("付款","收款")},List(2){new.replace("晨光","阳光")})) {
            assertEquals(old,OcrNameConsensus.qrHeading(old,pair))
        }
        assertFalse(OcrNameConsensus.similarName("张三","张四"))
        assertFalse(OcrNameConsensus.similarName("晨光果园…","晨光果圆…"))
    }
}
