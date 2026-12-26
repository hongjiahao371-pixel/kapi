package kapi.core.auto

import kapi.core.llm.ScreenshotBillParser
import org.junit.Assert.*
import org.junit.Test

class WechatProfileMerchantTest {
    private val wx=WechatPaymentResult.PACKAGE
    private val applet="com.tencent.mm.plugin.appbrand.ui.AppBrandPluginUI"
    private val tabs="服务 会员 0交易详洋情"
    private val number="4500000000202611250000000001"
    private val raw="拼多多 ♡喜欢\n等123万+人喜欢\n@小程序 促销活动>\n$tabs\n-7.20\n拼多多\n当前状态 支付成功\n支付时间 2026-11-25 19:12:34\n商品 |商户单号\nTESTORDER000000000000\n123\n收单机构 示例支付有限公司\n|支付万式 零钱\n交易单号 $number\n商户单号 TESTORDER000000000000\n123"

    @Test fun receiptSlotWinsOverJoinedTabsAndPreviouslyCopiedNoise() {
        for(t in listOf(tabs,"服务 会员 ⓥ交易祥洋情","服务 会员 0.交易详洋情","会员 小程序 ○交易详样情","服务|会 员 o交 易洋详情","主页 ○ 交易详 情")) {
            assertTrue(t,MerchantName.isInterfaceLabel(t))
            assertNull(MerchantLearning.key(t))
            val frame=raw.replace(tabs,t)
            val accepted=requireNotNull(WalletOcrPolicy.acceptedForWindow(wx,applet,"",frame,true))
            assertNull(ScreenshotBillParser.verifiedHeading(frame,720))
            assertFalse(accepted.contains("商户全称"))
            assertEquals("拼多多平台消费",NoteComposer.compose(accepted))
            for(input in listOf(frame,accepted,frame.replaceFirst("\n","\n商户全称：$t\n"))) {
                val e=ReceiptEvidence.evaluate(wx,input)
                assertTrue(t,e.canPrompt)
                assertEquals("拼多多",e.parsed?.merchant)
                assertEquals(720L,e.parsed?.best?.amountMinor)
                assertEquals("WECHAT_TXN:$number",e.identity?.provider)
                assertEquals(MerchantConsensus.Grade.WEAK,e.merchantProof?.grade)
                assertEquals(true,e.merchantProof?.retry)
                assertEquals("PAYMENT",e.time?.source)
            }
        }
    }
    @Test fun labelledStoreAndConflictsTakePriorityOverPlatform() {
        val split=raw.replace("拼多多","京东").replace("当前状态 支付成功","当前状态\n支付成功")
        assertEquals("京东",ReceiptEvidence.evaluate(wx,split).parsed?.merchant)
        val store=split+"\n商户全称 云朵书屋"
        assertEquals("云朵书屋",ReceiptEvidence.evaluate(wx,store).parsed?.merchant)
        assertNull(ReceiptEvidence.evaluate(wx,store+"\n商家名称 测试药店").parsed?.merchant)
        for(real in listOf("山姆会员商店","会员服务中心","交易详情咨询服务","文字介绍服务 会员 0交易详洋情","服务会员交易明细")) {
            assertFalse(real,MerchantName.isInterfaceLabel(real))
            if (!real.contains("交易详情"))assertEquals(real,ScreenshotBillParser.displayHeading("账单详情\n$real\n-7.20",720L))
        }
    }
    @Test fun noPaymentFromProfileChatFailureOrMultiBill() {
        for(invalid in listOf(raw.substringBefore("-7.20"),raw.replace("支付成功","交易关闭"),
            raw.replace("支付成功","待支付"),"账单列表\n筛选\n$raw","选择联系人\n$raw",raw+"\n-34.50"))
            assertNull(WalletOcrPolicy.acceptedForWindow(wx,applet,"",invalid,true))
        assertNull(WalletOcrPolicy.acceptedForWindow(wx,"ImageGalleryUI","",raw,true))
    }
}
