package kapi.ledger.auto

import android.content.SharedPreferences
import kapi.core.auto.*
import kapi.core.llm.OcrNameConsensus
import kapi.core.sync.SyncNamespace
import kapi.ledger.data.*
import org.json.JSONArray
import java.security.MessageDigest

/** Local, bounded index. The actual name is read from still-live corrected transactions.
 * Never contributes to payment identity, settlement, automatic posting or the category model. */
internal class MerchantCorrections(private val prefs:SharedPreferences) {
    private companion object {
        const val INDEX="merchant_corrections_v1"
        const val TTL=90L*86400000
        val lock=Any()
    }
    private fun hash(s:String)=android.util.Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()),android.util.Base64.NO_WRAP)
    private fun eligible(row:TxnEntity)=!row.deleted && row.direction=="EXPENSE" && row.refundOfId==null &&
        row.toAccountId==null && row.currencyConversionJson==null && !SyncNamespace.isFamilyId(row.ledgerId) &&
        row.source in setOf("A11Y","OCR","LOCAL_FALLBACK") &&
        row.externalKey?.substringBefore(':') in setOf("WECHAT_TXN","ALIPAY_TXN") &&
        row.externalKey.orEmpty().substringAfter(':',"").length>=16
    private fun index(ledger:String,external:String,name:String)=hash(ledger+"|"+external.substringBefore(':')+"|"+MerchantConsensus.key(name))
    private fun samples(now:Long):List<JSONArray> {
        val all=JSONArray(prefs.getString(INDEX,null) ?: "[]")
        return (0 until all.length()).mapNotNull {all.optJSONArray(it)}.filter {now-it.optLong(3) in 0..TTL}
    }
    private fun change(id:String,new:JSONArray?,now:Long) = synchronized(lock) {
        val records=samples(now).filterNot {it.optString(1)==id}
        prefs.edit().putString(INDEX,JSONArray((records+listOfNotNull(new)).takeLast(128)).toString()).apply()
    }
    fun forget(id:String) {runCatching {if(prefs.contains(INDEX))change(id,null,System.currentTimeMillis())}}
    fun clear() {synchronized(lock) {prefs.edit().remove(INDEX).apply()}}
    suspend fun remember(db:KapiDatabase,id:String,before:String?,now:Long=System.currentTimeMillis()) {
        try {
            val row=db.txnDao().byId(id) ?: return
            val old=before?.trim() ?: return
            val target=row.merchant?.trim().orEmpty()
            if(old==target || !eligible(row))return
            if(!valid(old,target)) {forget(id);return}
            val sample=JSONArray().put(index(row.ledgerId,row.externalKey!!,old)).put(id).put(hash(target)).put(now)
            change(id,sample,now)
        } catch(e:kotlinx.coroutines.CancellationException) {throw e}
        catch(_:Exception) { /* already saved; the suggestion cache is optional */ }
    }
    private fun valid(a:String,b:String)=listOf(a,b).all {
        MerchantConsensus.specific(it) && MerchantLearning.key(it)!=null && it.none {c->c in "*＊"}
    } && OcrNameConsensus.similarName(a,b) &&
        MerchantConsensus.key(a).substringAfter('(',"")==MerchantConsensus.key(b).substringAfter('(',"")
    suspend fun suggest(db:KapiDatabase,draft:AutoDraftEntity,e:ReceiptEvidence.Assessment?,
                        now:Long=System.currentTimeMillis()):String? {
        if(!prefs.contains(INDEX) || e==null || !e.strictDetailProof || !e.canPrompt || e.merchantProof==null ||
            e.merchantProof?.grade!=MerchantConsensus.Grade.SINGLE || e.merchantProof?.retry==true ||
            draft.currencyConversionJson!=null || draft.direction!="EXPENSE" || SyncNamespace.isFamilyId(draft.ledgerId) ||
            CaptureEntryPolicy.merchantChosen(draft) || draft.merchant!=e.parsed?.merchant)return null
        val name=draft.merchant ?: return null
        val external=e.identity?.provider ?: return null
        try {
            val k=index(draft.ledgerId,external,name)
            val candidates=synchronized(lock) {samples(now).filter {it.optString(0)==k}}
            if(candidates.size<2)return null
            val controls=db.merchantLearningControlDao().forLedger(draft.ledgerId).filter {it.direction=="EXPENSE"}
            val votes=mutableMapOf<String,String>()
            for(record in candidates) {
                val row=db.txnDao().byId(record.getString(1)) ?: continue
                val target=row.merchant?.trim() ?: continue
                if(!eligible(row) || row.ledgerId!=draft.ledgerId || row.externalKey==external ||
                    index(row.ledgerId,row.externalKey!!,name)!=k || hash(target)!=record.getString(2) || !valid(name,target))continue
                if(controls.any {it.merchant in setOf(MerchantLearning.key(name),MerchantLearning.key(target)) &&
                    (!it.enabled || it.ignoredTxnIdsJson.contains(row.id))})continue
                if(votes.values.any {it!=target})return null
                votes[row.externalKey!!]=target
            }
            return votes.values.firstOrNull()?.takeIf {votes.size>=2}
        } catch(e:kotlinx.coroutines.CancellationException) {throw e}
        catch(_:Exception) {return null}
    }
}
