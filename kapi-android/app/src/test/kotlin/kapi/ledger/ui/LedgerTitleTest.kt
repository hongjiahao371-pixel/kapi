package kapi.ledger.ui

import kapi.ledger.data.TxnEntity
import org.junit.Assert.*
import org.junit.Test

class LedgerTitleTest {
    private fun row(merchant:String?,note:String?,source:String="MANUAL",external:String?="WECHAT_TXN:TEST") =
        TxnEntity("test","L1",6900,"EXPENSE","A1",occurredAt=1791720179000,merchant=merchant,note=note,source=source,externalKey=external)
    @Test fun legacyPaymentChromeUsesExplicitNoteAndDoesNotMutateRows() {
        val r=row("服务","美团平台消费·示例商家·牛排西餐厅")
        assertEquals("美团",ledgerTransactionTitle(r,"正餐"));assertEquals("服务",r.merchant)
        assertEquals("拼多多",ledgerTransactionTitle(row("会员","拼多多平台消费·商品"),"宠物"))
        assertEquals("正餐",ledgerTransactionTitle(row("服务","普通备注"),"正餐"))
    }
    @Test fun manualNamesAndExplicitBrandsArePreserved() {
        assertEquals("服务",ledgerTransactionTitle(row("服务","备注",external=null),"正餐"))
        assertEquals("海底捞会员店",ledgerTransactionTitle(row("海底捞会员店",null),"正餐"))
        assertEquals("备注",ledgerTransactionTitle(row(" ","备注",external=null),"正餐"))
    }
}
