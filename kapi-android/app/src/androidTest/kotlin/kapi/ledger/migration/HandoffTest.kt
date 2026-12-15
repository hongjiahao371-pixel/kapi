package kapi.ledger.migration

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.*
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.UUID
import kapi.ledger.pro.*
import kapi.ledger.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HandoffTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext.also {
        check(it.packageName == "kapi.ledger.verify")
    }
    @Test fun isolatedTransfer() = runBlocking {
        val ui=androidx.test.core.app.ActivityScenario.launch(kapi.ledger.ui.MainActivity::class.java)
        ui.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        withContext(Dispatchers.IO) {
            val from=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).build()
            val to=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).build()
            val tx=TxnEntity("one","home",12345,"EXPENSE","C",occurredAt=100,externalKey="X",pendingJson="queued",hasPending=true)
            val rows=listOf(tx,tx.copy(id="two",ledgerId="shared",amountMinor=555),tx.copy(id="deleted",deleted=true))
            from.ledgerDao().upsertAll(listOf(LedgerEntity("home","个人"),LedgerEntity("shared","家庭","SHARED")))
            from.txnDao().upsertAll(rows)
            from.autoDraftDao().upsert(AutoDraftEntity("draft","shared",789,"INCOME",300,source="test",fingerprint="f",createdAt=400))
            from.syncStateDao().put(SyncStateEntity(cursor=79,lamportCounter=320))
            from.syncDocumentDao().put(SyncDocumentEntity("member","tester","家庭"))
            val buf=ByteArrayOutputStream()
            LedgerWire.export(from,DataOutputStream(buf))
            val bytes=buf.toByteArray()
            suspend fun receive(data:ByteArray)=LedgerWire.restore(to,DataInputStream(data.inputStream()))
            check(runCatching {receive(bytes.copyOf(bytes.size-1))}.isFailure)
            check(runCatching {receive(bytes.clone().apply {this[lastIndex]=0;this[lastIndex-1]=0;this[lastIndex-2]=0})}.isFailure)
            check(to.txnDao().allNotDeleted().isEmpty())
            val report=receive(bytes)
            check(report.contains("129.00") && report.contains("草稿 1") && report.contains("流水 2"))
            check(runCatching {receive(bytes)}.isFailure)
            check(to.txnDao().allNotDeleted().size==2)
            check(to.syncStateDao().get()==from.syncStateDao().get())
            check(to.autoDraftDao().byId("draft")==from.autoDraftDao().byId("draft"))
            check(to.syncDocumentDao().byId("member","tester")==from.syncDocumentDao().byId("member","tester"))
            check(rows.all { to.txnDao().byId(it.id)==it })
            from.close(); to.close()
        }
        ui.close()
    }

    @Test fun historicalColumnOrder() = runBlocking {
        val from = Room.inMemoryDatabaseBuilder(ctx, KapiDatabase::class.java).build()
        val to = Room.inMemoryDatabaseBuilder(ctx, KapiDatabase::class.java).build()
        try {
            val original = TxnEntity("historical","home",4200,"EXPENSE","C",occurredAt=545,
                externalKey="reference",refundOfId="original",note="memo",deleted=true)
            from.txnDao().upsertAll(listOf(original))
            val db = from.openHelper.writableDatabase
            val fields = db.query("SELECT * FROM txn LIMIT 0").use { it.columnNames.toList() }
            val appended = listOf("refundOfId", "externalKey")
            val projection = (fields - appended + appended).joinToString(",")
            check(projection != fields.joinToString(","))
            db.execSQL("CREATE TABLE reordered AS SELECT $projection FROM txn")
            db.execSQL("DROP TABLE txn")
            db.execSQL("ALTER TABLE reordered RENAME TO txn")
            val buffer = ByteArrayOutputStream()
            LedgerWire.export(from, DataOutputStream(buffer))
            val bytes = buffer.toByteArray()
            val invalid = bytes.clone()
            val offset = String(bytes, Charsets.ISO_8859_1).indexOf("refundOfId,externalKey")
            check(offset >= 0)
            invalid[offset] = 'X'.code.toByte()
            check(runCatching { LedgerWire.restore(to,DataInputStream(invalid.inputStream())) }.isFailure)
            LedgerWire.restore(to,DataInputStream(bytes.inputStream()))
            check(to.txnDao().byId(original.id) == original)
        } finally {
            from.close()
            to.close()
        }
    }

    @Test fun invitationAndLegacyGift() {
        val pair=KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val publicKey=Base64.getEncoder().encodeToString(pair.public.encoded)
        fun storage()=object:ContextWrapper(ctx) {
            val prefix=UUID.randomUUID().toString()
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(n:String,m:Int)=ctx.getSharedPreferences(prefix+n,m)
        }
        fun store(c:Context,key:ProDeviceKey,legacy:Boolean=false)=ProStore(c,legacy,publicKey,key)
        val ca=storage();val cb=storage()
        val aKey=ProDeviceKey("test-"+ca.prefix)
        val bKey=ProDeviceKey("test-"+cb.prefix)
        val a=store(ca,aKey);val b=store(cb,bKey)
        check(!a.enabled && !a.betaEligible)
        fun invite(prefix:String):String {
            val claims="""{"product":"guizhang-pro","permanent":true,"id":"PREFIX12345678","holder":"tester","installation":"INSTALL","platform":"android"}"""
                .replace("PREFIX",prefix).replace("INSTALL",a.installationCode()!!).toByteArray()
            val sig=Signature.getInstance("SHA256withECDSA").run {initSign(pair.private); update(claims); sign()}
            val enc=Base64.getUrlEncoder().withoutPadding()
            return "GZ2."+enc.encodeToString(claims)+"."+enc.encodeToString(sig)
        }
        check(a.activate(invite("paid-")) && !a.betaEligible)
        val code=invite("beta-")
        check(a.activate(code) && a.betaEligible && a.permanent)
        check(!b.activate(code) && !b.enabled)
        check(store(ca,aKey).betaEligible)
        val old=storage()
        val original=store(old,ProDeviceKey("test-"+old.prefix),true)
        check(original.permanent && original.betaEligible)
        val rights=original.exportRights()
        b.receiveRights(rights);b.receiveRights(rights)
        check(store(cb,bKey).let { it.enabled && it.betaEligible && it.permanent })
        cb.getSharedPreferences("guizhang_pro",0).edit().putString("state_seal","bad").commit()
        check(!store(cb,bKey).enabled)
    }
}
