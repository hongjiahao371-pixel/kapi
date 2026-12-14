package kapi.core.pro

import kotlinx.serialization.json.*

/** A client return code or paid=true is never an activation credential. */
object ProOrderActivation {
    fun code(response:String,expectedOrderID:String,publicKey:String=ProLicense.PUBLIC_KEY):String {
        require(expectedOrderID.matches(Regex("[a-f0-9]{32}")) && response.length<=32768)
        val obj=Json.parseToJsonElement(response).jsonObject
        fun text(key:String):String = obj[key]?.jsonPrimitive?.takeIf {it.isString}?.content ?: error("订单字段无效")
        require(text("id")==expectedOrderID && text("state")=="PAID" && text("product_id")==ProPolicy.PRODUCT_ID && text("currency")=="CNY") {"订单尚未通过支付核验"}
        require(obj["amount_minor"]?.jsonPrimitive?.let {!it.isString && it.longOrNull==ProPolicy.PRICE_MINOR}==true) {"订单金额不符"}
        val code=text("activation_code")
        require(ProLicense.verifyOrThrow(code,publicKey).id=="order-"+expectedOrderID) {"权益与订单不匹配"}
        return code
    }
}
