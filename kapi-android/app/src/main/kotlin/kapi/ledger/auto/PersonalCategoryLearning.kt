package kapi.ledger.auto

import androidx.room.*
import kapi.core.auto.MerchantLearning
import kapi.ledger.data.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Dao
interface MerchantLearningControlDao {
    @Query("SELECT * FROM merchant_learning_control") suspend fun all(): List<MerchantLearningControlEntity>
    @Query("SELECT * FROM merchant_learning_control WHERE ledgerId = :ledger")
    suspend fun forLedger(ledger: String): List<MerchantLearningControlEntity>
    @Query("SELECT * FROM merchant_learning_control WHERE ledgerId = :ledger")
    fun observe(ledger: String): Flow<List<MerchantLearningControlEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(control: MerchantLearningControlEntity)
}

data class PersonalLearnedCategory(val merchant: String, val direction: String, val categoryId: String?,
    val count: Int, val enabled: Boolean,val reason:String="")

/** Only user-confirmed category samples can teach; disabling leaves the transactions intact. */
class PersonalCategoryLearning(private val db: KapiDatabase) {
    private val json = Json { ignoreUnknownKeys = true }
    internal data class History(
        val samples: List<kapi.core.auto.CategoryIntelligence.Sample>,
        val blockedAliases: Set<Pair<String,String>>,
    )
    suspend fun samples(ledger:String):List<kapi.core.auto.CategoryIntelligence.Sample> = history(ledger).samples
    internal suspend fun history(ledger:String): History {
        val controls=db.merchantLearningControlDao().forLedger(ledger).associateBy {it.direction to it.merchant}
        val excluded=controls.mapValues {(_,c)->runCatching {json.decodeFromString<List<String>>(c.ignoredTxnIdsJson).toSet()}.getOrElse {emptySet()}}
        // If a displayed name has been disabled or reset, a stripped payment-channel
        // alias must not resurrect its old suggestion. New direct samples can still teach.
        val blocked=controls.filter { (key,c) -> !c.enabled || excluded[key].orEmpty().isNotEmpty() }.keys
        val samples=db.txnDao().manualLearningTransactions(ledger).mapNotNull {t->
            val key=MerchantLearning.key(t.merchant) ?: return@mapNotNull null
            if(controls[t.direction to key]?.enabled==false || t.id in excluded[t.direction to key].orEmpty()) return@mapNotNull null
            kapi.core.auto.CategoryIntelligence.Sample(t.id,t.merchant.orEmpty(),t.categoryId.orEmpty(),t.direction,t.occurredAt,t.amountMinor,t.externalKey)
        }
        return History(samples,blocked)
    }
    suspend fun histograms(ledger:String,direction:String?=null):Map<String,Map<String,List<Pair<String,Int>>>> {
        val samples=samples(ledger)
        return (direction?.let {listOf(it)} ?: listOf("EXPENSE","INCOME")).associateWith {kind->
            MerchantLearning.histograms(samples.filter {it.direction==kind}.map {MerchantLearning.Sample(it.merchant,it.categoryId,1)})
        }
    }
    suspend fun list(ledger:String):List<PersonalLearnedCategory> {
        val samples=samples(ledger)
        val controls=db.merchantLearningControlDao().forLedger(ledger)
            .filter { MerchantLearning.key(it.merchant)!=null }
        val learned=samples.groupBy {it.direction to MerchantLearning.key(it.merchant)!!}.map {(key,rows)->
            val result=kapi.core.auto.CategoryIntelligence.learn(key.second,key.first,rows)
            PersonalLearnedCategory(key.second,key.first,result?.categoryId,result?.sampleCount ?: 0,true,result?.reason.orEmpty())
        }
        return (learned+controls.filter {!it.enabled || learned.none {l->l.merchant==it.merchant && l.direction==it.direction}}
            .map {PersonalLearnedCategory(it.merchant,it.direction,null,0,it.enabled)}).sortedWith(compareByDescending<PersonalLearnedCategory>{it.count}.thenBy {it.merchant})
    }
    suspend fun setEnabled(ledger: String, merchant: String, direction: String, enabled: Boolean) = db.withTransaction {
        val key = requireNotNull(MerchantLearning.key(merchant)) { "该商户不适合自动学习" }
        require(direction in setOf("EXPENSE", "INCOME"))
        val old = db.merchantLearningControlDao().forLedger(ledger).firstOrNull { it.merchant == key && it.direction == direction }
            ?: MerchantLearningControlEntity(ledger, direction, key)
        db.merchantLearningControlDao().put(old.copy(enabled = enabled))
    }
    suspend fun reset(ledger: String, merchant: String, direction: String) = db.withTransaction {
        val key = requireNotNull(MerchantLearning.key(merchant))
        require(direction in setOf("EXPENSE", "INCOME"))
        val old = db.merchantLearningControlDao().forLedger(ledger).firstOrNull { it.merchant == key && it.direction == direction }
            ?: MerchantLearningControlEntity(ledger, direction, key)
        val ids = db.txnDao().merchantLearningHistory(ledger,direction).filter {MerchantLearning.key(it.merchant) == key}.map { it.id }
        val prior = json.decodeFromString<List<String>>(old.ignoredTxnIdsJson)
        db.merchantLearningControlDao().put(old.copy(enabled = true, ignoredTxnIdsJson = json.encodeToString((prior + ids).distinct())))
    }
}
