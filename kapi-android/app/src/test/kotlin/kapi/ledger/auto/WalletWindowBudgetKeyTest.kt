package kapi.ledger.auto

import kapi.core.auto.WalletOcrBudget
import kapi.core.auto.WalletOcrPolicy
import org.junit.Assert.*
import org.junit.Test

class WalletWindowBudgetKeyTest {
    @Test fun qualifiedActivityGetsItsOwnBoundedRetryAfterUnknownOwnerWasExhausted() {
        val unknown=WalletWindow("com.tencent.mm",WalletOcrPolicy.OPAQUE_NATIVE_RECOVERY,12,1,"",true,true)
        val merchant=unknown.copy(activity="com.tencent.mm.plugin.appbrand.ui.AppBrandPluginUI")
        assertNotEquals(unknown.key,merchant.key)
        assertFalse(unknown.samePage(merchant))
        val budget=WalletOcrBudget();assertTrue(budget.acquire(unknown.key,1000));budget.stop(unknown.key)
        assertNull(budget.retryAfter(unknown.key,2000))
        assertTrue(budget.acquire(merchant.key,2000));budget.stop(merchant.key)
        assertNull(budget.retryAfter(merchant.key,3000))
        assertEquals(merchant.key,merchant.copy().key)
    }

    @Test fun sameAmountInReusedWindowIsNotAnIdenticalNativeRepaint() {
        val first=WalletWindow("com.eg.android.AlipayGphone","XRiverActivity",12,1,
            "账单详情\n甲商店\n-35.00\n交易成功\n支付时间\n2025-01-02 10:00:00")
        assertTrue(first.samePage(first.copy()))
        assertFalse(first.samePage(first.copy(nodeText=first.nodeText.replace("甲","乙").replace("支付时间","创建时间"))))
        assertFalse(first.samePage(first.copy(generation=2)))
        assertFalse(first.samePage(first.copy(nodeText="")))
        assertFalse(first.samePage(first.copy(preferScreenshot=true)))
    }
}
