package kapi.core.auto
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
class CategoryIntelligenceTest {
    private val input=CategoryIntelligence.Input("测试商城","商品：手机充值\n付款方式：银行卡\n为您推荐：奶茶","EXPENSE","A1")
    private fun combo(id:String="c",category:String="phone",account:String="A1")=CategoryIntelligence.Rule(id,"COMPOSITE",CategoryIntelligence.encode(listOf(
        CategoryIntelligence.Condition("MERCHANT","EXACT","测试商城"),CategoryIntelligence.Condition("PRODUCT","CONTAINS","手机充值"),
        CategoryIntelligence.Condition("ACCOUNT","EXACT",account),CategoryIntelligence.Condition("DIRECTION","EXACT","EXPENSE"))),category,"EXPENSE")
    @Test fun sharedRecentLearningCases() {
        val cases=Json.parseToJsonElement(javaClass.getResource("/category-learning-cases.json")!!.readText()).jsonArray
        for(value in cases) {val c=value.jsonObject
            fun text(key:String)=c[key]?.jsonPrimitive?.contentOrNull
            val samples=c["samples"]!!.jsonArray.map {v->val s=v.jsonObject;CategoryIntelligence.Sample(s["id"]!!.jsonPrimitive.content,s["merchant"]!!.jsonPrimitive.content,s["categoryId"]!!.jsonPrimitive.content,s["direction"]!!.jsonPrimitive.content,s["occurredAt"]!!.jsonPrimitive.long,s["amountMinor"]!!.jsonPrimitive.long,s["identity"]?.jsonPrimitive?.contentOrNull)}
            val r=CategoryIntelligence.learn(text("merchant"),text("direction")!!,samples)
            assertEquals(text("name"),text("expected"),r?.categoryId);assertEquals(text("name"),text("source"),r?.source)
            assertEquals(text("name"),c["review"]!!.jsonPrimitive.boolean,r?.disputed ?: false)
        }
    }
    @Test fun allConditionsRequiredAndOnlyConsumptionTextMatches() {
        val r=combo();assertTrue(CategoryIntelligence.matches(r,input))
        for(i in listOf(input.copy(accountId=null),input.copy(accountId="A2"),input.copy(merchant="别的商城"),input.copy(direction="INCOME"),input.copy(text="商品：耳机\n付款方式：手机充值\n为您推荐：手机充值"))) assertFalse(CategoryIntelligence.matches(r,i))
        assertFalse(CategoryIntelligence.matches(CategoryIntelligence.Rule("bad","KEYWORD","奶茶","food","EXPENSE"),input))
    }
    @Test fun specificRulesBeatBroadAndConflictsRequireReview() {
        val broad=CategoryIntelligence.Rule("b","MERCHANT","测试商城","shopping","EXPENSE")
        assertEquals("phone",CategoryIntelligence.decide(input,listOf(broad,combo()),null,"food",listOf("food")).categoryId)
        val d=CategoryIntelligence.decide(input,listOf(combo(),combo("d","digital")),null,"food",listOf("food"))
        assertNull(d.categoryId);assertTrue(d.needsReview);assertEquals("RULE_CONFLICT",d.source);assertEquals(setOf("phone","digital"),d.candidates.map{it.categoryId}.toSet())
        assertEquals("phone",CategoryIntelligence.decide(input,listOf(combo(),combo("d","phone")),null,"food",emptyList()).categoryId)
    }
    @Test fun malformedBroadAndUnsupportedRulesFailClosed() {
        for(p in listOf("{}","broken","{\"version\":2,\"conditions\":[]}","{\"version\":1,\"conditions\":[{\"field\":\"DIRECTION\",\"op\":\"EXACT\",\"value\":\"EXPENSE\"}]}")) assertNull(CategoryIntelligence.decode(p))
        assertFalse(CategoryIntelligence.matches(combo().copy(pattern="{}"),input))
    }
    @Test fun uncertainHistoryBlocksBuiltinButExplicitRuleResolves() {
        val learning=CategoryIntelligence.Learning(null,"LEARNING_REVIEW","近期改变",listOf("food","digital"),true)
        val d=CategoryIntelligence.decide(input,emptyList(),learning,"food",listOf("shopping","other"));assertTrue(d.needsReview);assertNull(d.categoryId);assertEquals(3,d.candidates.size)
        assertFalse(CategoryIntelligence.decide(input,listOf(combo()),learning,"food",emptyList()).needsReview)
    }
    @Test fun candidatesDoNotInventUsesForPersonalTransfers() {
        assertTrue(CategoryRules.candidates("朋友咖啡","转账-转给朋友咖啡\n转账说明：早餐",false).isEmpty())
        val paths=CategoryRules.candidates("淘宝","商品：蓝牙耳机、猫粮",false).map{it.text}
        assertTrue(paths.toString(),paths.contains("购物/数码"));assertTrue(paths.toString(),paths.contains("宠物/口粮"))
    }
}
