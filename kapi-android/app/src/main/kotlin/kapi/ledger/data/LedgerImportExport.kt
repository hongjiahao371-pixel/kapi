package kapi.ledger.data

import androidx.room.withTransaction
import kotlinx.serialization.encodeToString
import kapi.core.io.SmartBillParser
import kapi.core.auto.CategoryIntelligence
import kapi.core.auto.ImportCategoryHints
import kapi.core.io.ImportReview
import kapi.core.auto.PaymentId
import kapi.core.auto.SubWallet
import kapi.core.sync.SyncNamespace
import kapi.ledger.auto.AutoCategory
import kapi.core.io.BankBillParser
import kapi.core.io.BankScreenMatch
import kapi.ledger.auto.BankCrossSource
import kapi.core.io.LedgerCsv
import kapi.core.io.LedgerJson
import kapi.core.io.TransferRow
import kapi.core.io.ImportDuplicateMatcher
import kapi.ledger.sync.LocalEditWriter
import java.time.ZoneId
import kapi.ledger.diagnostics.DiagnosticLog

/**
 * 账目进出：把 Room 里的行变成导出文件，把导出文件变回 Room 里的行。
 *
 * ## 写路径只有一条
 *
 * 导入**不走 `txnDao().upsertAll()`**，一律走
 * [LocalEditWriter.createTransaction]。理由是硬的：pending 的字段版本戳只有
 * 一处正确实现，手拼的少了任何一个戳，那个字段在 NAS 上就永远停在旧值——
 * 用户的表现是"导入了，App 里看得见，同步到 NAS 就变了或没了"。
 * 这条路径上已经因为编码对不上让**所有金额**静默变 0 过一次，不再来第二次。
 *
 * ## 去重不是可选项
 *
 * 用户把同一份文件导两次的概率很高（导错了想重来、换手机后又导了一遍）。
 * 不去重的后果是**账目翻倍**——在记账 App 里这是最严重的一类错，而且用户
 * 当下看不出来，等发现时汇总已经错了一倍。
 */
class LedgerImportExport(
    private val db: KapiDatabase,
    private val editor: LocalEditWriter,
    private val knownPayment: (String) -> String? = { null },
    private val categoryPreferences:ImportCategoryPreferences?=null,
    private val selectedLedger: () -> String = { LedgerRepository.DEFAULT_LEDGER_ID },
) {

    var canSaveTemplate:()->Boolean={false}
    sealed interface ExportResult {
        data class Ok(val fileName: String, val rowCount: Int, val text: String) : ExportResult
        data object Empty : ExportResult
    }

    sealed interface ImportResult {
        /**
         * [skipped] 是去重跳过的条数，**必须**回显给用户。
         * 用户导了两遍之后，界面上只说"导入完成"会让他以为去重没生效、
         * 进而反复导入。
         */
        data class Ok(
            val added: Int,
            val skipped: Int,
            /** 账单导入才有：充值/提现/还款这类中性交易条数。 */
            val skippedNeutral: Int = 0,
            /** 账单导入才有：交易关闭/支付失败这类钱没动过的条数。 */
            val skippedBadStatus: Int = 0,
            /** 账单导入才有：行格式不对、没能解析出来的条数。 */
            val skippedBroken: Int = 0,
            /** 「微信」/「支付宝」，非账单导入时为 null。 */
            val from: String? = null,
            /** 用户未选的疑似重复，以及确认时新出现的疑似重复条数。 */
            val skippedExisting: Int = 0,
            val restored: Int = 0,
            val batchId: String? = null,
        ) : ImportResult

        data class Failed(val why: String) : ImportResult
    }

    // ---- 导出 ----

    suspend fun exportCsv(zone: ZoneId = ZoneId.systemDefault()): ExportResult {
        val rows = transferRows()
        if (rows.isEmpty()) return ExportResult.Empty
        val name = fileName("guizhang-", "csv")
        return ExportResult.Ok(name, rows.size, LedgerCsv.toCsv(rows, zone))
    }

    suspend fun exportJson(): ExportResult {
        val rows = transferRows()
        if (rows.isEmpty()) return ExportResult.Empty
        val name = fileName("guizhang-", "json")
        return ExportResult.Ok(name, rows.size, LedgerJson.toJson(rows, System.currentTimeMillis()))
    }

    /** `kapi-20260930-1458.csv`。带时分是为了同一天导出两次不互相覆盖。 */
    private fun fileName(prefix: String, ext: String): String {
        val f = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
        return prefix + java.time.LocalDateTime.now().format(f) + "." + ext
    }

    /**
     * 把 Room 行翻成导出行，**顺带把 id 换成显示名**。
     *
     * 见 `LedgerTransfer` 的文件头：导出的是给人看的名字，不是跨设备无意义的 id。
     * 一次性把分类/账户表读成 Map，避免每行查一次库。
     */
    private suspend fun transferRows(): List<TransferRow> {
        val txns = db.txnDao().allNotDeleted()
        if (txns.isEmpty()) return emptyList()
        val cats = db.categoryDao().allForPush().associate { it.id to it.name }
        val accts = db.accountDao().allForPush().associate { it.id to it.name }
        return txns.map { toTransferRow(it, cats, accts) }
    }

    /**
     * Room 行 → 导出行，把 id 换成显示名。
     *
     * [cats] / [accts] 必须是 **id → name**。
     *
     * 方向写反过一次，后果是**去重彻底失效**：已有行取名字时全部拿到 null，
     * 而导入行带的是真名字，两边指纹永远对不上，于是每导一次账目就翻一倍。
     * 而且这个 bug 不会报错——导入"成功"了，金额也全对，只是默默多了一倍。
     * 这类"方向错了但两边都是合法 Map"的情况，编译器一句忙都帮不上。
     */
    private fun toTransferRow(
        t: TxnEntity,
        cats: Map<String, String>,
        accts: Map<String, String>,
    ) = TransferRow(
        occurredAt = t.occurredAt,
        direction = t.direction,
        amountMinor = t.amountMinor,
        merchant = t.merchant,
        note = t.note,
        category = t.categoryId?.let { cats[it] },
        account = t.accountId?.let { accts[it] },
        toAccount = t.toAccountId?.let { accts[it] },
        source = t.source,
        externalKey = t.externalKey ?: if (BankScreenMatch.isSource(t.source)) null else PaymentId.importIdentity(t.note.orEmpty()),
        timeEvidence = kapi.core.auto.TransactionTime.decode(t.timeEvidenceJson),
        excludeFromBudget = t.excludeFromBudget,
        currencyConversionJson=t.currencyConversionJson,
    )

    // All imports share a read-only preview and an atomic confirmed write.
    enum class Match { NEW, SUSPECTED, DUPLICATE, DELETED }
    data class ExistingMatch(val row: TransferRow, val deleted: Boolean, val reason: String, val count: Int = 1, val id: String = "")
    data class Candidate(val row: TransferRow, val accountId: String?, val categoryId: String?, val toAccountId: String?, val match: Match, val existing: ExistingMatch? = null, val categoryName:String? = null,val classification:kapi.core.auto.CategoryIntelligence.Decision?=null)
    data class Preview(val parsed: SmartBillParser.Preview?, val candidates: List<Candidate>, val accounts: List<AccountEntity>, val ledgerId: String, val approvedAiCategories:Map<Int,String> = emptyMap(), val fileName:String? = null,
        val manualCategories:Map<Int,String> = emptyMap(),val repairedRows:Set<Int> = emptySet()) {
        val missingCategoryCount get() = candidates.filter { it.row.category!=null && it.categoryId==null }.map { it.row.direction to it.row.category }.distinct().size
        val unresolvedCategories get() = candidates.count { it.categoryId==null && (it.row.category!=null || it.classification?.needsReview==true) }
    }
    /** Read-only reference catalog; source rows stay unchanged throughout AI review. */
    suspend fun importCategories()=db.categoryDao().allForPush().filter {!it.deleted && it.ledgerId==selectedLedger()}
    suspend fun aiCategoryOptions():List<kapi.core.io.AiImportAnalysis.Option> {
        val cats=db.categoryDao().allForPush().filter {!it.deleted && it.ledgerId==selectedLedger()};val parents=cats.associateBy {it.id}
        return cats.map {c -> kapi.core.io.AiImportAnalysis.Option(c.id,listOfNotNull(c.parentId?.let {parents[it]?.name},c.name).joinToString("/"),c.kind)}
    }
    suspend fun applyCategories(preview:Preview,choices:Map<Int,String>):Preview = db.withTransaction {
        require(preview.ledgerId==selectedLedger()) {"账本已切换，请重新预览"}
        require(choices.keys.all {it in preview.candidates.indices}) {"分类选择已失效"}
        val cats=db.categoryDao().allForPush().filter {!it.deleted && it.ledgerId==preview.ledgerId}.associateBy {it.id}
        val candidates=preview.candidates.mapIndexed {i,c -> choices[i]?.let {id ->
            require(c.match in setOf(Match.NEW,Match.SUSPECTED) && c.row.toAccount==null) {"仅可调整新账单和疑似重复账单的分类"}
            val cat=requireNotNull(cats[id]) {"分类已删除或不属于当前账本"}
            require(cat.kind==c.row.direction) {"分类与收支方向不符"}
            c.copy(categoryId=id,categoryName=cat.name,classification=kapi.core.auto.CategoryIntelligence.Decision(id,"USER_CHOICE","你的本次选择",listOf(kapi.core.auto.CategoryIntelligence.Candidate(id,"你的本次选择"))))
        } ?: c }
        preview.copy(candidates=candidates,manualCategories=preview.manualCategories+choices,approvedAiCategories=preview.approvedAiCategories-choices.keys)
    }
    suspend fun approveAiCategories(preview:Preview, choices:Map<Int,String>):Preview = db.withTransaction {
        require(preview.ledgerId==selectedLedger()) {"账本已切换，请重新预览"}
        require(choices.keys.all {it in preview.candidates.indices}) {"AI 选择已失效，请重新预览"}
        val cats=db.categoryDao().allForPush().filter {!it.deleted && it.ledgerId==preview.ledgerId}.associateBy {it.id}
        val candidates=preview.candidates.mapIndexed {index,c -> choices[index]?.let {id ->
            require(c.match in setOf(Match.NEW,Match.SUSPECTED) && c.row.toAccount==null) {"该账单不能采用 AI 分类"}
            val cat=requireNotNull(cats[id]) {"AI 建议的分类已删除，请重新核对"}
            require(cat.kind==c.row.direction) {"AI 分类与收支方向不符"}
            c.copy(categoryId=id,categoryName=cat.name,classification=kapi.core.auto.CategoryIntelligence.Decision(id,"CLOUD","你采用的 AI 分类建议",listOf(kapi.core.auto.CategoryIntelligence.Candidate(id,"AI 建议"))))
        } ?: c }
        preview.copy(candidates=candidates,approvedAiCategories=preview.approvedAiCategories+choices)
    }
    /** Both file-picker entries use content detection, never a filename/MIME or entry-point guess. */
    suspend fun previewFile(bytes:ByteArray):Preview {
        require(bytes.size<=kapi.core.io.BillFileReader.MAX_BYTES) {"文件超过 20 MB，请分批导入"}
        val binary=bytes.take(4)==listOf(0xD0,0xCF,0x11,0xE0).map(Int::toByte) ||
            bytes.take(2)==listOf(80.toByte(),75.toByte()) || kapi.core.io.BankPdfTable.isPdf(bytes)
        val json=if(binary) null else kapi.core.io.BillFileReader.decode(bytes).trimStart().takeIf{it.startsWith("{") || it.startsWith("[")}
        return if(json!=null)previewJson(json) else previewBill(bytes)
    }
    suspend fun previewBill(bytes: ByteArray): Preview {
        var table=try {if(kapi.core.io.BankPdfTable.isPdf(bytes)) AndroidBankPdfReader.inspect(bytes) else kapi.core.io.BillFileReader.inspect(bytes)} catch(e:Exception) {
            DiagnosticLog.w("BillImport","读取失败 type=${e.javaClass.simpleName} bytes=${bytes.size}");throw e
        }
        categoryPreferences?.format(selectedLedger(),table)?.let {table=table.copy(mapping=it)}
        val parsed=if(SmartBillParser.Field.TIME in table.mapping && (SmartBillParser.Field.AMOUNT in table.mapping || SmartBillParser.Field.INCOME in table.mapping || SmartBillParser.Field.EXPENSE in table.mapping)) SmartBillParser.preview(table)
            else SmartBillParser.Preview(table,emptyList(),listOf(SmartBillParser.Issue(0,"请先调整字段匹配，指定时间、金额和收支列")),0,0,0)
        return preview(parsed)
    }
    suspend fun preview(parsed: SmartBillParser.Preview): Preview {
        SmartBillParser.diagnosticLines(parsed).forEach {DiagnosticLog.i("BillImport",it)}
        return prepare(parsed.rows, parsed)
    }
    suspend fun previewJson(text:String):Preview {
        val p=LedgerJson.parse(text)
        require(p is LedgerJson.Parsed.Ok) { (p as LedgerJson.Parsed.Bad).why }
        require(p.rows.all { it.amountMinor in 1..99_999_999_999L }) { "金额超出范围或为零" }
        return prepare(p.rows,null)
    }
    // The mapping key is source + direction + label, never a merchant. A choice for
    // one unclassified purchase must not become the default for every other shop.
    // Ignore legacy blanket mappings without erasing any saved user preferences.
    private fun mappingKey(row: TransferRow): String? {
        if (row.toAccount != null || row.category == null) return null
        if (SmartBillParser.allowsCategoryPreservation(row.source)) {
            if (ImportCategoryHints.placeholder(row.category)) return null
        } else if (!ImportCategoryHints.reusableLabel(row.category)) return null
        return ImportReview.categoryKey(row)
    }

    private suspend fun prepare(rows:List<TransferRow>, parsed:SmartBillParser.Preview?):Preview = db.withTransaction {
        val ledger=selectedLedger()
        val accounts=db.accountDao().allForPush().filter { !it.deleted && it.availableIn(ledger) }
        val categories=db.categoryDao().allForPush().filter { !it.deleted && it.ledgerId==ledger }
        val remembered=categoryPreferences?.load(ledger).orEmpty()
        val old=db.txnDao().allInLedgerIncludingDeleted(ledger)
        val cn=categories.associate { it.id to it.name }; val an=db.accountDao().allForPush().associate { it.id to it.name }
        val oldById=old.associateBy { it.id }
        val local=old.filterNot { it.deleted }
        val oldLocalRows=local.map { toTransferRow(it,cn,an) }
        val matcher=ImportDuplicateMatcher(oldLocalRows)
        val strong=buildMap<String,TxnEntity> {
            old.sortedBy { !it.deleted }.forEach { t ->
                t.externalKey?.let { put("$it:${t.direction}",t) }
                // Capture notes may contain both a commerce order and its wallet transaction ID.
                val alias=if(BankScreenMatch.isSource(t.source) || t.externalKey?.startsWith(BankScreenMatch.PREFIX) == true) null else PaymentId.importIdentity(t.note.orEmpty())
                if(alias!=null && (t.externalKey==null || t.externalKey==alias ||
                    LedgerDedupe.walletKey(t.externalKey)==null)) put("$alias:${t.direction}",t)
            }
        }
        val snapshot=AutoCategory.snapshot(db,ledger)
        fun category(r:TransferRow):String? {
            val path=r.category?.split('/') ?: return null
            val options=categories.filter { c -> c.kind==r.direction && c.name==path.last() &&
                (path.size==1 || categories.firstOrNull { it.id==c.parentId }?.name==path.first()) }
            return options.singleOrNull()?.id
        }
        fun account(name:String?):String? {
            if(name==null) return null
            accounts.filter { it.name==name }.singleOrNull()?.let { return it.id }
            // Only the platform's unambiguous wallet labels receive a suggestion. Bank card tails need confirmation.
            val standard=when {
                parsed?.table?.source==BankBillParser.SOURCE_WECHAT && name in listOf("零钱","微信支付","微信") -> "A4"
                parsed?.table?.source==BankBillParser.SOURCE_ALIPAY && name in listOf("余额","支付宝余额","支付宝") -> "A3"
                else -> null
            }
            return accounts.firstOrNull { it.id==standard }?.id
        }
        // Only native wallet statements describe funding routes. Backups, user-defined
        // accounts and the two legs of a transfer retain their original account mapping.
        val statementWallet=when(parsed?.table?.source) {
            BankBillParser.SOURCE_WECHAT -> "A4"
            BankBillParser.SOURCE_ALIPAY -> "A3"
            else -> null
        }
        val prefix=if(SyncNamespace.isFamilyId(ledger)) ledger.substringBeforeLast(':')+":" else ""
        val platformId=statementWallet?.let { wallet ->
            val name=if(wallet=="A4") "微信" else "支付宝"
            val available=accounts.filter { !it.hidden && it.currency=="CNY" }
            available.firstOrNull { it.id==prefix+wallet }?.id ?: available.singleOrNull { it.name==name }?.id
        }
        val legacyIds=when(statementWallet) {
            "A4" -> setOf(prefix+"A6",prefix+"A7")
            "A3" -> setOf(prefix+"A5",prefix+"A9")
            else -> emptySet()
        }
        val candidates=rows.map { r ->
            val walletPayment=statementWallet!=null && r.toAccount==null &&
                (r.direction=="EXPENSE" || r.direction=="INCOME") && SubWallet.platformAccount(r.account)==statementWallet
            val acct=if(walletPayment) platformId else account(r.account)
            val to=account(r.toAccount)
            val platform = !SmartBillParser.allowsCategoryPreservation(r.source)
            val placeholder = ImportCategoryHints.placeholder(r.category)
            val automatic = if (r.toAccount == null && (platform || placeholder))
                snapshot.decide(r.merchant, when (r.source) {
                    SmartBillParser.SOURCE_BANK_TABLE, kapi.core.io.BankPdfTable.SOURCE ->
                        kapi.core.auto.BankReceipt.categoryEvidence(r.note?.substringBefore('\n'),r.direction)
                    else -> kapi.core.auto.CategoryRules.importText(r.note)
                }, r.direction, acct) else null
            val mapped = mappingKey(r)?.let(remembered::get)?.takeIf { id ->
                categories.any { it.id == id && it.kind == r.direction }
            }
            // A concrete mapping is an explicit user choice, but must not mask a
            // more specific active rule or bypass a conflict on the commit recheck.
            val decision = when {
                automatic?.needsReview == true -> automatic.copy(categoryId = null)
                automatic?.source == "USER_RULE" || mapped == null -> automatic
                else -> CategoryIntelligence.Decision(mapped, "IMPORT_MAPPING", "你保存的导入分类映射",
                    listOf(CategoryIntelligence.Candidate(mapped, "你的映射")))
            }
            val hint=if(platform) ImportCategoryHints.path(r.category,r.direction=="INCOME") else null
            val hinted=hint?.let { path ->
                val majors=categories.filter {it.kind==r.direction && it.parentId==null}
                val major=majors.singleOrNull {it.name==path.major} ?: majors.singleOrNull {it.name in ImportCategoryHints.aliases(path.major)}
                val minors=categories.filter {it.kind==r.direction && it.parentId==major?.id && it.parentId!=null}
                val minor=minors.singleOrNull {it.name==path.minor} ?: minors.singleOrNull {it.name in ImportCategoryHints.aliases(path.minor.orEmpty())}
                minor?.id ?: major?.id
            }
            val cat = if (decision?.needsReview == true) null else decision?.categoryId ?: category(r) ?: hinted
            val resolved=r.copy(category=cn[cat],account=an[acct],toAccount=an[to])
            val id=r.externalKey
            val identity=LedgerDedupe.identity(id,r.note)
            val exact=id?.let { strong["$it:${r.direction}"] ?: knownPayment(LedgerDedupe.cacheKey(ledger,it))?.let(oldById::get)?.takeIf { t ->
                t.direction==r.direction && LedgerDedupe.compatibleIdentity(identity,LedgerDedupe.identity(t.externalKey,t.note))
            } }
            val weak=if(exact==null) matcher.suspected(resolved, bankEvidence = r).filter { hit ->
                val row=local[hit.index]
                // A bank reference and a wallet order are independent identifiers.
                // A corroborated bank match only offers review; it never auto-merges.
                if (BankScreenMatch.screen(oldLocalRows[hit.index]) || BankScreenMatch.screen(resolved)) {
                    return@filter hit.reason == ImportDuplicateMatcher.Reason.BANK_PAYMENT_TIME && editor.canEdit(row)
                }
                // A pre-consolidation wallet row may suggest review, never a strong match.
                (LedgerDedupe.compatibleAccount(acct,row.accountId) ||
                    (walletPayment && row.toAccountId==null && row.accountId in legacyIds)) &&
                    LedgerDedupe.compatibleIdentity(identity,LedgerDedupe.identity(row.externalKey,row.note))
            } else emptyList()
            val existing=if(exact!=null) ExistingMatch(toTransferRow(exact,cn,an),exact.deleted,if(r.source==kapi.core.io.BankPdfTable.SOURCE) "银行明细标识相同" else "交易号相同",id=exact.id)
                else weak.firstOrNull()?.let { hit -> ExistingMatch(oldLocalRows[hit.index],local[hit.index].deleted,hit.reason.label,weak.size) }
            Candidate(r,acct,cat,to,if(exact?.deleted==true && exact.ledgerId==ledger) Match.DELETED else if(exact!=null) Match.DUPLICATE else if(weak.isNotEmpty()) Match.SUSPECTED else Match.NEW,existing,cn[cat],decision)
        }
        Preview(parsed,candidates,accounts,ledger)
    }
    private suspend fun importedCategory(path:String,kind:String,ledger:String,device:String):String {
        val parts=path.split('/').map {it.trim()}
        require(parts.size in 1..2 && parts.all {it.isNotBlank() && it.length<=60}) { "原分类名称无效，请调整分类列" }
        var parent:String?=null
        for(name in parts) {
            val categories=db.categoryDao().allForPush().filter { !it.deleted && it.ledgerId==ledger && it.kind==kind }
            val matches=categories.filter {it.name==name && it.parentId==parent}
            require(matches.size<=1) { "分类“$name”重名，请先在分类管理中核对" }
            val id=matches.singleOrNull()?.id ?: java.util.UUID.randomUUID().toString().also { id ->
                editor.saveCategory(CategoryEntity(id,ledger,parentId=parent,name=name,kind=kind,
                    sortOrder=(categories.filter {it.parentId==parent}.maxOfOrNull {it.sortOrder} ?: 0)+1),device)
            }
            parent=id
        }
        return requireNotNull(parent)
    }
    val history = ImportHistory(db, editor)
    fun observeImportBatches() = db.importBatchDao().observe(selectedLedger())
    fun currentLedgerId() = selectedLedger()

    suspend fun commit(preview:Preview, selected:Set<Int>, fallbackAccountId:String?, deviceId:String, allowUnmatchedCategories:Boolean=false, preserveSourceCategories:Boolean=false,rememberCategoryMappings:Boolean=true):ImportResult = try {
        val learned=mutableMapOf<String,MutableSet<String>>()
        val result=db.withTransaction {
            require(preview.ledgerId==selectedLedger()) { "账本已切换，请重新预览" }
            require(!preserveSourceCategories || preview.parsed?.table?.source?.let(SmartBillParser::allowsCategoryPreservation)==true) { "该文件不支持保留原分类" }
            require(selected.all { it in preview.candidates.indices }) { "导入选择无效" }
            require(selected.isNotEmpty()) { "请先选择要导入的账单" }
            // Recheck against the database inside the write transaction: preview can be open during sync.
            val fresh=prepare(preview.candidates.map { it.row },preview.parsed)
            var added=0;var restored=0;var skipped=preview.candidates.indices.count { it !in selected && preview.candidates[it].match==Match.DUPLICATE }
            var skippedExisting=preview.candidates.indices.count { it !in selected && preview.candidates[it].match==Match.SUSPECTED }
            val ids=HashSet<String>()
            val restoredIds=HashSet<String>()
            val importedCategories=HashMap<Pair<String,String>,String>()
            val batchEntries=mutableListOf<ImportBatchEntry>()
            var incomeMinor=0L;var expenseMinor=0L
            val writtenIndices=HashSet<Int>()
            suspend fun record(t:TxnEntity,action:String) {
                batchEntries.add(ImportBatchEntry(t.id,action,history.proof(t)))
                if(t.toAccountId==null) { if(t.direction=="INCOME") incomeMinor=Math.addExact(incomeMinor,t.amountMinor) else expenseMinor=Math.addExact(expenseMinor,t.amountMinor) }
            }
            selected.sorted().forEach { i ->
                val c=fresh.candidates[i]; val r=c.row
                val key=r.externalKey?.let { "$it:${r.direction}" }
                if(c.match==Match.DUPLICATE || (key!=null && !ids.add(key))) { skipped++;return@forEach }
                if(c.match==Match.DELETED) {
                    val old=c.existing ?: error("已删除账单变化，请重新预览")
                    if(preview.candidates[i].match!=Match.DELETED || preview.candidates[i].existing?.id!=old.id || !restoredIds.add(old.id)) {
                        skippedExisting++;return@forEach
                    }
                    if(editor.restoreTransaction(old.id,preview.ledgerId,deviceId)) {restored++;writtenIndices.add(i);record(requireNotNull(db.txnDao().byId(old.id)),"RESTORED")} else skipped++
                    return@forEach
                }
                if(preview.candidates[i].match==Match.DELETED) { skippedExisting++;return@forEach }
                if(c.match==Match.SUSPECTED && preview.candidates[i].match==Match.NEW) { skippedExisting++;return@forEach }
                val account=c.accountId ?: fallbackAccountId
                require(account!=null && db.accountDao().byId(account)?.let { !it.deleted && it.availableIn(preview.ledgerId) && it.currency=="CNY" }==true) { "请为未匹配的账单选择人民币账户" }
                val approvedAi=(preview.manualCategories[i] ?: preview.approvedAiCategories[i])?.let {id ->
                    val cat=requireNotNull(db.categoryDao().byId(id)) {"已采用的 AI 分类不存在，请重新核对"}
                    require(!cat.deleted && cat.ledgerId==preview.ledgerId && cat.kind==r.direction && r.toAccount==null) {"已采用的分类已变更，请重新核对"}
                    id
                }
                require(c.classification?.needsReview!=true || approvedAi!=null || allowUnmatchedCategories) {"有分类依据冲突，请选择候选或明确保留为未分类"}
                require(r.category==null || c.categoryId!=null || approvedAi!=null || allowUnmatchedCategories || preserveSourceCategories) { "有分类未匹配，请确认保留原分类或保留为未分类" }
                require(r.toAccount==null || c.toAccountId!=null) { "转入账户未匹配：${r.toAccount}" }
                require(c.toAccountId==null || c.toAccountId!=account) { "划转的转出和转入账户不能相同" }
                val categoryId=approvedAi ?: c.categoryId ?: if(preserveSourceCategories && c.classification?.needsReview!=true) r.category?.let { path -> importedCategories[path to r.direction] ?: importedCategory(path,r.direction,preview.ledgerId,deviceId).also {importedCategories[path to r.direction]=it} } else null
                val created=editor.createTransaction(r.amountMinor,r.direction,account,r.occurredAt,preview.ledgerId,deviceId,
                    note=r.note,merchant=r.merchant,categoryId=categoryId,toAccountId=c.toAccountId,source=if(r.source=="MANUAL") "IMPORT" else if(r.source==BankScreenMatch.MANUAL) BankScreenMatch.SOURCE else r.source,
                    externalKey=r.externalKey,id=r.externalKey?.let { LedgerDedupe.importRecordId(preview.ledgerId,it,r.direction) } ?: java.util.UUID.randomUUID().toString(),confidence=if(categoryId!=null) 0.8 else 0.0,
                    timeEvidenceJson=r.timeEvidence?.let(kapi.core.auto.TransactionTime::encode),excludeFromBudget=r.excludeFromBudget,currencyConversionJson=r.currencyConversionJson)
                writtenIndices.add(i)
                if(rememberCategoryMappings) preview.manualCategories[i]?.let {id ->mappingKey(r)?.let {key ->learned.getOrPut(key){mutableSetOf()}.add(id)}}
                record(created,"ADDED")
                added++
            }
            // Recheck only pending captures whose amount and direction were imported.
            val amounts = writtenIndices.mapTo(hashSetOf()) { i ->
                val row = fresh.candidates[i].row
                row.amountMinor to row.direction
            }
            if (amounts.isNotEmpty()) db.autoDraftDao().forLedger(preview.ledgerId).filter {
                (it.amountMinor to it.direction) in amounts
            }.forEach { snapshot ->
                val current = db.autoDraftDao().byId(snapshot.id) ?: return@forEach
                val checked = BankCrossSource.review(db, current) { row, _ -> editor.canEdit(row) }
                if (checked != current) db.autoDraftDao().upsert(checked)
            }
            val batchId=java.util.UUID.randomUUID().toString()
            val p=preview.parsed
            val summary=ImportBatchSummary(preview.candidates.size,selected.size,added,restored,skipped,skippedExisting,
                p?.duplicates ?: 0,p?.neutral ?: 0,p?.unpaid ?: 0,p?.issues?.map { "数据第 ${it.row} 行：${it.reason}" }.orEmpty(),
                preview.candidates.indices.count {it !in selected && preview.candidates[it].match !in setOf(Match.DUPLICATE,Match.SUSPECTED)},
                incomeMinor,expenseMinor,
                fresh.candidates.mapIndexedNotNull {i,c ->
                    if(i in writtenIndices) null else ImportSkippedDetail(i,c.row.merchant,c.row.amountMinor,c.row.occurredAt,
                        when {c.match==Match.DUPLICATE -> c.existing?.reason ?: "交易标识重复"
                            c.match==Match.SUSPECTED -> c.existing?.reason ?: "疑似重复，未选择"
                            c.match==Match.DELETED -> "已删除记录未恢复，请重新核对"
                            else -> "未选择导入"},
                        c.existing?.row?.merchant,c.existing?.row?.amountMinor,c.existing?.row?.occurredAt)
                },sourceRows=p?.let(kapi.core.io.ImportReview::sourceRecords),correctedRows=preview.repairedRows.size)
            db.importBatchDao().put(ImportBatchEntity(batchId,preview.ledgerId,preview.fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.take(120) ?: "账单文件",
                p?.sourceName ?: "归账 JSON",System.currentTimeMillis(),history.json.encodeToString(summary),history.json.encodeToString(batchEntries)))
            ImportResult.Ok(added,skipped,p?.neutral ?: 0,p?.unpaid ?: 0,p?.issues?.size ?: 0,p?.sourceName,skippedExisting,restored,batchId)
        }
        if(result.added>0 && rememberCategoryMappings) runCatching {if(canSaveTemplate()) preview.parsed?.table?.let {categoryPreferences?.rememberFormat(preview.ledgerId,it)};categoryPreferences?.remember(preview.ledgerId,learned.mapNotNull {(key,ids)->ids.singleOrNull()?.let {key to it}}.toMap())}
            .onFailure {DiagnosticLog.w("BillImport","分类偏好保存失败 type=${it.javaClass.simpleName}")}
        result
    } catch(e:Exception) { ImportResult.Failed(e.message ?: "导入失败，未写入任何账目") }

    // Legacy programmatic entry points require all accounts to match; UI always uses preview.
    suspend fun importJson(text:String,deviceId:String):ImportResult = runCatching {
        val p=previewJson(text)
        if(p.candidates.all { it.match!=Match.NEW }) ImportResult.Ok(0,p.candidates.size)
        else commit(p,p.candidates.indices.filter { p.candidates[it].match==Match.NEW }.toSet(),null,deviceId,true)
    }.getOrElse { ImportResult.Failed(it.message ?: "读取失败") }
    suspend fun importBankBill(bytes:ByteArray,deviceId:String):ImportResult = runCatching {
        val p=previewBill(bytes)
        commit(p,p.candidates.indices.filter { p.candidates[it].match==Match.NEW }.toSet(),null,deviceId)
    }.getOrElse { ImportResult.Failed(it.message ?: "读取失败") }
}
