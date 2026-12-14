package kapi.ledger.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LedgerDisplayAmountsTest {
    @Test fun ledgerValuesUseAnOpticalMinusAndKeepExactCents() {
        assertEquals("¥\u202f−42.50", ledgerCurrencyAmount(-4250))
        assertEquals("¥\u202f0.00", ledgerCurrencyAmount(0))
        assertEquals("¥\u202f−0.01", ledgerCurrencyAmount(-1))
        assertEquals("12,345.67", ledgerGroupedYuan(1234567))
        assertEquals("−123,456,789.09", ledgerGroupedYuan(-12345678909))
        assertEquals("−92,233,720,368,547,758.08", ledgerGroupedYuan(Long.MIN_VALUE))
        assertEquals("92,233,720,368,547,758.07", ledgerGroupedYuan(Long.MAX_VALUE))
    }
}
