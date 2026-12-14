package kapi.core.investment
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class DividendAnnouncementsTest {
    private fun at(s:String)=LocalDate.parse(s).atStartOfDay(Dividends.zone).toInstant().toEpochMilli()
    private fun html(amount:String="每10份派现金0.0500元",code:String="561580")="<title>央企红利ETF华泰柏瑞($code)基金分红送配</title><table><tr><th>权益登记日</th><th>除息日</th><th>分红</th></tr><tr><td>2026年</td><td>2026-10-16</td><td>2026-10-19</td><td>$amount</td><td>2026-10-22</td></tr></table>"
    private val opening=InvestmentTrade("o","a","561580","ETF","SH",action="OPENING",quantity="130000",cashMinor=16000000,occurredAt=at("2026-10-01"))
    private val a=DividendAnnouncements.fund("SH:561580",html()).single()
    @Test fun unitNormalizationAndSecurityIdentityAreStrict() {
        assertEquals("0.005",a.perUnit)
        assertEquals("0.05",DividendAnnouncements.fund("SH:561580",html("每1份派现金0.0500元")).single().perUnit)
        assertTrue(runCatching {DividendAnnouncements.fund("SH:561580",html(code="512880"))}.isFailure)
        assertTrue(runCatching {DividendAnnouncements.fund("SH:561580",html("每份分红未知"))}.isFailure)
        assertTrue(runCatching {DividendAnnouncements.fund("SH:561580",html().replace("</table>","<tr><td>2026年</td><td>2026-10-16</td><td>2026-10-19</td><td>每10份派现金0.1元</td><td>2026-10-22</td></tr></table>"))}.isFailure)
        assertNotNull(DividendAnnouncements.fund("FUND:561580",html()).single().reviewReason)
    }
    @Test fun preciseEligiblePlanIsIdempotentAndCashNeutral() {
        val m=DividendAnnouncements.match(a,"a",listOf(opening),emptyList(),now=at("2026-10-19"));assertTrue(m.reasons.isEmpty())
        val d=m.draft!!;assertEquals(65000L,d.expectedNetMinor);assertTrue(d.entitlementConfirmed);assertNull(d.receivedAt)
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening),listOf(d),now=at("2026-10-19")).ignored)
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening),emptyList(),listOf(d),at("2026-10-19")).ignored)
        val p=Portfolio.positions(listOf(opening),mapOf(a.symbol to Quote(a.symbol,"1.2","2026-10-19")),listOf(d),at("2026-10-19")).single()
        assertEquals(0L,p.cashDeltaMinor);assertEquals(65000L,p.receivableDividendMinor)
        assertTrue(DividendAnnouncements.match(a.copy(perUnit="0.006"),"a",listOf(opening),listOf(d)).reasons.isNotEmpty())
        val moved=DividendAnnouncements.match(a.copy(exDate="2026-10-20"),"a",listOf(opening),listOf(d))
        assertEquals(d.id,moved.existingId);assertNull(moved.draft);assertTrue(moved.reasons.isNotEmpty())
    }
    @Test fun futureRightsAndOpeningOverlapNeverAutoConfirm() {
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening),emptyList(),now=at("2026-10-16")).reasons.isNotEmpty())
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening.copy(occurredAt=at("2026-10-16"))),emptyList()).reasons.isNotEmpty())
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening.copy(occurredAt=at("2026-10-17"))),emptyList()).ignored)
        val sell=opening.copy(id="sell",action="SELL",quantity="130000",cashMinor=16000000,occurredAt=at("2026-10-15"))
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening,sell),emptyList()).ignored)
    }
    @Test fun otherSecurityPlansDoNotBreakMatchingAndLegacyIsReviewed() {
        val other=opening.copy(id="other",instrumentCode="512880")
        val otherPlan=DividendAnnouncements.match(a.copy(symbol="SH:512880"),"a",listOf(opening,other),emptyList()).draft!!
        assertTrue(DividendAnnouncements.match(a,"a",listOf(opening,other),listOf(otherPlan)).reasons.isEmpty())
        val cash=opening.copy(id="cash",action="DIVIDEND",quantity="0",cashMinor=64000,occurredAt=at("2026-10-22"))
        val guarded=DividendAnnouncements.match(a,"a",listOf(opening,cash),emptyList())
        assertTrue(guarded.reasons.isNotEmpty())
        assertTrue(runCatching {Dividends.validateLedger(listOf(guarded.draft!!),listOf(opening,cash))}.isFailure)
    }
    @Test fun stockImplementationAndTaxAreNotGuessed() {
        val row="""{"SECURITY_CODE":"002079","SECUCODE":"002079.SZ","SECURITY_NAME_ABBR":"苏州固锝","ASSIGN_PROGRESS":"实施分配","EQUITY_RECORD_DATE":"2026-06-29 00:00:00","EX_DIVIDEND_DATE":"2026-06-30 00:00:00","PRETAX_BONUS_RMB":0.17}"""
        fun body(r:String)="""{"success":true,"result":{"data":[$r]}}"""
        val d=DividendAnnouncements.stock("SZ:002079",body(row)).single();assertEquals("0.017",d.perUnit);assertNotNull(d.reviewReason);assertNull(d.paymentDate)
        assertTrue(DividendAnnouncements.stock("SZ:002079",body(row.replace("实施分配","董事会预案"))).isEmpty())
        assertTrue(runCatching {DividendAnnouncements.stock("SH:002079",body(row))}.isFailure)
    }
}
