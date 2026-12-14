package kapi.ledger.sync

import android.content.Context
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.SyncStateEntity

/** Each shared space owns its cursor; the phone still shares one Lamport clock. */
interface SyncStateAccess {
    suspend fun read(): SyncStateEntity
    suspend fun save(state: SyncStateEntity)
    suspend fun fail(detail: String)
}
class SharedSyncState(context: Context, private val db: KapiDatabase, spaceId: String, storageKey:String="family_sync_$spaceId"): SyncStateAccess {
    private val prefs=context.getSharedPreferences(storageKey,Context.MODE_PRIVATE)
    override suspend fun read(): SyncStateEntity = (db.syncStateDao().get() ?: SyncStateEntity()).copy(
        cursor=prefs.getLong("cursor",0), lastSyncAt=prefs.getLong("lastSyncAt",0),
        lastError=prefs.getString("lastError",null))
    override suspend fun save(state: SyncStateEntity) {
        val global=db.syncStateDao().get() ?: SyncStateEntity()
        db.syncStateDao().put(global.copy(lamportCounter=maxOf(global.lamportCounter,state.lamportCounter)))
        check(prefs.edit().putLong("cursor",state.cursor).putLong("lastSyncAt",state.lastSyncAt).remove("lastError").commit()) {"保存家庭同步状态失败"}
    }
    override suspend fun fail(detail: String) {prefs.edit().putString("lastError",detail).commit()}
}
