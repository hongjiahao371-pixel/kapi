package kapi.ledger.auto

import kapi.core.auto.CategoryRules
import kapi.core.auto.CategoryIntelligence as Intelligence
import kapi.core.auto.ImportCategoryHints
import kapi.core.auto.MerchantLearning
import kapi.ledger.data.*

/** One read-only resolver for capture, screenshot review and bulk import. */
object AutoCategory {
    private val courier = CategoryRules.Path("通讯","快递")
    private val shippingNames = setOf("快递", "快递费", "快递运费", "快递邮费", "快递寄件", "寄件", "寄件费",
        "寄件运费", "邮寄费", "邮费", "物流快递", "快递物流", "物流费", "运费", "运单费")
    class Snapshot internal constructor(
        categories:List<CategoryEntity>, rules:List<CategoryRuleEntity>, samples:List<Intelligence.Sample>,
        private val blockedAliases:Set<Pair<String,String>> = emptySet(),
    ) {
        // Exclude invalid references from all three paths: manual rules, learning and defaults.
        private val roots=categories.filter { !it.deleted && it.parentId==null }.associateBy { it.id }
        val categories=categories.filter { c -> !c.deleted && (c.parentId==null ||
            roots[c.parentId]?.let { it.kind==c.kind && it.ledgerId==c.ledgerId }==true) }
        private val byId=this.categories.associateBy {it.id}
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
        // A renamed or user-created shipping leaf can live under any major.
        // Never fall back to the generic parent, or arbitrarily choose a sibling.
        private val deliveryLeaves by lazy {
            val parents = this.categories.mapNotNull { it.parentId }.toSet()
            val leaves = this.categories.filter { c ->
                !c.deleted && c.kind == "EXPENSE" && c.id !in parents &&
                    c.name.trim() in shippingNames && (c.parentId == null ||
                    byId[c.parentId]?.let { !it.deleted && it.kind == c.kind && it.ledgerId == c.ledgerId } == true)
            }
            val custom = leaves.filterNot { c ->
                c.name == "快递" && byId[c.parentId]?.name in ImportCategoryHints.aliases("通讯") &&
                    !c.id.substringAfterLast(':').startsWith("cat-u-")
            }
            custom.ifEmpty { leaves }.map { it.id }
        }
        private fun category(path:CategoryRules.Path,kind:String,text:String?):String? {
            if(kind=="EXPENSE" && path==courier) return deliveryLeaves.singleOrNull()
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
            val options=CategoryRules.candidates(raw,kind=="INCOME",primary,merchant)
            val candidates=options.filterNot { it==primary && builtin!=null }.flatMap {
                if (it == courier && kind == "EXPENSE") deliveryLeaves else listOfNotNull(category(it, kind, raw))
            }
            // Preserve explicit rules but do not learn the purpose of a top-up from
            // other payments at this merchant (for example an actual delivery).
            val payee=CategoryRules.merchantForCategory(merchant)
            val canonicalKey=MerchantLearning.key(payee)
            val original=MerchantLearning.key(merchant)?.let { kind to it }
            val learning=when {
                canonicalKey==null || (learned.isNotEmpty() && CategoryRules.excludeMerchantHistory(raw,kind=="INCOME")) -> null
                original==null -> learned[kind to canonicalKey]
                original in blockedAliases -> learned[original]
                else -> learned[original] ?: learned[kind to canonicalKey]
            }
            val found=Intelligence.decide(Intelligence.Input(merchant,raw,kind,accountId),rules,learning,builtin,candidates)
            if (found.source != "UNCLASSIFIED" || options != listOf(courier) || candidates.isEmpty()) return found
            if (primary == null && deliveryLeaves.size == 1 && kapi.core.auto.WechatMerchantLayout.storedValue(raw.orEmpty())) {
                val reason="快递卡充值，已预选快递分类。请确认是否按充值记支出，卡内扣费勿重复记账"
                return found.copy(categoryId=deliveryLeaves.single(),source="COURIER_TOPUP",reason=reason,
                    candidates=listOf(Intelligence.Candidate(deliveryLeaves.single(),reason)),needsReview=true)
            }
            val reason = "有多个快递分类，请选择"
            return found.copy(reason=reason, candidates=found.candidates.map { it.copy(reason=reason) })
        }
    }
    suspend fun snapshot(db:KapiDatabase,ledger:String):Snapshot {
        val history=PersonalCategoryLearning(db).history(ledger)
        return Snapshot(db.categoryDao().allForPush().filter {!it.deleted && it.ledgerId==ledger},
            db.categoryRuleDao().allForLedger(ledger),history.samples,history.blockedAliases)
    }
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
