package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class WalletShortResultClarityTest {
    private val low="回首页\n支付成功\nY 26.43\n收款方\n支付宝红包\n付歌方式\n中国银行储蓋卡(0000)\n完成"
    private val high=low.replace("Y ","￥").replace("付歌方式","付款方式").replace("储蓋卡","储蓄卡")
    @Test fun unreadableShortResultGetsPixelsButCannotBecomeAPaymentByItself() {
        assertNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,low))
        assertTrue(WalletOcrPolicy.needsSharperRead(low))
        assertNotNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,high))
        assertEquals(high,WalletOcrPolicy.clearerRead(low,high))
        assertFalse(WalletOcrPolicy.needsSharperRead(high))
    }
    @Test fun extraReadNeverOverridesDifferentMoneyOrFailure() {
        assertEquals(low,WalletOcrPolicy.clearerRead(low,high.replace("26.43","36.43")))
        assertEquals(low,WalletOcrPolicy.clearerRead(low,high.replace("支付成功","支付失败")))
        val foreign=low.replace("Y 26.43","US$26.43")
        assertEquals("A second OCR pass must not relabel foreign money as yuan",foreign,WalletOcrPolicy.clearerRead(foreign,high))
        for(prefix in listOf("账单列表\n筛选\n","按住说话\n","请输入密码\n"))
            assertFalse(prefix,WalletOcrPolicy.needsSharperRead(prefix+low))
        assertFalse(WalletOcrPolicy.needsSharperRead(low.replace("支付成功","支付失败")))
        assertFalse(WalletOcrPolicy.needsSharperRead("商品价格\n￥26.43\n立即购买"))
    }
}
