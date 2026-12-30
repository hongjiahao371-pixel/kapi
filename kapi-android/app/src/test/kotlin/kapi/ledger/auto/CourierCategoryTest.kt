package kapi.ledger.auto

import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.CategoryRuleEntity
import org.junit.Assert.*
import org.junit.Test

class CourierCategoryTest {
    private val communications = CategoryEntity("cat-7","l",name="通讯")
    private val default = CategoryEntity("cat-m-7-快递","l",parentId="cat-7",name="快递")
    private val other = CategoryEntity("other","l",name="生活")
    private val custom = CategoryEntity("cat-u-1","l",parentId="other",name="快递运费")
    private fun decide(vararg rows:CategoryEntity) =
        AutoCategory.Snapshot(rows.toList(),emptyList(),emptyList()).decide("顺丰速运","商品 寄件运费","EXPENSE")

    @Test fun shippingLeafMayMoveButNoFallbackToCommunications() {
        assertEquals(default.id,decide(communications,default).categoryId)
        assertNull(decide(communications).categoryId)
        for (name in listOf("快递运费","快递费","寄件费","快递","物流快递","邮费","运费")) {
            assertEquals(custom.id,decide(communications,default,other,custom.copy(name=name)).categoryId)
        }
        assertNull(decide(communications,custom).categoryId)
        assertNull(decide(communications,other,custom.copy(deleted=true)).categoryId)
        assertNull(decide(communications,other,custom.copy(kind="INCOME")).categoryId)
        val two = decide(communications,default,other,custom,custom.copy(id="cat-u-2",name="快递费"))
        assertNull(two.categoryId)
        assertTrue(two.needsReview)
        assertEquals(setOf("cat-u-1","cat-u-2"),two.candidates.map { it.categoryId }.toSet())
    }

    @Test fun explicitPersonalRulesStillWinOverCourierDefaultsAndCardHints() {
        val rules = listOf(CategoryRuleEntity("r","l","MERCHANT_EXACT","顺丰速运","other",1L))
        val snapshot = AutoCategory.Snapshot(listOf(communications,default,other,custom),rules,emptyList())
        for (item in listOf("卡充值","寄件费","会员卡充值")) {
            val decision = snapshot.decide("顺丰速运","商品 $item","EXPENSE")
            assertEquals("other",decision.categoryId)
            assertEquals("USER_RULE",decision.source)
            assertFalse(decision.needsReview)
        }
    }
}
