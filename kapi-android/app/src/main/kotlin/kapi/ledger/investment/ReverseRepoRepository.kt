package kapi.ledger.investment

import androidx.room.withTransaction
import java.time.LocalDate
import kapi.core.investment.*
import kapi.ledger.AppContainer
import kapi.ledger.sync.ConfigSync
import kotlinx.serialization.*
import kotlinx.serialization.json.Json

/** Contracts and their settlement are one document. Reading or refreshing never creates a cash transaction. */
class ReverseRepoRepository(private val c:AppContainer) {
    private val json=Json {ignoreUnknownKeys=true;encodeDefaults=true}
    suspend fun all():List<ReverseRepo> = c.db.syncDocumentDao().all().filter {it.entity=="investment_repo" && !it.deleted}.map {json.decodeFromString<ReverseRepo>(it.payload).also(ReverseRepos::validate)}
    suspend fun save(records:List<ReverseRepo>,importing:Boolean=false)=c.db.withTransaction {
        require(records.isNotEmpty() && records.size<=50) {"请选择 1–50 笔记录"}
        records.forEach {r->
            ReverseRepos.validate(r)
            require(ReverseRepos.date(r.tradeDate)<=LocalDate.now() && (r.settledDate?.let {ReverseRepos.date(it)<=LocalDate.now()} ?: true)) {"交易日及实际到账日不能在未来"}
            require(c.db.accountDao().byId(r.accountId)?.let {!it.deleted && it.kind=="INVESTMENT" && it.currency=="CNY"}==true) {"请选择有效的人民币投资账户"}
        }
        val current=all();val ids=records.map {it.id}.toSet()
        require(ids.size==records.size && records.map {it.businessKey()}.distinct().size==records.size) {"所选逆回购记录重复，请核对"}
        require(!importing || records.map {it.importReviewKey()}.distinct().size==records.size) {"同日同额同利率的逆回购需补充不同流水标记，请核对截图日期"}
        for(r in records) {
            require(!importing || current.none {it.importReviewKey()==r.importReviewKey()}) {"已有相同交易日、本金和利率的逆回购，请核对原记录及截图日期；确为另一笔时请填写不同流水标记"}
            require(current.none {(importing || it.id !in ids) && (it.id==r.id || it.businessKey()==r.businessKey())}) {"${r.name} ${r.tradeDate} 已有同一笔记录；同日同额多笔请补充不同流水号后核对"}
            ConfigSync(c.db).savePayload("investment_repo",r.id,json.encodeToString(r),c.tokenStore.deviceId)
        }
    }
    suspend fun settle(id:String,actualInterest:Long,date:String)=c.db.withTransaction {
        val before=all().single {it.id==id}
        if(before.settledDate!=null) {
            require(before.settledDate==date && before.actualInterestMinor==actualInterest) {"这笔已经确认到账，修改请进入编辑"}
            return@withTransaction
        }
        save(listOf(before.copy(actualInterestMinor=actualInterest,settledDate=date)))
    }
    suspend fun remove(r:ReverseRepo)=ConfigSync(c.db).savePayload("investment_repo",r.id,json.encodeToString(r),c.tokenStore.deviceId,true)
}
