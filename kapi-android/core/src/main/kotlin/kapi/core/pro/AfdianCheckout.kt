package kapi.core.pro

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.json.*

/** Only the official checkout origin; no token, private ledger or arbitrary redirect. */
object AfdianCheckout {
    fun validate(value:String,orderID:String?=null) {
        require(value.length in 1..4096)
        val uri=URI(value)
        require(uri.scheme=="https" && uri.rawAuthority=="afdian.com" && uri.path=="/order/create" && uri.fragment==null)
        val fields=uri.rawQuery.orEmpty().split('&').map {part->
            val pair=part.split('=',limit=2);require(pair.size==2)
            URLDecoder.decode(pair[0],"UTF-8") to URLDecoder.decode(pair[1],"UTF-8")
        }
        require(fields.map {it.first}.distinct().size==fields.size)
        val params=fields.toMap()
        require(params.keys.all {it in setOf("plan_id","product_type","custom_order_id","remark","month","sku")})
        require(params["plan_id"]?.matches(Regex("[A-Za-z0-9_-]{32}"))==true)
        require(params["product_type"] in setOf("0","1"))
        require(params["custom_order_id"]?.matches(Regex("[a-f0-9]{32}"))==true)
        if(orderID!=null) require(params["custom_order_id"]==orderID)
        require(params["month"]==null || params["month"]=="1")
        if(params["product_type"]=="1") {
            val sku=Json.parseToJsonElement(requireNotNull(params["sku"])).jsonArray
            require(sku.size==1 && params["month"]==null)
            val item=sku.single().jsonObject
            require(item.keys==setOf("sku_id","count"))
            require(item["sku_id"]?.jsonPrimitive?.content?.matches(Regex("[A-Za-z0-9_-]{32}"))==true)
            require(item["count"]?.jsonPrimitive?.let {!it.isString && it.intOrNull==1}==true)
        } else require(params["sku"]==null)
    }
}
