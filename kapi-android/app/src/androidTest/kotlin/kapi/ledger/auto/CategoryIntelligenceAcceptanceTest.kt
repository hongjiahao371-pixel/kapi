package kapi.ledger.auto
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kapi.core.auto.CategoryIntelligence as C
import kapi.ledger.data.*
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class CategoryIntelligenceAcceptanceTest {
    private lateinit var db:KapiDatabase
    @Before fun setup()=runBlocking<Unit> {
        val ctx=ApplicationProvider.getApplicationContext<android.content.Context>();check(ctx.packageName in setOf("kapi.ledger.verify","kapi.ledger.stockverify"))
        db=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).allowMainThreadQueries().build()
        db.accountDao().upsertAll(listOf(AccountEntity("A1","L1","现金","CASH"),AccountEntity("A2","L1","银行卡","BANK")))
        db.categoryDao().upsertAll(listOf(CategoryEntity("food","L1",name="餐饮"),CategoryEntity("meal","L1",parentId="food",name="正餐"),CategoryEntity("digital","L1",name="数码"),CategoryEntity("phone","L1",name="话费"),CategoryEntity("foreign","L2",name="外部分类"),CategoryEntity("salary","L1",name="工资",kind="INCOME")))
    }
    @After fun close(){db.close()}
    private suspend fun sample(id:Int,category:String="meal",source:String="MANUAL",identity:String?=null)=db.txnDao().upsertAll(listOf(TxnEntity("t$id","L1",100,"EXPENSE","A1",categoryId=category,occurredAt=id.toLong(),merchant="分类验收商户",source=source,externalKey=identity)))
    @Test fun threeRecentChangesOverrideOlderHistoryWithoutWritingIt()=runBlocking {
        repeat(50){sample(it+1)};repeat(3){sample(it+51,"digital")}
        val before=db.txnDao().allIncludingDeleted();val d=AutoCategory.decision(db,"L1","分类验收商户","商品：米饭","EXPENSE","A1")
        assertEquals("digital",d.categoryId);assertEquals("RECENT_LEARNING",d.source);assertEquals(before,db.txnDao().allIncludingDeleted())
    }
    @Test fun oneRecentCorrectionIsReviewableRatherThanMisclassified()=runBlocking {
        repeat(20){sample(it+1)};sample(21,"digital")
        val d=AutoCategory.decision(db,"L1","分类验收商户","商品：米饭","EXPENSE","A1")
        assertNull(d.categoryId);assertTrue(d.needsReview);assertEquals(setOf("digital","meal"),d.candidates.map{it.categoryId}.toSet())
    }
    @Test fun guessesAndDuplicatePaymentsCannotTeachThemselves()=runBlocking {
        repeat(3){sample(it+1,"digital","LOCAL_FALLBACK")};assertTrue(PersonalCategoryLearning(db).samples("L1").isEmpty())
        repeat(3){sample(it+11,"digital",identity="same-payment")}
        assertNull(AutoCategory.resolve(db,"L1","分类验收商户",null,"EXPENSE"));assertEquals(1,PersonalCategoryLearning(db).list("L1").single().count)
    }
    @Test fun explicitCorrectionsTeachAndDisabledResetLearningKeepsBills()=runBlocking {
        repeat(3){sample(it+1,"digital","LOCAL_FALLBACK")};val editor=LocalEditWriter(db)
        repeat(3){assertTrue(editor.editField("t${it+1}","category_id","\"meal\"","test"))}
        val learning=PersonalCategoryLearning(db);assertEquals("meal",AutoCategory.resolve(db,"L1","分类验收商户",null,"EXPENSE"))
        val before=db.txnDao().allIncludingDeleted();learning.setEnabled("L1","分类验收商户","EXPENSE",false);assertNull(AutoCategory.resolve(db,"L1","分类验收商户",null,"EXPENSE"));learning.reset("L1","分类验收商户","EXPENSE");assertTrue(learning.samples("L1").isEmpty());assertEquals(before,db.txnDao().allIncludingDeleted())
    }
    @Test fun disablingOrResettingAPrefixedPayeeBlocksOnlyItsHistoryFallback()=runBlocking<Unit> {
        val alias="支付宝-分类验收商户"
        suspend fun resolve(name:String=alias) = AutoCategory.resolve(db,"L1",name,null,"EXPENSE")
        suspend fun teachAlias(start:Int) = db.txnDao().upsertAll((start..start+2).map {
            TxnEntity("a$it","L1",100,"EXPENSE","A1",categoryId="digital",occurredAt=it.toLong(),merchant=alias,source="MANUAL")
        })
        repeat(3){sample(it+1)}
        assertEquals("meal",resolve())
        teachAlias(4)
        assertEquals("digital",resolve())
        val before=db.txnDao().allIncludingDeleted()
        val learning=PersonalCategoryLearning(db)
        learning.setEnabled("L1",alias,"EXPENSE",false)
        assertNull(resolve())
        assertEquals("meal",resolve("微信支付-分类验收商户"))
        learning.setEnabled("L1",alias,"EXPENSE",true)
        assertEquals("digital",resolve())
        learning.reset("L1",alias,"EXPENSE")
        assertNull(resolve())
        assertEquals("meal",resolve("分类验收商户"))
        assertEquals(before,db.txnDao().allIncludingDeleted())
        teachAlias(7)
        assertEquals("digital",resolve())
        learning.setEnabled("L1",alias,"EXPENSE",false)
        db.categoryRuleDao().upsert(CategoryRuleEntity("direct","L1","MERCHANT_EXACT",alias,"phone",1))
        assertEquals("phone",resolve())
    }
    @Test fun rulesConflictScopeAndAccountMustBeRespected()=runBlocking {
        val pattern=C.encode(listOf(C.Condition("MERCHANT","EXACT","分类验收商户"),C.Condition("PRODUCT","CONTAINS","充值"),C.Condition("ACCOUNT","EXACT","A1"),C.Condition("DIRECTION","EXACT","EXPENSE")))
        db.categoryRuleDao().upsert(CategoryRuleEntity("r1","L1","COMPOSITE",pattern,"phone",1))
        val resolver=AutoCategory.importDecisionResolver(db,"L1");assertEquals("phone",resolver("分类验收商户","手机充值","EXPENSE","A1").categoryId)
        assertNotEquals("phone",resolver("分类验收商户","手机充值","EXPENSE","A2").categoryId)
        db.categoryRuleDao().upsert(CategoryRuleEntity("r2","L1","COMPOSITE",pattern,"digital",2))
        val conflict=AutoCategory.decision(db,"L1","分类验收商户","商品：手机充值","EXPENSE","A1");assertTrue(conflict.needsReview);assertNull(conflict.categoryId)
        db.categoryRuleDao().upsert(CategoryRuleEntity("foreign-rule","L1","MERCHANT_EXACT","分类验收商户","foreign",3));assertFalse(conflict.candidates.any{it.categoryId=="foreign"})
    }
    @Test fun transfersRefundsDeletedAndForeignCategoriesCannotTeach()=runBlocking {
        sample(1);val base=db.txnDao().byId("t1")!!
        db.txnDao().upsertAll(listOf(base.copy(id="x1",toAccountId="A2"),base.copy(id="x2",refundOfId="old"),base.copy(id="x3",deleted=true),base.copy(id="x4",categoryId="foreign"),base.copy(id="x5",categoryId="salary"),base.copy(id="x6",source="IMPORT")))
        assertEquals(listOf("t1"),PersonalCategoryLearning(db).samples("L1").map{it.id})
    }
}
