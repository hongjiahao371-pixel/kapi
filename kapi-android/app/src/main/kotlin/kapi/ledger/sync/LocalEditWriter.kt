package kapi.ledger.sync

import androidx.room.withTransaction
import kapi.core.sync.DELETED_FIELD
import kapi.core.sync.LamportClock
import kapi.core.sync.LocalMerge
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.SyncStateEntity
import kapi.ledger.data.TxnEntity
import kapi.ledger.data.AccountEntity
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.availableIn
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * 账单、分类和账户的本地编辑写入器；配置数据通过 ConfigSync 写入 pending。
 *
 * 编码格式必须和 [SyncEngine] 读取时用的完全一致，所以这里走的是同一套
 * [kapi.core.sync.SyncedRow] / [LocalMerge] 桥接，而不是自己拼 JSON 字符串。
 * 手拼的格式一旦对不上（比如少了"剥一层引号"这个约定），pending 会静默丢字段，
 * 用户记的账表现为"同步一次就消失"，而且没有任何报错。这不是假设——同一条路径上
 * 已经因为值多套一层引号把**所有金额**读成 0 过。
 *
 * 另一条硬规矩：**先落库、再推服务端**。反过来就是断网即丢账。
 */
class LocalEditWriter(private val db: KapiDatabase,private val familyIdentity:((String)->FamilyIdentity?)?=null) {
    suspend fun recorderName(id:String):String?=db.familyAuthor(id)?.name
    suspend fun canEdit(id:String):Boolean = db.txnDao().byId(id)?.let {canEdit(it)} ?: true
    suspend fun canEdit(row:TxnEntity):Boolean {
        if(!kapi.core.sync.SyncNamespace.isFamilyId(row.ledgerId))return true
        val identity=familyIdentity?.invoke(row.ledgerId) ?: return false
        return db.familyAuthor(row.id)?.memberId==identity.id
    }
    private suspend fun requireEditable(row:TxnEntity) {
        require(canEdit(row)) {"只有记账人本人可以修改、删除或恢复这笔家庭账单"}
    }

    /**
     * 记一笔新账。
     *
     * 返回写入后的行。调用方不需要再关心 pending——戳已经打好了。
     *
     * [amountMinor] 是分单位的**非负数**。收支方向在 [direction] 里，不靠符号表达：
     * 一个"把 -23.50 当支出"和一个"当成收入"的模型在数据上无法区分，界面上就会把
     * 支出显示成收入。require 挡掉负数是最后一道防线。
     */
    suspend fun createTransaction(
        amountMinor: Long,
        direction: String,
        accountId: String,
        occurredAt: Long,
        ledgerId: String,
        deviceId: String,
        note: String? = null,
        merchant: String? = null,
        categoryId: String? = null,
        toAccountId: String? = null,
        source: String = SOURCE_MANUAL,
        confidence: Double = 1.0,
        refundOfId: String? = null,
        externalKey: String? = null,
        id: String = UUID.randomUUID().toString(),
        timeEvidenceJson: String? = null,
        captureText: String? = null,
        capturedAt: Long? = null,
        excludeFromBudget: Boolean = false,
        tags: List<String> = emptyList(),
        restoreDeletedId: String? = null,
        currencyConversionJson:String? = null,
    ): TxnEntity = db.withTransaction {
        require(captureText==null || kapi.core.auto.ReceiptSettlement.problem(captureText)==null) {"这条识别不是已完成交易，请移除草稿；需要时可手动记账"}
        val conversion=currencyConversionJson?.let {requireNotNull(kapi.core.llm.CurrencyConversion.decode(it)) {"外币信息无效"}.validate(amountMinor).encode()}
            ?: captureText?.let {kapi.core.auto.ForeignReceipt.fromSettlement(it,amountMinor,occurredAt)?.encode()}
        require(conversion!=null || captureText==null || kapi.core.auto.ForeignReceipt.review(captureText,occurredAt)==null) {"请先核对币种和人民币金额"}
        require(captureText?.startsWith(kapi.core.auto.ReceiptEvidence.AMOUNT_REVIEW_TAG)!=true || amountMinor>0) {
            "实付金额有冲突，请先手动输入实际人民币金额"
        }
        require(amountMinor >= 0) { "amountMinor 是分单位的非负整数，收到 $amountMinor" }
        require(direction in setOf("INCOME", "EXPENSE")) { "新账必须明确收支或划转方向" }
        require(db.accountDao().byId(accountId)?.let { !it.deleted && it.currency=="CNY" && it.availableIn(ledgerId) }==true) { "请选择适用于当前账本的人民币账户" }
        if(toAccountId!=null) require(toAccountId!=accountId && db.accountDao().byId(toAccountId)?.let { !it.deleted && it.currency=="CNY" && it.availableIn(ledgerId) }==true) { "划转账户无效或不适用于当前账本" }
        if (restoreDeletedId != null) {
            val old = requireNotNull(db.txnDao().byId(restoreDeletedId)) { "原账单已不存在，请重新识别" }
            requireEditable(old)
            require(old.deleted && old.ledgerId == ledgerId && old.direction == direction && old.toAccountId == null) {
                "原账单状态已变化，请重新核对"
            }
            require(externalKey == null || old.externalKey == null || old.externalKey == externalKey) { "交易号与原账单不一致" }
            require(externalKey == null || db.txnDao().byExternalKey(ledgerId,externalKey,direction)?.id in setOf(null,old.id)) { "相同交易号已存在" }
            val reviewed = old.copy(amountMinor=amountMinor, accountId=accountId, occurredAt=occurredAt,
                merchant=merchant?.trim(), note=note?.trim(), categoryId=categoryId, source=source, confidence=confidence,
                externalKey=externalKey ?: old.externalKey,
                currencyConversionJson=conversion,
                timeEvidenceJson=timeEvidenceJson ?: captureText?.let {
                    kapi.core.auto.TransactionTime.encode(kapi.core.auto.TransactionTime.resolve(it,capturedAt ?: occurredAt,direction))
                } ?: old.timeEvidenceJson)
            val clock = LamportClock(maxOf(state().lamportCounter,old.lamport))
            var row = old.toSyncedRow()
            // Restamp reviewed content above the tombstone, preserving tags, links and attachments.
            for ((field,value) in reviewed.businessValues()) {
                row = LocalMerge.applyLocalEdit(row,field,value,clock,deviceId,"")
            }
            val stored = row.toEntity(reviewed)
            check(!stored.deleted) { "恢复账单失败" }
            db.txnDao().update(stored); saveLamport(clock.current)
            return@withTransaction stored
        }
        if(!externalKey.isNullOrBlank()) require(db.txnDao().byExternalKey(ledgerId,externalKey,direction)==null) { "相同交易号已存在，请检查原账单或回收站" }
        kapi.core.llm.CurrencyConversion.decode(conversion)?.let {fx->
            if(!merchant.isNullOrBlank()) {
                val possible=db.txnDao().foreignIdentityCandidates(ledgerId,merchant,occurredAt,direction)
                for(old in possible) {
                    val prior=kapi.core.llm.CurrencyConversion.decode(old.currencyConversionJson) ?: continue
                    if(canEdit(old) && prior.currency==fx.currency && prior.originalAmount.toBigDecimal().compareTo(fx.originalAmount.toBigDecimal())==0 &&
                        (externalKey==null || old.externalKey==null || externalKey==old.externalKey))
                        throw IllegalArgumentException("相同原币交易已记录，请核对已有账单")
                }
            }
        }
        require(db.txnDao().byId(id) == null) { "账单 ID 已存在" }

        val base = TxnEntity(
            id = id,
            ledgerId = ledgerId,
            amountMinor = amountMinor,
            direction = direction,
            accountId = accountId,
            toAccountId = toAccountId,
            refundOfId = refundOfId,
            externalKey = externalKey,
            categoryId = categoryId,
            occurredAt = occurredAt,
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            merchant = merchant?.trim()?.takeIf { it.isNotEmpty() },
            source = source,
            confidence = confidence,
            excludeFromBudget = excludeFromBudget,
            currencyConversionJson=conversion,
            timeEvidenceJson = timeEvidenceJson ?: captureText?.let { kapi.core.auto.TransactionTime.encode(kapi.core.auto.TransactionTime.resolve(it,capturedAt ?: occurredAt,direction)) },
        )

        var row = base.toSyncedRow()
        val clock = LamportClock(state().lamportCounter)
        val changeId = "$deviceId:txn/${base.id}:0"
        // 每个业务字段单独打戳。少一个戳，那个字段在服务端就永远是旧值。
        for ((field, value) in base.businessValues()) {
            row = LocalMerge.applyLocalEdit(row, field, value, clock, deviceId, changeId)
        }

        val stored = row.toEntity(base)
        db.txnDao().upsertAll(listOf(stored))
        if(kapi.core.sync.SyncNamespace.isFamilyId(ledgerId) && familyIdentity!=null) {
            val identity=requireNotNull(familyIdentity.invoke(ledgerId)) {"家庭连接不可用，请先连接家庭账本"}
            db.saveFamilyAuthor(stored.id,FamilyAuthor(identity.id,identity.name,ledgerId))
        }
        saveLamport(clock.current)
        if (tags.isNotEmpty()) {
            setTags(stored.id, tags, deviceId)
            requireNotNull(db.txnDao().byId(stored.id))
        } else stored
    }

    /** Only enrich a matched automatic receipt whose original clock was a reading fallback. */
    suspend fun enrichCapturedTime(id:String,text:String,capturedAt:Long,device:String):Boolean = db.withTransaction {
        val existing=db.txnDao().byId(id) ?: return@withTransaction false
        if(!canEdit(existing))return@withTransaction false
        val previous=kapi.core.auto.TransactionTime.decode(existing.timeEvidenceJson) ?: return@withTransaction false
        val next=kapi.core.auto.TransactionTime.resolve(text,capturedAt,existing.direction)
        if(existing.deleted || existing.source!=SOURCE_LOCAL_FALLBACK || previous.source!="READ_TIME" ||
            previous.selectedAt/1000!=existing.occurredAt/1000 || next.requiresReview || next.source !in setOf("PAYMENT","REFUND")) return@withTransaction false
        val clock=LamportClock(state().lamportCounter)
        var row=LocalMerge.applyLocalEdit(existing.toSyncedRow(),"occurred_at",next.selectedAt.toString(),clock,device,"")
        row=LocalMerge.applyLocalEdit(row,"time_evidence_json",kapi.core.auto.TransactionTime.encode(next).asJsonString(),clock,device,"")
        db.txnDao().update(row.toEntity(existing));saveLamport(clock.current);true
    }

    /** 改一个字段。返回 false 表示这一行已经不在了。 */
    suspend fun editField(
        entityId: String,
        field: String,
        value: String,
        deviceId: String,
        markManualCategory: Boolean = true,
    ): Boolean = db.withTransaction {
        val existing = db.txnDao().byId(entityId) ?: return@withTransaction false
        requireEditable(existing)
        if(field=="ledger_id" && value.asPlainString()!=existing.ledgerId) require(
            !kapi.core.sync.SyncNamespace.isFamilyId(existing.ledgerId) && !kapi.core.sync.SyncNamespace.isFamilyId(value.asPlainString())
        ) {"个人与家庭账本使用独立账户，不能直接移动这笔账单"}
        val clock = LamportClock(state().lamportCounter)
        var row = LocalMerge.applyLocalEdit(
            existing.toSyncedRow(), field, value, clock, deviceId,
            "$deviceId:txn/$entityId:0",
        )
        // 这条入口只由用户编辑调用。亲手改分类后，才允许它成为分类学习样本。
        val userSource = if (kapi.core.io.BankScreenMatch.isSource(existing.source))
            kapi.core.io.BankScreenMatch.MANUAL else SOURCE_MANUAL
        if (field == "category_id" && markManualCategory) row = LocalMerge.applyLocalEdit(row,"source",userSource.asJsonString(),clock,deviceId,"")
        val edited = row.toEntity(existing)
        db.txnDao().update(
            if (field == "category_id" && markManualCategory) edited.copy(source = userSource) else edited,
        )
        saveLamport(clock.current)
        true
    }

    /** Correct an existing record atomically; retain its ID, receipt identity and links. */
    suspend fun correctTransaction(id:String,amount:Long,direction:String,account:String,category:String?,at:Long,
        merchant:String,note:String,device:String,currencyConversionJson:String?=null):Boolean = db.withTransaction {
        currencyConversionJson?.let {requireNotNull(kapi.core.llm.CurrencyConversion.decode(it)) {"外币信息无效"}.validate(amount)}
        val old=db.txnDao().byId(id)?.takeUnless {it.deleted} ?: error("账单已删除或不存在")
        requireEditable(old)
        require(amount in 1..99_999_999_999L) {"金额必须大于 0，且不超过 999999999.99 元"}
        require(direction in setOf("EXPENSE","INCOME")) {"请选择收入或支出"}
        require(at in 946684800000L..4133980799000L) {"交易时间不在支持范围内"}
        val acct=requireNotNull(db.accountDao().byId(account)) {"请选择有效账户"}
        require(account==old.accountId || (!acct.deleted && !acct.hidden && acct.currency=="CNY" && acct.availableIn(old.ledgerId))) {"账户不可用于这个账本"}
        val cat=category?.let {requireNotNull(db.categoryDao().byId(it)) {"分类不存在"}}
        require(cat==null || (!cat.deleted && cat.kind==direction && cat.ledgerId==old.ledgerId)) {"分类与收支类型不符"}
        val refunds=db.txnDao().allNotDeleted().filter {it.refundOfId==id}
        require(refunds.isEmpty() || (direction=="EXPENSE" && amount>=refunds.sumOf {it.amountMinor})) {"金额不能小于已到账退款，且应保持支出类型"}
        old.refundOfId?.let {originalId ->
            val original=requireNotNull(db.txnDao().byId(originalId)) {"原消费不存在"}
            val other=db.txnDao().allNotDeleted().filter {it.refundOfId==originalId && it.id!=id}.sumOf {it.amountMinor}
            require(direction=="INCOME" && amount<=original.amountMinor-other) {"退款不能超过原消费的剩余可退金额"}
        }
        require(old.toAccountId==null || (direction==old.direction && account!=old.toAccountId)) {"转账必须保留原类型，转出与转入账户不能相同"}
        val changes=linkedMapOf("amount_minor" to amount.toString(),"direction" to direction.asJsonString(),
            "account_id" to account.asJsonString(),"merchant" to (merchant.trim().takeIf {it.isNotEmpty()}?.asJsonString() ?: "null"),
            "note" to (note.trim().takeIf {it.isNotEmpty()}?.asJsonString() ?: "null"),"occurred_at" to at.toString(),
            "category_id" to (category?.asJsonString() ?: "null"),
            "currency_conversion_json" to (currencyConversionJson?.asJsonString() ?: "null"))
        val before=old.toSyncedRow().values
        changes.filter { (field,value)->(before[field] ?: "null")!=value }.forEach { (field,value)->check(editField(id,field,value,device)) }
        if(at!=old.occurredAt) editField(id,"time_evidence_json",kapi.core.auto.TransactionTime.encode(
            kapi.core.auto.TransactionTime.Evidence(at,"USER",capturedAt=System.currentTimeMillis())).asJsonString(),device)
        true
    }

    /**
     * 软删除。
     *
     * 删除也是一个 pending 字段：界面上立刻消失，但**在推送成功之前服务端仍然认为
     * 这行活着**。真删本地行的话，推送失败时就永远没有机会把删除告诉服务端，
     * 回家一同步这行又冒出来。
     */
    /** Stale previews and linked transactions must be reviewed separately. */
    suspend fun reviewBill(target:TxnEntity, peer:TxnEntity?, restore:Boolean, device:String) = db.withTransaction {
        val dao=db.txnDao()
        require(dao.byId(target.id)==target) { "账单已更新，请重新核对" }
        requireEditable(target)
        if (peer==null) {
            require(target.toSyncedRow().needsDeleteReview()) { "删除状态已变化" }
        } else {
            require(!restore && dao.byId(peer.id)==peer && !peer.deleted && !target.deleted &&
                peer.id!=target.id && target.ledgerId==peer.ledgerId) { "对照记录已变化，请重新核对" }
            requireEditable(peer)
        }
        if (!restore) {
            require(target.toAccountId==null && target.refundOfId==null && target.attachmentCount==0 &&
                dao.allNotDeleted().none {it.refundOfId==target.id}) { "含划转、附件或关联退款，请单独核对" }
        }
        val row=target.toSyncedRow()
        val latest=maxOf(state().lamportCounter,row.lamport,row.delFv.lamport,
            row.pending.values.maxOfOrNull {it.stamp.lamport} ?: 0L,row.serverFv.values.maxOfOrNull {it.lamport} ?: 0L)
        require(latest < Long.MAX_VALUE)
        val clock=LamportClock(latest)
        val resolved=LocalMerge.applyLocalEdit(row,if(restore) "amount_minor" else DELETED_FIELD,
            if(restore) target.amountMinor.toString() else "true",clock,device.ifBlank {"local-device"},"")
        dao.update(resolved.toEntity(target))
        saveLamport(clock.current)
    }

    suspend fun softDelete(entityId: String, deviceId: String): Boolean = db.withTransaction {
        val existing = db.txnDao().byId(entityId) ?: return@withTransaction false
        requireEditable(existing)
        val clock = LamportClock(maxOf(state().lamportCounter,existing.lamport))
        val row = LocalMerge.applyLocalEdit(
            existing.toSyncedRow(), DELETED_FIELD, "true", clock, deviceId,
            "$deviceId:txn/$entityId:0",
        )
        db.txnDao().update(row.toEntity(existing))
        saveLamport(clock.current)
        true
    }

    /** Explicit import restoration keeps the original identity, edits, attachments and refund links. */
    suspend fun restoreTransaction(id: String, ledger: String, device: String): Boolean = db.withTransaction {
        val existing = db.txnDao().byId(id) ?: return@withTransaction false
        requireEditable(existing)
        require(existing.ledgerId == ledger) { "不能恢复其他账本的账单" }
        if (!existing.deleted) return@withTransaction false
        val clock = LamportClock(maxOf(state().lamportCounter, existing.lamport))
        // Restamp unchanged content above the tombstone, using the established merge semantics.
        val row = LocalMerge.applyLocalEdit(existing.toSyncedRow(), "amount_minor",
            existing.amountMinor.toString(), clock, device, "")
        db.txnDao().update(row.toEntity(existing))
        saveLamport(clock.current)
        true
    }

    suspend fun batchCategory(ids: Set<String>, categoryId: String, device: String) = db.withTransaction {
        require(ids.isNotEmpty()) { "请先选择账单" }
        val category=requireNotNull(db.categoryDao().byId(categoryId)) { "分类已不存在" }
        require(!category.deleted) { "分类已归档" }
        val rows=ids.map { requireNotNull(db.txnDao().byId(it)) { "账单已不存在" } }
        require(rows.all { !it.deleted && it.direction==category.kind && it.toAccountId==null && it.refundOfId==null }) { "请选择同一收支方向的有效账单" }
        rows.forEach { editField(it.id,"category_id",categoryId.asJsonString(),device) }
    }

    suspend fun saveAccount(target: AccountEntity, deviceId: String, forceFields: Set<String> = emptySet()) = db.withTransaction {
        val scopes=Json.decodeFromString<List<String>>(target.ledgerScopeJson)
        require(scopes.all {kapi.ledger.data.sameBookSpace(it,target.ledgerId)}) {"账户不能同时属于个人与家庭空间"}
        val before = db.accountDao().byId(target.id)
        require(before==null || kapi.ledger.data.sameBookSpace(before.ledgerId,target.ledgerId)) {"不能通过编辑账户改变个人或家庭归属"}
        val base = before?.toSyncedRow() ?: target.copy(pendingJson="{}", serverFvJson="{}", hasPending=false, lamport=0, deleted=false).toSyncedRow()
        val row = editReference(base, before?.businessValues(), target.businessValues(), target.deleted, deviceId, forceFields)
        db.accountDao().upsertAll(listOf(row.toAccount(target)))
    }

    suspend fun saveCategory(target: CategoryEntity, deviceId: String) = db.withTransaction {
        val before = db.categoryDao().byId(target.id)
        val base = before?.toSyncedRow() ?: target.copy(pendingJson="{}", serverFvJson="{}", hasPending=false, lamport=0, deleted=false).toSyncedRow()
        val row = editReference(base, before?.businessValues(), target.businessValues(), target.deleted, deviceId)
        db.categoryDao().upsertAll(listOf(row.toCategory(target)))
    }

    private suspend fun editReference(base: kapi.core.sync.SyncedRow, oldValues: Map<String,String>?, values: Map<String,String>, deleted: Boolean, device: String, forceFields: Set<String> = emptySet()): kapi.core.sync.SyncedRow {
        val clock = LamportClock(state().lamportCounter)
        var row = base
        for ((field,value) in values) {
            if (field in forceFields || oldValues?.get(field) != value || (!deleted && base.deleted))
                row = LocalMerge.applyLocalEdit(row, field, value, clock, device.ifBlank { "local-device" }, "")
        }
        if (deleted && row.delFv <= (row.serverFv.values.maxOrNull() ?: kapi.core.sync.FieldVersion())) {
            // Older versions wrote deleted/name directly. Stamp the repaired content and tombstone together.
            for ((field,value) in values) row = LocalMerge.applyLocalEdit(row, field, value, clock, device.ifBlank { "local-device" }, "")
            row = LocalMerge.applyLocalEdit(row, DELETED_FIELD, "true", clock, device.ifBlank { "local-device" }, "")
        }
        saveLamport(clock.current)
        return row
    }

    suspend fun setTags(txnId: String, tags: List<String>, device: String) = db.withTransaction {
        if (db.txnDao().byId(txnId)?.deleted != false) return@withTransaction
        val cleaned = tags.map { it.trim().replace(",", "").replace("，", "") }.filter { it.isNotEmpty() }.distinct().sorted()
        if (editField(txnId, "tags_json", Json.encodeToString(cleaned).asJsonString(), device))
            db.txnTagDao().setTags(txnId, cleaned)
    }

    suspend fun registerRefund(originalId: String, amountMinor: Long, occurredAt: Long, accountId: String, device: String): TxnEntity = db.withTransaction {
        val original = requireNotNull(db.txnDao().byId(originalId)) { "原账单不存在" }
        require(!original.deleted && original.direction == "EXPENSE" && original.toAccountId == null) { "只能关联有效消费账单" }
        val refunded = db.txnDao().allNotDeleted().filter { it.refundOfId == originalId && it.direction == "INCOME" && it.toAccountId == null }.sumOf { it.amountMinor }
        require(amountMinor > 0 && amountMinor <= original.amountMinor - refunded) { "退款金额超过原账单剩余额度" }
        require(db.accountDao().byId(accountId)?.deleted == false) { "退款账户不可用" }
        createTransaction(amountMinor, "INCOME", accountId, occurredAt, original.ledgerId, device,
            note="退款 · " + (original.note ?: original.merchant ?: "消费"), merchant=original.merchant,
            categoryId=original.categoryId, refundOfId=originalId)
    }

    /** An automatically captured refund already exists: associate it without adding another row. */
    suspend fun linkRefund(refundId: String, originalId: String, device: String) = db.withTransaction {
        val refund = requireNotNull(db.txnDao().byId(refundId)) { "退款账单不存在" }
        val original = requireNotNull(db.txnDao().byId(originalId)) { "原账单不存在" }
        require(!refund.deleted && refund.direction == "INCOME" && refund.toAccountId == null && refund.amountMinor > 0) { "请选择有效收入账单" }
        require(!original.deleted && original.direction == "EXPENSE" && original.toAccountId == null && original.ledgerId == refund.ledgerId) { "请选择同账本的消费账单" }
        val refunded = db.txnDao().allNotDeleted().filter { it.id != refundId && it.refundOfId == originalId && it.direction == "INCOME" && it.toAccountId == null }.sumOf { it.amountMinor }
        require(refund.amountMinor <= original.amountMinor - refunded) { "退款金额超过原账单剩余额度" }
        editField(refundId, "refund_of_id", originalId.asJsonString(), device)
        editField(refundId, "category_id", original.categoryId?.asJsonString() ?: "null", device)
    }

    private suspend fun state(): SyncStateEntity = db.syncStateDao().get() ?: SyncStateEntity()

    private suspend fun saveLamport(lamport: Long) {
        val s = state()
        db.syncStateDao().put(s.copy(lamportCounter = maxOf(s.lamportCounter, lamport)))
    }

    companion object {
        const val SOURCE_MANUAL = "MANUAL"
        const val SOURCE_LLM = "LLM"
        const val SOURCE_LOCAL_FALLBACK = "LOCAL_FALLBACK"
    }
}
