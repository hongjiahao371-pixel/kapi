package kapi.ledger.data

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.pro.ProPolicy
import kapi.ledger.pro.*
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

/** Only unique Preferences and in-memory Room. Never the installed ledger or its grant. */
@RunWith(AndroidJUnit4::class)
class ProBoundaryAcceptanceTest {
    private fun isolated():Context {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName.endsWith(".proverify"))
        val prefix="pro-boundary-"+UUID.randomUUID()+"-"
        return object:ContextWrapper(ctx) {
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=ctx.getSharedPreferences(prefix+name,mode)
        }
    }
    @Test fun freshRemainsFreeAfterDatabaseCreationAndInvalidCode() {
        val ctx=isolated();val fresh=ProStore(ctx,false)
        assertFalse(fresh.enabled);assertFalse(ProStore(ctx,true).enabled)
        assertFalse(fresh.activate("GZ1.invalid.invalid"));assertFalse(fresh.enabled)
        ProPolicy.free.keys.forEach {assertTrue(fresh.allows(it))}
        ProPolicy.premium.keys.forEach {assertFalse(fresh.allows(it))}
    }
    @Test fun priorInstallKeepsPermanentGrantAndBadActivationCannotEraseIt() {
        val ctx=isolated()
        ctx.getSharedPreferences("guizhang_pro",0).edit().putBoolean("initialized",true).putBoolean("legacy_gift",false).commit()
        val old=ProStore(ctx,true)
        assertTrue(old.enabled);assertEquals("内测永久赠送",old.status.value.source)
        assertFalse(old.activate("bad"));assertTrue(ProStore(ctx,false).enabled)
    }
    @Test fun clientPaidFlagCannotUnlockOrEraseTheOriginalGrant() {
        for(legacy in listOf(false,true)){
            val ctx=isolated();val rights=ProStore(ctx,legacy)
            val fake="""{"id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","state":"PAID","product_id":"guizhang-pro-lifetime","amount_minor":2990,"currency":"CNY","activation_code":"paid=true"}"""
            assertFalse(rights.activatePaidOrder(fake,"a".repeat(32),"b".repeat(32)))
            assertEquals(legacy,rights.enabled);assertEquals(legacy,ProStore(ctx,false).enabled)
        }
    }
    @Test fun freeCannotCreateBooksButCanUseRenameEditExportAndRestoreExistingData()=runBlocking<Unit> {
        val ctx=isolated();val pro=ProStore(ctx,false);val selection=BookSelection(ctx)
        val db=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).build()
        try {
            val editor=LocalEditWriter(db);val repo=LedgerRepository(db,editor).apply {bookSelection=selection;hasPro={pro.enabled}}
            repo.ensureSeeded();val manager=BookManager(db,selection,pro){"test-device"}
            val bill=editor.createTransaction(1094,"EXPENSE","A1",System.currentTimeMillis(),"L1","test")
            db.ledgerDao().upsertAll(listOf(LedgerEntity("existing-book","旧账本")))
            val before=db.txnDao().allNotDeleted()
            assertTrue(runCatching {manager.create("新账本")}.isFailure)
            manager.rename("existing-book","旧账本改名");manager.select("existing-book")
            assertEquals(before,db.txnDao().allNotDeleted())
            assertTrue(pro.allows("data_access"));assertTrue(pro.allows("backup"));assertTrue(pro.allows("nas_sync"))
            assertEquals(bill.id,db.txnDao().allNotDeleted().single().id)
            val category=db.categoryDao().allForPush().first {!it.deleted&&it.kind=="EXPENSE"}
            val pattern=kapi.core.auto.CategoryIntelligence.encode(listOf(kapi.core.auto.CategoryIntelligence.Condition("MERCHANT","CONTAINS","测试")))
            // A rule received from an older installation remains editable without Pro.
            db.categoryRuleDao().upsert(CategoryRuleEntity("existing-rule",category.ledgerId,"COMPOSITE",pattern,category.id,0))
            repo.upsertCategoryRule("COMPOSITE",pattern,category.id,"existing-rule")
            assertTrue(runCatching {repo.upsertCategoryRule("COMPOSITE",pattern,category.id)}.isFailure)
            val transfer=LedgerImportExport(db,editor)
            assertTrue(transfer.exportCsv() is LedgerImportExport.ExportResult.Ok)
            val backup=FullBackup(db,editor);val exported=backup.export()
            assertEquals(1,backup.preview(exported).data.transactions.size)
            backup.restore(exported,"test-device");backup.restore(exported,"test-device")
            assertEquals(1,db.txnDao().allNotDeleted().size)
            assertFalse(pro.enabled)
        } finally {db.close()}
    }
}
