package kapi.ledger.auto

import kapi.core.auto.CategoryIntelligence.Sample
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.CategoryRuleEntity
import org.junit.Assert.*
import org.junit.Test

class ChannelLearningTest {
    private val shop="东华食品店"
    private val categories=listOf(CategoryEntity("mine","l",name="自建分类"),
        CategoryEntity("daily","l",name="日用"), CategoryEntity("sport","l",name="娱乐"),
        CategoryEntity("missing","l","gone","已移除父类"), CategoryEntity("gone","l",name="旧分类",deleted=true),
        CategoryEntity("dig","l",name="购物"),CategoryEntity("head","l","dig","数码"),
        CategoryEntity("animal","l",name="宠物"))
    private val history=(1..3).map {Sample("x$it",shop,"mine","EXPENSE",it.toLong(),100)}
    private fun rule(name:String, id:String)=CategoryRuleEntity(id,"l","MERCHANT_EXACT",name,id,1L)

    @Test fun payeeRuleAndManualHistorySurvivePaymentRailChanges() {
        val plain=AutoCategory.Snapshot(categories,listOf(rule(shop,"missing")),history)
        val rules=AutoCategory.Snapshot(categories,listOf(rule(shop,"daily"),rule("微信支付-$shop","sport")),history)
        for (label in listOf(shop,"支付宝-$shop","财付通*$shop","云闪付-$shop","微信支付-$shop")) {
            assertEquals("mine",plain.decide(label,"商品说明 商户消费","EXPENSE").categoryId)
            assertEquals(if(label.startsWith("微信支付")) "sport" else "daily",rules.decide(label,null,"EXPENSE").categoryId)
        }
        assertNull(plain.decide(shop,null,"INCOME").categoryId)
        assertNull(plain.decide(shop,"对方账户 $shop","EXPENSE").categoryId)
        assertNull(plain.decide(shop,"商品说明 会员卡充值","EXPENSE").categoryId)
        val mixed=plain.decide(shop,"商品说明 耳机\n商品 猫粮","EXPENSE")
        assertNull(mixed.categoryId)
        assertTrue(mixed.needsReview)
        assertEquals(setOf("head","animal"),mixed.candidates.map {it.categoryId}.toSet())
    }
}
