package kapi.ledger.auto

import kapi.core.auto.CategoryIntelligence
import kapi.core.auto.MerchantConsensus
import kapi.ledger.data.CategoryEntity
import org.junit.Assert.*
import org.junit.Test

class AutoCategoryQualityTest {
    @Test fun historyMustPointToAnExistingCategoryOfTheRightDirection() {
        val rows=listOf(CategoryEntity("valid","l",name="自建"),
            CategoryEntity("income","l",name="其他",kind="INCOME"),
            CategoryEntity("orphan","l",parentId="lost",name="旧分类"))
        val name="青峰云集"
        fun snapshot(category:String)=AutoCategory.Snapshot(rows,emptyList(),(1..3).map {
            CategoryIntelligence.Sample(it.toString(),name,category,"EXPENSE",it.toLong(),100)
        })
        for(id in listOf("removed","income","orphan"))
            assertNull(snapshot(id).decide(name,null,"EXPENSE").categoryId)
        val valid=snapshot("valid")
        assertEquals("valid",valid.decide(name,null,"EXPENSE").categoryId)
        val conflict=valid.decide(name,MerchantConsensus.OCR_REVIEW,"EXPENSE")
        assertNull(conflict.categoryId)
        assertTrue(conflict.needsReview)
    }

    @Test fun merchantDisputeLeavesCategoryUnsetEvenWhenProductMatches() {
        val resolver=AutoCategory.Snapshot(listOf(CategoryEntity("food","l",name="餐饮"),
            CategoryEntity("meal","l",parentId="food",name="正餐")),emptyList(),emptyList())
        val raw="商品说明 青风小吃订单\n账单分类 餐饮美食\n"+MerchantConsensus.OCR_REVIEW
        val found=resolver.decide("青丰小吃(南山店)",raw,"EXPENSE")
        assertNull(found.categoryId)
        assertTrue(found.needsReview)
        assertEquals("meal",found.candidates.single().categoryId)
        assertTrue(resolver.decide("林西面包店",raw,"EXPENSE").candidates.isEmpty())
        assertTrue(resolver.decide("青丰小吃(南山店)",raw,"INCOME").candidates.isEmpty())
    }
}
