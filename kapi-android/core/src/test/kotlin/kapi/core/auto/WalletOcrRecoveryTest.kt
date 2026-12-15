package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class WalletOcrRecoveryTest {
    @Test fun unreadableExitCanRequestSharperPixelsButCannotProvePayment() {
        val bad="付款结果\n支付成功\n待测试朋友确认收款\n26.43\n完戌井返回"
        val good=bad.replace("完戌井","完成并").replace("26.43","￥26.43")
        assertNull(WalletOcrPolicy.accepted(WechatPaymentResult.PACKAGE,bad))
        assertTrue(WalletOcrPolicy.needsSharperRead(bad))
        assertFalse(WalletOcrPolicy.needsSharperRead(bad.replace("支付成功","等待支付")))
        assertFalse(WalletOcrPolicy.needsSharperRead(bad.replace("26.43","26.43\n18.00")))
        assertEquals(good,WalletOcrPolicy.clearerRead(bad,good))
        assertEquals(bad,WalletOcrPolicy.clearerRead(bad,good.replace("26.43","28.43")))
        assertEquals(bad,WalletOcrPolicy.clearerRead(bad,good.replace("支付成功","支付失败")))
    }
}
