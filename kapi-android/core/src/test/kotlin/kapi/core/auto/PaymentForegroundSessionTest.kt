package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class PaymentForegroundSessionTest {
    @Test fun launcherAndReturnEndTheOldPaymentPageEvenForContentEvents() {
        val s=PaymentForegroundSession()
        assertFalse(s.observe("com.tencent.mm"))
        assertTrue(s.observe("com.android.launcher"))
        assertTrue(s.observe("com.tencent.mm"))
        assertFalse(s.observe("com.tencent.mm"))
    }
    @Test fun unknownKeyboardOrOverlayDoesNotResetTheUnderlyingApplication() {
        val s=PaymentForegroundSession()
        assertFalse(s.observe("com.tencent.mm"))
        repeat(20) { assertFalse(s.observe(null));assertFalse(s.observe("com.tencent.mm")) }
    }
    @Test fun switchingIntoLedgerOrAnotherWalletEndsTheOldPageSession() {
        val s=PaymentForegroundSession();s.observe("com.tencent.mm")
        assertTrue(s.observe("kapi.ledger.debug"));assertTrue(s.observe("com.eg.android.AlipayGphone"))
    }
}
