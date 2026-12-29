package kapi.ledger.llm

import kapi.ledger.llm.ReceiptLineReader.Read
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptLineCascadeTest {
    private val original="示例商户"
    private val clear=Read(original,.995f,.98f)

    @Test fun fastReadOnlyConfirmsAnUnchangedName() {
        assertTrue(ReceiptLineCascade.corroborates(original,clear))
        for(text in listOf("示例商广","示例商户分店","示例 商户","示例商戶","")) {
            assertFalse(ReceiptLineCascade.corroborates(original,clear.copy(text=text)))
        }
        assertFalse(ReceiptLineCascade.corroborates("",clear.copy(text="")))
    }

    @Test fun weakCharacterOrInvalidScoreRequestsTheSecondReader() {
        for(mean in listOf(.984f,0f,Float.NaN,Float.POSITIVE_INFINITY))
            assertFalse(ReceiptLineCascade.corroborates(original,clear.copy(mean=mean)))
        for(weakest in listOf(.939f,0f,Float.NaN,Float.NEGATIVE_INFINITY))
            assertFalse(ReceiptLineCascade.corroborates(original,clear.copy(weakest=weakest)))
    }
}
