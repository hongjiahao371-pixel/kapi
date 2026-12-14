package kapi.core.investment

import java.math.BigDecimal
import java.time.LocalDate
import java.security.MessageDigest
import kotlinx.serialization.*

/** A reviewed broker contract, not a daily expense or an automatic cash deposit. */
@Serializable data class ReverseRepo(
    val id:String,
    val accountId:String,
    val market:String,
    @SerialName("term_days") val termDays:Int,
    @SerialName("trade_date") val tradeDate:String,
    @SerialName("available_date") val availableDate:String,
    @SerialName("withdrawable_date") val withdrawableDate:String?=null,
    @SerialName("principal_minor") val principalMinor:Long,
    @SerialName("rate_percent") val ratePercent:String,
    @SerialName("expected_interest_minor") val expectedInterestMinor:Long,
    @SerialName("actual_interest_minor") val actualInterestMinor:Long?=null,
    @SerialName("settled_date") val settledDate:String?=null,
    val reference:String="",
    val source:String="用户核对",
) {
    val name:String get()=(if(market=="SH") "沪市" else "深市")+termDays+"天期"
    fun businessKey()=listOf(accountId,market,termDays.toString(),tradeDate,availableDate,principalMinor.toString(),BigDecimal(ratePercent).stripTrailingZeros().toPlainString(),reference.trim()).joinToString("|")
    // Changing the date used to interpret "tomorrow" must not import a second
    // copy. This is a review guard, not an automatic merge or a new persisted ID.
    fun importReviewKey()=listOf(accountId,market,termDays.toString(),tradeDate,principalMinor.toString(),BigDecimal(ratePercent).stripTrailingZeros().toPlainString(),reference.trim()).joinToString("|")
    fun importId():String="repo:"+MessageDigest.getInstance("SHA-256").digest(businessKey().toByteArray(Charsets.UTF_8)).joinToString("") {"%02x".format(it)}
}

object ReverseRepos {
    fun date(raw:String):LocalDate=LocalDate.parse(raw).also {require(it.year in 1900..2100) {"日期超出范围"}}
    fun validate(r:ReverseRepo) {
        require(r.id.isNotBlank() && r.accountId.isNotBlank() && r.market in setOf("SH","SZ") && r.termDays in 1..365) {"请核对逆回购账户、市场及期限"}
        val start=date(r.tradeDate);val available=date(r.availableDate)
        require(available>start && available<=start.plusDays(730)) {"资金可用日必须晚于交易日，请核对"}
        r.withdrawableDate?.let {require(date(it)>=available) {"可取日不能早于可用日"}}
        require(r.principalMinor in 1..99_999_999_999L && r.expectedInterestMinor in -99_999_999_999L..99_999_999_999L) {"本金或到期收益无效"}
        require(r.ratePercent.matches(Regex("[0-9]+(?:\\.[0-9]{1,8})?")) && BigDecimal(r.ratePercent) in BigDecimal.ZERO..BigDecimal("100")) {"请核对年化利率（%）"}
        require(r.reference.length<=120 && r.source.length<=200) {"记录说明过长"}
        require((r.actualInterestMinor==null)==(r.settledDate==null)) {"到账收益与到账日期需一起填写"}
        r.actualInterestMinor?.let {require(it in -99_999_999_999L..99_999_999_999L) {"实际收益无效"}}
        r.settledDate?.let {require(date(it)>=available) {"到账日不能早于可用日"}}
    }
    fun status(r:ReverseRepo,today:LocalDate=LocalDate.now()):String = when {
        r.settledDate!=null -> "已确认到账"
        date(r.availableDate)<=today -> "到期待核对"
        else -> "未到期"
    }
    data class Summary(val pendingPrincipal:Long,val expectedInterest:Long,val maturedExpected:Long,val confirmedInterest:Long)
    fun summary(records:List<ReverseRepo>,today:LocalDate=LocalDate.now()):Summary {
        records.forEach(::validate)
        require(records.map {it.id}.distinct().size==records.size) {"逆回购标识重复"}
        fun total(rows:List<ReverseRepo>,amount:(ReverseRepo)->Long)=rows.fold(0L){a,r->Math.addExact(a,amount(r))}
        val pending=records.filter {it.settledDate==null}
        return Summary(total(pending){it.principalMinor},total(pending){it.expectedInterestMinor},total(pending.filter {date(it.availableDate)<=today}){it.expectedInterestMinor},total(records){it.actualInterestMinor ?: 0L})
    }
}
