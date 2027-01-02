package kapi.ledger.auto

import kapi.core.auto.*
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.CategoryEntity
import org.junit.Assert.*
import org.junit.Test

class WechatManualReviewTest {
    private val id="4500000000202612190000000001"
    private val wx=WechatPaymentResult.PACKAGE
    private val flag=MerchantConsensus.OCR_REVIEW
    private val ref="ABC0123456789-0011223344"
    private fun page(name:String,item:String,legal:String,marked:Boolean)=
        "商户全称:$name\n账单详情\n$name\n-29.00\n当前状态 支付成功\n支付时间 2026-12-19 10:15:23\n商品 $item\n商户全称 $legal\n收单机构 某某支付服务有限公司\n支付方式 零钱通\n交易单号 $id\n商户单号 SHOP1234567890123"+
            if(marked)"\n$flag" else ""
    private fun draft(name:String,text:String):AutoDraftEntity {
        val now=1798182000000L
        val e=ReceiptEvidence.evaluate(wx,text,now)
        val sources=if(flag in text)"A11Y,MERCHANT_OCR_DISPUTED" else "A11Y,MERCHANT_REVIEW"
        return AutoDraftEntity("demo","ledger",2900,"EXPENSE",e.time?.selectedAt?:0,
            merchant=name,accountId="A4",source="A11Y",fingerprint="f",createdAt=now,
            originPackage=wx,rawText=text,sources=sources)
    }
    private fun direct(name:String="海山速运",item:String="卡充值")=
        draft(name,page(name,item,name+"有限公司",true))
    private fun market(brand:String="淘宝")=draft(brand+"平台商户",
        page(brand+"平台商户",brand+"订单：ABC0123456789-\n0011223344","示例网络科技(杭州)有限公司",false))

    private fun singleOnly(d:AutoDraftEntity) {
        val e=ReceiptEvidence.evaluate(wx,d.rawText!!,d.createdAt)
        assertTrue("raw and saved evidence must stay review-only",e.merchantProof?.retry==true)
        assertTrue(CaptureEntryPolicy.needsIndividualReview(d))
        assertFalse("verdict="+e.verdict+" fields="+e.reviewFields+" proof="+e.merchantProof+" name="+e.parsed?.merchant,
            CaptureEntryPolicy.requiresQueue(d))
        assertFalse(CaptureEntryPolicy.queueCard(d))
        assertFalse(ReceiptFieldReview.needsMerchant(d))
        assertNull(ReceiptFieldReview.forManualConfirmation(d).message)
        assertEquals(d.merchant,ReceiptLiveNotification.reviewMerchant(d))
    }
    @Test fun compactProofKeepsOriginalReviewAndNeedsIndependentDetailFields() {
        for (d in listOf(market(),market("小红书"),draft("京东",referenceOnly("京东")))) {
            val proof=ReceiptEvidence.evaluate(wx,d.rawText!!,d.createdAt)
            assertTrue(WalletReadPass.corroboratedDetail(proof))
            assertTrue(proof.merchantProof?.retry==true)
            assertTrue(CaptureEntryPolicy.needsIndividualReview(d))
            val key=requireNotNull(proof.identity)
            assertFalse(WalletReadPass.corroboratedDetail(proof.copy(identity=key.copy(provider=key.provider.dropLast(1)))))
            assertFalse(WalletReadPass.corroboratedDetail(proof.copy(text=proof.text+"\n门店 茶山小店")))
            assertFalse(WalletReadPass.corroboratedDetail(proof.copy(text=proof.text+"\n"+flag)))
            assertFalse(WalletReadPass.corroboratedDetail(proof.copy(reviewFields=setOf(ReceiptEvidence.Field.PAYMENT_TIME))))
        }
    }

    @Test fun disputedCompanyKeepsTheSameEvidenceAsAnExtraFullRead() {
        val checks=WalletOcrPolicy.FrameChecks(wx)
        val raw=direct().rawText!!
        assertTrue(WalletReadPass.keepDisputedDetail(raw,checks))
        assertEquals(raw,WalletOcrPolicy.clearerRead(raw,MerchantConsensus.withoutReview(raw),checks))
        for(s in listOf(raw.replace(id,id.dropLast(2)),raw.replace("支付成功","等待付款"),
            raw.replace("海山速运有限公司","其他有限公司"),MerchantConsensus.withoutReview(raw),
            raw.replace("零钱通",""),raw.replace("支付时间","创建时间")))
            assertFalse(WalletReadPass.keepDisputedDetail(s,checks))
    }

    @Test fun samePlatformAndProductReferenceNeedNoInventedStore() {
        for (brand in listOf("淘宝","小红书","京东","拼多多","抖音")) {
            val d=market(brand)
            singleOnly(d)
            singleOnly(d.copy(rawText=d.rawText!!.replace("当前状态 ","当前状态\n").replace("商品 ","商品\n")))
        }
    }
    private fun referenceOnly(brand:String):String =
        "X\n商户全称:$brand\n$brand\n-29.00\n当前状态 支付成功\n支付时间 2026-12-19 10:15:23\n"+
        "商品 商户单号\n$ref\n收单机构 示例支付有限公司\n支付方式 零钱\n交易单号 $id\n商户单号 $ref\n账单服务"
    @Test fun exactPlatformWithRepeatedOrderOffersSingleConfirmation() {
        for (brand in listOf("拼多多","淘宝","京东","小红书","美团","抖音")) {
            val raw=referenceOnly(brand)
            for (s in listOf(raw,raw.substringAfter("商户全称:$brand\n"),
                raw.replace("商户单号\n","商户单号 ").replace("单号 $ref\n账单服务","单号\n$ref\n账单服务"))) {
                singleOnly(draft(brand,s))
                assertNull(MerchantLearning.key(brand))
            }
        }
    }
    @Test fun corroborateAppAndWrappedReferenceOnlyForExplicitSingleConfirmation() {
        for (name in listOf("美团","拼多多","京东")) {
            val raw=referenceOnly(name).replace("商品 商户单号\n$ref","商品 山川茶饮-"+name+"App-\n1234567890123456\n2")
                .replace("支付方式 零钱","支付方式 零钱通")
            val d=draft(name,raw)
            singleOnly(d)
            for (bad in listOf(raw.replace(name+"App","淘宝App"),raw.replace("1234567890123456","1234"),
                raw.replace("收单机构","商户全称 别家公司\n收单机构"),raw.replace("支付方式","门店 另一家\n支付方式"),
                raw.replace("山川茶饮","其他店铺"),raw.replace("2\n收单机构","2 加载中\n收单机构"),
                raw.replace("商户单号","其他信息"),raw+"\n"+flag)) {
                assertTrue(bad,CaptureEntryPolicy.requiresQueue(d.copy(rawText=bad)))
            }
            assertTrue(CaptureEntryPolicy.requiresQueue(d.copy(accountId=null)))
        }
    }

    @Test fun platformReferenceCannotHideAnotherShopOrReplacePaymentIdentity() {
        val raw=referenceOnly("京东")
        val d=draft("京东",raw)
        val variants=listOf(raw.replaceFirst(ref,ref+"5"),raw.replace(ref,id),raw.replace(id,id.dropLast(1)),
            raw.substringBeforeLast("商户单号"),raw.replace("商户全称:京东","商户全称:淘宝"),
            raw.replace("收单机构","商户全称 其他商贸有限公司\n收单机构"),
            raw.replace("收单机构","收款人 青山书局\n收单机构"),
            raw.replace("商品 ","商品 青山书局\n"),raw+"\n店铺 青山书局",raw+"\n商户单号 $ref",
            raw.replace("商品 ","商品说明 "),raw.replace("支付成功","待支付"),
            raw.replace("支付时间","退款方式 零钱\n支付时间"),raw+"\n"+flag)
        for ((i,s) in variants.withIndex())assertTrue("unsafe case $i",CaptureEntryPolicy.requiresQueue(d.copy(rawText=s)))
        for (bad in listOf(d.copy(restoreTxnId="deleted"),d.copy(likelyDuplicateOf="other"),
            d.copy(accountId="A3"),d.copy(merchant="拼多多"),d.copy(amountMinor=2700),
            d.copy(occurredAt=d.occurredAt+1000),d.copy(currencyConversionJson="{}"),d.copy(sources=d.sources+",MERCHANT_SUGGESTION")))
            assertTrue(CaptureEntryPolicy.requiresQueue(bad))
    }
    @Test fun resolvedCompanyRequiresTwoIndependentFields() {
        for (merchant in listOf("海山速运","顺丰速运","青山餐饮","万里书店")) {
            val d=direct(merchant)
            singleOnly(d)
            assertFalse(CaptureEntryPolicy.merchantNeedsCheck(d))
            assertTrue(CaptureEntryPolicy.merchantDisputed(d))
            assertFalse(flag in CaptureEntryPolicy.categoryText(d)!!)
            singleOnly(d.copy(rawText=d.rawText!!.replace("商户全称 ","商户全称\n")))
        }
    }
    @Test fun platformNativeAndOcrShareEvidence() {
        for(brand in listOf("淘宝","京东","小红书","美团")) {
            val d=market(brand)
            val rows=d.rawText!!.substringAfter("\n")
            singleOnly(d.copy(rawText=rows))
        }
    }
    @Test fun walletNamesAreNeverMerchantsAndBindingIsIndependent() {
        val d=direct()
        for ((method,id) in listOf("零 钱 通" to "A4","微信零钱通" to "A4","微信零钱" to "A4","零 钱" to "A4")) {
            assertTrue(MerchantName.isFundingValue(method))
            assertTrue(MerchantName.isInterfaceLabel(method))
            val draft=d.copy(rawText=d.rawText!!.replace("零钱通",method),accountId=id)
            singleOnly(draft)
            val e=ReceiptFieldReview.assessment(draft)!!
            assertEquals(d.merchant,e.fact(ReceiptEvidence.Field.MERCHANT).value)
            assertEquals(method.replace(" ",""),e.fact(ReceiptEvidence.Field.ACCOUNT).value?.replace(" ",""))
        }
        assertFalse(MerchantName.isFundingValue("零钱通便利店"))
        assertFalse(MerchantName.isFundingValue("零食铺子"))
    }
    @Test fun merchantProofRequiresSameLedgerAndCompleteOrderWhenRestoring() {
        val d=direct()
        val linked=d.copy(restoreTxnId="prior",fingerprint=kapi.ledger.data.LedgerDedupe.cacheKey(d.ledgerId,"WECHAT_TXN:"+id))
        singleOnly(linked)
        assertTrue(CaptureEntryPolicy.requiresQueue(linked.copy(ledgerId="other")))
        assertTrue(CaptureEntryPolicy.requiresQueue(linked.copy(fingerprint=linked.fingerprint.dropLast(1))))
        assertTrue(CaptureEntryPolicy.requiresQueue(linked.copy(accountId="A7")))
        assertTrue(CaptureEntryPolicy.requiresQueue(linked.copy(rawText=d.rawText!!.replace("海山速运有限公司","海山速递有限公司"))))
    }
    @Test fun doNotSelectShorterWalletOrWrongAccount() {
        for (d in listOf(market(),direct())) {
            for (bad in listOf(d.copy(accountId="A7"),d.copy(rawText=d.rawText!!.replace("零钱通","零钱线通")),
                d.copy(rawText=d.rawText!!.replace("零钱通","零线通(0")),
                d.copy(rawText=d.rawText!!.replace("零钱通","零钱通(O")),
                d.copy(rawText=d.rawText!!.replace("零钱通","建设银行储蓄卡(1234)")))) {
                assertTrue(CaptureEntryPolicy.requiresQueue(bad))
                assertEquals(setOf(ReceiptEvidence.Field.ACCOUNT),ReceiptFieldReview.assessment(bad)?.reviewFields)
                assertEquals("核对账户",ReceiptReviewHint.queue(bad).compact)
            }
            singleOnly(d.copy(rawText=d.rawText!!.replace("零钱通","零钱"),accountId="A4"))
        }
        assertTrue(WechatMerchantLayout.storedValue(CaptureEntryPolicy.categoryText(direct(),true)!!))
    }
    @Test fun parenthesizedSuffixMustMatchCompletely() {
        val name="河岸快餐店(个体工商户)"
        val good=draft(name,page(name,"河岸牛肉串·北市店","河岸快餐店（个体工商户）",true))
        singleOnly(good)
        assertFalse(WechatMerchantLayout.sameCompany("海山餐厅(北店)","海山餐厅(南店)"))
        assertFalse(WechatMerchantLayout.sameCompany("海山餐厅","海山餐厅(南店)"))
        assertFalse(WechatMerchantLayout.sameCompany("海山餐厅(北店","海山餐厅(北店"))
        assertFalse(WechatMerchantLayout.sameCompany("海山餐厅(**)","海山餐厅(**)"))
    }
    @Test fun damagedWalletAndCompanyHeadingInAnOldDraft() {
        val d=direct()
        val raw=d.rawText!!.replace("商户全称 海山", "商户至称 海山").replace("零钱通","零线逼")
        val old=d.copy(rawText=raw)
        assertTrue(CaptureEntryPolicy.requiresQueue(old))
        assertTrue(CaptureEntryPolicy.needsIndividualReview(old))
        assertEquals(setOf(ReceiptEvidence.Field.ACCOUNT),ReceiptFieldReview.assessment(old)?.reviewFields)
        assertEquals(raw,old.rawText)
        for (other in listOf(raw.replace("收单机构","其他信息"),raw.replace("海山速运有限公司","海山物流有限公司"),
            raw.replace("商户至称","商户全称 另一家公司\n商户至称"),raw.replace("商户至称","收款方全称"))) {
            assertTrue(ReceiptFieldReview.needsMerchant(old.copy(rawText=other)))
        }
        for (good in listOf("零钱","零钱通","微信零钱通","招商银行(1000)"))
            assertFalse(WechatMerchantLayout.unclearWallet(good))
    }
    @Test fun mixedEvidenceMissingDataAndDuplicatesStayBlocked() {
        for(d in listOf(market(),direct())) {
            val s=d.rawText!!
            for (bad in listOf(d.copy(sources=d.sources+",MERCHANT_SUGGESTION"), d.copy(accountId=null),
                d.copy(restoreTxnId="deleted"),d.copy(likelyDuplicateOf="old"),d.copy(originPackage=AlipayPaymentResult.PACKAGE),
                d.copy(source="NOTIFY"),d.copy(amountMinor=2899),d.copy(occurredAt=d.occurredAt+1000),
                d.copy(direction="INCOME"),d.copy(currencyConversionJson="{}"),d.copy(merchant="山海速运"),
                d.copy(rawText=s.replace(id,id.dropLast(1))),d.copy(rawText=s.replace("支付成功","待支付")),
                d.copy(rawText=s.replaceFirst("当前状态","收款方全称 海岸书屋\n当前状态")),
                d.copy(rawText=s.replace("支付方式 零钱通","支付方式 零钱通\n付款方式 测试卡")),
                d.copy(rawText=s.replace("商品 ","门店名称 青山西街店\n商品 ")),
                d.copy(rawText=s.replace("商品 ","-12.00\n商品 ")),
                d.copy(rawText=s.replace("商品 ","原币 USD 4.00\n商品 ")),
                d.copy(rawText=s.replace("支付时间","退款方式 零钱\n支付时间")),
                d.copy(rawText=s+AutoCapturePipeline.RAW_SEPARATOR+s))) assertTrue(CaptureEntryPolicy.requiresQueue(bad))
        }
    }
    @Test fun neverTreatProcessorOrGeneratedHeaderAsAnIndependentVote() {
        val d=direct()
        val s=d.rawText!!
        val legal="商户全称 海山速运有限公司"
        for (bad in listOf(s.replace(legal,""),s.replace(legal,"收单机构 海山速运有限公司"),
            s.replace(legal,"商户全称 海山速递有限公司"),s.replace(legal,legal+"\n商户全称 另一家有限公司"),
            s.replace(legal,"商户全称 海山速运物流有限公司"),s.removeSuffix("\n"+flag),
            s.replace("海山速运\n-","海山速递\n-"))) {
            val blocked=d.copy(rawText=bad)
            assertTrue(CaptureEntryPolicy.requiresQueue(blocked))
            assertTrue(ReceiptFieldReview.needsMerchant(blocked))
        }
        val shop=market()
        for (bad in listOf("京东订单:"+ref,"淘宝订单:123","淘宝订单:***","淘宝其他商品","淘宝订单:此处是店名"))
            assertTrue(CaptureEntryPolicy.requiresQueue(shop.copy(rawText=shop.rawText!!.replace("淘宝订单：ABC0123456789-\n0011223344",bad))))
    }
    @Test fun personalTransferQrAndRefundAreNotMerchantPages() {
        for ((label,kind) in listOf("微信红包-来自小山" to WechatMerchantLayout.Kind.PEER,
            "转账-转给小海" to WechatMerchantLayout.Kind.PEER,
            "扫二维码付款-给小海" to WechatMerchantLayout.Kind.QR,
            "退款成功" to WechatMerchantLayout.Kind.REFUND)) {
            assertEquals(kind,WechatMerchantLayout.read(listOf(label,"-29.00","当前状态 支付成功"),label).kind)
        }
    }
    @Test fun cardTopUpDoesNotInheritDeliveryOrFoodFromMerchant() {
        val name="顺丰速运"
        val rows=listOf(CategoryEntity("c","l",name="通讯"), CategoryEntity("x","l",parentId="c",name="快递"))
        val snapshot=AutoCategory.Snapshot(rows,emptyList(),(1..3).map {
            CategoryIntelligence.Sample(it.toString(),name,"x","EXPENSE",it.toLong(),100)
        })
        for(item in listOf("卡充值","会员卡充值","储值卡充值","余额充值")) {
            val text=CaptureEntryPolicy.categoryText(direct(name,item))!!
            assertNull(CategoryRules.classify(name,text,false))
            val result=snapshot.decide(name,text,"EXPENSE")
            if (item == "卡充值") {
                assertEquals("x",result.categoryId)
                assertEquals("COURIER_TOPUP",result.source)
                assertEquals("快递", CategoryRules.candidates(name,text,false).single().minor)
                assertEquals("x", result.candidates.single().categoryId)
                assertTrue(result.needsReview)
            } else {
                assertNull(result.categoryId)
                assertTrue(CategoryRules.candidates(name,text,false).isEmpty())
                assertFalse(result.needsReview)
            }
        }
        assertEquals("快递",CategoryRules.classify(name,direct(name,"寄件运费").rawText,false)?.minor)
        assertEquals("话费",CategoryRules.classify("京东",page("京东","手机充值","测试有限公司",false),false)?.minor)
    }
}
