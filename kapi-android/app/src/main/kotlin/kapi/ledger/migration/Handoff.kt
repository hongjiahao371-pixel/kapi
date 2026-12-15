package kapi.ledger.migration

import android.content.Context
import android.os.Bundle
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import kapi.ledger.*
import kapi.ledger.data.KapiDatabase
import kapi.ledger.privacy.PrivacyAccess
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The old installation is frozen before export. Only its matching receiving
 * installation can commit. Until commit it can cancel, invalidating every stream.
 * Nothing is installed until a complete, independently read-back copy exists. */
internal class Handoff(private val app:KapiApp) {
    private val journal = app.getSharedPreferences("handoff-v1",Context.MODE_PRIVATE)
    private val target get() = app.getDatabasePath(KapiDatabase.NAME)
    private val stage get() = app.getDatabasePath("handoff-staging.db")
    private val settings get() = File(app.noBackupFilesDir,"handoff-settings")
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val lock = Mutex()
    private val current get() = journal.getString("state","").orEmpty()
    private val sessionId get() = journal.getString("session","").orEmpty()
    private val owner get() = journal.getString("owner","").orEmpty()
    val report get() = journal.getString("report","").orEmpty()
    val screen = MutableStateFlow(if (current=="active") "" else current.ifBlank {
        if (app.packageName == NEW && !target.exists() && app.hasLegacy()) "offer" else ""
    })
    val message = MutableStateFlow("")
    val busy = MutableStateFlow(false)
    init { PrivacyAccess.migrationPaused = screen.value.isNotEmpty() }

    private fun action(body:suspend ()->Unit) {
        if (busy.value) return
        busy.value = true
        message.value = ""
        scope.launch {
            try { lock.withLock { body() } }
            catch (e:Exception) {
                val reason = when {
                    e.message == "migration_schema" -> "新旧账本字段不一致，请检查两个版本。"
                    e.message == "migration_digest" -> "迁入数据与原账本校验不一致。"
                    e is android.database.sqlite.SQLiteFullException -> "设备空间不足。"
                    e is SecurityException -> "请允许两个归账应用在本机互相访问。"
                    e is IOException -> "传输中断，请打开旧版确认迁移状态。"
                    else -> "迁移尚未完成，请重试。"
                }
                message.value = reason + "请保留两个应用，原账本未删除。"
            } finally { busy.value = false }
        }
    }

    private fun state(value:String) {
        check(journal.edit().putString("state",value).commit())
        screen.value = value
    }

    fun prepare() = action {
        if (app.packageName != OLD || current=="sent" || !app.verifiedPeer(NEW)) return@action
        val available = withContext(Dispatchers.IO) {
            runCatching {
                app.contentResolver.call(android.net.Uri.parse("content://kapi.ledger.handoff/ledger"),
                    "available",null,null)?.getBoolean("available") == true
            }.getOrDefault(false)
        }
        if (!available) {
            message.value = "正式版已启用或暂不可用。为防止覆盖，请先打开正式版确认是否显示迁移提示。"
            return@action
        }
        screen.value = "preparing"
        try {
            app.pauseForHandoff()
            withContext(Dispatchers.IO) {
                app.container.syncCoordinator.awaitIdle()
                app.container.autoCapture.awaitIdle()
                app.container.proStore.exportRights()
                app.container.db.openHelper.writableDatabase
            }
            synchronized(this) {
                check(current != "sent")
                check(journal.edit().clear().putString("session",UUID.randomUUID().toString())
                    .putLong("until",System.currentTimeMillis()+600000L).putString("state","ready").commit())
            }
            screen.value = current
        } catch (e:Exception) {
            screen.value = if (current=="sent") "sent" else "failed"
            throw e
        }
    }

    @Synchronized fun session(id:String):String {
        if (current!="ready" || System.currentTimeMillis() > journal.getLong("until",0L)) return ""
        if (owner.isEmpty()) check(journal.edit().putString("owner",id).commit())
        return sessionId.takeIf { owner==id }.orEmpty()
    }

    @Synchronized fun commitSource(id:String,s:String):String {
        if (owner!=id || sessionId!=s || s.isEmpty()) return "rejected"
        if (current!="sent") {
            if (session(id)!=s) return "rejected"
            state("sent")
        }
        return s
    }

    @Synchronized fun resumeOriginal() {
        if (busy.value || current=="sent" || app.packageName!=OLD) return
        check(journal.edit().clear().commit())
        app.container.updates.close()
        app.resumeAfterHandoff()
        screen.value = ""
    }

    private fun peer(method:String, id:String, session:String=""):String {
        check(app.verifiedPeer(OLD))
        val bundle = Bundle().apply { putString("session",session) }
        return app.contentResolver.call(sourceUri,method,id,bundle)?.getString("session").orEmpty()
    }

    private suspend fun stage(id:String,s:String) {
        require(!target.exists() && !app.container.db.isOpen)
        require(!app.container.tokenStore.isPaired && app.container.familyLinks.state.value.shared.isEmpty())
        require(!app.container.proStore.enabled && app.getSharedPreferences("guizhang_purchase",0).all.isEmpty())
        app.deleteDatabase(stage.name)
        val uri = sourceUri.buildUpon().appendQueryParameter("id",id).appendQueryParameter("s",s).build()
        val db = Room.databaseBuilder(app,KapiDatabase::class.java,stage.name)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).build()
        val result = try {
            DataInputStream(requireNotNull(app.contentResolver.openInputStream(uri)).buffered()).use { input ->
                require(input.readUTF()==s)
                val prefs = input.blob()
                require(MessageDigest.isEqual(input.blob(),MessageDigest.getInstance("SHA-256").digest(prefs)))
                FileOutputStream(settings).use { it.write(prefs); it.fd.sync() }
                LedgerWire.restore(db,input)
            }
        } finally { db.close() }
        require(stage.isFile && !target.exists())
        check(journal.edit().putString("session",s).putString("report",result)
            .putString("hash",digest(settings)).putString("dbHash",digest(stage))
            .putString("state","staged").commit())
        screen.value = "staged"
    }

    private fun digest(file:File):String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(65536)
            while(true) {
                val n=input.read(buf)
                if(n<0) break
                hash.update(buf,0,n)
            }
        }
        return android.util.Base64.encodeToString(hash.digest(),android.util.Base64.NO_WRAP)
    }

    fun receive() = action {
        require(app.packageName==NEW)
        withContext(Dispatchers.IO) {
            val id = checkNotNull(app.container.proStore.installationCode())
            if (current.isEmpty() && !app.verifiedPeer(OLD)) {
                message.value = "请先将旧版覆盖更新至官方 0.1.209 或更高版本，保留旧账本。"
                return@withContext
            }
            if (current.isEmpty()) {
                val s = peer("session",id)
                if (s.isEmpty()) {
                    message.value = "请先在旧版「设置 → 检查更新」选择迁移，再在十分钟内回来。"
                    return@withContext
                }
                stage(id,s)
            }
            if (current=="staged") {
                require(digest(stage)==journal.getString("dbHash",null) && digest(settings)==journal.getString("hash",null))
                // Only a definitive rejection may discard a staged copy. A lost
                // acknowledgement must retry the same session after process death.
                val committed = peer("commit",id,sessionId)
                if (committed != sessionId) {
                    require(committed == "rejected")
                    check(journal.edit().clear().commit())
                    app.deleteDatabase(stage.name)
                    settings.delete()
                    screen.value = "offer"
                    message.value = "请返回旧版重新授权，再重试。"
                    return@withContext
                }
                state("installing")
            }
            if (current=="installing") {
                require(digest(settings)==journal.getString("hash",null))
                TransferSettings.apply(app,settings.readBytes())
                require(!app.container.db.isOpen)
                if (stage.exists()) {
                    require(!target.exists() && digest(stage)==journal.getString("dbHash",null))
                    check(stage.renameTo(target))
                }
                require(digest(target)==journal.getString("dbHash",null))
                app.reloadAfterHandoff()
                state("done")
                settings.delete()
            }
        }
    }

    fun finish() {
        if (busy.value || screen.value !in setOf("offer","done")) return
        if (screen.value=="offer") {
            app.deleteDatabase(stage.name)
            settings.delete()
        }
        if (screen.value=="done") settings.delete()
        state("active")
        app.resumeAfterHandoff()
        screen.value = ""
    }
}
