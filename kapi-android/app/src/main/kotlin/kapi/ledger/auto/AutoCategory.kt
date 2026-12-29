package kapi.ledger.auto

import kapi.core.auto.CategoryRules
import kapi.core.auto.CategoryIntelligence as Intelligence
import kapi.core.auto.ImportCategoryHints
import kapi.core.auto.MerchantLearning
import kapi.ledger.data.*

/** One read-only resolver for capture, screenshot review and bulk import. */
object AutoCategory {
    class Snapshot internal constructor(
        val categories:List<CategoryEntity>, rules:List<CategoryRuleEntity>, samples:List<Intelligence.Sample>,
    ) {
        private val byId=categories.associateBy {it.id}
        private val rules=rules.filter {it.enabled}.mapNotNull {r->byId[r.categoryId]?.let {c->
            Intelligence.Rule(r.id,r.kind,r.pattern,r.categoryId,c.kind)
        }}
        private val learned=samples.filter {sample->
            val category=byId[sample.categoryId] ?: return@filter false
            category.kind==sample.direction && (category.parentId==null || byId[category.parentId]?.kind==sample.direction)
        }.groupBy {it.direction to MerchantLearning.key(it.merchant)}.mapValues {(key,rows)->Intelligence.learn(key.second,key.first,rows)}
        fun path(id:String):String? {
            val row=byId[id] ?: return null
            return row.parentId?.let {byId[it]?.name?.plus(" / ")} .orEmpty()+row.name
        }
        private fun category(path:CategoryRules.Path,kind:String,text:String?):String? {
            if(kind=="EXPENSE" && path==CategoryRules.Path("其他","软件服务") && CategoryRules.isApiUsage(text))
                categories.singleOrNull {it.kind==kind && it.name.equals("API费用",true) && it.parentId==null}?.let {return it.id}
            val parents=categories.filter {it.kind==kind && it.parentId==null}
            val parent=parents.singleOrNull {it.name.equals(path.major,true)}
                ?: parents.singleOrNull {it.name in ImportCategoryHints.aliases(path.major)} ?: return null
            val children=categories.filter {it.kind==kind && it.parentId==parent.id}
            val leaf=path.minor?.let {minor->children.singleOrNull {it.name.equals(minor,true)}
                ?: children.singleOrNull {it.name in ImportCategoryHints.aliases(minor)}}
            return leaf?.id ?: parent.id
        }
        fun decide(merchant:String?,raw:String?,kind:String,accountId:String?=null):Intelligence.Decision {
            if(raw!=null && kapi.core.auto.MerchantConsensus.OCR_REVIEW in raw) {
                val suggestion=if(kind=="EXPENSE") CategoryRules.disputedProductCandidate(merchant,raw)
                    ?.let {category(it,kind,raw)}?.let {Intelligence.Candidate(it,"商品和店名指向同一类别，商户仍需核对")} else null
                return Intelligence.Decision(null,"MERCHANT_CONFLICT","商户识别有分歧，请核对商户和分类",listOfNotNull(suggestion),true)
            }
            if(merchant.isNullOrBlank() && kind=="EXPENSE" && raw!=null &&
                kapi.core.auto.WalletReceiptRecognition.hasMerchantConflict(raw))
                return Intelligence.Decision(null,"MERCHANT_CONFLICT","商户信息冲突，请核对商户和分类",emptyList(),true)
            val primary=CategoryRules.classify(merchant,raw,kind=="INCOME")
            val builtin=primary?.let {category(it,kind,raw)}
            val candidates=CategoryRules.candidates(raw,kind=="INCOME",primary,merchant)
                .filterNot { it==primary }.mapNotNull {category(it,kind,raw)}
            // Preserve explicit rules but do not learn the purpose of a top-up from
            // other payments at this merchant (for example an actual delivery).
            val learning=if (kind=="EXPENSE" && kapi.core.auto.WechatMerchantLayout.storedValue(raw.orEmpty()))
                null else learned[kind to MerchantLearning.key(merchant)]
            return Intelligence.decide(Intelligence.Input(merchant,raw,kind,accountId),rules,learning,builtin,candidates)
        }
    }
    suspend fun snapshot(db:KapiDatabase,ledger:String):Snapshot = Snapshot(
        db.categoryDao().allForPush().filter {!it.deleted && it.ledgerId==ledger},
        db.categoryRuleDao().allForLedger(ledger),PersonalCategoryLearning(db).samples(ledger))
    suspend fun decision(db:KapiDatabase,ledgerId:String,merchant:String?,rawText:String?,direction:String,accountId:String?=null):Intelligence.Decision =
        snapshot(db,ledgerId).decide(merchant,rawText,direction,accountId)
    suspend fun resolve(db:KapiDatabase,ledgerId:String,merchant:String?,rawText:String?,direction:String,accountId:String?=null):String? =
        decision(db,ledgerId,merchant,rawText,direction,accountId).categoryId
    suspend fun importDecisionResolver(db:KapiDatabase,ledger:String):(String?,String?,String,String?)->Intelligence.Decision {
        val snapshot=snapshot(db,ledger)
        return {merchant,note,kind,account->snapshot.decide(merchant,CategoryRules.importText(note),kind,account)}
    }
    suspend fun importResolver(db:KapiDatabase,ledger:String):(String?,String?,String)->String? {
        val resolve=importDecisionResolver(db,ledger)
        return {m,t,k->resolve(m,t,k,null).categoryId}
    }
}
