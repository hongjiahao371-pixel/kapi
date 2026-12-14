package kapi.core.investment

import kotlinx.serialization.*
import java.time.*
import java.security.MessageDigest

/** One entitlement and its receipt live in ONE document. No daily bill or cash calibration is written. */
@Serializable data class InvestmentDividend(
    val id:String,
    @SerialName("account_id") val accountId:String,
    @SerialName("instrument_code") val instrumentCode:String,
    val name:String,val market:String,
    @SerialName("record_date") val recordDate:String,
    @SerialName("ex_date") val exDate:String,
    @SerialName("payment_date") val paymentDate:String?=null,
    @SerialName("entitled_quantity") val entitledQuantity:String,
    @SerialName("expected_net_minor") val expectedNetMinor:Long,
    @SerialName("actual_net_minor") val actualNetMinor:Long?=null,
    @SerialName("received_at") val receivedAt:Long?=null,
    @SerialName("legacy_trade_id") val legacyTradeId:String?=null,
    @SerialName("included_in_opening") val includedInOpening:Boolean=false,
    @SerialName("entitlement_confirmed") val entitlementConfirmed:Boolean=false,
    @SerialName("announcement_source") val announcementSource:String?=null,
    @SerialName("announcement_url") val announcementUrl:String?=null,
    @SerialName("announcement_per_unit") val announcementPerUnit:String?=null,
) {
    val symbol get()="$market:$instrumentCode"
    fun businessKey()=listOf(accountId,market,instrumentCode,exDate).joinToString("|")
    fun importId()="div:"+MessageDigest.getInstance("SHA-256").digest(businessKey().toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
}

object Dividends {
    val zone:ZoneId=ZoneId.of("Asia/Shanghai")
    fun day(at:Long)=Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()
    fun today()=day(System.currentTimeMillis())
    fun validate(d:InvestmentDividend) {
        require(d.id.isNotBlank() && d.accountId.isNotBlank() && d.name.isNotBlank() && d.name.length<=120 && PublicQuoteParser.validSymbol(d.symbol)) {"请核对分红账户、证券名称和代码"}
        require(Portfolio.quantity(d.entitledQuantity).signum()>0 && d.expectedNetMinor in 1..99_999_999_999L) {"请填写登记日享有分红的份额和预计净分红"}
        fun date(s:String)=LocalDate.parse(s).also {require(it.toString()==s && s.matches(Regex("(?:19|20)\\d{2}-\\d{2}-\\d{2}"))) {"日期格式无效"}}
        require(date(d.recordDate)<=date(d.exDate)) {"除息日不能早于权益登记日"}
        d.paymentDate?.let {require(date(it)>=date(d.exDate)) {"预计到账日不能早于除息日"}}
        require((d.actualNetMinor==null)==(d.receivedAt==null)) {"实际净分红和到账时间需一起填写"}
        d.receivedAt?.let {require(d.entitlementConfirmed && it>0 && day(it)>=d.exDate && d.actualNetMinor!! in 0..99_999_999_999L) {"到账时间或实际净分红无效"}}
        require(d.legacyTradeId==null || (d.legacyTradeId.isNotBlank() && d.receivedAt!=null && !d.includedInOpening)) {"关联已有分红需同时核对到账信息"}
    }
    fun validateLedger(rows:List<InvestmentDividend>,trades:List<InvestmentTrade>) {
        rows.forEach(::validate)
        require(rows.map {it.id}.distinct().size==rows.size && rows.map {it.businessKey()}.distinct().size==rows.size) {"同一账户、证券、除息日存在重复分红，请核对，暂不重复计入"}
        require(rows.mapNotNull {it.legacyTradeId}.distinct().size==rows.count {it.legacyTradeId!=null}) {"同一笔现金分红不能关联两次"}
        val linked=rows.mapNotNull {it.legacyTradeId}.toSet()
        for(d in rows) {
            val history=trades.filter {it.accountId==d.accountId && "${it.market}:${it.instrumentCode}"==d.symbol}
            require(history.isNotEmpty()) {"${d.name} 缺少投资记录，请先核对该账户的持仓"}
            history.firstOrNull {it.action=="OPENING"}?.let {opening->
                require(d.exDate>day(opening.occurredAt) || d.includedInOpening || d.legacyTradeId!=null) {"这笔分红早于或处于期初快照日，请确认是否已包含在期初成本中，避免重复计算"}
            }
            d.legacyTradeId?.let {id->
                val old=history.singleOrNull {it.id==id && it.action=="DIVIDEND"} ?: error("关联的现金分红不存在")
                require(old.cashMinor-old.feeMinor==d.actualNetMinor && old.occurredAt==d.receivedAt) {"关联分红的到账时间或净额不一致"}
            }
            val through=if(d.announcementSource!=null) maxOf(d.receivedAt?.let(::day).orEmpty(),d.paymentDate?.let {LocalDate.parse(it).plusDays(14).toString()} ?: LocalDate.parse(d.exDate).plusDays(45).toString()) else d.receivedAt?.let(::day) ?: d.paymentDate ?: LocalDate.parse(d.exDate).plusDays(45).toString()
            require(history.none {it.action=="DIVIDEND" && it.id !in linked && day(it.occurredAt)>=d.exDate && day(it.occurredAt)<=through && (d.announcementSource!=null || it.cashMinor-it.feeMinor==(d.actualNetMinor ?: d.expectedNetMinor))}) {
                "已有同证券的相关现金分红，请关联原记录并核对净额，不要重复登记"
            }
        }
    }
    fun status(d:InvestmentDividend,now:Long=System.currentTimeMillis())=when {
        !d.entitlementConfirmed -> "待登记确认"
        day(now)<d.exDate -> "待除息"
        d.receivedAt!=null && d.receivedAt<=now -> "已到账"
        else -> "应收待到账"
    }
    fun earned(d:InvestmentDividend,now:Long)=d.entitlementConfirmed && d.exDate<=day(now)
    fun paid(d:InvestmentDividend,now:Long)=d.receivedAt?.let {it<=now}==true
    fun pending(d:InvestmentDividend,now:Long)=if(earned(d,now) && !paid(d,now)) d.expectedNetMinor else 0L
    fun paidCash(d:InvestmentDividend,now:Long)=if(paid(d,now) && d.legacyTradeId==null) d.actualNetMinor!! else 0L
    fun estimateQuantity(trades:List<InvestmentTrade>,recordDate:String):String {
        val end=LocalDate.parse(recordDate).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return Portfolio.positions(trades.filter {it.occurredAt<end}).singleOrNull()?.quantity ?: "0"
    }
}
