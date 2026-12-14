package kapi.ledger.auto

import android.os.Handler
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 窗口关闭必须取消旧计时，否则旧账单的回调会关闭后来打开的确认窗。 */
@RunWith(AndroidJUnit4::class)
class BillOverlayLifetimeTest {
    @Test fun closingWindowCancelsItsPendingAutoHide() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        check(instrumentation.targetContext.packageName == "kapi.ledger.verify")
        instrumentation.runOnMainSync {
            val service = BillOverlayService()
            val field = BillOverlayService::class.java.getDeclaredField("handler").apply { isAccessible = true }
            val handler = field.get(service) as Handler
            val staleAutoHide = Runnable { error("旧窗口计时不应继续执行") }
            handler.postDelayed(staleAutoHide, 90_000)
            try {
                assertTrue(handler.hasCallbacks(staleAutoHide))
                BillOverlayService::class.java.getDeclaredMethod("removeWindow").apply {
                    isAccessible = true
                }.invoke(service)
                assertFalse(handler.hasCallbacks(staleAutoHide))
            } finally {
                handler.removeCallbacksAndMessages(null)
                service.onDestroy()
            }
        }
    }
}
