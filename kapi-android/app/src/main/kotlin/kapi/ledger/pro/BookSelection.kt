package kapi.ledger.pro

import android.content.Context
import kapi.ledger.data.*
import kapi.ledger.sync.ConfigSync
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.sync.asJsonString
import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

class BookSelection(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("guizhang_books", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(prefs.getString("selected", "L1") ?: "L1")
    val selected = mutable.asStateFlow()
    fun select(id: String) { check(prefs.edit().putString("selected", id).commit()); mutable.value = id }
}
class BookManager(private val db: KapiDatabase, private val selection: BookSelection, private val pro: ProStore, private val device: () -> String) {
    suspend fun reconcile() {
        val books = db.ledgerDao().all().filter { !it.deleted }
        if (books.isNotEmpty() && books.none { it.id == selection.selected.value }) selection.select(books.firstOrNull { it.id == "L1" }?.id ?: books.first().id)
    }
    suspend fun select(id: String) {
        require(db.ledgerDao().all().any { it.id == id && !it.deleted }) { "账本不存在" }
        selection.select(id) // Reading existing books and exporting their data never requires Pro.
    }
    suspend fun create(name: String): String {
        pro.requireFeature("multiple_books")
        val clean = name.trim(); require(clean.length in 1..24) { "账本名需为 1–24 字" }
        require(db.ledgerDao().all().none { !it.deleted && it.name == clean }) { "已有同名账本" }
        val id = "book-" + UUID.randomUUID()
        ConfigSync(db).mutate(device()) { db.ledgerDao().upsertAll(listOf(LedgerEntity(id, clean))) }
        return id
    }
    suspend fun rename(id: String, name: String) {
        val clean=name.trim();require(clean.length in 1..24) { "账本名需为 1–24 字" }
        val all=db.ledgerDao().all();val row=all.firstOrNull { it.id==id && !it.deleted } ?: error("账本不存在")
        require(all.none { it.id!=id && !it.deleted && it.name==clean }) { "已有同名账本" }
        ConfigSync(db).mutate(device()) { db.ledgerDao().upsertAll(listOf(row.copy(name=clean))) }
    }
    suspend fun move(ids: Set<String>, target: String): Int = db.withTransaction {
        pro.requireFeature("bulk_organize")
        require(ids.isNotEmpty() && ids.size<=1000) { "每次请选择 1–1000 笔账单" }
        require(db.ledgerDao().all().any {it.id==target && !it.deleted}) { "目标账本不存在" }
        val all=db.txnDao().allNotDeleted();val selected=all.filter {it.id in ids}
        require(selected.none {it.ledgerId!=target &&
            (kapi.core.sync.SyncNamespace.isFamilyId(it.ledgerId)||kapi.core.sync.SyncNamespace.isFamilyId(target))}) {
            "个人与家庭账本使用独立账户，请在家庭账本核对后重新记录，暂不支持直接移动"
        }
        require(selected.size==ids.size && selected.all {it.toAccountId==null && it.refundOfId==null}) { "请选择有效的消费或收入账单" }
        val grouped=all.filter {it.id in ids || it.refundOfId in ids}
        val writer=LocalEditWriter(db)
        for(row in grouped) check(writer.editField(row.id,"ledger_id",target.asJsonString(),device()))
        grouped.size
    }

}
