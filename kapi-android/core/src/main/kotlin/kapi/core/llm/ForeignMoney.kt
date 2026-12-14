package kapi.core.llm

import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Original amount and a frozen conversion, alongside the ledger's CNY cents. */
@Serializable
data class CurrencyConversion(
    val currency:String,
    val originalAmount:String,
    val rateToCny:String,
    val baseAmountMinor:Long,
    val rateDate:String,
    val source:String,
    val kind:String="REFERENCE",
) {
    fun validate(base:Long=baseAmountMinor):CurrencyConversion {
        require(currency in ForeignMoney.codes) {"请选择外币币种"}
        val original=ForeignMoney.amount(originalAmount,currency)
        val rate=ForeignMoney.rate(rateToCny)
        require(base==baseAmountMinor && base in 1..99_999_999_999L) {"折合金额已变化，请重新核对汇率"}
        require(kind in setOf("REFERENCE","SETTLED","IDENTIFIED") && source.isNotBlank() && source.length<=100) {"换算来源无效"}
        java.time.LocalDate.parse(rateDate)
        if(currency=="CNY")require(kind=="IDENTIFIED" && rate.compareTo(BigDecimal.ONE)==0 && ForeignMoney.convert(originalAmount,"CNY","1")==base) {"人民币币种确认信息不一致"}
        if(kind=="IDENTIFIED")require(currency=="CNY") {"币种确认信息无效"}
        if(kind=="REFERENCE")require(ForeignMoney.convert(original.toPlainString(),currency,rate.toPlainString())==base) {"原币、汇率与折合金额不一致"}
        return this
    }
    fun encode():String=ForeignMoney.json.encodeToString(serializer(),this)
    companion object {
        fun decode(text:String?):CurrencyConversion?=text?.let {runCatching {ForeignMoney.json.decodeFromString(serializer(),it)}.getOrNull()}
    }
}

object ForeignMoney {
    internal val json=Json {ignoreUnknownKeys=true}
    val labels=linkedMapOf("CNY" to "人民币","USD" to "美元","HKD" to "港币","EUR" to "欧元","GBP" to "英镑","JPY" to "日元","KRW" to "韩元","AUD" to "澳元","CAD" to "加元","SGD" to "新加坡元","THB" to "泰铢","TWD" to "新台币","MOP" to "澳门元")
    val codes=labels.keys
    fun amount(value:String,code:String):BigDecimal {
        require(code in codes) {"不支持的币种"}
        val decimals=if(code in setOf("JPY","KRW"))0 else 2
        require(value.length<=24 && Regex("[0-9]{1,12}(?:\\.[0-9]{1,2})?").matches(value)) {"原币金额格式错误"}
        val n=value.toBigDecimal()
        require(n.signum()>0 && n.stripTrailingZeros().scale()<=decimals) {"请核对原币小数位"}
        return n
    }
    fun rate(value:String):BigDecimal {
        require(value.length<=28 && Regex("[0-9]{1,6}(?:\\.[0-9]{1,12})?").matches(value)) {"汇率最多十二位小数"}
        return value.toBigDecimal().also {require(it.signum()>0) {"汇率必须大于零"}}
    }
    fun convert(amount:String,code:String,rate:String):Long =
        amount(amount,code).multiply(rate(rate)).movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact().also {
            require(it in 1..99_999_999_999L) {"折合金额超出支持范围"}
        }
    fun identifiedCny(original:String,date:String):CurrencyConversion =
        CurrencyConversion("CNY",amount(original,"CNY").toPlainString(),"1",convert(original,"CNY","1"),date,"用户确认人民币","IDENTIFIED").validate()
    fun reference(code:String,amount:String,rate:String,date:String,source:String):CurrencyConversion =
        CurrencyConversion(code,amount(amount,code).toPlainString(),rate(rate).toPlainString(),convert(amount,code,rate),date,source).validate()
    fun settled(code:String,original:String,base:Long,date:String,source:String="用户核对实付"):CurrencyConversion {
        val n=amount(original,code)
        val effective=BigDecimal(base).movePointLeft(2).divide(n,12,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return CurrencyConversion(code,n.toPlainString(),effective,base,date,source,"SETTLED").validate()
    }
}
