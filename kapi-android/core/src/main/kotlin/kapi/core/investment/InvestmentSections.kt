package kapi.core.investment

enum class InvestmentSection(val title:String) {
    STOCK("股票"), ETF("ETF"), FUND("场外基金"), REPO("逆回购"), OTHER("其他证券")
}

/** Presentation only: no trade rewriting, no name guesses (ETF-linked funds remain FUND).
 * Unknown exchange products, LOFs and old split-share funds stay separate from ETFs.
 */
object InvestmentSections {
    fun kind(symbol:String):InvestmentSection {
        if(!PublicQuoteParser.validSymbol(symbol)) return InvestmentSection.OTHER
        val (market,code)=symbol.split(':')
        return when {
            market=="FUND" -> InvestmentSection.FUND
            market=="SH" && code.matches(Regex("(?:60|68)\\d{4}")) -> InvestmentSection.STOCK
            market=="SZ" && code.matches(Regex("(?:00|30)\\d{4}")) -> InvestmentSection.STOCK
            market=="SH" && code.matches(Regex("(?:51|52|53|56|58)\\d{4}")) -> InvestmentSection.ETF
            market=="SZ" && code.matches(Regex("159\\d{3}")) -> InvestmentSection.ETF
            else -> InvestmentSection.OTHER
        }
    }
    data class Summary(val count:Int,val cost:Long,val value:Long?,val unrealized:Long?,val realized:Long,val missing:Int,val receivable:Long=0,val paidDividends:Long=0,val totalReturn:Long?=null)
    fun summary(positions:List<Portfolio.Position>):Summary {
        fun sum(values:List<Long>)=values.fold(0L,Math::addExact)
        val active=positions.filter {Portfolio.quantity(it.quantity).signum()>0}
        val missing=active.count {it.valueMinor==null}
        val cost=sum(positions.map {it.costMinor})
        val value=if(missing==0)sum(positions.map {it.valueMinor ?: 0L}) else null
        return Summary(active.size,cost,value,value?.let {Math.subtractExact(it,cost)},sum(positions.map {it.realizedMinor}),missing,sum(positions.map {it.receivableDividendMinor}),sum(positions.map {it.paidDividendMinor}),if(positions.all {it.totalReturnMinor!=null})sum(positions.map {it.totalReturnMinor!!}) else null)
    }
}
