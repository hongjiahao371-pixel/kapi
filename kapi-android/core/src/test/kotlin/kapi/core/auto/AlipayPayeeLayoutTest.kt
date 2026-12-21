package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class AlipayPayeeLayoutTest {
    private val web="com.alipay.mobile.nebulax.xriver.activity.XRiverActivity"
    private val pkg=AlipayPaymentResult.PACKAGE
    private val bill="""く账单详惰
示例器材行
-1,035.00
交易成功
订单金额 1040.00
银行卡立减 -5.00
支付时闻 2026-01-20 11:37:52
付款方式 储蓄卡(1234)
商品说明 收钱码收款
收款万全称 *甲(个人)
更多
账单管理
账单分类 生活服务
计入收支"""
    private fun window(t:String, activity:String=web)=WalletOcrPolicy.inspectForWindow(pkg,activity,"",t,true)
    @Test fun anchoredRepairPreservesReceiptValuesAndCounterparty() {
        for (variant in listOf("收款万全称 ","|收款万全称：","收款方金称 ","收款方全称 ")) {
            val result=window(bill.replace("收款万全称 ",variant))
            assertTrue("$variant ${result.reason}",result.accepted)
            assertEquals(103500L,result.evidence.parsed?.best?.amountMinor)
            assertEquals("示例器材行",result.evidence.parsed?.merchant)
            assertTrue(result.text!!.contains("收款方全称 *甲(个人)"))
        }
    }
    @Test fun noCounterpartyFromFragmentsOrAnotherTransaction() {
        for (bad in listOf(
            bill.replace("收款万全称","备注 收款万全称"),
            bill.replace("收款万全称","收款万全称备注"),
            bill.replace("收款万全称","收款万全称 *乙(个人)\n收款万全称"),
            bill.replace("商品说明","购物说明"),
            bill.replace("交易成功","交易关闭"),
            bill.replace("交易成功","等待买家付款"),
            bill.replace("账单管理","其他服务"),
            bill.replace("收款万全称 *甲(个人)","收款万全称 123456"),
            bill.replace("支付时闻","创建时间"),
            bill+"\n账单详情\n其他商户\n-23.00\n交易成功",
        )) assertFalse(bad,window(bad).accepted)
        assertFalse(window(bill,"ImageGallery").accepted)
        assertFalse(window(bill,"ChattingUI").accepted)
    }
}
