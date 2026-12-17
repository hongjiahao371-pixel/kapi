package kapi.ledger.auto

import kapi.core.auto.WalletOcrPolicy
import org.junit.Assert.*
import org.junit.Test

class WalletActivityContextsTest {
    private val wx="com.tencent.mm"
    private val bill="$wx.plugin.appbrand.ui.AppBrandPluginUI"
    private val chat="$wx.ui.chatting.ChattingUI"

    @Test fun lateLauncherStateDoesNotRestartMerchantOcr() {
        val contexts=WalletActivityContexts()
        contexts.observe(wx,12,bill)
        contexts.observe(wx,11,"$wx.ui.LauncherUI")
        assertFalse(contexts.canRearmFromState(11,12))
        assertTrue(contexts.canRearmFromState(12,12))
        assertTrue(contexts.canRearmFromState(-1,12))
        assertTrue(contexts.canRearmFromState(11,11))
    }

    @Test fun coveredChatEventCannotCancelVisibleReceiptOwner() {
        val contexts=WalletActivityContexts()
        contexts.observe(wx,11,chat)
        contexts.observe(wx,12,bill)
        contexts.observe(wx,11,chat) // WeChat emits this after the merchant opens.
        assertEquals(bill,contexts.activity(wx,12))
        assertEquals(chat,contexts.activity(wx,11))
        assertTrue(WalletOcrPolicy.candidate(wx,contexts.activity(wx,12),"",false))
        assertFalse(WalletOcrPolicy.candidate(wx,contexts.activity(wx,11),"",false))
    }

    @Test fun unknownWindowCannotInheritAnotherWindowsPermissionOrExclusion() {
        val contexts=WalletActivityContexts()
        contexts.observe(wx,11,chat)
        assertEquals("",contexts.activity(wx,12))
        assertEquals(WalletOcrPolicy.OPAQUE_NATIVE_RECOVERY,
            WalletOcrPolicy.recoveredActivity(wx,contexts.activity(wx,12),true))
        contexts.observe(wx,12,bill)
        contexts.observe(wx,13,"$wx.ui.tools.ImageGalleryUI")
        assertFalse(WalletOcrPolicy.candidate(wx,contexts.activity(wx,13),"",true))
        assertEquals(bill,contexts.activity(wx,12))
    }

    @Test fun namespaceAndBoundedRetentionKeepIndependentWindowsSeparate() {
        val contexts=WalletActivityContexts(2)
        contexts.observe(wx,11,bill)
        contexts.observe(wx,12,chat)
        contexts.observe(wx,12,"android.widget.FrameLayout")
        assertEquals(chat,contexts.activity(wx,12))
        assertEquals("",contexts.activity("other.app",11))
        contexts.observe(wx,13,bill)
        assertEquals("",contexts.activity(wx,11))
        assertEquals(chat,contexts.activity(wx,12))
    }
}
