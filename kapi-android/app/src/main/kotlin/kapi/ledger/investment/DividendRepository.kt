package kapi.ledger.investment

import androidx.room.withTransaction
import kapi.ledger.AppContainer
import kapi.ledger.sync.ConfigSync
import kapi.core.investment.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json

class DividendRepository(private val c:AppContainer) {
    data class AnnouncementRefresh(val added:Int,val reviews:List<DividendMatch>,val issues:List<String>,val checked:Int)
    suspend fun refreshAnnouncements(accountId:String):AnnouncementRefresh {
        c.proStore.requireFeature("dividend_announcements")
        val trades=InvestmentRepository(c).allTrades().filter {it.accountId==accountId}
        val symbols=trades.map {"${it.market}:${it.instrumentCode}"}.distinct().filter {InvestmentSections.kind(it) in setOf(InvestmentSection.STOCK,InvestmentSection.ETF,InvestmentSection.FUND)}
        val fetched=DividendAnnouncementClient().fetch(symbols.take(50));var added=0
        val reviews=mutableListOf<DividendMatch>();val issues=mutableListOf<String>()
        if(symbols.size>50)issues+="每次最多检查 50 只证券，请分账户查看"
        for(result in fetched) {
            result.error?.let {issues+="${result.symbol}：$it"}
            for(a in result.rows) c.db.withTransaction {
                val currentTrades=InvestmentRepository(c).allTrades().filter {it.accountId==accountId}
                val deleted=c.db.syncDocumentDao().all().filter {it.entity=="investment_dividend" && it.deleted}.mapNotNull {runCatching {json.decodeFromString<InvestmentDividend>(it.payload)}.getOrNull()}
                val m=DividendAnnouncements.match(a,accountId,currentTrades,all(),deleted)
                if(!m.ignored) {
                    if(m.reasons.isEmpty() && m.draft!=null) {save(m.draft!!,creating=true);added++} else reviews+=m
                }
            }
        }
        return AnnouncementRefresh(added,reviews,issues,fetched.size)
    }

    private val json=Json {ignoreUnknownKeys=true;encodeDefaults=true}
    suspend fun all():List<InvestmentDividend> = c.db.syncDocumentDao().all().filter {it.entity=="investment_dividend" && !it.deleted}.map {json.decodeFromString<InvestmentDividend>(it.payload).also(Dividends::validate)}
    suspend fun save(d:InvestmentDividend,creating:Boolean=false)=c.db.withTransaction {
        Dividends.validate(d)
        require(!d.entitlementConfirmed || d.recordDate<=Dividends.today()) {"权益登记日尚未到来，可先保存计划，登记日后再确认份额"}
        require(d.receivedAt?.let {it<=System.currentTimeMillis()} ?: true) {"实际到账时间不能在未来"}
        require(c.db.accountDao().byId(d.accountId)?.let {!it.deleted && it.kind=="INVESTMENT" && it.currency=="CNY"}==true) {"请选择有效人民币投资账户"}
        val old=all()
        require(old.none {(creating || it.id!=d.id) && (it.id==d.id || it.businessKey()==d.businessKey())}) {"该账户、证券和除息日已有分红，请修改原记录"}
        old.firstOrNull {it.id==d.id}?.let {require(it.accountId==d.accountId && it.symbol==d.symbol) {"已有分红不能更换账户或证券"}}
        val trades=InvestmentRepository(c).allTrades().filter {it.accountId==d.accountId}
        Dividends.validateLedger(old.filter {it.accountId==d.accountId && it.id!=d.id}+d,trades)
        ConfigSync(c.db).savePayload("investment_dividend",d.id,json.encodeToString(d),c.tokenStore.deviceId)
    }
    suspend fun receive(id:String,net:Long,at:Long)=c.db.withTransaction {
        val d=all().single {it.id==id}
        if(d.receivedAt!=null) {require(d.actualNetMinor==net && d.receivedAt==at) {"已确认到账，修正请进入修改分红"};return@withTransaction}
        save(d.copy(actualNetMinor=net,receivedAt=at))
    }
    suspend fun remove(d:InvestmentDividend)=ConfigSync(c.db).savePayload("investment_dividend",d.id,json.encodeToString(d),c.tokenStore.deviceId,true)
}
