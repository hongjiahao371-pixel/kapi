package kapi.core.auto

/** A journey step or application is not a completed financial event. This guard
 * runs before currency extraction, so review cannot bypass settlement evidence. */
object ReceiptSettlement {
    private val stages=setOf("商家处理","寄回商品","商家收货","退款成功")
    private val pending=setOf("待商家收货","等待商家收货","待快递员取件","等待快递员取件","快递员已取件","预约成功","商家处理中","等待商家处理","退款申请已提交","退款申请中","退款处理中","等待退款","待退款")
    private val actualAmounts=listOf("退款金额","已退款金额","到账金额","实际退款","实退金额","退回金额","退款总金额","收入金额")
    private val actualTimes=listOf("退款成功时间","退款时间","到账时间")
    private val application=listOf("申请金额","申请时间","退款原因")
    private fun label(row:String,name:String)=row==name || row.startsWith("$name ") || row.startsWith("$name:") || row.startsWith("$name：")
    fun problem(text:String):String? {
        val rows=ScreenFields.collapse(java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFKC).lines()).map {
            it.trimStart('く','〈','‹','<','←','×','|','丨','○','◯','✓','✔',' ')
        }
        val journey=rows.filter {it in stages}.distinct().size>=3
        val scope=journey || rows.any {it in setOf("退货退款详情","售后详情","退货进度","退款进度","退款申请详情")} ||
            application.count {name->rows.any {label(it,name)}}>=2
        if(!scope)return null
        val shippingHistory=setOf("待快递员取件","等待快递员取件","快递员已取件","预约成功")
        if(rows.any {row->(row in pending && row !in shippingHistory) || listOf("当前状态","退款状态").any {key->label(row,key) && pending.any {row.substringAfter(key).trim(' ',':','：')==it}}})
            return "退货或退款尚未完成，这不是已到账记录"
        val direction=ScreenFields.orientation(rows)
        val amounts=actualAmounts.any {name->ScreenFields.valueNear(rows,name,direction) {value->
            Regex("^[+\\-−]?(?:[A-Z]{1,3}[¥￥$]|[¥￥$€£₩฿]|[A-Z]{3})?\\s*\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?(?:元)?$").matches(value) &&
                Regex("\\d+(?:\\.\\d{1,2})?").find(value.replace(",",""))?.value?.toBigDecimalOrNull()?.signum()==1
        }!=null}
        val times=actualTimes.any {name->ScreenFields.valueNear(rows,name,direction) {TransactionTime.timestamp(it)!=null}!=null}
        if(!amounts || !times)return "售后进度或申请金额不能作为实际退款，缺少到账金额和时间"
        return null
    }
    /** Application/estimated figures remain reference data even on a settled page. */
    fun referenceRows(lines:List<String>):Set<Int> {
        val result=mutableSetOf<Int>();val direction=ScreenFields.orientation(lines)
        for(i in lines.indices)if(listOf("申请金额","预估费用","预计退款","预计打款").any {label(lines[i],it)}) {
            result+=i
            if(lines[i].trimEnd(':','：') in setOf("申请金额","预估费用","预计退款","预计打款")) {
                val offsets=when(direction){ScreenFields.Orientation.VALUE_AFTER_LABEL->listOf(1);ScreenFields.Orientation.VALUE_BEFORE_LABEL->listOf(-1);null->listOf(-1,1)}
                offsets.map {i+it}.filter {it in lines.indices && Regex("^[+\\-−]?(?:[¥￥$€£]|[A-Z]{3})?\\s*\\d+(?:\\.\\d{1,2})?(?:元)?$").matches(lines[it])}.forEach {result+=it}
            }
        }
        return result
    }
}
