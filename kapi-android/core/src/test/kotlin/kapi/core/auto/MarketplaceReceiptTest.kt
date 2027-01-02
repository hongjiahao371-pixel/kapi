package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class MarketplaceReceiptTest {
    private val wx=WechatPaymentResult.PACKAGE
    private val id="4500000000202609020000000001"
    private val branch="青山咖啡(中心商业街店)"
    private val product="$branch-美团App-1234567890000"
    private val text="美团\n服务 o交易详惰\n-17.80\n当前状态 支付成功\n支付时间 2026年09月02日 13:12:54\n商品 $product\n收单机构 测试支付有限公司\n支付方式 零钱通\n交易单号 $id\n商户单号 20260902000000200001"
    @Test fun navigationVariants() {
        for(t in listOf("服务 o交易详惰","服务交易详情","服务 会员 ○交易详清","主页 o交易详情","|服务丨会员｜交易详情","会员 •交易详情".replace('•','●'),"交易详信","服务 O 交易详 情")) {
            assertTrue(t,MerchantName.isInterfaceLabel(t))
            val r=ReceiptEvidence.evaluate(wx,text.replace("服务 o交易详惰",t))
            assertTrue(r.reason.toString(),r.canPrompt)
            assertEquals(t,branch,r.parsed?.merchant)
            assertEquals(1780L,r.parsed?.best?.amountMinor)
            assertEquals("WECHAT_TXN:$id",r.identity?.provider)
        }
        for(real in listOf("松林服务中心","会员服务店","文字介绍服务交易详情","主页生活馆"))
            assertFalse(real,MerchantName.isInterfaceLabel(real))
    }
    @Test fun aWrappedMarketplaceOrderIsStillAStore() {
        val frame=text.replace("服务 o交易详惰","美团").replace("App-1234567890000","App-\n1234567890000\n2")
        val normalized=requireNotNull(WalletOcrPolicy.accepted(wx,frame))
        assertEquals(branch,ReceiptEvidence.evaluate(wx,normalized).parsed?.merchant)
        assertNotEquals(branch,ReceiptEvidence.evaluate(wx,frame.replace("1234567890000","外卖优惠券")).parsed?.merchant)
    }
    @Test fun explicitNamesAndConflictsWin() {
        assertEquals("江南书店",ReceiptEvidence.evaluate(wx,text+"\n商户全称 江南书店").parsed?.merchant)
        assertNull(ReceiptEvidence.evaluate(wx,text+"\n商户全称 江南书店\n商户名称 石门书店").parsed?.merchant)
        for(p in listOf("冰咖啡-美团","咖啡券(两杯)-美团","看这里(商业街店)","美团会员",
            "$branch-美团App-123...","$branch-美团App-12345678\n商品 另一间(新区店)-美团"))
            assertNotEquals(p,branch,ReceiptEvidence.evaluate(wx,text.replace(product,p)).parsed?.merchant)
        assertFalse(ReceiptEvidence.evaluate(wx,text.replace("支付成功","支付失败")).canPrompt)
        assertFalse(ReceiptEvidence.evaluate(wx,"服务 交易详情\n商品 $product\n-17.80").canPrompt)
        assertEquals(branch,MerchantName.branchFromNote("美团平台消费·$branch-美团"))
        assertNull(MerchantName.branchFromNote("京东平台消费·$branch-美团"))
    }
    @Test fun echoedDateDigitNeedsTwoCellReadsAndIndependentPaymentDay() {
        val good=id
        val bad=id.take(14)+id[13]+id.drop(14)
        val day="2026-09-02 13:12:54"
        val field=kapi.core.llm.ReceiptFieldConsensus
        assertEquals(good,field.verifiedWechatCell(bad,day,listOf(good,good)))
        for (r in listOf(listOf(good),listOf(bad,good),listOf(good,good.dropLast(1)+"2")))
            assertNull(field.verifiedWechatCell(bad,day,r))
        assertNull(field.verifiedWechatCell(bad,day.replace("02 13","03 13"),listOf(good,good)))
        assertNull(field.verifiedWechatCell(good+"1",day,listOf(good,good)))
        assertFalse(WalletOcrPolicy.wechatDateRetry("WECHAT_TXN:$bad","ALIPAY_TXN:$good"))
    }
    @Test fun oneVisitOnlyWhenDateEchoAndSeparateOrderMatch() {
        val base=text.replace("服务 o交易详惰\n","")
        val retry=base.replace(id,id.take(14)+id[13]+id.drop(14))
        for((original,extra) in listOf(base to retry,retry to base)) {
            fun check(next:String,same:Boolean) {
                val session=ReceiptSession()
                val k=requireNotNull(session.detail(wx,7,original,0,true))
                assertTrue(session.claim(k))
                session.existing(k,"saved")
                val n=requireNotNull(session.detail(wx,7,next,2,true))
                assertEquals(same,n==k)
                assertEquals(!same,session.claim(n))
                session.leave()
                assertNotEquals(k,session.detail(wx,7,next,3,true))
            }
            check(extra,true)
            check(extra.replace("200001","200002"),false)
            check(extra.replace("13:12:54","13:12:55"),false)
            check(extra.replace("17.80","17.81"),false)
            check(extra.substringBefore("商户单号"),false)
            check(extra.replace("4500","4200"),false)
        }
    }

    @Test fun prefixIsOnlyAnOcrRetryHint() {
        val full=text.replace("服务 o交易详惰\n","")
        val short=full.replace(id,id.dropLast(1))
        assertTrue(WalletOcrPolicy.needsSharperRead(short,WalletOcrPolicy.FrameChecks(wx)))
        assertEquals(full,WalletOcrPolicy.clearerRead(short,full))
        for(changed in listOf(full.replace("17.80","19.50"),full.replace("13:12","13:13"),full.replace("青山","黑山"),full.replace(id,"42"+id.drop(2))))
            assertEquals(short,WalletOcrPolicy.clearerRead(short,changed))
        assertFalse(WalletOcrPolicy.isWechatPrefixPair("WECHAT_TXN:$id","WECHAT_TXN:"+id.dropLast(1)+"0"))
    }

    @Test fun wechatDistinguishesScanStorefrontFromOperatorAndAcquirer() {
        val receipt="账单详情\n青山小吃\n-17.80\n当前状态 支付成功\n支付时间 2026年09月02日 13:12:54\n商品 美团收银89000000888\n商户全称 示例服务有限公司第四分公司\n收单机构 财付通支付科技有限公司\n支付方式 零钱通\n交易单号 $id"
        for(raw in listOf(receipt,receipt.substringAfter("\n"),receipt.lines().reversed().joinToString("\n"))) {
            for(screen in listOf(raw,requireNotNull(WalletOcrPolicy.accepted(wx,raw)))) {
                val e=ReceiptEvidence.evaluate(wx,screen)
                assertEquals("青山小吃",e.parsed?.merchant)
                assertEquals(1780L,e.parsed?.best?.amountMinor)
                assertEquals("WECHAT_TXN:$id",e.identity?.provider)
            }
        }
        for(label in listOf("付款码支付","付款码付款","条码支付","扫码支付")) {
            val raw=receipt.replace("青山小吃",label)
            for(input in listOf(raw,raw.lines().reversed().joinToString("\n"),requireNotNull(WalletOcrPolicy.accepted(wx,raw))))
                assertEquals(label,"示例服务有限公司第四分公司",ReceiptEvidence.evaluate(wx,input).parsed?.merchant)
        }
        val bare=receipt.replace("\n商户全称 示例服务有限公司第四分公司","")
        for(value in listOf("经营者 张三","财付通支付科技有限公司")) {
            val raw=bare.replace("青山小吃",value)
            for(screen in listOfNotNull(raw,WalletOcrPolicy.accepted(wx,raw))) {
                val e=ReceiptEvidence.evaluate(wx,screen)
                assertNull(e.parsed?.merchant)
                assertNotEquals(ReceiptEvidence.Verdict.READY,e.verdict)
            }
        }
        val direct=bare.replace("青山小吃","扫码付款").replace("美团收银89000000888","咖啡\n收款商户 青山餐厅")
        assertEquals("青山餐厅",ReceiptEvidence.evaluate(wx,direct).parsed?.merchant)
    }

    @Test fun wechatQrNeedsAnActualRecipient() {
        val raw="交易详情\n-4.00\n付款标题\n当前状态 支付成功\n收款方备注 二维码收款\n支付方式 零钱\n转账时间 2026年10月13日 10:17:54\n转账单号 10001073012026101300000000000001"
        for (title in listOf("扫二维码付款-给","扫码付款—给","扫二维码付款\n给","扫二维码付款：给")) {
            val full=raw.replace("付款标题",title+"春天奶茶")
            for(screen in listOf(full,requireNotNull(WalletOcrPolicy.accepted(wx,full)))) {
                assertEquals("春天奶茶",ReceiptEvidence.evaluate(wx,screen).parsed?.merchant)
            }
        }
        assertNull(ReceiptEvidence.evaluate(wx,raw.replace("付款标题","扫二维码付款-给")).parsed?.merchant)
        val remote=raw.replace("付款标题","扫二维码付款-给")+"\n备注\n扫码付款—给另一人"
        assertNull(WechatQrCounterparty.read(remote))
        assertNull(ReceiptEvidence.evaluate(wx,remote).parsed?.merchant)
        val reversed=raw.replace("付款标题","扫码付款\n给青山小吃").lines().reversed().joinToString("\n")
        assertEquals("青山小吃",ReceiptEvidence.evaluate(wx,reversed).parsed?.merchant)
        assertFalse(ReceiptEvidence.evaluate(wx,"扫二维码付款-给春天奶茶\n-4.00\n聊天记录").canPrompt)
    }

    @Test fun platformAliasAndSeparateStoreNeedProductEvidence() {
        val base="账单详情\n美团外卖\n-17.80\n当前状态 支付成功\n支付时间 2026年09月02日 13:12:54\n商品 $product\n支付方式 零钱通\n交易单号 $id"
        assertEquals(branch,ReceiptEvidence.evaluate(wx,base).parsed?.merchant)
        val candidate=ReceiptEvidence.evaluate(wx,base.replace(product,"双人套餐\n门店名称 青山茶馆"))
        assertEquals("青山茶馆",candidate.parsed?.merchant)
        assertEquals(ReceiptEvidence.Verdict.REVIEW,candidate.verdict)
        val split=base.replace(product,"双人套餐\n门店名称\n青山茶馆")
        assertEquals("青山茶馆",ReceiptEvidence.evaluate(wx,split).parsed?.merchant)
        assertEquals(ReceiptEvidence.Verdict.REVIEW,ReceiptEvidence.evaluate(wx,split).verdict)
        val wrapped=base.replace("App-","App-\n")
        for (screen in listOf(wrapped,wrapped.lines().reversed().joinToString("\n"),wrapped+"\n商户全称 示例服务有限公司"))
            assertEquals(branch,ReceiptEvidence.evaluate(wx,screen).parsed?.merchant)
        assertNull(ReceiptEvidence.evaluate(wx,base+"\n门店名称 其他茶馆").parsed?.merchant)
        assertFalse(MerchantName.matchesPlatformProduct(base,"京东",branch))
        assertFalse(MerchantName.matchesPlatformProduct(base,"美团","其他店"))
    }

    @Test fun aliBranchIsAnOptionalHintNotAnAutomaticRewrite() {
        val raw="账单详情\n青山茶饮股份有限公司\n-15.00\n交易成功\n支付时间 2026-12-11 12:12:08\n付款方式 余额\n商品说明 青山茶饮913111店\n收款方全称 青山茶饮股份有限公司"
        fun evidence(screen:String)=ReceiptEvidence.evaluate(AlipayPaymentResult.PACKAGE,screen)
        assertEquals("青山茶饮股份有限公司",evidence(raw).parsed?.merchant)
        assertEquals("青山茶饮913111店",MerchantName.shopHint(evidence(raw)))
        val joined=raw.replace("青山茶饮913111店","消费:青山·柠檬茶(时代天街\n店)")
        assertEquals("青山·柠檬茶(时代天街店)",MerchantName.shopHint(evidence(joined)))
        for(s in listOf(raw.replace("青山茶饮913111店","其他茶饮913111店"),raw+"\n商品说明 第二件商品",
            raw.replace("青山茶饮913111店","双人套餐"),joined.replace("天街\n店)","天街"),
            raw.replace("交易成功","交易失败"),MerchantConsensus.carryReview(raw,true)))assertNull(MerchantName.shopHint(evidence(s)))
    }
}
