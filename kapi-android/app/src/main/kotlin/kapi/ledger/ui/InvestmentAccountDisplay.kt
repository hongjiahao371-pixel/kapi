package kapi.ledger.ui
import kapi.core.investment.*
import kapi.core.io.Money

internal data class InvestmentAccountDisplay(val label:String,val amount:String,val detail:String)
internal fun InvestmentAccountValue.display():InvestmentAccountDisplay {
    val label=when {totalMinor!=null->"账户参考总额";missingQuotes>0->"已估值持仓";else->"持仓参考市值"}
    val detail=buildList {
        if(totalMinor!=null) add("持仓 ¥${Money.toYuan(knownHoldingsMinor)}")
        add(cashMinor?.let {"现金 ¥${Money.toYuan(it)}"} ?: "现金余额待确认")
        if(receivableMinor>0) add("应收分红 ¥${Money.toYuan(receivableMinor)}")
        if(unreconciledDividendMinor>0) add("已到账分红 ¥${Money.toYuan(unreconciledDividendMinor)} 待核对现金，确认剩余现金后再合计")
        if(missingQuotes>0) add("${missingQuotes} 只持仓报价或除息日期待更新")
    }.joinToString(" · ")
    return InvestmentAccountDisplay(label,"¥${Money.toYuan(totalMinor ?: knownHoldingsMinor)}",detail)
}
