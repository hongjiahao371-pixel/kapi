package kapi.ledger.auto

import kapi.core.auto.AlipayPaymentResult
import kapi.core.auto.ReceiptEvidence
import kapi.ledger.data.TxnEntity
import org.junit.Assert.*
import org.junit.Test

class MerchantReviewTest {
    @Test fun collapsedDetailOffersOnlyAStrictlyCorroboratedOldShop() {
        val shop="青山精品果汇南门店"
        val page="账单详情\n$shop\n-16.17\n交易成功\n支付时间 2026-03-18 10:40:22\n付款方式 支付宝余额\n商品说明 $shop\n收款方全称 西街零售店(个体工商户)"
        val e=ReceiptEvidence.evaluate(AlipayPaymentResult.PACKAGE,page)
        val row=TxnEntity("id","ledger",1617L,"EXPENSE","a",occurredAt=requireNotNull(e.time).selectedAt,
            merchant="青山水果精品",source="A11Y",note=shop)
        assertEquals(shop,ReceiptFieldReview.merchantDifference(row,e))
        for(other in listOf(row.copy(source="MANUAL"),row.copy(note=null),row.copy(merchant="青山精品北门店"),
            row.copy(occurredAt=row.occurredAt+1000),row.copy(externalKey="ALIPAY_TXN:2026041722001234567890123456"),
            row.copy(amountMinor=1618),row.copy(deleted=true),row.copy(direction="INCOME"),row.copy(merchant=shop)))
            assertNull(ReceiptFieldReview.merchantDifference(other,e))
    }
}
