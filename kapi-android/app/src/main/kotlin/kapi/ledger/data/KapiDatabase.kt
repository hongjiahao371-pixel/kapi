package kapi.ledger.data

import kapi.ledger.auto.MerchantLearningControlDao
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * 商户 × 分类 × 次数的聚合行：分类规则页的数据源。
 *
 * 一行 = "某商户名（原文）被归到某分类一次"。规则页拿全量行在内存里按
 * [kapi.core.auto.MerchantLearning.normalize] 归一、按商户聚优——
 * SQL 里做不了归一化（那是 Kotlin 逻辑），所以粒度放在原文级。
 */
data class MerchantCategoryRow(val merchant: String, val categoryId: String, val n: Int)
data class MerchantLearningSampleRow(val id: String, val merchant: String, val categoryId: String, val direction: String)
data class RecentCategorySampleRow(val id:String,val merchant:String,val categoryId:String,val direction:String,val occurredAt:Long,val amountMinor:Long,val externalKey:String?)

/**
 * 当日自动记账汇总：笔数 + 支出合计（分）。
 *
 * 顶部简约条（[kapi.ledger.auto.BillOverlayService] 简约模式）底部那行
 * "今天已记录 N 次，共支出 ¥X" 的数据源。POJO 保持顶层，供 Room 聚合查询使用。
 */
data class DayAutoSummary(val n: Int, val total: Long)

@Dao
interface TxnDao {
    @Query("SELECT * FROM txn WHERE deleted = 1 AND hasPending = 1 AND ledgerId = :ledger")
    fun observeHiddenPending(ledger:String):Flow<List<TxnEntity>>

    @Query("SELECT * FROM txn WHERE ledgerId=:ledger AND merchant=:merchant AND occurredAt=:at AND direction=:direction AND deleted=0 LIMIT 8")
    suspend fun foreignIdentityCandidates(ledger:String,merchant:String,at:Long,direction:String):List<TxnEntity>
    @Query("SELECT * FROM txn WHERE ledgerId=:ledger AND merchant=:merchant AND direction=:direction AND deleted=0 AND currencyConversionJson IS NOT NULL AND occurredAt BETWEEN :from AND :until ORDER BY occurredAt DESC LIMIT 32")
    suspend fun recentCurrencyCandidates(ledger:String,merchant:String,direction:String,from:Long,until:Long):List<TxnEntity>
    @Query("SELECT * FROM txn ORDER BY occurredAt")
    suspend fun allIncludingDeleted(): List<TxnEntity>

    @Query("SELECT * FROM txn WHERE ledgerId=:ledgerId ORDER BY occurredAt,id")
    suspend fun allInLedgerIncludingDeleted(ledgerId:String): List<TxnEntity>

    @Query("SELECT * FROM txn WHERE deleted = 0 ORDER BY occurredAt")
    fun observeAllActive(): Flow<List<TxnEntity>>

    /** 清空全部账单用：只取存活的 id，逐行走 softDelete 保持同步记账一致。 */
    @Query("SELECT id FROM txn WHERE deleted = 0")
    suspend fun aliveIds(): List<String>

    @Query("SELECT * FROM txn WHERE deleted = 0 AND occurredAt >= :from AND occurredAt < :to ORDER BY occurredAt DESC")
    fun observeRange(from: Long, to: Long): Flow<List<TxnEntity>>

    @Query("SELECT * FROM txn WHERE id = :id")
    suspend fun byId(id: String): TxnEntity?

    @Query("SELECT * FROM txn WHERE ledgerId=:ledgerId AND externalKey=:key AND direction=:direction ORDER BY deleted ASC, occurredAt DESC, id ASC LIMIT 1")
    suspend fun byExternalKey(ledgerId:String,key:String,direction:String): TxnEntity?

    /**
     * 今天自动记了多少笔、支出合计多少。
     *
     * 只数 `LOCAL_FALLBACK`——即**自动记账管线产出**的行（含悬浮窗确认与
     * 简约模式自动入账，两者走同一条 [kapi.ledger.sync.LocalEditWriter]
     * 落库路径、同一个 source）；手动记的一笔不冒充自动的功劳。
     * 转账行（`toAccountId` 非空）不是消费，与收支统计同一个口径排除。
     */
    @Query(
        "SELECT COUNT(*) AS n, IFNULL(SUM(amountMinor), 0) AS total FROM txn " +
            "WHERE deleted = 0 AND source = :source AND direction = 'EXPENSE' " +
            "AND toAccountId IS NULL AND occurredAt >= :from AND occurredAt < :to"
    )
    suspend fun daySummary(source: String, from: Long, to: Long): DayAutoSummary?

    /** 人工样本按原商户名聚合，归一化在 Kotlin 中处理；排除无效分类和自转账。 */
    @Query(
        "SELECT t.merchant, t.categoryId, COUNT(*) AS n FROM txn t " +
            "JOIN category c ON c.id = t.categoryId " +
            "WHERE t.deleted = 0 AND t.merchant IS NOT NULL AND t.merchant != '' " +
            "AND t.ledgerId = :ledgerId AND t.direction = :direction AND t.source IN ('MANUAL','BANK_SCREEN_MANUAL') " +
            "AND t.toAccountId IS NULL AND c.deleted = 0 " +
            "AND c.ledgerId = t.ledgerId AND c.kind = t.direction " +
            "GROUP BY t.merchant, t.categoryId"
    )
    suspend fun merchantCategoryHistogram(ledgerId: String, direction: String): List<MerchantCategoryRow>

    @Query("SELECT t.id, t.merchant, t.categoryId, t.direction FROM txn t JOIN category c ON c.id = t.categoryId WHERE t.deleted = 0 AND t.ledgerId = :ledgerId AND t.source IN ('MANUAL','BANK_SCREEN_MANUAL') AND t.merchant IS NOT NULL AND t.toAccountId IS NULL AND c.deleted = 0 AND c.ledgerId = t.ledgerId AND c.kind = t.direction")
    suspend fun manualCategorySamples(ledgerId: String): List<MerchantLearningSampleRow>

    @Query("SELECT t.id,t.merchant,t.categoryId,t.direction,t.occurredAt,t.amountMinor,t.externalKey FROM txn t JOIN category c ON c.id=t.categoryId WHERE t.deleted=0 AND t.ledgerId=:ledgerId AND t.source IN ('MANUAL','BANK_SCREEN_MANUAL') AND t.merchant IS NOT NULL AND t.toAccountId IS NULL AND t.refundOfId IS NULL AND c.deleted=0 AND c.ledgerId=t.ledgerId AND c.kind=t.direction")
    suspend fun manualLearningTransactions(ledgerId:String):List<RecentCategorySampleRow>

    @Query("SELECT id, merchant, IFNULL(categoryId, '') AS categoryId, direction FROM txn WHERE ledgerId = :ledgerId AND direction = :direction AND merchant IS NOT NULL")
    suspend fun merchantLearningHistory(ledgerId: String, direction: String): List<MerchantLearningSampleRow>

    /**
     * 同步取一段区间，用于"账本里有没有一笔很像的"这种一次性判断。
     *
     * 刻意和 [observeRange] 分开：那个是给界面订阅的 Flow，而自动记账管线要的是
     * 一次性的同步答案。在协程里 `first()` 一个 Flow 能凑合，但会在捕获路径上多挂
     * 一个收集器，而捕获路径每次自动记账都要跑一遍。
     */
    @Query("SELECT * FROM txn WHERE deleted = 0 AND occurredAt >= :from AND occurredAt < :to")
    suspend fun inRange(from: Long, to: Long): List<TxnEntity>

    /**
     * 全部未删除的账目，按时间正序。
     *
     * 导出和导入去重都要"一次拿到全量"：[LedgerImportExport] 导出时遍历它，
     * 导入时先把它的每一行算成指纹建成集合，再决定哪一行跳过。
     * 软删的行不在里面——用户删掉的账不该在导出文件里复活。
     */
    @Query("SELECT * FROM txn WHERE deleted = 0 ORDER BY occurredAt ASC")
    suspend fun allNotDeleted(): List<TxnEntity>

    /**
     * 内容判重（2026-10-03）：同商户 + 同金额 + 同方向 + 同一发生日。
     *
     * 交易单号判重（90 天硬窗口）只覆盖详情页带单号的场景；美团收银、
     * 半载页面等提不到单号的，靠这条兜底——同一笔消费被读两次，两次的
     * 「金额+商户+发生日」必然一致。误伤同日真买两笔同价的可能存在，
     * 但判重的后果是**弹卡询问**而不是静默丢弃，误伤代价只是多点一下。
     */
    @Query(
        "SELECT * FROM txn WHERE deleted = 0 AND amountMinor = :amount AND direction = :dir " +
            "AND merchant = :merchant AND occurredAt >= :from AND occurredAt < :to " +
            "ORDER BY occurredAt DESC LIMIT 1"
    )
    suspend fun sameMerchantAmountDay(
        merchant: String,
        amount: Long,
        dir: String,
        from: Long,
        to: Long,
    ): TxnEntity?

    @Query("SELECT * FROM txn WHERE ledgerId=:ledger AND deleted=0 AND amountMinor=:amount AND direction=:dir AND merchant=:merchant AND occurredAt>=:from AND occurredAt<:to ORDER BY occurredAt DESC LIMIT 1")
    suspend fun sameMerchantAmountInLedgerDay(ledger:String,merchant:String,amount:Long,dir:String,from:Long,to:Long):TxnEntity?

    @Query(
        "SELECT * FROM txn WHERE ledgerId=:ledger AND deleted=0 AND amountMinor=:amount AND direction=:dir " +
            "AND merchant=:merchant AND occurredAt>=:from AND occurredAt<:to " +
            "AND (:accountId IS NULL OR accountId=:accountId) ORDER BY occurredAt DESC,id"
    )
    suspend fun sameMerchantCandidates(ledger:String,merchant:String,amount:Long,dir:String,from:Long,to:Long,accountId:String?):List<TxnEntity>

    /** 同一账本同额同向。先按账本和已知付款账户缩小范围，再匹配证据。 */
    @Query(
        "SELECT * FROM txn WHERE ledgerId=:ledgerId AND deleted=0 AND amountMinor=:amount AND direction=:dir " +
            "AND (:accountId IS NULL OR accountId=:accountId " +
            "OR (:accountId='A4' AND accountId IN ('A6','A7')) OR (:accountId='A3' AND accountId IN ('A5','A9'))) AND occurredAt>=:from AND occurredAt<:to " +
            "ORDER BY occurredAt DESC,id"
    )
    suspend fun sameAmountNear(ledgerId: String, accountId: String?, amount: Long, dir: String, from: Long, to: Long): List<TxnEntity>

    /**
     * 待推送的行。
     *
     * `hasPending` 有独立索引，所以"哪些行要推"这个查询在同步时被扫几十遍
     * 也不会拖慢主流程。早期版本打算解析 pendingJson 来判断，等于每次同步
     * 都把候选行全拉进内存解 JSON。
     */
    @Query("SELECT * FROM txn WHERE hasPending = 1 ORDER BY lamport ASC LIMIT :limit")
    suspend fun pendingBatch(limit: Int = 200): List<TxnEntity>

    @Query("SELECT * FROM txn")
    suspend fun allForFamilyRebind(): List<TxnEntity>


    @Query("SELECT * FROM txn WHERE hasPending = 1 AND ((:prefix = '' AND ledgerId NOT LIKE 'family:%' AND id NOT LIKE 'family:%') OR (:prefix != '' AND ledgerId LIKE :prefix || '%')) ORDER BY lamport ASC LIMIT :limit")
    suspend fun pendingScopedBatch(prefix: String, limit: Int): List<TxnEntity>

    @Query("SELECT id FROM txn WHERE ledgerId LIKE :prefix || '%'")
    suspend fun scopedIds(prefix: String): List<String>


    @Query("SELECT (SELECT COUNT(*) FROM txn WHERE hasPending = 1) + " +
        "(SELECT COUNT(*) FROM category WHERE hasPending = 1) + " +
        "(SELECT COUNT(*) FROM account WHERE hasPending = 1) + " +
        "(SELECT COUNT(*) FROM sync_document WHERE pendingJson != '{}')")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<TxnEntity>)

    @Update
    suspend fun update(row: TxnEntity)

    /** 细类合并时改指向：同一 (父类, 名字) 的重复行收敛到保留行（2026-10-03）。 */
    @Query("UPDATE txn SET categoryId = :to WHERE categoryId = :from")
    suspend fun repointCategory(from: String, to: String)

    @Transaction
    suspend fun applyBatch(rows: List<TxnEntity>) {
        rows.forEach { upsertAll(listOf(it)) }
    }
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM category WHERE ledgerId = :ledgerId AND deleted = 0 ORDER BY sortOrder ASC")
    fun observeForLedger(ledgerId: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category WHERE id = :id")
    suspend fun byId(id: String): CategoryEntity?

    /**
     * 按名字精确查分类。自动记账用它把商户名对到分类上。
     *
     * `COLLATE NOCASE` 是为英文商户准备的，中文分类名不受影响。
     */
    @Query(
        "SELECT * FROM category WHERE ledgerId = :ledgerId AND kind = :kind " +
            "AND name = :name COLLATE NOCASE LIMIT 1"
    )
    suspend fun byName(ledgerId: String, kind: String, name: String): CategoryEntity?

    /** 自动分类按完整路径找有效分类，同名子类不能跨父类命中。 */
    @Query(
        "SELECT * FROM category WHERE ledgerId = :ledgerId AND kind = :kind AND deleted = 0 " +
            "AND name = :name COLLATE NOCASE " +
            "AND ((:parentId IS NULL AND parentId IS NULL) OR parentId = :parentId) " +
            "ORDER BY sortOrder, id LIMIT 1"
    )
    suspend fun byPath(ledgerId: String, kind: String, name: String, parentId: String?): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<CategoryEntity>)

    /** 合并远端快照后写回。不能用 upsertAll：那是 REPLACE，会连带清掉未推送的 pending。 */
    @Update
    suspend fun update(row: CategoryEntity)

    @Query("SELECT * FROM category WHERE hasPending = 1 LIMIT :limit")
    suspend fun pendingBatch(limit: Int = 200): List<CategoryEntity>

    @Query("SELECT * FROM category WHERE hasPending = 1 AND ((:prefix = '' AND ledgerId NOT LIKE 'family:%' AND id NOT LIKE 'family:%') OR (:prefix != '' AND ledgerId LIKE :prefix || '%')) ORDER BY lamport ASC LIMIT :limit")
    suspend fun pendingScopedBatch(prefix: String, limit: Int): List<CategoryEntity>

    @Query("SELECT id FROM category WHERE ledgerId LIKE :prefix || '%'")
    suspend fun scopedIds(prefix: String): List<String>


    /** 供「首次铺数据后标记待推送」用：需要看到 serverFvJson 才能判断推过没有。 */
    @Query("SELECT * FROM category")
    suspend fun allForPush(): List<CategoryEntity>
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM account WHERE ledgerId = :ledgerId")
    fun observeHistory(ledgerId:String):Flow<List<AccountEntity>>

    @Query("SELECT * FROM account WHERE ledgerId = :ledgerId AND deleted = 0 ORDER BY sortOrder ASC")
    fun observeForLedger(ledgerId: String): Flow<List<AccountEntity>>

    @Query("SELECT * FROM account WHERE id = :id")
    suspend fun byId(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<AccountEntity>)

    /** 同 CategoryDao.update：REPLACE 会清掉 pending，只有 @Update 是"改这一行"。 */
    @Update
    suspend fun update(row: AccountEntity)

    @Query("SELECT * FROM account WHERE hasPending = 1 LIMIT :limit")
    suspend fun pendingBatch(limit: Int = 200): List<AccountEntity>

    @Query("SELECT * FROM account WHERE hasPending = 1 AND ((:prefix = '' AND ledgerId NOT LIKE 'family:%' AND id NOT LIKE 'family:%') OR (:prefix != '' AND ledgerId LIKE :prefix || '%')) ORDER BY lamport ASC LIMIT :limit")
    suspend fun pendingScopedBatch(prefix: String, limit: Int): List<AccountEntity>

    @Query("SELECT id FROM account WHERE ledgerId LIKE :prefix || '%'")
    suspend fun scopedIds(prefix: String): List<String>


    /** 同 CategoryDao.allForPush。 */
    @Query("SELECT * FROM account")
    suspend fun allForPush(): List<AccountEntity>
}

@Dao
interface CategoryRuleDao {
    @Query("SELECT * FROM category_rule ORDER BY id") suspend fun all(): List<CategoryRuleEntity>


    @Query("SELECT * FROM category_rule WHERE ledgerId = :ledgerId ORDER BY createdAt ASC")
    fun observeForLedger(ledgerId: String): Flow<List<CategoryRuleEntity>>

    @Query("SELECT * FROM category_rule WHERE ledgerId = :ledgerId")
    suspend fun allForLedger(ledgerId: String): List<CategoryRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: CategoryRuleEntity)

    @Query("DELETE FROM category_rule WHERE id = :id")
    suspend fun delete(id: String)
}

/** 账单标签（设备本地，见 [TxnTagEntity]）。 */
@Dao
interface TxnTagDao {
    @Query("SELECT * FROM txn_tag ORDER BY txnId, tag")
    suspend fun all(): List<TxnTagEntity>


    @Query("SELECT * FROM txn_tag")
    fun observeAll(): Flow<List<TxnTagEntity>>

    @Query("SELECT DISTINCT tag FROM txn_tag ORDER BY tag")
    suspend fun allTags(): List<String>

    @Query("SELECT tag FROM txn_tag WHERE txnId = :txnId")
    suspend fun tagsFor(txnId: String): List<String>

    /** 重写一笔的全部标签：删旧插新，调用方给最终名单。 */
    @Transaction
    suspend fun setTags(txnId: String, tags: List<String>) {
        deleteFor(txnId)
        if (tags.isNotEmpty()) {
            insertAll(tags.map { TxnTagEntity(txnId, it) })
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<TxnTagEntity>)

    @Query("DELETE FROM txn_tag WHERE txnId = :txnId")
    suspend fun deleteFor(txnId: String)

    /** 删账时同步清标签，不然标签列表里会留下幽灵 tag。 */
    @Query("DELETE FROM txn_tag WHERE txnId = :txnId")
    suspend fun purgeFor(txnId: String)
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budget ORDER BY id")
    suspend fun all(): List<BudgetEntity>


    @Query("SELECT * FROM budget WHERE ledgerId = :ledgerId AND month = :month")
    fun observeForMonth(ledgerId: String, month: String): Flow<List<BudgetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: BudgetEntity)

    @Query("DELETE FROM budget WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface LedgerDao {
    @Query("SELECT * FROM ledger ORDER BY id")
    suspend fun all(): List<LedgerEntity>

    @Query("SELECT * FROM ledger WHERE deleted = 0")
    fun observeAll(): Flow<List<LedgerEntity>>

    @Query("SELECT * FROM ledger WHERE deleted = 0 LIMIT 1")
    suspend fun firstActive(): LedgerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<LedgerEntity>)

    @Query("SELECT * FROM ledger WHERE hasPending = 1 LIMIT :limit")
    suspend fun pendingBatch(limit: Int = 200): List<LedgerEntity>
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE id = 1")
    fun observe(): Flow<SyncStateEntity?>

    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun get(): SyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(state: SyncStateEntity)
}

@Dao
interface AutoDraftDao {
    @Query("SELECT * FROM auto_draft WHERE ledgerId=:ledger AND merchant=:merchant AND occurredAt=:at AND direction=:direction LIMIT 8")
    suspend fun foreignIdentityCandidates(ledger:String,merchant:String,at:Long,direction:String):List<AutoDraftEntity>
    @Query("SELECT * FROM auto_draft WHERE ledgerId=:ledgerId AND restoreTxnId=:txnId ORDER BY createdAt DESC,id LIMIT 1")
    suspend fun newestForRestore(ledgerId:String,txnId: String): AutoDraftEntity?

    @Query("SELECT * FROM auto_draft WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): AutoDraftEntity?

    /** 清理泄漏草稿：正常路径都会删，活过一天的是异常残留（卡片被盖住、
     * 进程被杀的时刻），留着会一直替那笔账喊"已记录"。 */
    @Query("DELETE FROM auto_draft WHERE createdAt < :cutoff")
    suspend fun deleteOlder(cutoff: Long)

    @Query("SELECT * FROM auto_draft ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AutoDraftEntity>>

    @Query("SELECT * FROM auto_draft WHERE ledgerId=:ledgerId")
    suspend fun forLedger(ledgerId: String): List<AutoDraftEntity>

    @Query("SELECT COUNT(*) FROM auto_draft")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM auto_draft WHERE ledgerId=:ledgerId AND fingerprint=:fp ORDER BY createdAt DESC,id LIMIT 1")
    suspend fun newestByFingerprint(ledgerId:String,fp: String): AutoDraftEntity?

    /**
     * 跨来源合并的候选查询：同额、同向、时间落在给定区间内。
     *
     * 区间由调用方按 [kapi.core.auto.AutoBook.CROSS_SOURCE_WINDOW_MS] 给出，
     * 这里只负责把候选捞出来——**真正的判定在 core**，那边有单测钉死。
     * 这里若再加一层"看起来像"的判断，就有两份判据了，改一处忘一处。
     */
    @Query(
        "SELECT * FROM auto_draft WHERE ledgerId=:ledgerId AND amountMinor=:amount AND direction=:dir " +
            "AND (:accountId IS NULL OR accountId IS NULL OR accountId=:accountId " +
            "OR (:accountId='A4' AND accountId IN ('A6','A7')) OR (:accountId='A3' AND accountId IN ('A5','A9'))) " +
            "AND occurredAt BETWEEN :from AND :to ORDER BY createdAt DESC,id"
    )
    suspend fun nearMisses(ledgerId:String, accountId:String?, amount: Long, dir: String, from: Long, to: Long): List<AutoDraftEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(draft: AutoDraftEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(drafts: List<AutoDraftEntity>)

    @Query("DELETE FROM auto_draft WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM auto_draft WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<String>)

    /**
     * 清理过期草稿。
     *
     * 指纹去重只在时间窗内有效（见 [AutoBookStore]），所以超过窗口的草稿
     * 和指纹都必须清掉——否则用户上午买杯咖啡、下午又买一杯同样价钱的，
     * 下午那杯会被当成重复而丢掉，**这就是真金白银的丢账**。
     */
    @Query("DELETE FROM auto_draft WHERE createdAt < :before")
    suspend fun purgeOlderThan(before: Long)

    /** 草稿表只增不减的话会一直涨，删完的槽位也需要回收。 */
    @Query("SELECT COUNT(*) FROM auto_draft")
    suspend fun count(): Int
}

@Dao
interface SyncDocumentDao {
    @Query("SELECT * FROM sync_document WHERE entity = :entity") fun observe(entity:String): Flow<List<SyncDocumentEntity>>
    @Query("SELECT * FROM sync_document") suspend fun all(): List<SyncDocumentEntity>
    @Query("SELECT * FROM sync_document WHERE entity = :entity AND entityId = :id")
    suspend fun byId(entity: String, id: String): SyncDocumentEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: SyncDocumentEntity)
}

@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring ORDER BY nextDate, title") fun observeAll(): Flow<List<RecurringEntity>>
    @Query("SELECT * FROM recurring ORDER BY id") suspend fun all(): List<RecurringEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: RecurringEntity)
    @Query("DELETE FROM recurring WHERE id = :id") suspend fun delete(id: String)
}

@Database(
    entities = [
        TxnEntity::class,
        CategoryEntity::class,
        AccountEntity::class,
        LedgerEntity::class,
        SyncStateEntity::class,
        AutoDraftEntity::class,
        BudgetEntity::class,
        CategoryRuleEntity::class,
        TxnTagEntity::class,
        SyncDocumentEntity::class,
        RecurringEntity::class,
        ImportBatchEntity::class,
        MerchantLearningControlEntity::class,
    ],
    // **故意保留 1**。旧 schema 文件要留着：上线后想写迁移测试就来不及了，
    // 那时候每条用户手机上都已经有数据，删掉旧版本等于把迁移的参照物一起删了。
    version = 12,
    exportSchema = true,
)
abstract class KapiDatabase : RoomDatabase() {
    abstract fun txnDao(): TxnDao
    abstract fun categoryDao(): CategoryDao
    abstract fun accountDao(): AccountDao
    abstract fun ledgerDao(): LedgerDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun autoDraftDao(): AutoDraftDao
    abstract fun budgetDao(): BudgetDao
    abstract fun categoryRuleDao(): CategoryRuleDao
    abstract fun txnTagDao(): TxnTagDao
    abstract fun syncDocumentDao(): SyncDocumentDao
    abstract fun recurringDao(): RecurringDao
    abstract fun importBatchDao(): ImportBatchDao
    abstract fun merchantLearningControlDao(): MerchantLearningControlDao

    companion object {
        const val NAME = "kapi.db"
    }
}
