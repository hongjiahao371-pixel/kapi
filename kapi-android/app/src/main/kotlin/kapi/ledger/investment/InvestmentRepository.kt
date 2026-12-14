package kapi.ledger.investment

import androidx.room.withTransaction
import kapi.core.investment.*
import kapi.ledger.AppContainer
import kapi.ledger.sync.ConfigSync
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class InvestmentRepository(private val c:AppContainer,
    private val fetchPublic:suspend (List<String>)->List<Quote> = {PublicQuoteClient().fetch(it)}
) {
    private val json=Json { ignoreUnknownKeys=true;encodeDefaults=true }
    private val sync=ConfigSync(c.db)
    suspend fun allTrades():List<InvestmentTrade> = c.db.syncDocumentDao().all().filter { it.entity=="investment_trade" && !it.deleted }.map { json.decodeFromString(it.payload) }
    suspend fun save(t:InvestmentTrade)=c.db.withTransaction {
        Portfolio.validate(t)
        require(c.db.accountDao().byId(t.accountId)?.let { !it.deleted && it.kind=="INVESTMENT" && it.currency==t.currency }==true) { "请选择有效的人民币投资账户" }
        val old=allTrades().filter { it.accountId==t.accountId && it.id!=t.id }
        Portfolio.positions(old+t,dividends=DividendRepository(c).all().filter {it.accountId==t.accountId})
        sync.savePayload("investment_trade",t.id,json.encodeToString(t),c.tokenStore.deviceId)
    }
    /** Whole review is committed atomically; a snapshot is never added onto an existing instrument. */
    suspend fun importHoldings(trades:List<InvestmentTrade>,snapshotQuotes:List<Quote> = emptyList())=c.db.withTransaction {
        require(trades.isNotEmpty() && trades.size<=20) { "每次请选择 1–20 只资产" }
        require(trades.map { it.accountId }.distinct().size==1) { "请选择同一个投资账户" }
        require(trades.map { "${it.market}:${it.instrumentCode}" }.distinct().size==trades.size) { "同一截图的资产代码重复，请核对" }
        require(snapshotQuotes.map {it.symbol}.distinct().size==snapshotQuotes.size && snapshotQuotes.all {q->
            trades.any {"${it.market}:${it.instrumentCode}"==q.symbol} && q.source=="截图报价（用户核对）"
        }) {"截图报价必须对应本次已核对的持仓"}
        snapshotQuotes.forEach {PublicQuoteParser.validate(it)}
        val old=allTrades()
        for(t in trades) {
            require(t.action=="OPENING" && t.occurredAt<=System.currentTimeMillis()) { "持仓快照日期不能在未来" }
            require(old.none { it.accountId==t.accountId && it.market==t.market && it.instrumentCode==t.instrumentCode }) {
                "${t.name} 已有投资记录，不能重复叠加持仓；请在交易记录中核对"
            }
            save(t)
        }
        for(q in snapshotQuotes) {
            val old=c.db.syncDocumentDao().byId("investment_quote",q.symbol)?.takeUnless {it.deleted}?.let {json.decodeFromString<Quote>(it.payload)}
            val retained=if(old!=null && (old.date.orEmpty()>q.date.orEmpty() || (old.date==q.date && old.source!="截图报价（用户核对）"))) old else q
            if(old!=retained) sync.savePayload("investment_quote",q.symbol,json.encodeToString(retained),c.tokenStore.deviceId)
        }
    }
    suspend fun archive(t:InvestmentTrade)=c.db.withTransaction {
        Portfolio.positions(allTrades().filter { it.accountId==t.accountId && it.id!=t.id },dividends=DividendRepository(c).all().filter {it.accountId==t.accountId})
        sync.savePayload("investment_trade",t.id,json.encodeToString(t),c.tokenStore.deviceId,true)
    }
    suspend fun manual(q:Quote) {
        require(q.price!=null && Portfolio.quantity(requireNotNull(q.price))>java.math.BigDecimal.ZERO);require(java.time.LocalDate.parse(q.date)<=java.time.LocalDate.now()) { "报价日期不能在未来" }
        sync.savePayload("investment_quote",q.symbol,json.encodeToString(q.copy(source="手动报价",fetchedAt=System.currentTimeMillis(),error=null)),c.tokenStore.deviceId)
    }
    suspend fun quotes(symbols:List<String>,refresh:Boolean):List<Quote> = withContext(Dispatchers.IO) {
        require(symbols.size<=50 && symbols.all(PublicQuoteParser::validSymbol)) { "行情代码格式无效或数量超过 50" }
        val codes=symbols.distinct()
        val previous=c.db.syncDocumentDao().all().filter { it.entity=="investment_quote" && !it.deleted }
            .associate { it.entityId to json.decodeFromString<Quote>(it.payload) }
        val needed=codes.filter { refresh || previous[it]?.let {q->PublicQuoteParser.fresh(q)}!=true }
        val fetched=fetchPublic(needed).associateBy {it.symbol}
        val result=codes.map {symbol->fetched[symbol]?.let {PublicQuoteParser.retain(previous[symbol],it)} ?: previous.getValue(symbol)}.toMutableList()
        // Save only quote documents; failed or older responses never erase an existing price.
        c.db.withTransaction {
            for((index,q) in result.withIndex()) if(q.price!=null && q.date!=null) {
                val old=c.db.syncDocumentDao().byId("investment_quote",q.symbol)
                val current=old?.takeIf { !it.deleted }?.let { json.decodeFromString<Quote>(it.payload) }
                val safe=PublicQuoteParser.retain(current,q)
                result[index]=safe
                if(current!=safe) sync.savePayload("investment_quote",q.symbol,json.encodeToString(safe),c.tokenStore.deviceId)
            }
        }
        result
    }
}
