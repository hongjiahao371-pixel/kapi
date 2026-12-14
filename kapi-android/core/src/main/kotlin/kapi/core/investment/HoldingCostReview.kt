package kapi.core.investment

import kapi.core.io.Money

/** A review of an opening snapshot, never a new cash payment or an inferred fee. */
object HoldingCostReview {
    const val KEEP="KEEP"
    const val BROKER="BROKER"
    private const val MAX=99_999_999_999L
    data class Result(val costMinor:Long,val note:String)
    fun impliedCost(value:Long?,profit:Long?):Long? = runCatching {
        if(value==null || profit==null || value !in 0..MAX) null
        else Math.subtractExact(value,profit).takeIf {it in 0..MAX}
    }.getOrNull()
    fun needsReview(cost:Long?,value:Long?,profit:Long?):Boolean {
        if(value==null || profit==null) return false
        val implied=impliedCost(value,profit) ?: return true
        return cost==null || cost !in 0..MAX || kotlin.math.abs(implied-cost)>2
    }
    fun resolve(base:Long,value:Long?,profit:Long?,choice:String,extraFee:Long=0,basis:String):Result {
        require(base in 0..MAX && extraFee in 0..MAX) {"成本或费用金额无效"}
        require(choice in setOf(KEEP,BROKER)) {"请确认手续费与成本口径"}
        require(choice!=BROKER || extraFee==0L) {"券商盈亏口径已含差额，不能再次加费用"}
        val total=if(choice==BROKER) requireNotNull(impliedCost(value,profit)) {"券商口径成本无效，请手动核对"}
            else Math.addExact(base,extraFee)
        require(total in 0..MAX) {"含费用成本超出范围"}
        val note=buildList {
            add(basis)
            add("核对前成本 ¥${Money.toYuan(base)}")
            value?.let{add("截图市值 ¥${Money.toYuan(it)}")}
            profit?.let{add("券商显示盈亏 ¥${Money.toYuan(it)}")}
            impliedCost(value,profit)?.let{add("券商口径成本 ¥${Money.toYuan(it)}；差额 ¥${Money.toYuan(it-base)}（非自动认定手续费）")}
            add(if(choice==BROKER) "用户确认采用券商盈亏口径，差额已含，不另加手续费" else if(extraFee>0) "用户确认另加尚未计入的费用 ¥${Money.toYuan(extraFee)}，仅含入期初成本一次" else "用户确认保留填写成本，不另加费用")
            add("最终期初成本 ¥${Money.toYuan(total)}；不改现金余额")
        }.joinToString("；")
        return Result(total,note)
    }
}
