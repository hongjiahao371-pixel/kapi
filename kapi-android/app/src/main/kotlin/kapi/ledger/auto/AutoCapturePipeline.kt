package kapi.ledger.auto

import kapi.core.auto.AlipayPaymentResult
import kapi.core.auto.BankReceipt

import kapi.ledger.diagnostics.DiagnosticLog as Log
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kapi.core.auto.CommercePaymentLink
import kapi.core.auto.CommerceOrder
import kapi.core.auto.CheckoutFlow
import kapi.core.auto.PaymentLink
import kapi.core.auto.AutoBook
import kapi.core.auto.MerchantName
import kapi.core.auto.NoteComposer
import kapi.core.auto.OwnAccount
import kapi.core.auto.PaymentGate
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.PaymentId
import kapi.core.auto.PeerTransferEvidence
import kapi.core.auto.WechatPaymentResult
import kapi.core.auto.ScreenFields
import kapi.core.auto.SubWallet
import kapi.core.llm.LocalTextParser
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.availableIn
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.LedgerDedupe
import kapi.ledger.data.LedgerRepository
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.sync.familyAuthor
import kapi.core.sync.SyncNamespace
import java.util.UUID

/**
 * 自动记账的**唯一入口**。无障碍只负责把文字递进来，判断全在这里。
 *
 * 2026-10-01 起运行时只有读屏一条通路（通知栏那套连同
 * `KapiNotificationListener` 一起删了），但**去重与合并的机制整条保留**：
 * 同一笔支付被读到第 2..N 次时必须挡掉，而不是记成好几笔——这是"自动"
 * 这两个字最基本的要求，与有几个来源无关。下一个来源接进来时它直接可用。
 *
 * 处理顺序是刻意的，**不能调换**：
 *  1. 白名单/开关 —— 挡在最前面，一次 SharedPreferences 读，别的不用做
 *  2. 核对交易状态和支付页证据，再做指纹去重 —— 挡掉同一笔的第 2..N 次触发。**这是整条管线里唯一的自动丢弃**
 *  3. 支付门复核 —— 检查规范化后的支付文本
 *  4. 解析 —— 粗排的候选，低置信度是常态
 *  5. 跨来源合并 —— 通到这里还带着**另一条通路的证据**，并成一条草稿
 *  6. 分流 —— 规则解析永远进草稿，只有用户明确开了开关且大模型够自信才入账
 *
 * 3 必须在 2 之后但 4 之前：账单列表页每一屏的文本都不同，挡不住去重，
 * 而它们每屏都能解析出"一笔三天前的消费"。
 *
 * ## 为什么不在这条管线里调大模型
 *
 * 一条通知就发一次请求，会有三个问题：延迟（用户已经走过支付页了）、
 * 花钱（每条通知都是 token）、以及**把别人的支付信息发到云端**。
 * 截图识别那条路已经能走模型，需要的时候用户主动用。
 * 通知栏这条路保持纯本地，代价是准确率，换来的是零延迟零成本零外发。
 */
class AutoCapturePipeline(
    private val db: KapiDatabase,
    private val repository: LedgerRepository,
    private val editor: LocalEditWriter,
    private val autoStore: AutoBookStore,
    private val familyMember: (String) -> String? = { null },
    private val deviceId: () -> String,
) {

    private val captureLock = Mutex()

    // Use the new method only for manual review of this exact draft. Do not
    // change its source, account or review flags in the database on a reread.
    private data class WalletRead(val id:String, val version:Int, val time:Long, val old:String, val method:String)
    @Volatile private var walletRead:WalletRead?=null

    internal fun forPresentation(d:AutoDraftEntity):AutoDraftEntity {
        val v=walletRead ?: return d
        if (v.id!=d.id || v.version!=d.hashCode() || android.os.SystemClock.elapsedRealtime()-v.time !in 0L..90000L) return d
        val text=d.rawText ?: return d
        val field=Regex("""(?m)^([|丨｜]?(?:支付方式|付款方式|支付万式)[ \t:：\n]+)"""+Regex.escape(v.old)+"""(?=\s*$)""")
        if (field.findAll(text).take(2).count()!=1) return d
        val candidate=d.copy(accountId="A4",rawText=field.replace(text) { it.groupValues[1]+v.method })
        return if (CaptureEntryPolicy.requiresQueue(candidate)) d else candidate
    }
    private data class WechatEvidence(val key: String, val raw: String, val amount: Long,
        val direction: String, val capturedAt: Long, val flowId: String?, var orderKey: String? = null)
    private val wechatEvidence = mutableListOf<WechatEvidence>()

    private suspend fun refreshUnreviewedDraft(previous:AutoDraftEntity, updated:AutoDraftEntity) =
        db.withTransaction {
            val current=db.autoDraftDao().byId(previous.id)
            if(current==null || current!=previous || current==updated || CaptureEntryPolicy.merchantChosen(current) ||
                (current.restoreTxnId!=null && !MerchantName.isDetailNavigationRow(current.merchant.orEmpty()))) current
            else updated.also { db.autoDraftDao().upsert(it) }
        }

    // WalletOcrPolicy could prepend a copy of the tab as 商户全称. Ignore only
    // that generated field for comparison, never edit the saved raw receipt.
    private fun withoutCopiedTab(raw:String,tab:String):String {
        val lines=raw.lines()
        if(lines.none(MerchantName::isDetailNavigationRow))return raw
        val copy=lines.take(2).indices.singleOrNull { index ->
            val row=lines[index]
            row.startsWith("商户全称") && row.removePrefix("商户全称").trimStart(' ',':','：')==tab
        } ?: return raw
        return lines.filterIndexed {index,_->index!=copy}.joinToString("\n")
    }

    private fun correctedWalletMerchant(old:AutoDraftEntity,pkg:String?,text:String,now:Long):String? {
        if(CaptureEntryPolicy.merchantChosen(old) || old.originPackage!=pkg ||
            pkg !in kapi.core.auto.WalletPaymentCompletion.packages || old.currencyConversionJson!=null)return null
        val key=PaymentId.importIdentity(text) ?: return null
        val original=old.rawText.orEmpty().substringBefore(RAW_SEPARATOR)
        if(PaymentId.importIdentity(original)!=key)return null
        val proof=ReceiptEvidence.evaluate(pkg,text,now)
        if(proof.parsed?.best?.amountMinor!=old.amountMinor || proof.parsed?.direction?.name!=old.direction)return null
        if(old.merchant==proof.fact(ReceiptEvidence.Field.MERCHANT).value && old.merchant!=null)return null
        if(old.merchant.isNullOrBlank() ||
            !kapi.core.auto.MerchantConsensus.specific(old.merchant.orEmpty())) {
            val previous=ReceiptEvidence.evaluate(pkg,original,old.createdAt)
            if(previous.parsed?.merchant==old.merchant && kapi.core.auto.MerchantConsensus.preferSecond(previous,proof))
                return proof.parsed?.merchant
        }
        if(pkg!=CheckoutFlow.WECHAT)return null
        val navigation=kapi.core.auto.MerchantName.isInterfaceLabel(old.merchant)
        val platform=old.merchant!=null && old.merchant==kapi.core.auto.MerchantName.platformFromNote(old.note)
        if(!navigation && !platform)return null
        if(!key.startsWith("WECHAT_TXN:"))return null
        if(navigation)kapi.core.auto.WechatQrCounterparty.read(text)?.let {return it}
        return proof.fact(ReceiptEvidence.Field.MERCHANT).takeIf {
            (navigation || it.value==kapi.core.auto.MerchantName.branchFromNote(old.note)) &&
            proof.canPrompt && it.confidence==ReceiptEvidence.Confidence.VERIFIED && it.label=="商品中的平台门店"
        }?.value
    }

    data class CaptureInput(
        val channel: AutoBook.CaptureChannel,
        val originPackage: String?,
        val rawText: String?,
        /** 事件真实发生的时间。通知用 postTime，读屏用当前时刻。 */
        val occurredAt: Long,
        /** 只由无障碍读取真实待支付页及前台跳转产生；不是单靠金额推测的会话。 */
        val checkoutFlowId: String? = null,
        /** Opaque native result-window/checkout visit; identical new payments can differ. */
        val nativePaymentVisitId: String? = null,
        /** Native snapshot held unchanged before/after local OCR by WalletOcrFallback. */
        val receiptNativeEvidence: String? = null,
        val traceId: String? = null,
        val currencyConversionJson:String? = null,
    )

    sealed interface Outcome {
        /** 已入账。[reason] 说明为什么没让用户确认。 */
        data class Posted(val txnId: String, val reason: String) : Outcome

        /** 新建了一条待确认草稿。 */
        data class Drafted(val draftId: String, val reason: String) : Outcome

        /** 并进了已有的草稿——跨来源的同一笔。 */
        data class Merged(val draftId: String, val sources: String) : Outcome

        /** 已验证为微信扣款的同一美团订单；已入账时静默，待确认时沿用原稿。 */
        data class Linked(val draftId: String?, val txnId: String?) : Outcome

        /**
         * 丢弃。[reason] 写进日志，用来调支付门。[duplicate]=true 表示是**去重层**
         * 拦下的已入账记录。重复命中不写入，新一次详情访问可以展示已记录窗口。
         */
        data class Ignored(
            val reason: String,
            val duplicate: Boolean = false,
            /** duplicate=true 时指向账本里**已存在的那笔**的 id（交易号戳/内容
             * 判重都能拿到）。重复弹卡的页面会话靠它识别"同一笔"。 */
            val duplicateOf: String? = null,
            val retryable: Boolean = false,
        ) : Outcome

        /**
         * 记成了一笔**自己口袋之间的转账**，不是消费。
         *
         * [fromAccountId] / [toAccountId] 为 null 表示两端没能对应到账本里的真实账户
         * （余额宝这些子钱包目前还不是 account 表里的行），这时**不入账**，只留日志——
         * 宁可少一条，也不要把它算成支出。
         */
        data class Transfer(
            val txnId: String?,
            val why: String,
        ) : Outcome
    }

    private fun walletAlias(value:String):String = java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC)
        .replace(Regex("\\s+"),"").trim('|','丨','>','〉','›','»')

    private suspend fun sameRecorder(row:kapi.ledger.data.TxnEntity,ledgerId:String):Boolean =
        !SyncNamespace.isFamilyId(ledgerId) ||
            (familyMember(ledgerId)?.let {it == db.familyAuthor(row.id)?.memberId} == true)

    // Legacy WeChat OCR can lose one final digit. This can only block fast posting
    // and offer comparison. It must never link two distinct external keys.
    private suspend fun truncatedWechatMatches(ledger:String,account:String?,e:ReceiptEvidence.Assessment?):List<String> {
        if(e==null || e.packageName!=CheckoutFlow.WECHAT || !e.canPrompt || !e.detail ||
            e.parsed?.direction?.name!="EXPENSE" || e.merchantProof==null)return emptyList()
        val time=e.time ?: return emptyList()
        if(time.requiresReview || time.precision!="SECOND" || time.source!="PAYMENT")return emptyList()
        val key=e.identity?.provider ?: return emptyList()
        val amount=e.parsed?.best?.amountMinor ?: return emptyList()
        val shop=e.fact(ReceiptEvidence.Field.MERCHANT).value ?: return emptyList()
        return db.txnDao().inRange(time.selectedAt,time.selectedAt+1).filter {row->
            !row.deleted && row.ledgerId==ledger && row.direction=="EXPENSE" && row.amountMinor==amount &&
                row.refundOfId==null && row.toAccountId==null && row.currencyConversionJson==null &&
                row.source in setOf("A11Y","OCR","LOCAL_FALLBACK") &&
                // A legacy generic WeChat debit can lack the subwallet. Only flag
                // for human comparison. Never equate two specific wallets.
                (LedgerDedupe.compatibleAccount(account,row.accountId) ||
                    (!SyncNamespace.isFamilyId(ledger) && row.accountId=="A4" && account in setOf("A6","A7"))) &&
                kapi.core.auto.WalletOcrPolicy.isWechatPrefixPair(key,row.externalKey) &&
                (kapi.core.auto.MerchantName.branchFromNote(row.note)?.let(::walletAlias)==walletAlias(shop) ||
                    (kapi.core.auto.MerchantConsensus.specific(shop) && row.merchant?.let(::walletAlias)==walletAlias(shop))) &&
                sameRecorder(row,ledger)
        }.map {it.id}
    }

    private suspend fun walletPostedReviewMatches(ledgerId:String,amount:Long,direction:String,text:String,now:Long,accountId:String?,extra:String?=null):List<String> {
        val evidence=kapi.core.auto.TransactionTime.resolve(text,now,direction)
        if(evidence.requiresReview || evidence.source!="PAYMENT")return emptyList()
        val incomingKey=PaymentId.authoritative(text)?.key
        val lines = text.lines().map(String::trim)
        val orientation = ScreenFields.orientation(lines)
        val aliases = listOf("商户全称","收款方全称","商户名称","商家名称")
            .flatMap { ScreenFields.valuesNear(lines,it,orientation) }.plus(listOfNotNull(extra)).map(::walletAlias).toSet()
        val product=NoteComposer.productText(text)?.let(::walletAlias)?.takeIf {it.length>=6}
        val matches = db.txnDao().inRange(evidence.selectedAt,evidence.selectedAt+1).filter {
            !it.deleted && it.ledgerId==ledgerId && it.direction==direction && it.amountMinor==amount &&
            it.toAccountId==null && it.refundOfId==null &&
            LedgerDedupe.compatibleAccount(accountId,it.accountId) &&
            LedgerDedupe.compatibleIdentity(incomingKey,LedgerDedupe.identity(it.externalKey,it.note)) && sameRecorder(it,ledgerId) && (
                it.merchant?.let(::walletAlias) in aliases ||
                (aliases.isNotEmpty() && !it.merchant.isNullOrBlank() && product!=null &&
                    it.note?.let(::walletAlias)==product && it.source in setOf("MANUAL","LOCAL_FALLBACK")))
        }

        return matches.map {it.id}
    }

    internal suspend fun awaitIdle() = captureLock.withLock { Unit }
    suspend fun capture(input: CaptureInput): Outcome = captureLock.withLock {
        if (!kapi.ledger.privacy.PrivacyAccess.allowed) return@withLock Outcome.Ignored("用户尚未授权自动识别")
        input.rawText?.let(PaymentGate::hardBoundaryProblem)?.let { return@withLock Outcome.Ignored(it) }
        // This memo belongs to the current captured event only (including null results).
        // It holds no screen data across events and writes nothing to storage.
        val parsedCache=mutableMapOf<String,LocalTextParser.LocalParseResult?>()
        fun parseText(value:String):LocalTextParser.LocalParseResult? {
            if(parsedCache.containsKey(value))return parsedCache[value]
            return LocalTextParser.parse(value,input.occurredAt).also {parsedCache[value]=it}
        }
        val evidenceCache=mutableMapOf<String,ReceiptEvidence.Assessment>()
        fun evidenceFor(value:String)=evidenceCache.getOrPut(value) {
            ReceiptEvidence.evaluate(input.originPackage,value,input.occurredAt)
        }
        val receiptKeys=walletReceiptKeys(input,::evidenceFor)
        val outcome = runCatching { decide(input,receiptKeys,::parseText,::evidenceFor) }.getOrElse { t ->
            if(t is kotlinx.coroutines.CancellationException)throw t
            Log.e(TAG, "管线异常：${t.javaClass.name}")
            Outcome.Ignored("管线异常：${t.javaClass.simpleName}", retryable=true)
        }
        val pendingId=when(outcome) {is Outcome.Drafted->outcome.draftId;is Outcome.Merged->outcome.draftId;else->null}
        if(pendingId!=null && input.currencyConversionJson!=null) {
            db.autoDraftDao().byId(pendingId)?.let {draft->
                val fx=requireNotNull(kapi.core.llm.CurrencyConversion.decode(input.currencyConversionJson)).validate()
                if(draft.currencyConversionJson==null && draft.amountMinor==fx.baseAmountMinor)
                    db.autoDraftDao().upsert(draft.copy(currencyConversionJson=fx.encode()))
            }
        }
        val traceStage=when(outcome) {
            is Outcome.Drafted->kapi.core.auto.CaptureTimeline.Stage.DRAFTED
            is Outcome.Merged->kapi.core.auto.CaptureTimeline.Stage.MERGED
            is Outcome.Linked->kapi.core.auto.CaptureTimeline.Stage.LINKED
            is Outcome.Posted->kapi.core.auto.CaptureTimeline.Stage.POSTED
            is Outcome.Transfer->if(outcome.txnId!=null)kapi.core.auto.CaptureTimeline.Stage.POSTED else kapi.core.auto.CaptureTimeline.Stage.DEFERRED
            is Outcome.Ignored->if(outcome.duplicate)kapi.core.auto.CaptureTimeline.Stage.DUPLICATE else if(outcome.retryable)kapi.core.auto.CaptureTimeline.Stage.FAILED else kapi.core.auto.CaptureTimeline.Stage.SKIPPED
        }
        kapi.ledger.diagnostics.CaptureDiagnostics.mark(input.traceId,traceStage)
        when(outcome) {
            is Outcome.Drafted->kapi.ledger.diagnostics.CaptureDiagnostics.bind(outcome.draftId,input.traceId)
            is Outcome.Merged->kapi.ledger.diagnostics.CaptureDiagnostics.bind(outcome.draftId,input.traceId)
            is Outcome.Linked->outcome.draftId?.let {kapi.ledger.diagnostics.CaptureDiagnostics.bind(it,input.traceId)}
            else->Unit
        }
        if(outcome is Outcome.Ignored && outcome.duplicate && outcome.duplicateOf!=null && input.originPackage in kapi.core.auto.WalletOcrPolicy.packages) {
            reconcilePostedWalletDraft(input,outcome.duplicateOf)
        }
        rememberWalletReceiptEvidence(input,outcome,receiptKeys)
        if(input.originPackage !in BankReceipt.packages)rememberCommerceLink(input,outcome)
        if (input.originPackage == CheckoutFlow.WECHAT) rememberWechat(input, outcome, ::parseText)
        if (input.originPackage == kapi.core.auto.MeituanOrder.PACKAGE) rememberMeituan(input,outcome)
        // 每一个被丢弃的输入都要留下痕迹。
        //
        // 之前只有"成功"的三条路径打日志（新建草稿 / 跨来源合并 / 已入账），
        // 于是"什么都没记上"这个现象在日志里和"App 没跑起来"长得一模一样。
        // 2026-09-30 真机验收就卡在这：微信付了一笔，日志里 AutoCapture 一行都没有，
        // 只能靠逐层排除（数据库 mtime、shared_prefs、事件缓冲）才定位到是
        // **我们自己的无障碍服务当时没被系统真正拉起来**（在"已启用"列表里，
        // 但没绑上），而不是微信屏蔽。当时差点把责任归到微信头上——
        // 参见 KapiAccessibilityService 的 lastTraced 注释，那才是这次真正的收获。
        // 丢弃原因是调支付门的唯一输入，没有它就只能猜。
        if (outcome is Outcome.Ignored) {
            Log.i(TAG,"丢弃[${input.channel}/${input.originPackage}] 重复=${outcome.duplicate} 可重试=${outcome.retryable} 文本长度=${input.rawText?.length ?: 0}")
        }
        Log.d(
            TAG,
            "结果=${outcome.javaClass.simpleName}" +
                (outcome as? Outcome.Ignored)?.let { " dup=${it.duplicate}" } ?: "",
        )
        outcome
    }

    /** A strict receipt fingerprint can be bound durably to its output. Two texts are
     * aliases only when captured from one owned screenshot/native pair, with the same
     * actual paid second, amount, direction and nonconflicting payment IDs. */
    private data class WalletReceiptEvidence(val key:String,val amount:Long?,val direction:String,val paidAt:Long,val paymentId:String?)
    // A collapsed Alipay detail may not expose a provider ID. Compare the
    // complete transaction section, retaining product, discount and account,
    // but never let a changing rewards banner or a reversed tree split a draft.
    private fun alipaySection(raw:String, legacy:Boolean=false):String? {
        val rows=ScreenFields.collapse(ReceiptEvidence.normalize(raw.substringBefore(RAW_SEPARATOR)).lines())
        if(!legacy && rows.any { it.startsWith("充值号码") }) {
            kapi.core.auto.ReceiptAmountBreakdown.rechargeSection(rows.joinToString("\n"))?.let { return it }
        }
        if(rows.any { it.startsWith("缴费说明") }) {
            kapi.core.auto.ReceiptAmountBreakdown.utilitySection(rows.joinToString("\n"))?.let { return it }
        }
        val ordered=if(ScreenFields.orientation(rows)==ScreenFields.Orientation.VALUE_BEFORE_LABEL)rows.asReversed() else rows
        val debit=ordered.any {it=="自动扣款成功" || it=="定时扣款成功" || it=="扣款成功" || it=="自动支付成功"}
        val end=ordered.indexOfFirst { (!debit && it.startsWith("支付奖励")) || it.startsWith("账单管理") }
        if(end<5)return null
        val body=ordered.take(end).filterNot {(debit && it.startsWith("支付奖励")) || it=="返回" || it=="账单详情" || it=="网络连接较慢" || it=="查看更多" || it=="更多" ||
            it.all {ch->Character.getType(ch)==Character.PRIVATE_USE.toInt()} }
        val settled=body.singleOrNull { it=="交易成功" || it=="自动扣款成功" || it=="定时扣款成功" ||
            it=="扣款成功" || it=="自动支付成功" } ?: return null
        if(settled!="交易成功" && (body.none {it.startsWith("支付时间")} ||
                body.none {it.startsWith("商品说明")} || body.none {it.startsWith("收款方全称")}))return null
        if(body.none {it.startsWith("付款方式")} ||
            body.none {it.startsWith("商品说明") || it.startsWith("对方账户")})return null
        return body.joinToString("\n")
    }
    private suspend fun walletReceiptEvidence(input:CaptureInput,text:String,
        evidenceFor:((String)->ReceiptEvidence.Assessment)?=null):WalletReceiptEvidence? {
        val pkg=input.originPackage ?: return null
        if(input.channel!=AutoBook.CaptureChannel.A11Y || pkg !in kapi.core.auto.WalletOcrPolicy.packages)return null
        val assessed=evidenceFor?.invoke(text) ?: ReceiptEvidence.evaluate(pkg,text,input.occurredAt)
        if(!assessed.canPrompt)return null
        val p=assessed.parsed?.takeUnless { it.amountConflict || !CaptureEntryPolicy.standard(it.direction.name) } ?: return null
        val e=assessed.time ?: return null
        // A transfer can lack a platform transaction ID. Retain the exact body
        // rather than deduplicating by nickname, date or merchant order number.
        // A creation timestamp remains subject to the usual confirmation rule.
        if (assessed.identity==null && assessed.detail && !assessed.completion &&
            e.precision=="SECOND" && !e.malformed && input.currencyConversionJson==null &&
            input.checkoutFlowId==null && p.best?.amountMinor!=null &&
            assessed.fact(ReceiptEvidence.Field.PAID_AMOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED &&
            ((pkg==WechatPaymentResult.PACKAGE && e.source in setOf("PAYMENT","REFUND") && !e.requiresReview) ||
             (pkg==AlipayPaymentResult.PACKAGE && e.source=="CREATION" && p.direction.name=="EXPENSE" &&
                 assessed.reviewFields==setOf(ReceiptEvidence.Field.PAYMENT_TIME)))) {
            PeerTransferEvidence.digest(pkg,assessed.text)?.let { digest ->
                return WalletReceiptEvidence("peer-detail/v1/$pkg/${e.selectedAt}/${p.best?.amountMinor}/${p.direction}/$digest",
                    p.best?.amountMinor,p.direction.name,e.selectedAt,null)
            }
        }
        // Use the creation stamp only for identity, never as the credit time.
        val section=if(pkg==AlipayPaymentResult.PACKAGE && assessed.detail && assessed.identity==null &&
            e.precision=="SECOND" && e.source in setOf("PAYMENT","CREATION") && !e.malformed &&
            p.direction.name=="EXPENSE" && assessed.fact(ReceiptEvidence.Field.PAID_AMOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED)
            alipaySection(text) else null
        val collection=if(pkg==AlipayPaymentResult.PACKAGE && assessed.detail && assessed.identity==null &&
            e.precision=="SECOND" && !e.malformed && e.source=="CREATION" && p.direction.name=="INCOME" &&
            assessed.requiresReview && input.currencyConversionJson==null && input.checkoutFlowId==null)
            kapi.core.auto.WalletOcrPolicy.collectionSection(pkg,text) else null
        val bankReview=pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE && e.source=="CREATION" &&
            kapi.core.auto.AlipayRefundReceipt.REVIEW in assessed.text && p.direction.name=="INCOME"
        if(e.precision!="SECOND" || (!bankReview && collection==null && section==null && (e.requiresReview || e.source !in setOf("PAYMENT","REFUND"))))return null
        val stableText=if(bankReview)assessed.text else text
        val detail=section ?: collection
        if(detail!=null) {
            val hash=java.security.MessageDigest.getInstance("SHA-256").digest(detail.toByteArray()).joinToString("") { "%02x".format(it) }
            val namespace=if(collection!=null)"ali-collection" else "ali-section"
            return WalletReceiptEvidence("$namespace/v1/${e.selectedAt}/${p.best?.amountMinor}/$hash",p.best?.amountMinor,p.direction.name,e.selectedAt,null)
        }
        val key="wallet-detail/v2/${e.selectedAt}/${p.best?.amountMinor}/${p.direction}/"+captureKey(input.copy(nativePaymentVisitId=null,checkoutFlowId=null),stableText)
        return WalletReceiptEvidence(key,p.best?.amountMinor,p.direction.name,e.selectedAt,PaymentId.importIdentity(text))
    }
    /** Compute once under captureLock; Android regex parsing is expensive. Only an
     * owned screenshot/native pair with exact, nonconflicting evidence can share names. */
    private suspend fun walletReceiptKeys(input:CaptureInput,evidenceFor:(String)->ReceiptEvidence.Assessment):List<String> {
        val current=walletReceiptEvidence(input,input.rawText.orEmpty(),evidenceFor) ?: return emptyList()
        if(current.key.startsWith("peer-detail/"))return listOf(current.key)
        val paired=input.receiptNativeEvidence?.takeUnless {it==input.rawText}?.let {walletReceiptEvidence(input,it,evidenceFor)}
            ?.takeUnless { it.key.startsWith("peer-detail/") }
        val keys=mutableListOf(current.key)
        // Earlier builds stored the unwrapped payment body before the order
        // panel appeared. Preserve its exact (recipient-inclusive) key for
        // posted entries, but never fall back to a generic amount/time match.
        val raw=input.rawText.orEmpty()
        if (current.key.startsWith("ali-section/") && input.originPackage==AlipayPaymentResult.PACKAGE &&
            "充值号码" in raw && kapi.core.auto.ReceiptAmountBreakdown.rechargeSection(ReceiptEvidence.normalize(raw))!=null) {
            alipaySection(raw,legacy=true)?.takeIf { body ->
                body.contains("充值号码") && body.contains("商品说明") && body.contains("交易对象") &&
                    body.contains("支付时间") && body.contains("订单金额") &&
                    Regex("""(?<!\d)1\d{2} *\d{4} *\d{4}(?!\d)""").findAll(body).count()==2
            }?.let { body ->
                val hash=java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                keys+="ali-section/v1/${current.paidAt}/${current.amount}/$hash"
            }
        }
        if(paired!=null && current.amount==paired.amount && current.direction==paired.direction &&
            current.paidAt==paired.paidAt && listOfNotNull(current.paymentId,paired.paymentId).distinct().size<=1)
            keys+=paired.key
        // Keep the existing keys for upgrades. This additional key is ledger-
        // scoped on lookup and never merges based on just a timestamp and sum.
        if(current.paymentId==null && paired?.paymentId==null) {
            val evidence=evidenceFor(input.rawText.orEmpty())
            kapi.core.auto.ReceiptAmountBreakdown.canonicalDetail(evidence)?.let {detail->
                val hash=java.security.MessageDigest.getInstance("SHA-256").digest(detail.toByteArray()).joinToString("") { "%02x".format(it) }
                keys+="discount-detail/v1/${input.originPackage}/${current.paidAt}/${current.amount}/$hash"
            }
        }
        return keys.distinct()
    }
    private suspend fun rememberWalletReceiptEvidence(input:CaptureInput,outcome:Outcome,keys:List<String>) {
        val id=when(outcome) {
            is Outcome.Drafted->outcome.draftId
            is Outcome.Merged->outcome.draftId
            is Outcome.Posted->outcome.txnId
            is Outcome.Linked->outcome.draftId ?: outcome.txnId
            is Outcome.Ignored->outcome.duplicateOf.takeIf {outcome.duplicate}
            else->null
        } ?: return
        val ledger = db.txnDao().byId(id)?.ledgerId ?: db.autoDraftDao().byId(id)?.ledgerId ?: return
        for(key in keys)autoStore.markTxnIdSeen(LedgerDedupe.cacheKey(ledger,key),input.occurredAt,id)
    }

    /** Remove only a uniquely proven pending alias of a posted receipt, never another payment. */
    private suspend fun reconcilePostedWalletDraft(input:CaptureInput,txnId:String) = db.withTransaction {
        val row=db.txnDao().byId(txnId)?.takeUnless { it.deleted } ?: return@withTransaction
        val text=input.rawText.orEmpty()
        val time=kapi.core.auto.TransactionTime.resolve(text,input.occurredAt,row.direction)
        if(time.requiresReview || time.source!="PAYMENT" || time.selectedAt!=row.occurredAt)return@withTransaction
        fun aliases(raw:String):Set<String> {
            val lines=ScreenFields.collapse(raw.lines());val order=ScreenFields.orientation(lines)
            return listOf("商户全称","收款方全称","商户名称","商家名称").flatMap { ScreenFields.valuesNear(lines,it,order) }.map(::walletAlias).toSet()
        }
        val incoming=aliases(text);val merchant=row.merchant?.takeIf(String::isNotBlank)?.let(::walletAlias) ?: return@withTransaction
        if(merchant !in incoming)return@withTransaction
        val paired=input.receiptNativeEvidence.orEmpty()
        val pairedTime=kapi.core.auto.TransactionTime.resolve(paired,input.occurredAt,row.direction)
        val pairedParsed=LocalTextParser.parse(paired,input.occurredAt)
        val pairedNames=if(PaymentGate.screenVerdict(paired,input.originPackage)==PaymentGate.Verdict.LooksLikePayment &&
            !pairedTime.requiresReview && pairedTime.source=="PAYMENT" && pairedTime.selectedAt==row.occurredAt &&
            pairedParsed?.best?.amountMinor==row.amountMinor && pairedParsed.direction.name==row.direction &&
            listOfNotNull(row.externalKey,PaymentId.importIdentity(text),PaymentId.importIdentity(paired)).distinct().size<=1)aliases(paired) else emptySet()
        val knownCurrent=PaymentId.authoritative(text)?.key
        val provenPosted=LedgerDedupe.identity(row.externalKey,row.note)
        val proven=mutableSetOf<String>()
        val candidates=db.autoDraftDao().nearMisses(row.ledgerId,row.accountId,row.amountMinor,row.direction,row.occurredAt,row.occurredAt).filter { draft ->
            val raw=draft.rawText.orEmpty();val previous=aliases(raw)
            val knownDraft=PaymentId.authoritative(raw)?.key
            val ids=listOfNotNull(provenPosted,knownCurrent,knownDraft).distinct()
            val sameProvider=knownDraft!=null && (knownDraft==knownCurrent || knownDraft==provenPosted)
            val sameOwnedWindow=pairedNames.isNotEmpty() && ReceiptEvidence.normalize(paired)==ReceiptEvidence.normalize(raw)
            if(ids.size<=1 && (sameProvider || sameOwnedWindow))proven+=draft.id
            val evidence=kapi.core.auto.TransactionTime.resolve(raw,draft.createdAt,draft.direction)
            draft.ledgerId==row.ledgerId && draft.originPackage==input.originPackage && draft.restoreTxnId==null &&
                !CaptureEntryPolicy.merchantChosen(draft) &&
                !evidence.requiresReview && evidence.source=="PAYMENT" && evidence.selectedAt==row.occurredAt && ids.size<=1 &&
                (draft.merchant?.let(::walletAlias)==merchant || (raw.lines().any { walletAlias(it)==merchant } && previous.intersect(incoming).isNotEmpty()) ||
                    (pairedNames.isNotEmpty() && draft.merchant?.let(::walletAlias) in pairedNames && previous.intersect(pairedNames).isNotEmpty()))
        }
        val provenDraft=candidates.singleOrNull {it.id in proven}
        if(provenDraft!=null) {
            autoStore.retagDraftToTxn(provenDraft.id,row.id)
            db.autoDraftDao().delete(provenDraft.id)
            Log.i(TAG,"已收拢同一凭证的付款草稿")
        }
        for (candidate in candidates) {
            if(candidate.id!=provenDraft?.id)db.autoDraftDao().upsert(candidate.copy(
                likelyDuplicateOf=row.id,sources=mergeSources(candidate,input.channel,CaptureEntryPolicy.WEAK_REVIEW_SOURCE)))
        }
    }

    // A later, incomplete redraw must not silently remove the partial-refund warning.
    private fun keepReview(old:AutoDraftEntity, incoming:String):String {
        val previous=old.rawText.orEmpty().substringBefore(RAW_SEPARATOR)
        return if("部分退款" in previous && "部分退款" !in incoming &&
            kapi.core.auto.WalletReceiptRecognition.originalPayment(previous)!=null) previous else incoming
    }

    private suspend fun reopenWechatReview(
        input:CaptureInput, text:String, ledgerId:String, incomingKey:String?, accountId:String?,
        walletEvidence:ReceiptEvidence.Assessment?, reviewExisting:suspend (AutoDraftEntity)->AutoDraftEntity,
        evidenceFor:(String)->ReceiptEvidence.Assessment
    ):Outcome? {
        val pkg=input.originPackage
        val channel=input.channel
        // A clean wallet read can supersede an old subaccount suggestion. An account
        // filter or a short-lived cache must not manufacture a second payment.
        // Reopen the original for review, without rewriting evidence or user edits.
        if (pkg==CheckoutFlow.WECHAT && channel==AutoBook.CaptureChannel.A11Y &&
            input.checkoutFlowId==null && input.currencyConversionJson==null &&
            incomingKey!=null && FULL_WECHAT_PAYMENT.matches(incomingKey) && PaymentId.authoritative(text)?.key==incomingKey &&
            walletEvidence?.strictDetailProof==true && walletEvidence.canPrompt && walletEvidence.detail &&
            !walletEvidence.completion && walletEvidence.identity==ReceiptEvidence.Identity(incomingKey,"EXPENSE")) {
            val stamp=walletEvidence.time
            val sum=walletEvidence.parsed?.best?.amountMinor
            if (stamp!=null && stamp.source=="PAYMENT" && stamp.precision=="SECOND" && !stamp.requiresReview &&
                sum!=null && sum>0 && walletEvidence.fact(ReceiptEvidence.Field.PAID_AMOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED) {
                val at=stamp.selectedAt
                val found=db.autoDraftDao().nearMisses(ledgerId,null,sum,"EXPENSE",at,at).filter {
                    it.originPackage==pkg && it.source==channel.name && it.restoreTxnId==null &&
                        it.currencyConversionJson==null && PaymentId.authoritative(it.rawText.orEmpty())?.key==incomingKey
                }
                if (found.isNotEmpty() && found.any {
                        CaptureEntryPolicy.needsIndividualReview(it) ||
                            !LedgerDedupe.compatibleAccount(it.accountId,accountId)
                    } && db.txnDao().byExternalKey(ledgerId,incomingKey,"EXPENSE")==null) {
                    val saved=found.singleOrNull() ?: return Outcome.Ignored("同一交易已有多条待核对记录")
                    if (!MerchantName.isDetailNavigationRow(saved.merchant.orEmpty())) {
                        val before=evidenceFor(saved.rawText.orEmpty().substringBefore(RAW_SEPARATOR))
                        if (before.identity==walletEvidence.identity && before.time?.selectedAt==at &&
                            before.parsed?.best?.amountMinor==sum && before.strictDetailProof &&
                            saved.merchant==walletEvidence.parsed?.merchant) {
                            val reviewed=reviewExisting(saved)
                            val method=walletEvidence.fact(ReceiptEvidence.Field.ACCOUNT)
                            val oldMethod=before.fact(ReceiptEvidence.Field.ACCOUNT).value
                            if (reviewed==saved && accountId=="A4" && !SyncNamespace.isFamilyId(ledgerId) &&
                                saved.accountId in setOf(null,"A4","A6","A7") &&
                                method.confidence==ReceiptEvidence.Confidence.VERIFIED &&
                                SubWallet.platformAccount(method.value)=="A4" && oldMethod!=null &&
                                (kapi.core.auto.WechatMerchantLayout.unclearWallet(oldMethod) ||
                                    SubWallet.platformAccount(oldMethod)=="A4") &&
                                CaptureEntryPolicy.manualProof(saved)!=null) {
                                walletRead=WalletRead(saved.id,saved.hashCode(),android.os.SystemClock.elapsedRealtime(),
                                    oldMethod,requireNotNull(method.value))
                            }
                            return Outcome.Drafted(reviewed.id,"同一笔微信支付，沿用原待确认记录")
                        }
                    }
                }
            }
        }
        return null
    }

    /** Bank screens are never an auto-post path. Only an explicitly identified transaction
     * can suppress a repeat. A tentative match must remain available for comparison. */
    private suspend fun bankCapture(input:CaptureInput,r:BankReceipt.Receipt):Outcome {
        if (r.paidAt > input.occurredAt + 5 * 60_000L) return Outcome.Ignored("银行交易时间尚未到达")
        val ledger=repository.defaultLedgerId()
        val key=BankReceipt.storedIdentity(r.text)
        val fp=LedgerDedupe.cacheKey(ledger,r.fingerprint())
        var rememberDraft=false
        val result=db.withTransaction {
            val row=key?.let { db.txnDao().byExternalKey(ledger,it,r.direction) }
            if(row!=null) {
                if(!sameRecorder(row,ledger) || row.toAccountId!=null || row.amountMinor!=r.paidMinor)
                    return@withTransaction Outcome.Ignored("交易凭据与原账单冲突，请到原账本核对")
                if(!row.deleted)
                    return@withTransaction Outcome.Ignored("该凭据已记录",duplicate=true,duplicateOf=row.id)
            }
            val old=db.autoDraftDao().newestByFingerprint(ledger,fp)
                ?.takeIf { it.originPackage==r.packageName && it.direction==r.direction &&
                    BankReceipt.storedIdentity(it.rawText.orEmpty())==key }
            if(old!=null && old.amountMinor!=r.paidMinor)
                return@withTransaction Outcome.Ignored("银行流水号与待确认金额不一致，请先核对原草稿")
            val candidate=old ?: AutoDraftEntity(
                id=UUID.randomUUID().toString(),ledgerId=ledger,amountMinor=r.paidMinor,direction=r.direction,
                occurredAt=r.paidAt,merchant=r.merchant,note=r.memo,accountId=BankCrossSource.account(db,ledger,r),
                source=input.channel.name,confidence=0.55,fingerprint=fp,createdAt=System.currentTimeMillis(),
                originPackage=r.packageName,rawText=r.text,sources=input.channel.name,evidenceCount=1,
                restoreTxnId=row?.id,
            )
            val checked=BankCrossSource.review(db,candidate,::sameRecorder)
            // A user may have supplied the merchant and card manually. A second read
            // has neither; retagged draft IDs let us still offer the original for comparison.
            val prior=if(key!=null || checked.likelyDuplicateOf!=null)null else
                autoStore.seenTxnId(fp)?.txnId?.let {db.txnDao().byId(it)}?.takeIf {
                    !it.deleted && it.ledgerId==ledger && it.direction==r.direction && it.amountMinor==r.paidMinor &&
                        it.toAccountId==null && sameRecorder(it,ledger)
                }
            rememberDraft=key==null && prior==null && old==null
            val draft=if(prior==null)checked else checked.copy(likelyDuplicateOf=prior.id,
                sources=mergeSources(checked,input.channel,CaptureEntryPolicy.WEAK_REVIEW_SOURCE))
            if(draft!=old)db.autoDraftDao().upsert(draft)
            Outcome.Drafted(draft.id,"银行明细，请逐笔核对")
        }
        if(rememberDraft && result is Outcome.Drafted)
            autoStore.markTxnIdSeen(fp,input.occurredAt,result.draftId)
        return result
    }

    private suspend fun pendingAlipayReceipt(
        input:CaptureInput, receiptKeys:List<String>, ledgerId:String, accountId:String?,
        incomingKey:String?, text:String, parseText:(String)->LocalTextParser.LocalParseResult?,
        walletEvidence:ReceiptEvidence.Assessment?, originalCurrency:String?
    ):AutoDraftEntity? {
        val pkg=AlipayPaymentResult.PACKAGE
        val channel=input.channel
        val now=input.occurredAt
        // The pending queue survives expiry of the in-memory receipt index.
        // Reopen only the exact normalized bank receipt, never match on amount
        // or time alone. Leave previous user edits and old drafts intact.
        if(kapi.core.auto.AlipayRefundReceipt.REVIEW in text) {
            val parsed=parseText(text)
            val amount=parsed?.best?.amountMinor
            if(amount!=null && parsed.direction.name=="INCOME") {
                val normalized=ReceiptEvidence.normalize(text)
                val existingRefund=db.autoDraftDao().forLedger(ledgerId).firstOrNull { d ->
                    d.ledgerId==ledgerId && d.amountMinor==amount && d.direction=="INCOME" &&
                        d.source==channel.name && CaptureEntryPolicy.bankRefund(d) && d.restoreTxnId==null &&
                        LedgerDedupe.compatibleAccount(accountId,d.accountId) &&
                        ReceiptEvidence.normalize(d.rawText.orEmpty().substringBefore(RAW_SEPARATOR))==normalized
                }
                if(existingRefund!=null)return existingRefund
            }
        }
        // Older versions indexed the entire changing page. Reuse a strictly
        // matching pending draft without rewriting user edits or deleting aliases.
        if(input.currencyConversionJson==null &&
            input.checkoutFlowId==null && incomingKey==null &&
            receiptKeys.any {it.startsWith("ali-section/") || it.startsWith("ali-collection/")}) {
            val collection=receiptKeys.first().startsWith("ali-collection/")
            fun sectionOf(value:String)=if(collection)kapi.core.auto.WalletOcrPolicy.collectionSection(pkg,value.substringBefore(RAW_SEPARATOR))
                else alipaySection(value)
            val section=sectionOf(text)
            val p=parseText(text)
            if(section!=null && p!=null) {
                val time=kapi.core.auto.TransactionTime.resolve(text,now,p.direction.name)
                // For migrated drafts compare original evidence, not a short-lived
                // screen cache. Preserve prior edits and never delete other drafts.
                val found=db.autoDraftDao().forLedger(ledgerId).asSequence().filter {
                    it.originPackage==pkg && it.ledgerId==ledgerId && it.source==channel.name &&
                        it.amountMinor==p.best?.amountMinor && it.direction==p.direction.name && it.restoreTxnId==null &&
                        it.currencyConversionJson==null && LedgerDedupe.compatibleAccount(accountId,it.accountId) &&
                        PaymentId.importIdentity(it.rawText.orEmpty())==null &&
                        sectionOf(it.rawText.orEmpty())==section &&
                        kapi.core.auto.TransactionTime.resolve(it.rawText.orEmpty().substringBefore(RAW_SEPARATOR),now,it.direction).selectedAt==time.selectedAt
                }.maxByOrNull {it.createdAt}
                if(found!=null)return found
            }
        }
        // Some settled bills show a transaction description and only the
        // creation time. That time cannot prove payment. Reopen a unique,
        // identical pending screen without adding evidence or posting it.
        if (pkg == AlipayPaymentResult.PACKAGE && channel == AutoBook.CaptureChannel.A11Y &&
            incomingKey == null && PaymentId.authoritative(text) == null &&
            originalCurrency == null && input.checkoutFlowId == null && input.nativePaymentVisitId == null &&
            walletEvidence?.detail == true && !walletEvidence.completion && walletEvidence.canPrompt &&
            text.length < MAX_RAW && "付款方式" in text && "交易成功" in text) {
            val clock = walletEvidence.time
            val interpretation = walletEvidence.parsed
            val item = interpretation?.best
            if (clock != null && !clock.malformed && clock.precision == "SECOND" &&
                clock.source in setOf("CREATION", "PAYMENT") && interpretation != null && clock.selectedAt == interpretation.occurredAt &&
                interpretation.direction.name == "EXPENSE" && !interpretation.amountConflict &&
                item != null && item.amountMinor > 0 && !item.merchant.isNullOrBlank()) {
                val account = resolvePaymentAccount(text, pkg)
                val prior = db.autoDraftDao().nearMisses(ledgerId, account, item.amountMinor, "EXPENSE",
                    clock.selectedAt, clock.selectedAt).singleOrNull { d ->
                    d.originPackage == pkg && d.source == channel.name && d.accountId == account &&
                        d.restoreTxnId == null && d.currencyConversionJson == null &&
                        d.merchant == item.merchant && d.rawText == text
                }
                if (prior != null) return prior
            }
        }
        return null
    }

    private suspend fun decide(input:CaptureInput,receiptKeys:List<String>,
        parseText:(String)->LocalTextParser.LocalParseResult?,
        evidenceFor:(String)->ReceiptEvidence.Assessment):Outcome {
        val now = input.occurredAt
        val channel = input.channel

        // 1. 开关与白名单
        if (!channelOn(channel)) return Outcome.Ignored("用户在设置里关了这一条通路")
        val pkg = input.originPackage
        if (pkg == null) return Outcome.Ignored("读不到来源 App 包名")
        if (pkg !in autoStore.watchedPackages) return Outcome.Ignored("$pkg 不在监听名单里")

        val sourceText = input.rawText ?: return Outcome.Ignored("没有文字")
        if (pkg in BankReceipt.packages) {
            if (channel!=AutoBook.CaptureChannel.A11Y || input.currencyConversionJson!=null)
                return Outcome.Ignored("仅处理银行本机单笔明细")
            val receipt=BankReceipt.read(pkg,sourceText) ?: return Outcome.Ignored("银行单笔明细证据不足")
            return bankCapture(input,receipt)
        }
        val walletInput=channel==AutoBook.CaptureChannel.A11Y && pkg in kapi.core.auto.WalletOcrPolicy.packages
        val rawInput=if(walletInput)kapi.core.auto.AlipayRefundReceipt.canonical(pkg,sourceText) ?: sourceText
            else kapi.core.auto.MeituanOrder.completedRefund(pkg,sourceText) ?: sourceText
        val raw=if(walletInput)kapi.core.auto.ReceiptEvidence.normalize(rawInput) else rawInput
        val rawAssessment=if(walletInput)evidenceFor(rawInput) else null
        if(rawAssessment?.reason in setOf(kapi.core.auto.ReceiptEvidence.Reason.NOT_SETTLED,
                kapi.core.auto.ReceiptEvidence.Reason.SETTLEMENT_CONFLICT,kapi.core.auto.ReceiptEvidence.Reason.AUTHENTICATION))
            return Outcome.Ignored("付款状态未确认或存在冲突")
        if(rawAssessment!=null && !input.receiptNativeEvidence.isNullOrBlank()) {
            kapi.core.auto.ReceiptEvidence.conflict(evidenceFor(input.receiptNativeEvidence),rawAssessment)?.let {
                return Outcome.Ignored("同一页面的读屏与截图证据存在冲突：${it.name}")
            }
        }
        kapi.core.auto.ReceiptSettlement.problem(raw)?.let {return Outcome.Ignored(it)}
        if(input.currencyConversionJson==null) kapi.core.auto.ForeignReceipt.review(raw,input.occurredAt)?.let {
            if(rawAssessment!=null && !rawAssessment.canPrompt)return Outcome.Ignored("外币账单证据不足：${rawAssessment.reason.name}")
            rawAssessment?.let {e->kapi.ledger.diagnostics.CaptureDiagnostics.evidence(e,"PIPELINE")}
            return currencyReview(input,it,rawAssessment)
        }
        val commerce = if(pkg in CommerceOrder.PACKAGES) CommerceOrder.read(pkg,raw) else null
        if(pkg in CommerceOrder.PACKAGES && commerce?.canonicalText() == null) return Outcome.Ignored("电商页面缺少已付款单笔订单字段")
        val text = if (commerce != null) {
            repository.ensureSeeded()
            commerce.canonicalText()!!
        } else if (pkg == kapi.core.auto.MeituanOrder.PACKAGE) {
            val detail = kapi.core.auto.MeituanOrder.read(raw)
                ?: return Outcome.Ignored("美团页面缺少已支付单笔订单字段")
            // 升级后服务可能先于首页启动；确认窗分类必须已包含新的细类。
            repository.ensureSeeded()
            detail.canonicalText()
        } else if (pkg == kapi.core.auto.AlipayPaymentResult.PACKAGE && channel == AutoBook.CaptureChannel.A11Y) {
            kapi.core.auto.WalletPaymentCompletion.read(pkg,raw)?.canonicalText ?: raw
        } else if (pkg == kapi.core.auto.WechatPaymentResult.PACKAGE && channel == AutoBook.CaptureChannel.A11Y) {
            kapi.core.auto.WalletRefundReceipt.read(raw)?.text ?: kapi.core.auto.PeerPaymentReceipt.read(raw)?.text ?: kapi.core.auto.WalletPaymentCompletion.read(pkg,raw)?.canonicalText ?: raw
        } else raw

        val walletEvidence = if (walletInput) {
            rawAssessment?.takeIf { it.reason == ReceiptEvidence.Reason.AMOUNT_CONFLICT ||
                it.reason == ReceiptEvidence.Reason.DIRECTION_CONFLICT } ?: evidenceFor(if (text == raw) rawInput else text)
        } else null
        walletEvidence?.let {assessment->
            kapi.ledger.diagnostics.CaptureDiagnostics.evidence(assessment,"PIPELINE")
            input.receiptNativeEvidence?.takeIf {it.isNotBlank()}?.let {native->
                kapi.core.auto.ReceiptEvidence.conflict(evidenceFor(native),assessment)?.let {conflict->
                    return Outcome.Ignored("同一页面的读屏与截图证据存在冲突：${conflict.name}")
                }
            }
        }
        // 必须在重复判定前验证页面；否则非账单屏也可能触发「已记录」悬浮窗。
        if (channel == AutoBook.CaptureChannel.A11Y) {
            val shortCheckoutResult = pkg == CheckoutFlow.WECHAT && input.checkoutFlowId != null &&
                PaymentLink.isCheckoutResult(text)
            ((walletEvidence?.gate ?: kapi.core.auto.WalletPageRules.evaluate(pkg,text).verdict) as? PaymentGate.Verdict.NotPayment)?.let {
                if (!shortCheckoutResult) return Outcome.Ignored(it.why)
            }
        }

        val interpretation=walletEvidence?.parsed ?: parseText(text)
        if(interpretation?.amountConflict==true) {
            // Only a firmly settled, single receipt may be held for manual review.
            // Never pick a candidate, mark it processed or create a transaction.
            val strong = if(walletInput) walletEvidence?.canPrompt==true &&
                walletEvidence.reason==ReceiptEvidence.Reason.AMOUNT_CONFLICT
            else PaymentId.authoritative(text)!=null &&
                text.lineSequence().any(PaymentGate::isSettledStatusLine) &&
                (kapi.core.auto.PaymentShape.inspect(text.lines().map {kapi.core.auto.PaymentShape.Node(it)}) is
                    kapi.core.auto.PaymentShape.Verdict.OneTransaction)
            if(!strong)return Outcome.Ignored("金额证据矛盾，不能确认一笔已完成交易")
            val ledger=repository.defaultLedgerId()
            val fp="amount-review/"+captureKey(input,text,ledger,"UNKNOWN")
            db.autoDraftDao().newestByFingerprint(ledger,fp)?.let {
                return Outcome.Drafted(it.id,"实付金额有冲突，请逐笔核对")
            }
            val draft=AutoDraftEntity(
                id=UUID.randomUUID().toString(),ledgerId=ledger,amountMinor=0L,direction="UNKNOWN",
                occurredAt=interpretation.occurredAt,merchant=interpretation.merchant,accountId=resolvePaymentAccount(text,pkg,allowGuess=false),
                source=channel.name,confidence=interpretation.confidence,fingerprint=fp,createdAt=System.currentTimeMillis(),
                originPackage=pkg,rawText=(ReceiptEvidence.AMOUNT_REVIEW_TAG+text).take(MAX_RAW),sources=channel.name,evidenceCount=1,
            )
            db.autoDraftDao().upsert(draft)
            return Outcome.Drafted(draft.id,"实付金额有冲突，请逐笔核对")
        }

        // Frozen foreign identity survives revised reference quotes. Only the same
        // original currency/amount, named merchant and exact explicit payment time
        // may match; an amount or a reading-clock coincidence is insufficient.
        val automaticCny=if(input.currencyConversionJson==null)kapi.core.auto.ForeignReceipt.automaticCny(raw,input.occurredAt) else null
        val originalCurrency=input.currencyConversionJson ?: automaticCny?.encode() ?: text.takeIf {listOf("标价","原价","原币金额","商品原价").any(it::contains)}?.let {value->
            parseText(value)?.best?.let {kapi.core.auto.ForeignReceipt.fromSettlement(value,it.amountMinor,it.occurredAt)?.encode()}
        }
        originalCurrency?.let {encoded->
            val fx=kapi.core.llm.CurrencyConversion.decode(encoded)?.let {runCatching {it.validate()}.getOrNull()}
            val parsed=parseText(text)
            val time=parsed?.let {kapi.core.auto.TransactionTime.resolve(text,input.occurredAt,it.direction.name)}
            val name=parsed?.merchant?.takeIf {it.isNotBlank()}
            val union=if(pkg==kapi.core.auto.UnionPayReceipt.PACKAGE)kapi.core.auto.UnionPayReceipt.read(text) else null
            // Only a fully reconciled order can match a network view on its
            // exact second. Its creation time still needs payment-time review.
            if(fx!=null && name!=null && time!=null && !time.requiresReview &&
                (time.paidAt!=null || union!=null && time.createdAt==union.paidAt && fx.currency=="CNY")) {
                fun matchesUnion(prior:String?):Boolean =
                    union==null || kapi.core.auto.UnionPayReceipt.read(prior.orEmpty())?.let(union::sameDebit)==true
                val ledger=repository.defaultLedgerId();val direction=parsed.direction.name
                val incoming=PaymentId.importIdentity(text)
                val knownAccount=resolvePaymentAccount(text,pkg,allowGuess=false)
                fun same(value:String?,base:Long,previousKey:String?):Boolean {
                    if(incoming!=null && previousKey!=null && incoming!=previousKey)return false
                    val prior=kapi.core.llm.CurrencyConversion.decode(value)?.let {runCatching {it.validate(base)}.getOrNull()} ?: return false
                    return prior.currency==fx.currency && prior.originalAmount.toBigDecimal().compareTo(fx.originalAmount.toBigDecimal())==0
                }
                val posted=db.txnDao().foreignIdentityCandidates(ledger,name,time.selectedAt,direction).filter {sameRecorder(it,ledger) && LedgerDedupe.compatibleAccount(knownAccount,it.accountId) &&
                    same(it.currencyConversionJson,it.amountMinor,LedgerDedupe.identity(it.externalKey,it.note))}
                if(posted.size==1)return Outcome.Ignored("相同原币交易已入账，保留已确认汇率",duplicate=true,duplicateOf=posted.single().id)
                // An earlier build may have left this exact receipt at amount=0
                // for currency review. Enrich that row; never create a second one
                // or overwrite a user's currency/amount/account/category edits.
                if(automaticCny!=null) {
                    val unresolved=db.autoDraftDao().observeAll().first().filter {d->
                        d.ledgerId==ledger && d.originPackage==pkg && d.direction==direction && d.occurredAt==time.selectedAt &&
                            d.merchant==name && d.amountMinor==0L && d.currencyConversionJson==null && matchesUnion(d.rawText) &&
                            LedgerDedupe.compatibleAccount(knownAccount,d.accountId) &&
                            (incoming==null || PaymentId.importIdentity(d.rawText.orEmpty()).let {it==null || it==incoming}) &&
                            kapi.core.auto.ForeignReceipt.automaticCny(d.rawText.orEmpty(),input.occurredAt)?.let {old->
                                old.originalAmount.toBigDecimal().compareTo(fx.originalAmount.toBigDecimal())==0
                            }==true
                    }
                    if(unresolved.size==1) {
                        val old=unresolved.single()
                        val enriched=db.withTransaction {
                            val fresh=db.autoDraftDao().byId(old.id) ?: return@withTransaction null
                            if(fresh!=old)return@withTransaction null
                            db.autoDraftDao().upsert(fresh.copy(amountMinor=fx.baseAmountMinor,currencyConversionJson=fx.encode()))
                            fresh
                        }
                        if(enriched!=null)return Outcome.Merged(enriched.id,enriched.sources)
                        return Outcome.Ignored("待确认记录刚被修改，请重新核对",retryable=true)
                    }
                }
                val pending=db.autoDraftDao().foreignIdentityCandidates(ledger,name,time.selectedAt,direction).filter { LedgerDedupe.compatibleAccount(knownAccount,it.accountId) &&
                    matchesUnion(it.rawText) && same(it.currencyConversionJson,it.amountMinor,PaymentId.importIdentity(it.rawText.orEmpty())) }
                if(pending.size==1) {
                    val existing=pending.single()
                    if(union!=null)autoStore.rememberPurpose(existing,union)
                    return Outcome.Merged(existing.id,existing.sources)
                }
            }
        }
        // 2. 指纹去重——**只查询，不落戳**。落戳推迟到真正产出记录之后：
        // 旧版在门检之前落戳，被门拒掉的页面也留 90 天戳——加载态误杀时代的
        // 微信转账页，门修好后同一笔永远录不进来（2026-10-02 -1200 现场实证）。
        // 误杀期间页面被门丢弃不留痕；门修好后的第一次读取正常建稿并落戳，
        // 后续重开由本查询挡掉。同一页短时间内的多次读取由第 5 步同源合并兜住。
        //
        // 账单详情页上带平台交易号时**改用交易号去重**，而且换的是两样东西：
        // 判据（硬 ID 而非文本哈希）和窗口（90 天而非 3 分钟）。理由见
        // [kapi.core.auto.PaymentId] 的类注释——文本指纹把交易号本身抹成了 `#`，
        // 用户隔几天再点开同一笔账单就会多一条重复记录。
        val payId = PaymentId.authoritative(text)
        val ledgerId = repository.defaultLedgerId()
        val incomingKey = PaymentId.importIdentity(text)
        val accountId = resolvePaymentAccount(text,pkg,allowGuess=false)
        val fingerprint = captureKey(input,text,ledgerId,parseText(text)?.direction?.name ?: "EXPENSE")
        val prefixCandidate by lazy { walletEvidence?.takeIf { it.packageName==CheckoutFlow.WECHAT &&
            it.merchantProof!=null && it.identity?.provider?.startsWith("WECHAT_TXN:4")==true } }
        val merchantMarker=when {
            walletEvidence==null -> null
            kapi.core.auto.MerchantConsensus.OCR_REVIEW in sourceText -> CaptureEntryPolicy.DISPUTED_MERCHANT
            walletEvidence.merchantProof?.retry==true -> CaptureEntryPolicy.WEAK_MERCHANT
            else -> null
        }
        // Only after normal deduplication has selected a draft. Older OCR copied
        // the navigation tabs into the payee. A platform is still a review hint,
        // never a verified shop or permission to post. Keep the original evidence.
        suspend fun reopenWechatTab(old:AutoDraftEntity):Outcome? {
            if(pkg!=CheckoutFlow.WECHAT || old.originPackage!=pkg || old.ledgerId!=ledgerId)return null
            val receipt=walletEvidence ?: return null
            val name=receipt.fact(ReceiptEvidence.Field.MERCHANT).value
            val repairing=MerchantName.isDetailNavigationRow(old.merchant.orEmpty())
            val review=Outcome.Drafted(old.id,"沿用待确认草稿，请核对商户")
            // A restore draft can outlive both caches. Never rebuild it from a
            // second OCR pass on a possibly truncated transaction number.
            val platform=name!=null && MerchantName.platform(name)!=null && input.checkoutFlowId==null
            if(!repairing || !platform) {
                if(old.restoreTxnId==null || incomingKey==null ||
                    PaymentId.authoritative(old.rawText.orEmpty())?.key!=incomingKey)return null
                val short=kapi.core.auto.WalletOcrPolicy.shortWechatNumber(incomingKey)
                // Do not rewrite the wallet, evidence or timestamp on every re-read.
                if (!short && !platform && channel==AutoBook.CaptureChannel.A11Y &&
                    input.checkoutFlowId==null && input.currencyConversionJson==null &&
                    CaptureEntryPolicy.merchantDisputed(old) && CaptureEntryPolicy.manualProof(old)!=null) {
                    val row=db.txnDao().byExternalKey(ledgerId,incomingKey,old.direction)
                    if(row?.deleted!=true || row.id!=old.restoreTxnId || row.amountMinor!=old.amountMinor ||
                        row.toAccountId!=null || row.refundOfId!=null || old.merchant!=name ||
                        !receipt.strictDetailProof || receipt.identity!=ReceiptEvidence.Identity(incomingKey,old.direction) ||
                        old.amountMinor!=receipt.parsed?.best?.amountMinor || old.occurredAt!=receipt.time?.selectedAt ||
                        !LedgerDedupe.compatibleAccount(old.accountId,accountId) ||
                        db.autoDraftDao().newestForRestore(ledgerId,row.id)?.id!=old.id)
                        return Outcome.Ignored("交易证据不一致，保留原草稿")
                    return Outcome.Drafted(old.id,"沿用原待确认草稿")
                }
                if(!short && !(platform && old.merchant==name && CaptureEntryPolicy.needsIndividualReview(old)))return null
                val linked=db.txnDao().byExternalKey(ledgerId,incomingKey,old.direction)
                if(linked?.deleted!=true || linked.id!=old.restoreTxnId)return null
                if(!platform || old.merchant!=name || !CaptureEntryPolicy.needsIndividualReview(old) ||
                    old.amountMinor!=receipt.parsed?.best?.amountMinor || old.direction!=receipt.parsed?.direction?.name ||
                    old.occurredAt!=receipt.time?.selectedAt)return Outcome.Ignored("商户或凭证需要核对，保留原草稿")
                return review
            }
            // Never send an unmarked, unrepairable navigation label to quick save.
            val keep=if(CaptureEntryPolicy.needsIndividualReview(old))review else
                Outcome.Ignored("商户证据不一致，原草稿留待核对")
            if(channel!=AutoBook.CaptureChannel.A11Y || old.source!=channel.name ||
                old.direction!="EXPENSE" || old.amountMinor<=0 ||
                old.likelyDuplicateOf!=null || CaptureEntryPolicy.weakMatch(old) ||
                CaptureEntryPolicy.merchantChosen(old) || CaptureEntryPolicy.merchantDisputed(old) ||
                old.sources.split(',').any { it.trim().startsWith("MANUAL_") || it.trim()==CaptureEntryPolicy.HISTORY } ||
                PaymentLink.needsReview(old.rawText) || merchantMarker==CaptureEntryPolicy.DISPUTED_MERCHANT ||
                input.currencyConversionJson!=null || old.currencyConversionJson!=originalCurrency ||
                !LedgerDedupe.compatibleAccount(accountId,old.accountId))return keep
            val key=incomingKey ?: return keep
            if(payId?.key!=key)return keep
            val original=old.rawText.orEmpty().substringBefore(RAW_SEPARATOR)
            if(PaymentId.authoritative(original)?.key!=key)return keep
            val prior=evidenceFor(withoutCopiedTab(original,old.merchant.orEmpty()))
            // A 27-digit OCR read may be truncated. Never compare prefixes.
            // Only the exact same single receipt can refresh this matched row.
            if(!FULL_WECHAT_PAYMENT.matches(key) &&
                (!kapi.core.auto.WalletOcrPolicy.shortWechatNumber(key) ||
                    original!=old.rawText || prior.text!=receipt.text))return keep
            fun agrees(e:ReceiptEvidence.Assessment):Boolean {
                val time=e.time ?: return false
                val merchant=e.fact(ReceiptEvidence.Field.MERCHANT)
                return e.verdict==ReceiptEvidence.Verdict.READY && e.strictDetailProof && !e.completion &&
                    e.identity==ReceiptEvidence.Identity(key,old.direction) &&
                    e.parsed?.best?.amountMinor==old.amountMinor &&
                    time.source=="PAYMENT" && time.precision=="SECOND" && time.selectedAt==old.occurredAt &&
                    e.fact(ReceiptEvidence.Field.ACCOUNT).confidence==ReceiptEvidence.Confidence.VERIFIED &&
                    merchant.confidence==ReceiptEvidence.Confidence.VERIFIED && merchant.value==name &&
                    e.text.lineSequence().any { it==name }
            }
            if(!agrees(receipt) || !agrees(prior) || ReceiptEvidence.conflict(prior,receipt)!=null ||
                prior.fact(ReceiptEvidence.Field.ACCOUNT)!=receipt.fact(ReceiptEvidence.Field.ACCOUNT) ||
                prior.fact(ReceiptEvidence.Field.ORIGINAL_AMOUNT)!=receipt.fact(ReceiptEvidence.Field.ORIGINAL_AMOUNT))return keep
            return db.withTransaction {
                val posted=db.txnDao().byExternalKey(ledgerId,key,old.direction)
                if(posted!=null && !posted.deleted)return@withTransaction Outcome.Ignored("相同支付单号已记录",duplicate=true,duplicateOf=posted.id)
                // Reopening a deleted receipt is a request to review the same draft,
                // not to restore the transaction. The tombstone and link must agree.
                if(posted?.id!=old.restoreTxnId || posted!=null && (posted.toAccountId!=null ||
                    posted.amountMinor!=old.amountMinor || db.autoDraftDao().newestForRestore(ledgerId,posted.id)?.id!=old.id))
                    return@withTransaction keep
                val updated=old.copy(merchant=name,sources=mergeSources(old,channel,CaptureEntryPolicy.WEAK_MERCHANT))
                if(refreshUnreviewedDraft(old,updated)==updated)review else
                    Outcome.Ignored("草稿已在别处处理",retryable=true)
            }
        }
        // A cached draft may predate a new posting or OCR disagreement. Do not repeat
        // the nearby query for new drafts, nor assume a preselected account is proven.
        suspend fun reviewExisting(old:AutoDraftEntity):AutoDraftEntity {
            val receipt=walletEvidence ?: return old
            val parsed=receipt.parsed ?: return old
            if(!receipt.canPrompt || !receipt.detail || receipt.merchantProof==null ||
                old.originPackage!=pkg || old.ledgerId!=ledgerId || old.direction!=parsed.direction.name ||
                old.amountMinor!=parsed.best?.amountMinor || CaptureEntryPolicy.merchantChosen(old) ||
                old.currencyConversionJson!=null || input.currencyConversionJson!=null ||
                input.checkoutFlowId!=null)return old
            val time=receipt.time
            // A dismissed duplicate may have marked its surviving peer for
            // comparison. Re-evaluate only the very same verified top-up,
            // retaining every user edit and any still-ambiguous evidence.
            if (pkg==AlipayPaymentResult.PACKAGE && CaptureEntryPolicy.weakMatch(old) &&
                old.likelyDuplicateOf==null && old.restoreTxnId==null && old.merchant==parsed.merchant &&
                incomingKey==null && old.source==channel.name && merchantMarker==null &&
                time?.precision=="SECOND" && !time.requiresReview && time.selectedAt==old.occurredAt &&
                "充值号码" in receipt.text && !PaymentLink.needsReview(old.rawText)) {
                val section=kapi.core.auto.ReceiptAmountBreakdown.rechargeSection(receipt.text)
                if (section!=null && section==alipaySection(old.rawText.orEmpty())) {
                    val span=AutoBook.CROSS_SOURCE_WINDOW_MS
                    return db.withTransaction {
                        val at=old.occurredAt
                        if (db.autoDraftDao().nearMisses(ledgerId,null,old.amountMinor,old.direction,at-span,at+span).any { it.id!=old.id } ||
                            db.txnDao().sameAmountNear(ledgerId,null,old.amountMinor,old.direction,at-span,at+span+1).isNotEmpty() ||
                            postedReviewTargets(ledgerId,accountId,old.amountMinor,old.direction,at,
                                incomingKey,parsed.merchant,text,now,pkg,prefixCandidate,receipt).isNotEmpty())
                            return@withTransaction old
                        val retained=old.sources.split(',').filterNot { it.trim()==CaptureEntryPolicy.WEAK_REVIEW_SOURCE }
                        refreshUnreviewedDraft(old,old.copy(sources=retained.joinToString(","))) ?: old
                    }
                }
            }
            val targets=if(old.likelyDuplicateOf==null && !CaptureEntryPolicy.weakMatch(old) && old.restoreTxnId==null &&
                time?.precision=="SECOND" && !time.requiresReview && time.selectedAt==old.occurredAt)
                postedReviewTargets(ledgerId,accountId,old.amountMinor,old.direction,old.occurredAt,
                    incomingKey,parsed.merchant,text,now,pkg,prefixCandidate,receipt)
            else emptyList()
            if(merchantMarker==null && targets.isEmpty())return old
            val updated=old.copy(likelyDuplicateOf=old.likelyDuplicateOf ?: targets.singleOrNull(),
                sources=mergeSources(old,channel,merchantMarker,
                    CaptureEntryPolicy.WEAK_REVIEW_SOURCE.takeIf {targets.isNotEmpty()}))
            if(updated==old)return old
            return refreshUnreviewedDraft(old,updated) ?: old
        }
        fun compatibleTxn(row:kapi.ledger.data.TxnEntity):Boolean =
            row.ledgerId==ledgerId && LedgerDedupe.compatibleIdentity(incomingKey,LedgerDedupe.identity(row.externalKey,row.note))
        fun compatibleDraft(draft:AutoDraftEntity):Boolean {
            if(draft.ledgerId!=ledgerId)return false
            val previous=PaymentId.importIdentity(draft.rawText.orEmpty())
            if(LedgerDedupe.compatibleIdentity(incomingKey,previous))return true
            // An explicit PDD order -> payment visit adds a second identifier.
            // Never replace one wallet transaction number with a different one.
            if(pkg!=CommerceOrder.PDD || draft.originPackage!=pkg || commerce?.kind!=PaymentId.Kind.PDD_ORDER ||
                commerce.providerId?.kind!=PaymentId.Kind.PDD_TXN || incomingKey!=commerce.providerId?.key ||
                previous!="PDD_ORDER:"+commerce.id || draft.direction!="EXPENSE" || draft.amountMinor!=commerce.amount ||
                draft.currencyConversionJson!=null || PaymentLink.needsReview(draft.rawText))return false
            val prior=CommerceOrder.read(pkg,draft.rawText.orEmpty()) ?: return false
            val created=prior.time?.let(PaymentLink::timestamp) ?: return false
            val paid=PaymentLink.paidTime(text) ?: return false
            return prior.timeSource=="下单时间" && prior.method=="多多支付" && paid-created in 0..180_000 &&
                prior.merchant==commerce.merchant && prior.providerId==null
        }
        fun weakCompatible(row:kapi.ledger.data.TxnEntity):Boolean =
            compatibleTxn(row) && LedgerDedupe.compatibleAccount(accountId,row.accountId)
        var deletedReceiptId: String? = null
        reopenWechatReview(input,text,ledgerId,incomingKey,accountId,walletEvidence,::reviewExisting,evidenceFor)?.let { return it }
        for(key in receiptKeys) {
            // A pending transfer outlives the screen cache. A fingerprint only
            // selects a candidate. Its original receipt must prove the full key.
            val peerDetail=key.startsWith("peer-detail/")
            val id=autoStore.seenTxnId(LedgerDedupe.cacheKey(ledgerId,key))?.txnId
                ?: if (peerDetail) db.autoDraftDao().newestByFingerprint(ledgerId,fingerprint)?.id else null
            if(id!=null) {
                val parsed=parseText(text)
                val time=kapi.core.auto.TransactionTime.resolve(text,now,parsed?.direction?.name ?: "EXPENSE")
                val row=db.txnDao().byId(id)
                if(row!=null && compatibleTxn(row)) {
                    // The durable key describes original receipt evidence, not mutable user fields.
                    if(!row.deleted)return Outcome.Ignored("同次账单识别证据已关联入账记录",duplicate=true,duplicateOf=id)
                    if(row.amountMinor==parsed?.best?.amountMinor && row.direction==parsed.direction.name && row.occurredAt==time.selectedAt)deletedReceiptId=id
                }
                val draft=db.autoDraftDao().byId(id)
                val sourceProof=draft?.rawText?.let {walletReceiptEvidence(input,it)}
                val sectionKey=key.startsWith("ali-section/") || key.startsWith("ali-collection/") || peerDetail
                if(draft!=null && compatibleDraft(draft) && draft.originPackage==pkg &&
                    (!sectionKey || (draft.source==channel.name && draft.currencyConversionJson==null &&
                        draft.restoreTxnId==null && LedgerDedupe.compatibleAccount(accountId,draft.accountId) && sourceProof?.key==key)) &&
                    (maxOf(now,System.currentTimeMillis())-draft.createdAt in 0 until DRAFT_ALIVE_MS ||
                        ((peerDetail || CaptureEntryPolicy.bankRefund(draft)) && sourceProof?.key==key)) &&
                    sourceProof!=null && sourceProof.amount!=null && parsed!=null && sourceProof.amount==parsed.best?.amountMinor && sourceProof.direction==parsed.direction.name && sourceProof.paidAt==time.selectedAt) {
                    reopenWechatTab(draft)?.let {return it}
                    val reviewed=reviewExisting(draft)
                    val recovered=correctedWalletMerchant(reviewed,pkg,text,now)
                    val update=walletEvidence?.reviewFields?.contains(kapi.core.auto.ReceiptEvidence.Field.STATUS)==true &&
                        kapi.core.auto.ReceiptEvidence.STATUS_REVIEW_TAG !in text && "部分退款" !in draft.rawText.orEmpty() && draft.amountMinor==sourceProof.amount
                    if(update || recovered!=null)refreshUnreviewedDraft(reviewed,reviewed.copy(merchant=recovered ?: draft.merchant,
                        rawText=if(update || recovered!=null)keepReview(reviewed,text).take(MAX_RAW) else draft.rawText))
                    return Outcome.Drafted(id,"同次账单识别证据沿用待确认草稿")
                }
            }
        }
        if(deletedReceiptId==null && pkg==AlipayPaymentResult.PACKAGE && (receiptKeys.isNotEmpty() || walletEvidence?.detail==true)) {
            val found=pendingAlipayReceipt(input,receiptKeys,ledgerId,accountId,incomingKey,text,parseText,walletEvidence,originalCurrency)
            if(found!=null) {
                if(kapi.core.auto.AlipayRefundReceipt.REVIEW in text && CaptureEntryPolicy.bankRefund(found))
                    return Outcome.Drafted(found.id,"相同退款凭据沿用待确认草稿")
                return Outcome.Drafted(reviewExisting(found).id,"相同交易明细沿用待确认草稿")
            }
        }
        val nativeBaseFingerprint=if(input.nativePaymentVisitId!=null && isNativeResult(pkg,text))
            captureKey(input.copy(nativePaymentVisitId=null),text,ledgerId,parseText(text)?.direction?.name ?: "EXPENSE") else null
        val incomeCapture=parseText(text)?.direction?.name=="INCOME"
        fun providerKey(key:String)=LedgerDedupe.cacheKey(ledgerId,if(incomeCapture) "$key/INCOME" else key)
        val providerTarget=commerce?.providerId?.let { autoStore.seenTxnId(providerKey(it.key))?.txnId }
        val providerTargetAlive=providerTarget!=null && (
            db.txnDao().byId(providerTarget)?.let { !it.deleted && it.ledgerId==ledgerId }==true ||
            db.autoDraftDao().byId(providerTarget)?.let { it.ledgerId==ledgerId && now-it.createdAt < DRAFT_ALIVE_MS }==true)
        // markSeen 带上这笔产出对应的账目 id（草稿路径是草稿 id）——
        // 交易号戳记下"谁产生的"，判重命中时才能检查那笔账是否已被用户删除。
        fun markSeen(txnId: String?) {
            if (payId != null) {
                autoStore.markTxnIdSeen(fingerprint, now, txnId)
                commerce?.providerId?.let { provider ->
                    val previous = autoStore.seenTxnId(providerKey(provider.key))?.txnId
                    if(previous == null || previous == txnId || !providerTargetAlive) autoStore.markTxnIdSeen(providerKey(provider.key),now,txnId)
                }
            }
            else {
                autoStore.markFingerprintSeen(fingerprint, now)
                // 短文本指纹也关联真实产出；短窗口仍由 hasSeenFingerprint 控制。
                autoStore.markTxnIdSeen("fp/$fingerprint", now, txnId)
                nativeBaseFingerprint?.let { autoStore.markTxnIdSeen("native/$it",now,txnId) }
            }
        }
        if(!incomeCapture && commerce?.providerId?.kind==PaymentId.Kind.PDD_TXN && commerce.kind==PaymentId.Kind.PDD_ORDER) {
            val business=autoStore.seenTxnId(fingerprint)?.txnId
            val payment=autoStore.seenTxnId(providerKey(commerce.providerId!!.key))?.txnId
            if(business!=null && payment!=null && business!=payment) {
                val linked=linkPddCollision(business,payment,commerce,text,now)
                if(linked!=null){markSeen(linked.draftId ?: linked.txnId);return linked}
            }
        }
        if (payId != null) {
            // 交易号命中 90 天窗口时，还要看戳关联的那笔**是否还在**：
            // 用户删了账再进同一详情页，应当当作没见过、重新走采集——
            // 否则"删了账也永远不再触发"（2026-10-03 用户实测反馈）。
            // 戳记的可能是账目 id（入账路径）或草稿 id（草稿路径，确认后才
            // 变成账目），两边都要查——只查一边会让另一条路径永远复活。
            val seen = autoStore.seenTxnId(fingerprint)
            // 草稿只在新鲜（30 分钟内）时才算"还活着"。草稿是采集时创建的，
            // 确认/自动入账/用户 ✕ 掉都会删它；**删漏的**（卡片被系统弹窗盖住、
            // 进程被杀这些时刻）会永远留在表里——不设保鲜期的话，用户删了账
            // 它还在替那笔账喊"已记录"（2026-10-04 OPPO 真机：早餐 2.00 草稿
            // 泄漏，删账后详情页永远弹已记录）。
            //
            // **账目和草稿的"活着"语义必须分开**（2026-10-04 OPPO 实测 bug）：
            // 用户进详情页建了稿、没点确认就退出，再进来——戳指向的草稿还
            // 活着，旧逻辑判"已记录"弹卡；可账本里根本没有这笔（草稿只是
            // 待确认），首页查无此账，用户看到的是自相矛盾的两句话。正确的
            // 动作是**把原稿重新端出来**（Drafted）：详细模式确认窗再弹一次
            // （「每次进入详情页都弹」本来就是定稿形态），简约模式直接补入账
            // ——和第一次进来同一个待遇。只有**账目**活着才配喊"已记录"。
            // Upgrades may find an old, unscoped fingerprint in Room; recover the
            // current ledger's pending row even if another ledger last used the old cache key.
            val id = seen?.txnId ?: db.autoDraftDao().newestByFingerprint(ledgerId,fingerprint)?.id
                ?: LedgerDedupe.bareCacheKey(fingerprint).takeUnless { it==fingerprint }
                    ?.let { db.autoDraftDao().newestByFingerprint(ledgerId,it)?.id }
            if (id != null) {
                val cachedTxn = db.txnDao().byId(id)?.takeIf(::compatibleTxn)
                if (cachedTxn?.deleted == true) deletedReceiptId = cachedTxn.id
                val txnAlive = cachedTxn?.deleted == false
                if (txnAlive) {
                    val existing=requireNotNull(cachedTxn)
                    val fresh=parseText(text)
                    if(fresh?.best?.amountMinor==existing.amountMinor && fresh.direction.name==existing.direction) editor.enrichCapturedTime(id,text,now,deviceId())
                    if(commerce?.providerId?.kind==PaymentId.Kind.PDD_TXN) markSeen(id)
                    return Outcome.Ignored(
                        "交易号匹配（${payId.kind.label}），已记账",
                        duplicate = true,
                        duplicateOf = id,
                    )
                }
                val old = db.autoDraftDao().byId(id)?.takeIf {
                    compatibleDraft(it) && now - it.createdAt < DRAFT_ALIVE_MS
                }?.let { draft ->
                    reopenWechatTab(draft)?.let {return it}
                    reviewExisting(draft)
                }
                if (old != null) {
                    if (old.amountMinor==0L && old.currencyConversionJson==null &&
                        kapi.core.auto.ForeignReceipt.review(old.rawText.orEmpty().substringBefore(RAW_SEPARATOR))!=null)
                        return Outcome.Merged(old.id,old.sources)
                    if(CaptureEntryPolicy.merchantChosen(old))return Outcome.Drafted(old.id,"商户已核对，仍需逐笔确认")
                    // Only repair a navigation label or a proven platform placeholder on this exact receipt.
                    // A plausible or manually edited name must survive later reads.
                    val recoveredMerchant=correctedWalletMerchant(old,pkg,text,now)
                    val updatedTime=kapi.core.auto.TransactionTime.resolve(text,now,old.direction)
                    if(!updatedTime.requiresReview && (updatedTime.paidAt!=null || updatedTime.refundAt!=null)) {
                        refreshUnreviewedDraft(old,old.copy(merchant=recoveredMerchant ?: old.merchant,occurredAt=updatedTime.selectedAt,rawText=keepReview(old,text).take(MAX_RAW),
                            note=old.note ?: NoteComposer.compose(text),evidenceCount=old.evidenceCount+1))
                    }
                    if(commerce?.providerId?.kind==PaymentId.Kind.PDD_TXN) {
                        refreshUnreviewedDraft(old,old.copy(rawText=text,occurredAt=PaymentLink.paidTime(text) ?: old.occurredAt,
                            note=NoteComposer.compose(text) ?: old.note,accountId=resolvePaymentAccount(text,pkg) ?: old.accountId,evidenceCount=old.evidenceCount+1))
                        markSeen(id)
                    }
                    if(pkg in CommercePaymentLink.WALLETS) {
                        val amount=parseText(text)?.best?.amountMinor
                        if(amount!=null) commerceRelation(input,text,amount)?.linked?.let { linked ->
                            markSeen(linked.draftId ?: linked.txnId)
                            return linked
                        }
                    }
                    Log.i(TAG, "相同交易号沿用未确认草稿")
                    return Outcome.Drafted(id, "上次未确认，重新弹窗")
                }
                // 戳在但账没了（被删）/草稿已死：落到下面重新采集；
                // 真正产出记录后 markSeen 会覆写旧戳。
            }
        } else if (autoStore.hasSeenFingerprint(fingerprint, now) || nativeBaseFingerprint!=null ||
            (pkg == CheckoutFlow.WECHAT && kapi.core.auto.WechatMerchantPaymentResult.read(text) != null &&
                autoStore.seenTxnId("fp/$fingerprint")?.txnId?.let { id ->
                    db.autoDraftDao().byId(id)?.let { compatibleDraft(it) && now - it.createdAt in 0 until DRAFT_ALIVE_MS }
                } == true)) {
            // A short merchant result has no bill id or paid time. A service reconnect
            // must re-present its still-pending exact draft rather than invent a second
            // payment after the normal fingerprint window. Real bill IDs remain distinct.
            val id = autoStore.seenTxnId("fp/$fingerprint")?.txnId
            if (id != null) {
                val cachedTxn = db.txnDao().byId(id)?.takeIf(::compatibleTxn)
                if (cachedTxn?.deleted == true) deletedReceiptId = cachedTxn.id
                if (cachedTxn?.deleted == false) {
                    return Outcome.Ignored("指纹对应账目已记录", duplicate = true, duplicateOf = id)
                }
                db.autoDraftDao().byId(id)?.takeIf {compatibleDraft(it) &&
                    (nativeBaseFingerprint!=null || now - it.createdAt < DRAFT_ALIVE_MS)}?.let {
                    return Outcome.Drafted(reviewExisting(it).id, "上次未确认，重新弹窗")
                }
            }
            // 草稿已经被丢弃、账目被删除，或旧戳没有关联身份：继续检查数据库，
            // 不能仅凭「读过」就对用户说「已记录」。
        }

        // 3. 支付门
        (PaymentGate.verdict(text) as? PaymentGate.Verdict.NotPayment)?.let {
            return Outcome.Ignored(it.why)
        }

        // 4. 解析
        val reviewedCurrency=walletEvidence?.takeIf {it.parsed?.best?.amountMinor==0L && input.currencyConversionJson!=null}
        val parsed = if(reviewedCurrency!=null) {
            val receipt=kapi.core.auto.ForeignReceipt.review(text,now)
            val fx=kapi.core.llm.CurrencyConversion.decode(input.currencyConversionJson)?.let { runCatching { it.validate() }.getOrNull() }
            if(receipt==null || fx==null || fx.currency !in receipt.candidates ||
                fx.originalAmount.toBigDecimal().compareTo(receipt.amount.toBigDecimal())!=0)
                return Outcome.Ignored("币种或原币金额与核对结果不一致")
            requireNotNull(reviewedCurrency.parsed).copy(amountsMinor=listOf(fx.baseAmountMinor))
        } else interpretation
            ?: return Outcome.Ignored("没解析出金额")
        val originalBest = parsed.best ?: return Outcome.Ignored("没有金额候选")
        val best = if(commerce != null) originalBest.copy(merchant=commerce.merchant) else originalBest

        var nativePending:AutoDraftEntity?=null
        var nativeAccountConflict: String? = null
        // A confirmed native payment result has no id yet. Its canonical fingerprint was
        // redirected to the posted row on confirmation. Bind the first real bill id
        // only with the same merchant/amount and a payment time within 20 seconds.
        // A second different platform id must never reuse that relation.
        if(pkg == CheckoutFlow.WECHAT && payId?.kind == PaymentId.Kind.WECHAT_TXN &&
            parsed.direction.name == "EXPENSE" && !best.merchant.isNullOrBlank()) {
            val receiptText=if(best.merchant!!.startsWith("转账-转给"))
                kapi.core.auto.WechatPaymentResult.Receipt(best.merchant!!.removePrefix("转账-转给"),best.amountMinor).canonicalText()
            else kapi.core.auto.WechatMerchantPaymentResult.Receipt(best.merchant!!,best.amountMinor).canonicalText()
            val resultFp=captureKey(input.copy(nativePaymentVisitId=null),receiptText,ledgerId)
            val seen=autoStore.seenTxnId("native/$resultFp") ?: autoStore.seenTxnId("fp/$resultFp")
            val id=seen?.txnId
            val lines=ScreenFields.collapse(text.lines())
            val paidAt=listOf("转账时间","支付时间").firstNotNullOfOrNull { label ->
                ScreenFields.valueNear(lines,label,ScreenFields.orientation(lines)) { PaymentLink.timestamp(it)!=null }
                    ?.let(PaymentLink::timestamp)
            }
            if(id!=null && paidAt!=null && now>=seen.at && now-seen.at<=AutoBook.CROSS_SOURCE_WINDOW_MS &&
                kotlin.math.abs(paidAt-seen.at)<=AutoBook.SAME_CHANNEL_WINDOW_MS &&
                !autoStore.hasOtherWalletPayment(payId.key,id)) {
                // The canonical result fingerprint and the explicit paid time
                // must both match. Never choose between two indistinguishable visits.
                val span=AutoBook.SAME_CHANNEL_WINDOW_MS
                nativePending=db.autoDraftDao().nearMisses(ledgerId,null,best.amountMinor,"EXPENSE",paidAt-span,paidAt+span)
                    .filter { it.originPackage==pkg && it.merchant==best.merchant &&
                        kapi.core.auto.WalletPaymentCompletion.read(pkg,it.rawText.orEmpty())?.canonicalText==receiptText }
                    .singleOrNull()?.takeIf { d->d.id==id && compatibleDraft(d) &&
                        d.restoreTxnId==null && d.likelyDuplicateOf==null && !CaptureEntryPolicy.needsIndividualReview(d) &&
                        (d.currencyConversionJson==null || kapi.core.llm.CurrencyConversion.decode(d.currencyConversionJson)?.let { fx->
                            fx.kind=="IDENTIFIED" && fx.currency=="CNY" && fx.baseAmountMinor==d.amountMinor
                        }==true) &&
                        !CaptureEntryPolicy.merchantChosen(d) && PaymentId.authoritative(d.rawText.orEmpty())==null &&
                        LedgerDedupe.compatibleAccount(accountId,resolvePaymentAccount(d.rawText.orEmpty(),pkg,allowGuess=false)) }
                val posted=db.txnDao().byId(id)
                if (posted != null && !posted.deleted && compatibleTxn(posted) && sameRecorder(posted,ledgerId) &&
                    posted.amountMinor == best.amountMinor && posted.direction == "EXPENSE" &&
                    posted.merchant == best.merchant && !weakCompatible(posted)) nativeAccountConflict = posted.id
                if(posted!=null && !posted.deleted && weakCompatible(posted) && sameRecorder(posted,ledgerId) && posted.amountMinor==best.amountMinor &&
                    posted.direction=="EXPENSE" && posted.merchant==best.merchant) {
                    editor.enrichCapturedTime(id,text,now,deviceId())
                    markSeen(id)
                    return Outcome.Ignored("支付完成页已确认，账单详情沿用同一笔",duplicate=true,duplicateOf=id)
                }
            }
        }

        // Bind a later Alipay bill id only to the exact native-receipt alias.
        // Require the same payee, amount, account and an explicit paid time within
        // 20 seconds; ambiguous status or a second platform id stays separate.
        if(pkg == AlipayPaymentResult.PACKAGE && payId?.kind == PaymentId.Kind.ALIPAY_TXN &&
            parsed.direction.name == "EXPENSE" && !best.merchant.isNullOrBlank()) {
            val lines=ScreenFields.collapse(text.lines())
            val method=ScreenFields.valueNear(lines,"付款方式",ScreenFields.orientation(lines))
                ?: ScreenFields.valueNear(lines,"支付方式",ScreenFields.orientation(lines))
            val statuses=listOf("支付成功","付款成功","转账成功","交易成功").filter(text::contains)
            val receipt=if(method!=null && statuses.size==1) AlipayPaymentResult.canonicalText(
                "回首页\n完成\n$method\n付款方式\n${best.merchant}\n收款方\n${statuses.single()}￥${java.math.BigDecimal.valueOf(best.amountMinor,2).toPlainString()}") else null
            val seen=receipt?.let { autoStore.seenTxnId("native/"+captureKey(input.copy(nativePaymentVisitId=null),it)) }
            val id=seen?.txnId
            val paidAt=PaymentLink.paidTime(text)
            if(id!=null && paidAt!=null && now>=seen.at && now-seen.at<=AutoBook.CROSS_SOURCE_WINDOW_MS &&
                kotlin.math.abs(paidAt-seen.at)<=AutoBook.SAME_CHANNEL_WINDOW_MS && !autoStore.hasOtherWalletPayment(payId.key,id)) {
                val span = AutoBook.SAME_CHANNEL_WINDOW_MS
                val competing = db.txnDao().sameAmountNear(ledgerId,accountId,best.amountMinor,"EXPENSE",paidAt-span,paidAt+span+1)
                    .any { it.id != id && it.merchant==best.merchant && sameRecorder(it,ledgerId) }
                val possible = listOf(0L,best.amountMinor).flatMap { amount ->
                    db.autoDraftDao().nearMisses(ledgerId,accountId,amount,"EXPENSE",paidAt-span,paidAt+span)
                }.filter { d -> d.originPackage==pkg && d.merchant==best.merchant &&
                    kapi.core.auto.WalletPaymentCompletion.read(pkg,d.rawText.orEmpty())?.canonicalText==receipt }
                val old = possible.singleOrNull()?.takeIf { d ->
                    !competing &&
                    d.id==id && d.accountId==accountId && accountId!=null && d.restoreTxnId==null &&
                    d.likelyDuplicateOf==null && !CaptureEntryPolicy.needsIndividualReview(d) &&
                    d.currencyConversionJson==null && PaymentId.authoritative(d.rawText.orEmpty())==null
                }
                if (old != null && old.amountMinor == 0L) {
                    val fx=kapi.core.auto.ForeignReceipt.review(old.rawText.orEmpty(),old.createdAt)
                    // Carry only verified identity and time. A second amount/status makes the
                    // native currency prompt look like two receipts and prevents review.
                    val stamp=java.time.Instant.ofEpochMilli(paidAt).atZone(java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",java.util.Locale.ROOT))
                    val combined=old.rawText.orEmpty()+RAW_SEPARATOR+"支付时间："+stamp+"\n交易号："+payId.value
                    // Keep the original symbol and the zero placeholder until the user chooses the currency.
                    if (fx!=null && fx.currency==null && "CNY" in fx.candidates &&
                        fx.amount.toBigDecimal().compareTo(java.math.BigDecimal.valueOf(best.amountMinor,2))==0 &&
                        combined.length<=MAX_RAW && PaymentId.importIdentity(combined)==payId.key &&
                        kapi.core.auto.ForeignReceipt.review(combined,old.createdAt)?.let {
                            it.amount==fx.amount && it.currency==null && it.candidates==fx.candidates
                        }==true) {
                        val updated=old.copy(rawText=combined,occurredAt=paidAt,evidenceCount=old.evidenceCount+1)
                        if (refreshUnreviewedDraft(old,updated)!=updated) return Outcome.Ignored("草稿已变化",retryable=true)
                        markSeen(old.id)
                        return Outcome.Merged(old.id,old.sources)
                    }
                } else if (old!=null) nativePending=old
                val posted=db.txnDao().byId(id)
                if(posted!=null && !posted.deleted && compatibleTxn(posted) && sameRecorder(posted,ledgerId) &&
                    !competing && possible.isEmpty() && (posted.currencyConversionJson==null ||
                        kapi.core.llm.CurrencyConversion.decode(posted.currencyConversionJson)?.currency=="CNY") &&
                    posted.amountMinor==best.amountMinor && posted.direction=="EXPENSE" && posted.merchant==best.merchant &&
                    posted.accountId==accountId) {
                    editor.enrichCapturedTime(id,text,now,deviceId());markSeen(id)
                    return Outcome.Ignored("支付完成页已确认，账单详情沿用同一笔",duplicate=true,duplicateOf=id)
                }
            }
        }

        val commerceRelation = if(parsed.direction.name == "EXPENSE") commerceRelation(input,text,best.amountMinor) else null
        commerceRelation?.linked?.let { linked ->
            markSeen(linked.draftId ?: linked.txnId)
            return linked
        }
        if (pkg == CheckoutFlow.WECHAT && input.checkoutFlowId != null && parsed.direction.name == "EXPENSE") {
            mergeWechatFlow(input,text,best.amountMinor)?.let { merged ->
                markSeen(when (merged) {
                    is Outcome.Merged -> merged.draftId
                    is Outcome.Ignored -> merged.duplicateOf
                    else -> null
                })
                return merged
            }
        }
        if (pkg == kapi.core.auto.MeituanOrder.PACKAGE && parsed.direction.name == "EXPENSE") {
            linkMeituan(input, text, best.amountMinor)?.let { linked ->
                markSeen(linked.draftId ?: linked.txnId)
                return linked
            }
        }
        if (pkg == CheckoutFlow.WECHAT && parsed.direction.name == "EXPENSE") {
            linkWechat(text,best.amountMinor)?.let { linked ->
                markSeen(linked.draftId ?: linked.txnId)
                return linked
            }
        }
        val direction = parsed.direction.name
        // Deleted receipts are absent from the active ledger, not an instruction to suppress capture.
        val identified = incomingKey?.let { db.txnDao().byExternalKey(ledgerId,it,direction) }
            ?: deletedReceiptId?.let { db.txnDao().byId(it) }?.takeIf { it.direction==direction && compatibleTxn(it) }
        if (identified != null && !identified.deleted) {
            return Outcome.Ignored("相同支付单号已记录",duplicate=true,duplicateOf=identified.id)
        }
        if (identified?.deleted == true) return reviewDeleted(identified,ledgerId,parsed,best,
            pkg,text,channel,fingerprint,merchantMarker,::reopenWechatTab,::markSeen)

        // A posted row with the same amount and merchant, even on the same day or second,
        // is only a suggestion without confirmed payment identity. Keep both records.
        val matches=if(nativeAccountConflict!=null)listOf(nativeAccountConflict) else if(CaptureEntryPolicy.standard(direction) &&
            pkg !in CommerceOrder.PACKAGES && pkg != kapi.core.auto.MeituanOrder.PACKAGE &&
            input.checkoutFlowId == null && nativeBaseFingerprint==null && commerceRelation?.needsReview != true) {
            postedReviewTargets(ledgerId,accountId,best.amountMinor,direction,parsed.occurredAt,incomingKey,
                best.merchant,text,now,pkg,prefixCandidate,walletEvidence)
        } else truncatedWechatMatches(ledgerId,accountId,prefixCandidate)
        val weakPosted=matches.singleOrNull()
        if(weakPosted!=null && pkg in kapi.core.auto.WalletOcrPolicy.packages)reconcilePostedWalletDraft(input,weakPosted)

        // 4.5 自转账——在合并**之前**分出去
        //
        // 位置是刻意的：放在合并前面，是因为同额同向同窗口的判据分不出
        // 「自己的钱在挪」和「真的花掉了」。账户余额→余额宝 12100 和
        // 别的 12100 支出在那一层长得一模一样，并成一条就是静默丢账。
        //
        // 放在分流前面，是因为它压根不该进"收支"：两端都是自己的钱包，
        // 用户什么都没买（支付宝自己也把这一笔的「计入收支」关着）。
        // 2026-10-01 realme 上它被记成了 `12100 EXPENSE / 商户=None`。
        val own = OwnAccount.judge(text.lines())
        if (own is OwnAccount.Verdict.SelfTransfer) {
            // A reference quote cannot establish the two actual wallet debits.
            // Keep this out of the direct-post path just like other FX captures.
            if(originalCurrency!=null) return Outcome.Ignored("外币账户划转请核对两端实际扣款后手动记录")
            if(kapi.core.auto.TransactionTime.historyNeedsReview(text,"EXPENSE",now)) return Outcome.Ignored("自转账时间不完整，请手动核对")
            return routeRecognizedSelfTransfer(own, best.amountMinor, parsed.occurredAt, ledgerId, text,
                fingerprint, pkg, channel) { markSeen(it) }
        }

        // 5. 跨来源合并
        //
        // 查的窗口必须用 **parsed.occurredAt**，不能用传进来的 event 时间。
        // 两者可能差很远：通知里写"昨天"，而 [LocalTextParser] 在完全读不出
        // 日期时会归到**今天中午**（guessTime 的兜底）。拿 event 时间去查，
        // 存着"今天中午"的候选就落在窗口外，合并永远不成立——同一笔支付
        // 通知栏记一次、读屏再记一次，账凭空翻倍。
        //
        // 一句话：两边比的都必须是**真正存进草稿的那个时刻**。
        // 美团订单号或精确骑行付款字段已判重；同价近时的不同订单不能按金额合并。
        val nearby = if (pkg in CommerceOrder.PACKAGES || pkg == kapi.core.auto.MeituanOrder.PACKAGE || input.checkoutFlowId != null || nativeBaseFingerprint!=null || commerceRelation?.needsReview == true) NearbyDrafts() else findNearbyDrafts(
            amountMinor = best.amountMinor,
            direction = direction,
            at = parsed.occurredAt,
            channel = channel,
            merchant = best.merchant,
            rawText = text,
            originPackage=pkg,
            ledgerId=ledgerId,
            accountId=accountId,
        )
        val existing=nearby.confirmed ?: nativePending?.takeIf { matches.isEmpty() && commerceRelation==null && input.checkoutFlowId==null }
        if (existing != null) {
            reopenWechatTab(existing)?.let {return it}
            return mergeExistingDraft(existing,input,text,parsed,best,payId,walletEvidence,merchantMarker,
                matches.isNotEmpty(),weakPosted,::markSeen)
        }

        val reviewRequired=commerceRelation?.needsReview == true
        val weakOnly=matches.isNotEmpty() || nearby.similar!=null
        nearby.similar?.let { similar ->
            if(!CaptureEntryPolicy.weakMatch(similar))refreshUnreviewedDraft(similar,similar.copy(
                sources=mergeSources(similar,AutoBook.CaptureChannel.from(similar.source),CaptureEntryPolicy.WEAK_REVIEW_SOURCE)))
        }
        val weakTwin = if (pkg == kapi.core.auto.MeituanOrder.PACKAGE && direction == "EXPENSE")
            weakWechatTwin(input,best.amountMinor) else commerceRelation?.reviewId
        val draft = AutoDraftEntity(
            id = UUID.randomUUID().toString(),
            ledgerId = ledgerId,
            amountMinor = best.amountMinor,
            direction = direction,
            occurredAt = parsed.occurredAt,
            merchant = best.merchant,
            note = NoteComposer.compose(text),
            accountId = resolvePaymentAccount(text, pkg),
            source = channel.name,
            confidence = parsed.confidence,
            fingerprint = fingerprint,
            createdAt = System.currentTimeMillis(),
            originPackage = pkg,
            rawText = (if (weakTwin != null || reviewRequired) PaymentLink.REVIEW_PREFIX + (if(commerceRelation?.needsReview == true) "电商跨应用付款\n" else "") + text else text).take(MAX_RAW),
            currencyConversionJson=originalCurrency,
            sources = if(weakOnly) channel.name+","+CaptureEntryPolicy.WEAK_REVIEW_SOURCE else channel.name,
            evidenceCount = 1,
        )

        return routeDraft(draft,input,text,weakOnly,weakTwin,weakPosted,commerceRelation,walletEvidence,::markSeen)
    }

    // Keep draft enrichment separate from candidate selection. The caller
    // has already checked the ledger, receipt identity and any platform links.
    private suspend fun mergeExistingDraft(
        existing:AutoDraftEntity, input:CaptureInput, text:String, parsed:LocalTextParser.LocalParseResult,
        best:kapi.core.llm.TransactionDraft, payId:PaymentId.Id?, walletEvidence:ReceiptEvidence.Assessment?,
        merchantMarker:String?, hasMatches:Boolean, weakPosted:String?, markSeen:(String?) -> Unit,
    ):Outcome {
        val pkg=requireNotNull(input.originPackage)
        val channel=input.channel
        val now=input.occurredAt
        val direction=parsed.direction.name
        if(CaptureEntryPolicy.merchantChosen(existing))return Outcome.Drafted(existing.id,"商户已核对，仍需逐笔确认")
        val nativeWechatDetail = pkg == CheckoutFlow.WECHAT && existing.originPackage == pkg &&
            (kapi.core.auto.WechatPaymentResult.read(existing.rawText.orEmpty()) != null ||
                kapi.core.auto.WechatMerchantPaymentResult.read(existing.rawText.orEmpty()) != null) &&
            payId?.kind == PaymentId.Kind.WECHAT_TXN
        // The same completed screen can return after the short capture
        // cache expires. Repetitions are not independent evidence. Keep
        // distinct variants, since a re-render may supply missing fields.
        val repeated = existing.source==channel.name && existing.originPackage==pkg &&
            existing.rawText.orEmpty().split(RAW_SEPARATOR).any { it==text }
        val merged = existing.copy(
            merchant = correctedWalletMerchant(existing,pkg,text,now) ?: existing.merchant ?:
                best.merchant?.takeIf { walletEvidence?.fact(ReceiptEvidence.Field.MERCHANT)?.confidence==ReceiptEvidence.Confidence.VERIFIED &&
                    ReceiptEvidence.evaluate(pkg,existing.rawText.orEmpty(),now).fact(ReceiptEvidence.Field.MERCHANT).confidence!=ReceiptEvidence.Confidence.CONFLICT },
            sources = mergeSources(existing, channel, merchantMarker,
                CaptureEntryPolicy.WEAK_REVIEW_SOURCE.takeIf {hasMatches}),
            likelyDuplicateOf = existing.likelyDuplicateOf ?: weakPosted,
            evidenceCount = if(repeated) existing.evidenceCount else existing.evidenceCount + 1,
            rawText = if(repeated) existing.rawText else (text.take(MAX_RAW) + RAW_SEPARATOR + existing.rawText.orEmpty()).take(MAX_RAW),
            // 首读可能是半屏（字段还没渲染完），备注合成不出来；后续某次
            // 读到了完整屏就把空备注补上。已有备注绝不被覆盖。
            note = existing.note ?: NoteComposer.compose(text),
            // The success receipt has no funding account/time. Enrich only a matched
            // pending outgoing payment when its real bill fields become available.
            accountId = if(nativeWechatDetail) resolvePaymentAccount(text,pkg) ?: existing.accountId else existing.accountId,
            occurredAt = if(nativeWechatDetail || kapi.core.auto.TransactionTime.resolve(text,now,direction).let { !it.requiresReview && (it.paidAt!=null || it.refundAt!=null) }) parsed.occurredAt else existing.occurredAt,
        )
        val saved=refreshUnreviewedDraft(existing,merged)
            ?: return Outcome.Ignored("草稿已在别处处理",retryable=true)
        if(CaptureEntryPolicy.merchantChosen(saved))return Outcome.Drafted(saved.id,"商户已核对，仍需逐笔确认")
        // 日志要说清是哪种合并。同源合并是"这一屏被读到两次"，
        // 跨源合并是"两条通路都报了同一笔"——排查时看的方向完全不同。
        val kind = if (AutoBook.CaptureChannel.from(existing.source) == channel) {
            "同源近重复"
        } else {
            "跨来源"
        }
        Log.i(TAG, "$kind 合并，证据 ${merged.evidenceCount} 条")
        markSeen(merged.id)
        return Outcome.Merged(merged.id, merged.sources)
    }

    private suspend fun reviewDeleted(identified:kapi.ledger.data.TxnEntity, ledgerId:String,
        parsed:LocalTextParser.LocalParseResult, best:kapi.core.llm.TransactionDraft, pkg:String,
        text:String, channel:AutoBook.CaptureChannel, fingerprint:String, merchantMarker:String?,
        reopenWechatTab:suspend (AutoDraftEntity)->Outcome?, markSeen:(String?)->Unit):Outcome {
        val direction=parsed.direction.name
        // Never restore another ledger, a transfer, or a mismatching receipt automatically.
        if (identified.ledgerId != ledgerId || identified.direction != direction ||
            identified.amountMinor != best.amountMinor || identified.toAccountId != null) {
            return Outcome.Ignored("原账单身份需要在原账本核对")
        }
        val previous = db.autoDraftDao().newestForRestore(ledgerId,identified.id)
        if(previous!=null) {
            if(CaptureEntryPolicy.merchantChosen(previous))
                return Outcome.Drafted(previous.id,"商户已核对，仍需逐笔确认")
            reopenWechatTab(previous)?.let { return it }
            // A deleted payment can have a pending restore long after both capture
            // caches expire. A second OCR pass is not permission to replace it.
            val key=PaymentId.authoritative(text)?.key
            val savedKey=PaymentId.authoritative(previous.rawText.orEmpty())?.key
            if(previous.originPackage!=pkg || previous.amountMinor!=best.amountMinor ||
                previous.direction!=direction || previous.occurredAt!=parsed.occurredAt ||
                previous.merchant!=best.merchant || previous.currencyConversionJson!=null ||
                key!=savedKey || (key==null && previous.fingerprint!=fingerprint) ||
                !LedgerDedupe.compatibleAccount(previous.accountId,resolvePaymentAccount(text,pkg,allowGuess=false)))
                return Outcome.Ignored("交易证据不一致，保留原草稿")
            markSeen(previous.id)
            return Outcome.Drafted(previous.id,"沿用原待确认草稿")
        }
        val draft = AutoDraftEntity(
            id = UUID.randomUUID().toString(), ledgerId=ledgerId,
            amountMinor=best.amountMinor, direction=direction, occurredAt=parsed.occurredAt,
            merchant=best.merchant, note=NoteComposer.compose(text),
            accountId=resolvePaymentAccount(text,pkg), source=channel.name,
            confidence=parsed.confidence, fingerprint=fingerprint,
            createdAt=System.currentTimeMillis(), originPackage=pkg, rawText=text.take(MAX_RAW),
            sources=listOfNotNull(channel.name,merchantMarker).distinct().joinToString(","), evidenceCount=1,
            restoreTxnId=identified.id,
        )
        db.autoDraftDao().upsert(draft)
        markSeen(draft.id)
        return Outcome.Drafted(draft.id,"重新识别，等待确认入账")
    }

    private suspend fun routeDraft(
        candidate: AutoDraftEntity, input: CaptureInput, text: String,
        nearbyWeak: Boolean, weakTwin: String?, weakPosted: String?, commerceRelation: CommerceRelation?,
        walletEvidence: ReceiptEvidence.Assessment?, markSeen: (String?) -> Unit,
    ): Outcome {
        val draft=BankCrossSource.review(db,candidate,::sameRecorder)
        val weakOnly=nearbyWeak || CaptureEntryPolicy.weakMatch(draft)
        val reviewRequired=commerceRelation?.needsReview == true
        val history=!weakOnly && weakTwin==null && !reviewRequired &&
            autoStore.merchantCorrections.suggest(db,draft,walletEvidence)!=null
        val ledgerId=draft.ledgerId
        val direction=draft.direction
        val pkg=input.originPackage
        val now=input.occurredAt
        val routed = AutoBook.route(
            parser = AutoBook.ParserKind.RULE,
            confidence = draft.confidence,
            autoPostEnabled = !history && !(pkg==CheckoutFlow.WECHAT && walletEvidence?.fact(ReceiptEvidence.Field.ACCOUNT)
                    ?.value?.let(kapi.core.auto.WechatMerchantLayout::unclearWallet)==true) &&
                !kapi.core.auto.WechatMerchantLayout.storedValue(text) && walletEvidence?.merchantProof?.retry!=true && autoStore.allowLegacyHighConfidenceEntry && !SyncNamespace.isFamilyId(ledgerId) && input.currencyConversionJson==null && walletEvidence?.requiresReview!=true,
            threshold = autoStore.autoPostThreshold,
        )
        val postAccountId = draft.accountId ?: DEFAULT_ACCOUNT_ID
        val postAccountAllowed = (!kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(pkg) || draft.accountId!=null) && db.accountDao().byId(postAccountId)?.let {
            !it.deleted && it.currency == "CNY" && it.availableIn(ledgerId)
        } == true
        if (direction in setOf("EXPENSE", "INCOME") && autoStore.autoBookEligibleDrafts && routed is AutoBook.AutoOutcome.Post && kapi.core.auto.AlipayRefundReceipt.REVIEW !in text && postAccountAllowed && weakTwin == null && !reviewRequired && !weakOnly && !kapi.core.auto.TransactionTime.historyNeedsReview(text,direction,now)) {
            val txn = editor.createTransaction(
                amountMinor = draft.amountMinor,
                direction = draft.direction,
                accountId = postAccountId,
                occurredAt = draft.occurredAt,
                ledgerId = ledgerId,
                deviceId = deviceId(),
                note = draft.note,
                merchant = draft.merchant,
                categoryId = AutoCategory.resolve(
                    db = db, ledgerId = ledgerId,
                    merchant = draft.merchant, rawText = text, direction = direction, accountId=draft.accountId,
                ),
                source = LocalEditWriter.SOURCE_LOCAL_FALLBACK,
                confidence = draft.confidence,
                externalKey = PaymentId.importIdentity(draft.rawText.orEmpty()),
                captureText=draft.rawText,capturedAt=draft.createdAt,
            )
            Log.i(TAG, "已入账")
            markSeen(txn.id)
            return Outcome.Posted(txn.id, routed.reason)
        }

        val why = when {
            history -> "有近期商户纠正建议，请核对"
            weakOnly -> "找到金额、商户相近的账单；请逐笔核对"
            weakTwin != null || reviewRequired -> "跨应用付款待核对"
            !postAccountAllowed -> "付款账户不适用于当前账本，请核对"
            routed is AutoBook.AutoOutcome.Draft -> routed.reason
            else -> "交易时间需要核对"
        }
        val withDupCheck = draft.copy(
            sources=when {
                history->draft.sources+","+CaptureEntryPolicy.HISTORY
                kapi.core.auto.MerchantConsensus.OCR_REVIEW in text -> draft.sources+","+CaptureEntryPolicy.DISPUTED_MERCHANT
                walletEvidence?.merchantProof?.retry==true->draft.sources+","+CaptureEntryPolicy.WEAK_MERCHANT
                else->draft.sources
            },
            likelyDuplicateOf = if(reviewRequired) commerceRelation?.reviewId else weakTwin ?: weakPosted ?: draft.likelyDuplicateOf
        )
        db.autoDraftDao().upsert(withDupCheck)
        Log.i(TAG, "新草稿 $direction")
        markSeen(withDupCheck.id)
        return Outcome.Drafted(withDupCheck.id, why)
    }

    /** 服务重启后先读付款页、再通过明确订单跳转补到共享编号：收敛两条临时稿。 */
    private suspend fun linkPddCollision(business:String,payment:String,order:CommerceOrder.Snapshot,text:String,now:Long):Outcome.Linked? = db.withTransaction {
        val ledger=repository.defaultLedgerId()
        val bd=db.autoDraftDao().byId(business)?.takeIf { it.ledgerId==ledger }
        val pd=db.autoDraftDao().byId(payment)?.takeIf { it.ledgerId==ledger }
        if(listOfNotNull(bd,pd).any(CaptureEntryPolicy::merchantChosen))return@withTransaction null
        val bt=db.txnDao().byId(business)?.takeIf { !it.deleted && it.ledgerId==ledger }
        val pt=db.txnDao().byId(payment)?.takeIf { !it.deleted && it.ledgerId==ledger }
        val incoming=order.providerId?.key
        val known=listOfNotNull(
            LedgerDedupe.walletKey(LedgerDedupe.identity(bt?.externalKey,bt?.note)),
            LedgerDedupe.walletKey(LedgerDedupe.identity(pt?.externalKey,pt?.note)),
            LedgerDedupe.walletKey(PaymentId.importIdentity(bd?.rawText.orEmpty())),
            LedgerDedupe.walletKey(PaymentId.importIdentity(pd?.rawText.orEmpty())),
        )
        if (known.any { !LedgerDedupe.compatibleIdentity(incoming,it) }) return@withTransaction null
        fun valid(d:AutoDraftEntity?)=d!=null && d.amountMinor==order.amount && d.direction=="EXPENSE" && now-d.createdAt<DRAFT_ALIVE_MS
        if(bt!=null && bt.amountMinor==order.amount && bt.direction=="EXPENSE" && valid(pd)) {
            autoStore.retagDraftToTxn(payment,business);db.autoDraftDao().delete(payment)
            return@withTransaction Outcome.Linked(null,business)
        }
        if(pt!=null && pt.amountMinor==order.amount && pt.direction=="EXPENSE" && valid(bd)) {
            autoStore.retagDraftToTxn(business,payment);db.autoDraftDao().delete(business)
            return@withTransaction Outcome.Linked(null,payment)
        }
        if(valid(bd) && valid(pd)) {
            db.autoDraftDao().upsert(bd!!.copy(rawText=text,note=NoteComposer.compose(text) ?: bd.note,
                occurredAt=PaymentLink.paidTime(text) ?: bd.occurredAt,accountId=pd!!.accountId ?: bd.accountId,
                evidenceCount=bd.evidenceCount+pd.evidenceCount))
            autoStore.retagDraftToTxn(payment,business);db.autoDraftDao().delete(payment)
            return@withTransaction Outcome.Linked(business,null)
        }
        null // 已确认的两条旧账不自动删除；只收敛尚未确认的临时记录。
    }

    private fun outcomeId(outcome: Outcome): String? = when(outcome) {
        is Outcome.Drafted -> outcome.draftId
        is Outcome.Merged -> outcome.draftId
        is Outcome.Linked -> outcome.draftId ?: outcome.txnId
        is Outcome.Posted -> outcome.txnId
        is Outcome.Ignored -> if(outcome.duplicate) outcome.duplicateOf else null
        else -> null
    }

    private suspend fun rememberCommerceLink(input: CaptureInput, outcome: Outcome) {
        val id=outcomeId(outcome) ?: return
        val pkg=input.originPackage ?: return
        val raw=input.rawText ?: return
        val canonical=if(pkg in CommerceOrder.PACKAGES) CommerceOrder.read(pkg,raw)?.canonicalText() ?: return else raw
        val parsed=LocalTextParser.parse(canonical,input.occurredAt) ?: return
        if(parsed.direction.name!="EXPENSE") return
        val amount=parsed.best?.amountMinor ?: return
        val proof=CommercePaymentLink.evidence(pkg,raw,amount) ?: return
        // 在事务/确认后写入仍由 store 的草稿重定向保护。
        val ledger=db.txnDao().byId(id)?.ledgerId ?: db.autoDraftDao().byId(id)?.ledgerId ?: return
        autoStore.markTxnIdSeen(LedgerDedupe.cacheKey(ledger,proof.key),input.occurredAt,id)
    }

    private data class CommerceRelation(val linked: Outcome.Linked?=null, val reviewId: String?=null, val needsReview: Boolean=false)
    private suspend fun commerceRelation(input: CaptureInput, text: String, amount: Long): CommerceRelation? {
        val pkg=input.originPackage ?: return null
        val proof=CommercePaymentLink.evidence(pkg,text,amount) ?: return null
        val now=input.occurredAt
        val ledger=repository.defaultLedgerId()
        val candidates=mutableListOf<Pair<String,CommercePaymentLink.Match>>()
        for((key,seen) in autoStore.commerceLinks()) {
            val other=CommercePaymentLink.readKey(key) ?: continue
            val id=seen.txnId ?: continue
            if(proof.isOrder && autoStore.hasOtherCommerceOrder("${proof.orderKind}:${proof.orderId}",id)) continue
            if(!proof.isOrder && proof.providerId!=null) {
                val kind=if(proof.wallet==CommerceOrder.PDD)PaymentId.Kind.PDD_TXN else if(proof.wallet==CommercePaymentLink.ALIPAY) PaymentId.Kind.ALIPAY_TXN else PaymentId.Kind.WECHAT_TXN
                if(autoStore.hasOtherWalletPayment(PaymentId.Id(kind,proof.providerId!!).key,id)) continue
            }
            val match=CommercePaymentLink.match(proof,other,seen.at,now)
            if(match!=CommercePaymentLink.Match.NONE) candidates += id to match
        }
        // 兼容升级前已经存在的明确钱包交易号戳。
        if(proof.isOrder && proof.providerId!=null) {
            val kind=if(proof.wallet==CommerceOrder.PDD)PaymentId.Kind.PDD_TXN else if(proof.wallet==CommercePaymentLink.ALIPAY) PaymentId.Kind.ALIPAY_TXN else PaymentId.Kind.WECHAT_TXN
            autoStore.seenTxnId(LedgerDedupe.cacheKey(ledger,PaymentId.Id(kind,proof.providerId!!).key))?.txnId?.let { id ->
                if(autoStore.commerceLinks().none { it.second.txnId==id } && !autoStore.hasOtherCommerceOrder("${proof.orderKind}:${proof.orderId}",id)) candidates += id to CommercePaymentLink.Match.STRONG
            }
        }
        val walletKey=LedgerDedupe.walletKey(PaymentId.importIdentity(text))
        val alive=candidates.distinct().filter { (id,_) ->
            val d=db.autoDraftDao().byId(id)
            val t=db.txnDao().byId(id)
            d?.let { it.ledgerId==ledger && it.amountMinor==amount && it.direction=="EXPENSE" &&
                LedgerDedupe.compatibleIdentity(walletKey,LedgerDedupe.walletKey(PaymentId.importIdentity(it.rawText.orEmpty()))) &&
                System.currentTimeMillis()-it.createdAt in 0 until DRAFT_ALIVE_MS && !PaymentLink.needsReview(it.rawText) }==true ||
                t?.let { !it.deleted && it.ledgerId==ledger && it.amountMinor==amount && it.direction=="EXPENSE" &&
                    LedgerDedupe.compatibleIdentity(walletKey,LedgerDedupe.walletKey(LedgerDedupe.identity(it.externalKey,it.note))) }==true
        }
        val strong=alive.filter { it.second==CommercePaymentLink.Match.STRONG }.map { it.first }.distinct()
        if(strong.size==1) {
            val id=strong.single()
            val posted=db.txnDao().byId(id)?.takeIf { !it.deleted }
            if(posted!=null) return CommerceRelation(Outcome.Linked(null,id))
            return db.withTransaction {
                val old=db.autoDraftDao().byId(id) ?: return@withTransaction null
                if(CaptureEntryPolicy.merchantChosen(old))return@withTransaction CommerceRelation(Outcome.Linked(id,null))
                val order=if(proof.isOrder) CommerceOrder.read(pkg,text) else null
                db.autoDraftDao().upsert(old.copy(
                    merchant=order?.merchant ?: old.merchant,
                    note=if(order!=null) NoteComposer.compose(text) ?: old.note else old.note,
                    accountId=if(proof.isOrder) old.accountId else resolvePaymentAccount(text,pkg),
                    occurredAt=if(proof.isOrder) old.occurredAt else proof.paidAt ?: old.occurredAt,
                    originPackage=if(proof.isOrder) pkg else old.originPackage,
                    rawText=(if(proof.isOrder) text + RAW_SEPARATOR + old.rawText.orEmpty() else old.rawText.orEmpty() + RAW_SEPARATOR + text).take(MAX_RAW),
                    evidenceCount=old.evidenceCount+1,
                ))
                CommerceRelation(Outcome.Linked(id,null))
            }
        }
        // 多候选不猜；唯一弱关联只能引导用户沿用原账或明确另记。
        val weak=alive.map { it.first }.distinct()
        return if(weak.isNotEmpty()) CommerceRelation(reviewId=weak.singleOrNull(),needsReview=true) else null
    }

    /** No guessed CNY amount is ever persisted for foreign or ambiguous money. */
    private suspend fun currencyReview(
        input:CaptureInput,
        receipt:kapi.core.auto.ForeignReceipt.Receipt,
        evidence:ReceiptEvidence.Assessment?,
    ):Outcome = db.withTransaction {
        repository.ensureSeeded()
        val ledger=repository.defaultLedgerId()
        val preview=receipt.preview()
        // The preview guesses from text; an assessed wallet receipt must retain
        // the same field proof in the persisted draft, including intentional null.
        val parsed=if(evidence==null)preview else preview.copy(merchant=evidence.fact(ReceiptEvidence.Field.MERCHANT).value)
        val direction=if(receipt.income)"INCOME" else parsed.direction.name
        val external=PaymentId.importIdentity(receipt.raw)
        val time=kapi.core.auto.TransactionTime.resolve(receipt.raw,input.occurredAt,direction)
        val strongTime=!time.requiresReview && (time.paidAt!=null || time.refundAt!=null)
        val visit=if(external==null && !strongTime)input.nativePaymentVisitId ?: input.checkoutFlowId ?: input.traceId ?: input.occurredAt.toString() else null
        val key="currency-review/$ledger/$direction/"+captureKey(input,receipt.raw)+(visit?.let {"/visit/$it"} ?: "")
        val prior=autoStore.seenTxnId(key)?.txnId
        fun agrees(encoded:String?):Boolean {
            val fx=kapi.core.llm.CurrencyConversion.decode(encoded) ?: return false
            return fx.currency in receipt.candidates && runCatching {fx.originalAmount.toBigDecimal().compareTo(receipt.amount.toBigDecimal())==0}.getOrDefault(false)
        }
        val posted=external?.let {db.txnDao().byExternalKey(ledger,it,direction)}?.takeIf {!it.deleted && it.ledgerId==ledger && sameRecorder(it,ledger)}
            ?: prior?.let {db.txnDao().byId(it)}?.takeIf {!it.deleted && it.ledgerId==ledger && sameRecorder(it,ledger)}
            ?: parsed.merchant?.takeIf {!time.requiresReview && (time.paidAt!=null || time.refundAt!=null)}?.let {name->
                db.txnDao().foreignIdentityCandidates(ledger,name,time.selectedAt,direction).filter {sameRecorder(it,ledger) && agrees(it.currencyConversionJson) && LedgerDedupe.compatibleIdentity(external,LedgerDedupe.identity(it.externalKey,it.note))}.singleOrNull()
            }
        if(posted!=null)return@withTransaction Outcome.Ignored("原币交易已入账",duplicate=true,duplicateOf=posted.id)
        val pending=prior?.let {db.autoDraftDao().byId(it)}?.takeIf {it.ledgerId==ledger}
            ?: db.autoDraftDao().observeAll().first().filter {d-> d.ledgerId==ledger && d.direction==direction &&
                ((external!=null && PaymentId.importIdentity(d.rawText.orEmpty())==external) ||
                 (!parsed.merchant.isNullOrBlank() && !time.requiresReview && (time.paidAt!=null || time.refundAt!=null) && d.occurredAt==time.selectedAt && d.merchant==parsed.merchant &&
                  (external==null || PaymentId.importIdentity(d.rawText.orEmpty())==null || PaymentId.importIdentity(d.rawText.orEmpty())==external) &&
                  (agrees(d.currencyConversionJson) || kapi.core.auto.ForeignReceipt.review(d.rawText.orEmpty())?.let {it.amount.toBigDecimal().compareTo(receipt.amount.toBigDecimal())==0 && it.candidates.intersect(receipt.candidates.toSet()).isNotEmpty()}==true)))
            }.singleOrNull()
        if(pending!=null) {
            autoStore.markTxnIdSeen(key,input.occurredAt,pending.id)
            return@withTransaction Outcome.Merged(pending.id,pending.sources)
        }
        val alias = if(input.originPackage == AlipayPaymentResult.PACKAGE && strongTime && receipt.currency==null &&
            "CNY" in receipt.candidates && direction=="EXPENSE") {
            val minor = receipt.amount.toBigDecimal().movePointRight(2).longValueExact()
            walletPostedReviewMatches(ledger,minor,direction,receipt.raw,input.occurredAt,
                resolvePaymentAccount(receipt.raw,input.originPackage,allowGuess=false)).singleOrNull()
        } else null
        val uncertain=alias ?: if(external==null && !strongTime && !parsed.merchant.isNullOrBlank())db.txnDao().recentCurrencyCandidates(ledger,parsed.merchant!!,direction,input.occurredAt-120_000,input.occurredAt+120_000).filter {
            sameRecorder(it,ledger) && agrees(it.currencyConversionJson)
        }.firstOrNull()?.id else null
        val draft=AutoDraftEntity(id=java.util.UUID.randomUUID().toString(),ledgerId=ledger,amountMinor=0,
            direction=direction,occurredAt=parsed.occurredAt,merchant=parsed.merchant,note=parsed.note,
            accountId=resolvePaymentAccount(receipt.raw,input.originPackage.orEmpty()),source=input.channel.name,confidence=0.3,
            fingerprint=key,createdAt=System.currentTimeMillis(),originPackage=input.originPackage,
            rawText=(if(uncertain!=null)PaymentLink.REVIEW_PREFIX else "")+receipt.raw,sources=input.channel.name,likelyDuplicateOf=uncertain)
        val marked=if(alias!=null) draft.copy(sources=draft.sources+","+CaptureEntryPolicy.WEAK_REVIEW_SOURCE) else draft
        db.autoDraftDao().upsert(marked)
        autoStore.markTxnIdSeen(key,input.occurredAt,draft.id)
        if (input.nativePaymentVisitId!=null && input.originPackage==AlipayPaymentResult.PACKAGE &&
            external==null && direction=="EXPENSE" && !strongTime && receipt.currency==null && "CNY" in receipt.candidates) {
            val canonical=kapi.core.auto.WalletPaymentCompletion.read(input.originPackage,receipt.raw)?.canonicalText
            if(canonical!=null)autoStore.markTxnIdSeen("native/"+captureKey(input.copy(nativePaymentVisitId=null),canonical,ledger),
                input.occurredAt,draft.id)
        }
        Outcome.Drafted(draft.id,"请确认币种和人民币金额")
    }

    private fun isNativeResult(pkg:String?,text:String):Boolean =
        kapi.core.auto.WalletPaymentCompletion.read(pkg,text)!=null || kapi.core.auto.ForeignReceipt.review(text)?.let {r->
            listOf("交易详情","账单详情","支付详情","订单详情","退款详情").none(r.raw::contains)
        }==true

    private fun screenFingerprint(input: CaptureInput, text: String): String {
        if (input.channel == AutoBook.CaptureChannel.A11Y) {
            if(input.originPackage==kapi.core.auto.UnionPayReceipt.PACKAGE)
                kapi.core.auto.UnionPayReceipt.read(text)?.orderFingerprint()?.let {return it}
            PeerTransferEvidence.screenDigest(input.originPackage, text)?.let { return "peer/v1/$it" }
        }
        if (input.channel == AutoBook.CaptureChannel.A11Y && input.originPackage == AlipayPaymentResult.PACKAGE &&
            "充值号码" in text) {
            kapi.core.auto.ReceiptAmountBreakdown.rechargeKey(input.originPackage, ReceiptEvidence.normalize(text))
                ?.let { return "recharge/v1/$it" }
        }
        return AutoBook.exactFingerprint(input.channel, text)
    }

    private suspend fun captureKey(input: CaptureInput, text: String): String =
        captureKey(input,text,repository.defaultLedgerId())

    private fun captureKey(input:CaptureInput,text:String,ledgerId:String,
        direction:String=LocalTextParser.parse(text,input.occurredAt)?.direction?.name ?: "EXPENSE"):String =
        ReceiptEvidence.captureIdentity(text,direction)?.key
            ?.let { LedgerDedupe.cacheKey(ledgerId,it) } ?: ("fp2/${input.originPackage}/$ledgerId/" + screenFingerprint(input,text) +
            if (input.originPackage == CheckoutFlow.WECHAT && input.checkoutFlowId != null)
                "/checkout/" + input.checkoutFlowId else "") +
            (if(input.nativePaymentVisitId!=null && isNativeResult(input.originPackage,text)) "/native/"+input.nativePaymentVisitId else "")

    private suspend fun rememberWechat(input:CaptureInput,outcome:Outcome,parseText:(String)->LocalTextParser.LocalParseResult?) {
        val id = when (outcome) {
            is Outcome.Drafted -> outcome.draftId
            is Outcome.Merged -> outcome.draftId
            is Outcome.Posted -> outcome.txnId
            is Outcome.Ignored -> if (outcome.duplicate) outcome.duplicateOf else null
            is Outcome.Linked -> outcome.draftId ?: outcome.txnId
            else -> null
        } ?: return
        val raw = input.rawText ?: return
        val parsed = parseText(raw) ?: return
        val amount = parsed.best?.amountMinor ?: return
        if (parsed.direction.name != "EXPENSE") return
        val ledger=db.txnDao().byId(id)?.ledgerId ?: db.autoDraftDao().byId(id)?.ledgerId ?: return
        val fingerprint = captureKey(input,raw,ledger,parsed.direction.name)
        val key = if (PaymentId.authoritative(raw) != null) fingerprint else "fp/$fingerprint"
        // 该别名随确认/简约入账一起从草稿转挂到账目，避免晚到的美团再记一笔。
        autoStore.markTxnIdSeen(key,input.occurredAt,id)
        input.checkoutFlowId?.let { autoStore.markTxnIdSeen(LedgerDedupe.cacheKey(ledger,"WX_FLOW/$it"),input.occurredAt,id) }
        val merchantOrder = PaymentId.ofKind(raw,PaymentId.Kind.MERCHANT_ORDER)?.value
        if (merchantOrder != null && raw.contains("美团") &&
            listOf("退款","转账","红包").none(raw::contains)) {
            autoStore.markTxnIdSeen(LedgerDedupe.cacheKey(ledger,"WX_MT/$merchantOrder/$amount"),input.occurredAt,id)
        }
        val old = wechatEvidence.firstOrNull { it.key == key }
        if (old == null) {
            wechatEvidence += WechatEvidence(key,raw,amount,"EXPENSE",input.occurredAt,input.checkoutFlowId,
                if (outcome is Outcome.Linked && merchantOrder != null) "MEITUAN_ORDER:$merchantOrder" else null)
            if (wechatEvidence.size > 16) wechatEvidence.removeAt(0)
        }
    }

    private suspend fun mergeWechatFlow(input: CaptureInput, text: String, amount: Long): Outcome? {
        val flow = input.checkoutFlowId ?: return null
        val ledger = repository.defaultLedgerId()
        val id = autoStore.seenTxnId(LedgerDedupe.cacheKey(ledger,"WX_FLOW/$flow"))?.txnId ?: return null
        val proofs = wechatEvidence.filter { it.flowId == flow && autoStore.seenTxnId(it.key)?.txnId == id }
        if (proofs.isEmpty() || proofs.any { it.amount != amount }) return null
        val incomingId = PaymentId.ofKind(text,PaymentId.Kind.WECHAT_TXN)?.value
        val existingIds = proofs.mapNotNull { PaymentId.ofKind(it.raw,PaymentId.Kind.WECHAT_TXN)?.value }
        if (incomingId != null && existingIds.any { it != incomingId }) return null
        val paidAt = PaymentLink.paidTime(text)
        if (paidAt != null && kotlin.math.abs(paidAt - input.occurredAt) > 120_000) return null
        val txn = db.txnDao().byId(id)?.takeIf { !it.deleted && it.ledgerId==ledger && it.direction == "EXPENSE" }
        if (txn != null) return Outcome.Ignored("本次微信付款已记录",true,txn.id)
        return db.withTransaction {
            val fresh = db.autoDraftDao().byId(id) ?: return@withTransaction null
            if (fresh.ledgerId!=ledger || fresh.amountMinor != amount || fresh.direction != "EXPENSE") return@withTransaction null
            if(CaptureEntryPolicy.merchantChosen(fresh))return@withTransaction Outcome.Merged(fresh.id,fresh.sources)
            val parsed = LocalTextParser.parse(text,input.occurredAt) ?: return@withTransaction null
            val best = parsed.best ?: return@withTransaction null
            val full = PaymentId.ofKind(text,PaymentId.Kind.WECHAT_TXN) != null
            db.autoDraftDao().upsert(fresh.copy(
                merchant=if(full) best.merchant ?: fresh.merchant else fresh.merchant,
                note=if(full) NoteComposer.compose(text) ?: fresh.note else fresh.note,
                occurredAt=paidAt ?: fresh.occurredAt,
                accountId=if(full) resolvePaymentAccount(text,CheckoutFlow.WECHAT) else fresh.accountId,
                rawText=if(full) text + RAW_SEPARATOR + fresh.rawText else fresh.rawText,
                evidenceCount=fresh.evidenceCount + 1,
            ))
            Outcome.Merged(fresh.id,fresh.sources)
        }
    }

    private suspend fun rememberMeituan(input: CaptureInput, outcome: Outcome) {
        val id = when (outcome) {
            is Outcome.Drafted -> outcome.draftId
            is Outcome.Merged -> outcome.draftId
            is Outcome.Posted -> outcome.txnId
            is Outcome.Linked -> outcome.draftId ?: outcome.txnId
            is Outcome.Ignored -> if (outcome.duplicate) outcome.duplicateOf else null
            else -> null
        } ?: return
        val detail = kapi.core.auto.MeituanOrder.read(input.rawText ?: return) ?: return
        if (!detail.income && detail.paymentMethod == "微信支付" && detail.id != null) {
            val ledger=db.txnDao().byId(id)?.ledgerId ?: db.autoDraftDao().byId(id)?.ledgerId ?: return
            autoStore.markTxnIdSeen(LedgerDedupe.cacheKey(ledger,"MT_WX/${detail.id}/${detail.amountMinor}"),input.occurredAt,id)
        }
    }

    private suspend fun linkWechat(text: String, amount: Long): Outcome.Linked? {
        if (!text.contains("美团") || listOf("退款","转账","红包").any(text::contains)) return null
        val order = PaymentId.ofKind(text,PaymentId.Kind.MERCHANT_ORDER)?.value ?: return null
        val ledger = repository.defaultLedgerId()
        val id = autoStore.seenTxnId(LedgerDedupe.cacheKey(ledger,"MT_WX/$order/$amount"))?.txnId ?: return null
        val txn = db.txnDao().byId(id)?.takeIf { !it.deleted && it.ledgerId==ledger && it.direction == "EXPENSE" }
        if (txn != null) {
            val paidAt = PaymentLink.paidTime(text)
            if (paidAt != null && kotlin.math.abs(paidAt - txn.occurredAt) > 120_000) return null
            return Outcome.Linked(null,txn.id)
        }
        return db.withTransaction {
            val draft = db.autoDraftDao().byId(id) ?: return@withTransaction null
            if (draft.ledgerId!=ledger || draft.direction != "EXPENSE" || draft.amountMinor != amount || draft.rawText == null ||
                !PaymentLink.matches(text,draft.rawText,false,0,0)) return@withTransaction null
            if(CaptureEntryPolicy.merchantChosen(draft))return@withTransaction Outcome.Linked(draft.id,null)
            db.autoDraftDao().upsert(draft.copy(
                rawText=draft.rawText + RAW_SEPARATOR + text,
                occurredAt=PaymentLink.paidTime(text) ?: draft.occurredAt,
                accountId=resolvePaymentAccount(text,CheckoutFlow.WECHAT),
                evidenceCount=draft.evidenceCount + 1,
            ))
            Outcome.Linked(draft.id,null)
        }
    }

    private suspend fun weakWechatTwin(input: CaptureInput, amount: Long): String? {
        val flow = input.checkoutFlowId ?: return null
        val ledger = repository.defaultLedgerId()
        val detail = kapi.core.auto.MeituanOrder.read(input.rawText ?: return null) ?: return null
        if (detail.paymentMethod != "微信支付") return null
        for (proof in wechatEvidence.filter { it.flowId == flow && it.amount == amount && it.orderKey == null &&
            input.occurredAt >= it.capturedAt && input.occurredAt - it.capturedAt <= 120_000 }) {
            val id = autoStore.seenTxnId(proof.key)?.txnId ?: continue
            if (db.autoDraftDao().byId(id)?.ledgerId==ledger || db.txnDao().byId(id)?.let { !it.deleted && it.ledgerId==ledger } == true) return id
        }
        return null
    }

    private suspend fun linkMeituan(input: CaptureInput, text: String, amount: Long): Outcome.Linked? {
        val order = PaymentId.authoritative(text)?.key
            ?: "fp/" + AutoBook.exactFingerprint(input.channel,text)
        val ledger=repository.defaultLedgerId()
        val candidates = wechatEvidence.toMutableList()
        // 服务重启后仍可用明确共享订单号关联尚未确认的微信稿；不恢复过期跳转猜测。
        for (draft in db.autoDraftDao().observeAll().first()) {
            if (draft.ledgerId!=ledger || draft.originPackage != CheckoutFlow.WECHAT || draft.rawText == null) continue
            val key = PaymentId.ofKind(draft.rawText,PaymentId.Kind.WECHAT_TXN)?.key?.let { LedgerDedupe.cacheKey(ledger,it) } ?: "fp/" + draft.fingerprint
            if (candidates.none { it.key == key }) candidates += WechatEvidence(key,draft.rawText,
                draft.amountMinor,draft.direction,draft.createdAt,null)
        }
        val matches = candidates.filter { evidence ->
            evidence.amount == amount && evidence.direction == "EXPENSE" &&
                (evidence.orderKey == null || evidence.orderKey == order) &&
                PaymentLink.matches(evidence.raw,text,
                    input.checkoutFlowId != null && input.checkoutFlowId == evidence.flowId,
                    evidence.capturedAt,input.occurredAt)
        }.mapNotNull { evidence ->
            val id = autoStore.seenTxnId(evidence.key)?.txnId ?: return@mapNotNull null
            val draft = db.autoDraftDao().byId(id)?.takeIf { it.ledgerId==ledger }
            val txn = db.txnDao().byId(id)?.takeIf { !it.deleted && it.ledgerId==ledger }
            if (draft == null && txn == null) null else Triple(evidence,draft,txn)
        }
        // 短成功页和完整微信账单可提供两段证据，但它们指向同一草稿/账目。
        val uniqueMatches = matches.distinctBy { it.second?.id ?: it.third?.id }
        // 多候选时不自动猜；同金额两笔独立交易不能被吞掉。
        if (uniqueMatches.isEmpty()) {
            val detail = kapi.core.auto.MeituanOrder.read(text) ?: return null
            if (detail.income || detail.paymentMethod != "微信支付" || detail.id == null) return null
            val id = autoStore.seenTxnId(LedgerDedupe.cacheKey(ledger,"WX_MT/${detail.id}/$amount"))?.txnId ?: return null
            val txn = db.txnDao().byId(id)?.takeIf { !it.deleted && it.ledgerId==ledger && it.direction == "EXPENSE" } ?: return null
            val paidAt = if (detail.timeSource == "付款时间") PaymentLink.timestamp(detail.time) else null
            if (paidAt != null && kotlin.math.abs(paidAt - txn.occurredAt) > 120_000) return null
            return Outcome.Linked(null,txn.id)
        }
        if (uniqueMatches.size != 1) return null
        val (evidence,draft,txn) = uniqueMatches.single()
        if (txn != null) {
            if (txn.direction != "EXPENSE") return null
            wechatEvidence.filter { autoStore.seenTxnId(it.key)?.txnId == txn.id }.forEach { it.orderKey = order }
            evidence.orderKey = order
            return Outcome.Linked(null,txn.id) // 已确认的分类/备注/账户不被自动覆盖。
        }
        val id = draft!!.id
        val merged = db.withTransaction {
            val fresh = db.autoDraftDao().byId(id) ?: return@withTransaction false
            if (fresh.ledgerId!=ledger || fresh.amountMinor != amount || fresh.direction != "EXPENSE") return@withTransaction false
            if(CaptureEntryPolicy.merchantChosen(fresh))return@withTransaction true
            val detail = kapi.core.auto.MeituanOrder.read(text) ?: return@withTransaction false
            db.autoDraftDao().upsert(fresh.copy(
                merchant=detail.merchant, note=NoteComposer.compose(text),
                occurredAt=PaymentLink.paidTime(evidence.raw)
                    ?: (if (detail.timeSource == "付款时间") PaymentLink.timestamp(detail.time) else null)
                    ?: fresh.occurredAt,
                // 微信记录保留扣款时间和实际付款账户；美团补商品与分类证据。
                rawText=(text + RAW_SEPARATOR + fresh.rawText).take(MAX_RAW),
                originPackage=kapi.core.auto.MeituanOrder.PACKAGE,
                evidenceCount=fresh.evidenceCount + 1,
            ))
            true
        }
        if (!merged) return null
        wechatEvidence.filter { autoStore.seenTxnId(it.key)?.txnId == id }.forEach { it.orderKey = order }
        evidence.orderKey = order
        return Outcome.Linked(id,null)
    }

    /** 兼容旧调用：去重时间窗到期不代表用户放弃了待确认账单。 */
    @Suppress("UNUSED_PARAMETER")
    suspend fun purgeExpired(now: Long = System.currentTimeMillis()) {
        // 指纹有效期由 AutoBookStore 判断，保留未确认草稿及其原始证据。
    }

    /**
     * 记一笔**自己口袋之间的挪动**。
     *
     * ## 为什么对不上账户就不入账
     *
     * 账本里的 `account` 表只有 4 个种子（现金 / 银行卡 / 支付宝 / 微信），
     * `余额宝`、`账户余额`、`花呗` 这些**子钱包还不是行**。所以
     * `账户余额 → 余额宝` 两端都会落到「支付宝」身上，记出来是
     * `支付宝 → 支付宝`，余额一动不动，只是把一条消费换成了一条空转账。
     *
     * 这时候再退一步、只写日志，是因为用户要的就是"不记收支"：
     * 写一条 `categoryId = null` 的支出照样会出现在收支里，而
     * `toAccountId` 填不出真实账户时它也不是一笔真正的转账。
     * **宁可账本里没有这一条，也不要有一条方向错、分类空的记录。**
     *
     * 子钱包进 `account` 表是另一件事（要做账户管理），在那之前
     * 这一类只在日志里留痕。
     *
     */
    internal suspend fun routeRecognizedSelfTransfer(
        own: OwnAccount.Verdict.SelfTransfer,
        amountMinor: Long,
        at: Long,
        ledgerId: String,
        rawText: String,
        fingerprint: String,
        pkg: String,
        channel: AutoBook.CaptureChannel,
        markSeen: (String?) -> Unit,
    ): Outcome {
        val why = "自转账：${own.why}"
        if (SyncNamespace.isFamilyId(ledgerId)) return Outcome.Transfer(null,why + "，家庭账户划转请手动核对后记录")
        val fromId = resolveWalletAccount(own.from)
        val toId = resolveWalletAccount(own.to)
        if (fromId == null || toId == null || fromId == toId) {
            Log.i(TAG,"自转账账户未匹配，文本长度=${rawText?.length ?: 0}")
            return Outcome.Transfer(null, why + "，未入账（对不到账户）")
        }
        if (!autoStore.autoBookEligibleDrafts) {
            val from = db.accountDao().byId(fromId)
            val to = db.accountDao().byId(toId)
            if (from == null || to == null || from.hidden || to.hidden || from.currency != "CNY" ||
                to.currency != "CNY" || !from.availableIn(ledgerId) || !to.availableIn(ledgerId))
                return Outcome.Transfer(null, "划转账户不可用，请手动核对")
            val draft = AutoDraftEntity(
                id = UUID.randomUUID().toString(), ledgerId = ledgerId, amountMinor = amountMinor,
                direction = TransferDraftReview.DIRECTION, occurredAt = at,
                merchant = "${from.name} → ${to.name}", accountId = from.id, source = channel.name,
                confidence = 1.0, fingerprint = fingerprint, createdAt = System.currentTimeMillis(),
                originPackage = pkg, rawText = rawText.take(MAX_RAW), sources = channel.name,
            )
            db.autoDraftDao().upsert(draft)
            markSeen(draft.id)
            return Outcome.Drafted(draft.id, "账户划转待逐笔确认")
        }
        val txn = editor.createTransaction(
            amountMinor = amountMinor,
            // 转账的 direction 只影响它在账本里怎么显示，余额是由
            // accountId → toAccountId 表达的。记 EXPENSE 是因为
            // 「钱从 A 出去了」；收支统计会把 toAccountId 非空的行排除。
            direction = "EXPENSE",
            accountId = fromId,
            toAccountId = toId,
            occurredAt = at,
            ledgerId = ledgerId,
            deviceId = deviceId(),
            merchant = own.to,
            categoryId = null,
            source = LocalEditWriter.SOURCE_LOCAL_FALLBACK,
            confidence = 1.0,
            externalKey = PaymentId.importIdentity(rawText.orEmpty()),
            captureText = rawText, capturedAt = System.currentTimeMillis(),
        )
        Log.i(TAG,"自转账已入账")
        markSeen(txn.id)
        return Outcome.Transfer(txn.id, why)
    }

    /**
     * 钱包名 → 账户行 id。[SubWallet] 目录是封闭的：银行卡、人名返回 null；
     * 用户在账户管理里归档过的行（deleted=true）同样返回 null——
     * 自动记账无权复活用户删掉的东西。子钱包行由种子提供（A5…A10）。
     */
    private suspend fun resolveWalletAccount(name: String?): String? {
        val wallet = SubWallet.match(name) ?: return null
        val ledger=repository.selectedLedger.value
        if(SyncNamespace.isFamilyId(ledger)) {
            return db.accountDao().allForPush().singleOrNull {
                !it.deleted && it.availableIn(ledger) && SubWallet.match(it.name)?.accountId==wallet.accountId
            }?.id
        }
        val row = db.accountDao().byId(wallet.accountId) ?: return null
        return if (row.deleted || !row.availableIn(ledger)) null else row.id
    }

    private val bankMethod=Regex("""([一-鿿]{2,12}银行)(储蓄卡|借记卡|信用卡)[(（]([0-9]{4})[)）][>›]?""")

    /** 日常收支先按支付平台选账户，花呗等保留独立负债。划转单独解析两端。 */
    private suspend fun resolvePaymentAccount(text: String, pkg: String, allowGuess:Boolean=true): String? {
        if(pkg==kapi.core.auto.UnionPayReceipt.PACKAGE) {
            val receipt=kapi.core.auto.UnionPayReceipt.read(text) ?: return null
            val ledger=repository.selectedLedger.value
            // UnionPay is a channel, never evidence that the debit used Alipay.
            // Only one named CNY bank card with the actual visible suffix may be preselected.
            val bank=receipt.card.substringBefore("银行").takeIf {it.isNotBlank()} ?: return null
            val kind=if(receipt.card.contains("信用卡")) "CREDIT" else "DEBIT"
            return db.accountDao().allForPush().singleOrNull {a->!a.deleted && !a.hidden && a.availableIn(ledger) &&
                a.currency=="CNY" && a.kind==kind && a.name.contains(bank) &&
                Regex("(?<!\\d)"+receipt.tail+"(?!\\d)").containsMatchIn(a.name)}?.id
        }
        val lines = ScreenFields.collapse(text.lines())
        val orientation=ScreenFields.orientation(lines)
        val paidBy = listOf("付款方式","支付方式","付款账户","退款方式","退回方式","收款方式","收款账户")
            .firstNotNullOfOrNull { ScreenFields.valueNear(lines,it,orientation) }
        val ledger=repository.selectedLedger.value
        val alipay=pkg=="com.eg.android.AlipayGphone" || pkg=="com.alipay.mobile.androidclient"
        // Alipay can expose a wallet and its navigation button in one accessibility node.
        // Accept only a complete wallet before that exact suffix, never split a mixed payment.
        val funding=if (alipay && paidBy!=null && "查看扣款顺序" in paidBy) {
            val label=paidBy.filterNot(Char::isWhitespace).trimEnd('>', '›', '〉', '＞')
            val wallet=label.removeSuffix("查看扣款顺序").trimEnd('>', '›', '〉', '＞')
            if (SubWallet.platformAccount(wallet)=="A3") wallet else paidBy
        } else paidBy
        val method=SubWallet.normalizeOcrPaymentMethod(funding)?.filterNot(Char::isWhitespace)
        val platform=SubWallet.platformAccount(method)
        if (platform!=null) {
            // Bare balance is not sufficient evidence in a third-party shop.
            if ((method=="余额" || method=="账户余额") && !alipay ||
                pkg==CheckoutFlow.WECHAT && platform!="A4" || alipay && platform!="A3") return null
            val expected=if(platform=="A4") "微信" else "支付宝"
            val family=SyncNamespace.isFamilyId(ledger)
            val scopedId=if(family) ledger.substringBeforeLast(':')+":"+platform else platform
            val accounts=db.accountDao()
            val primary=accounts.byId(scopedId)
            if (primary!=null) return primary.takeIf { !it.deleted && !it.hidden &&
                it.currency=="CNY" && it.availableIn(ledger) }?.id
            return accounts.allForPush().singleOrNull { !it.deleted && !it.hidden &&
                it.currency=="CNY" && it.availableIn(ledger) && it.name==expected }?.id
        }
        // Do not let substring matching of a damaged or combined method select a sub-account.
        if (SubWallet.match(method)?.accountId in setOf("A5","A6","A7","A9") ||
            method?.let { kapi.core.auto.WechatMerchantLayout.unclearWallet(it) }==true) return null
        // Explicit card evidence overrides the payment channel. Never select a
        // generic wallet when a card is legible but missing from this ledger.
        if ((pkg==CheckoutFlow.WECHAT || alipay) && !method.isNullOrEmpty() &&
            (method.contains("银行") || method.contains("卡") || method.contains("尾号"))) {
            val card=bankMethod.matchEntire(method) ?: return null
            val (issuer, type, tail)=card.destructured
            val kind=if (type=="信用卡") "CREDIT" else "DEBIT"
            val digits=Regex("(?<![0-9])"+tail+"(?![0-9])")
            return db.accountDao().allForPush().singleOrNull { a ->
                !a.deleted && !a.hidden && a.availableIn(ledger) && a.currency=="CNY" &&
                    a.kind==kind && issuer in a.name && digits.containsMatchIn(a.name)
            }?.id
        }
        resolveWalletAccount(method)?.let { return it }
        if(SyncNamespace.isFamilyId(ledger)) {
            // Only accounts in this shared space are candidates. Never publish a private bank account.
            val name=when {
                paidBy!=null && listOf("银行卡","储蓄卡","信用卡").any(paidBy::contains) -> "家庭银行卡"
                paidBy in setOf("微信支付","零钱","零钱通") || (allowGuess && pkg=="com.tencent.mm") -> "微信"
                paidBy in setOf("支付宝","支付宝支付","支付宝余额","余额","余额宝") || (allowGuess && pkg in setOf("com.eg.android.AlipayGphone","com.alipay.mobile.androidclient")) -> "支付宝"
                else -> return null
            }
            return db.accountDao().allForPush().singleOrNull {!it.deleted && it.availableIn(ledger) && it.name==name}?.id
        }
        if(pkg==CommerceOrder.PDD) {
            if(paidBy!=null && listOf("银行卡","储蓄卡","信用卡").any(paidBy::contains) && db.accountDao().byId("A2")?.deleted==false) return "A2"
            return null // 多多支付是支付通道，不能凭通道名假定现金/多多钱包。
        }
        return if (allowGuess) guessAccountId(pkg) else null
    }

    // ------------------------------------------------------------ 内部

    /**
     * 这个来源的开关是不是开着。
     *
     * `NOTIFY` 在 2026-10-01 随通知栏服务一起删掉了，运行时不会再有它进来。
     * 这里**显式**返回 false 而不是把分支删掉，是为了让"非读屏来源落到不跑"
     * 成为一个有意识的决定：将来加第二个来源时，这一行就是它的开关该在的位置，
     * 而不必重新把整条 `when` 找回来。
     */
    private fun channelOn(channel: AutoBook.CaptureChannel): Boolean =
        when (channel) {
            AutoBook.CaptureChannel.A11Y -> autoStore.accessibilityEnabled
            AutoBook.CaptureChannel.NOTIFY -> false
        }

    /**
     * 找可以合并进同一条草稿的既有记录。
     *
     * 两段判据，从弱到强依次尝试：
     *
     * 1. 跨源（[AutoBook.isSamePaymentEvent]）——另一条通路也报了同一笔。
     *    2026-10-01 通知栏通路整条删掉后，运行时只剩读屏一条，
     *    所以这一支现在恒不成立；留着是因为它定义的是"合并"与"丢弃"的分界。
     * 2. 同源近重复（[AutoBook.isSameChannelNearMiss] **且** [AutoBook.sameTxnIdentity]）——
     *    同一屏被读到两次的变体。金额同向同窗口只是**必要条件**，
     *    还必须有交易号或商户名兜底，否则两笔撞了金额的独立交易会被并成一条。
     *
     * 第 2 条为什么必须加身份判据，见 [AutoBook.sameTxnIdentity] 的注释。
     */
    private data class NearbyDrafts(val confirmed:AutoDraftEntity?=null,val similar:AutoDraftEntity?=null)

    private suspend fun findNearbyDrafts(
        amountMinor:Long, direction:String, at:Long, channel:AutoBook.CaptureChannel, merchant:String?,
        rawText:String?, originPackage:String, ledgerId:String, accountId:String?,
    ):NearbyDrafts {
        val incomingKey=PaymentId.authoritative(rawText.orEmpty())?.key
        val candidates=db.autoDraftDao().nearMisses(ledgerId,accountId,amountMinor,direction,
            at-AutoBook.CROSS_SOURCE_WINDOW_MS,at+AutoBook.CROSS_SOURCE_WINDOW_MS)
            .filter {it.originPackage==originPackage && it.restoreTxnId==null}
            .map {it to PaymentId.authoritative(it.rawText.orEmpty())?.key}
            .filter {(_,key)->LedgerDedupe.compatibleIdentity(incomingKey,key)}
        // Redrawing the exact same detail with a network warning is not
        // another transaction. Keep the channel, account and time window tight.
        fun withoutBanner(s:String)=s.lineSequence().map {it.trim()}.filter {it!="网络连接较慢" && it.isNotEmpty()}.toList()
        fun sameDetail(d:AutoDraftEntity):Boolean {
            val previous=d.rawText.orEmpty().substringBefore(RAW_SEPARATOR)
            // Only a verified checkout -> detail pair, never two independent checkout visits.
            if (originPackage==AlipayPaymentResult.PACKAGE && direction=="EXPENSE" &&
                !merchant.isNullOrBlank() && d.merchant==merchant && at>=d.occurredAt &&
                rawText!=null && "交易详情" in rawText && "转账成功" in rawText &&
                PaymentLink.paidTime(rawText)==null) {
                val rows=ScreenFields.collapse(rawText.lines())
                val orientation=ScreenFields.orientation(rows)
                val method=ScreenFields.valueNear(rows,"付款方式",orientation)
                val payee=ScreenFields.valueNear(rows,"收款方",orientation)
                if (method!=null && Regex("""\(\d{4}\)$""").containsMatchIn(method) && payee==merchant) {
                    val yuan=java.math.BigDecimal.valueOf(amountMinor,2).toPlainString()
                    val expected="回首页\n完成\n$method\n付款方式\n$payee\n收款方\n转账成功￥$yuan"
                    if (AlipayPaymentResult.canonicalText(previous)==expected) return true
                }
            }
            val first=withoutBanner(previous)
            val second=withoutBanner(rawText.orEmpty())
            if(first==second && ("网络连接较慢" in previous || "网络连接较慢" in rawText.orEmpty()))return true
            if(first.size<5 || first.asReversed()!=second || d.occurredAt!=at)return false
            // Some accessibility providers expose the identical tree in reverse.
            // Require exact contents, a paid timestamp and the same settled sum.
            val time=PaymentLink.paidTime(previous) ?: return false
            return time==at && PaymentLink.paidTime(rawText.orEmpty())==time
        }
        val confirmed=incomingKey?.let {id->candidates.singleOrNull {(_,key)->key==id}?.first}
            ?: if (incomingKey==null && originPackage in kapi.core.auto.WalletPaymentCompletion.packages &&
                rawText!=null && kapi.core.auto.PaymentPageIdentity.isDetail(rawText)) candidates.singleOrNull {(d,key)->
                    key==null && (d.merchant==merchant || merchant==null) && d.source==channel.name &&
                    !CaptureEntryPolicy.needsIndividualReview(d) && d.likelyDuplicateOf==null &&
                    kotlin.math.abs(d.occurredAt-at)<=5000 && d.currencyConversionJson==null &&
                    sameDetail(d)
                }?.first else null
        val similar=if(confirmed!=null) null else candidates.firstOrNull {(old,_)->
            AutoBook.sameReceiptCounterparty(old.merchant,merchant) &&
            (AutoBook.isSamePaymentEvent(old.amountMinor,old.direction,old.occurredAt,AutoBook.CaptureChannel.from(old.source),
                amountMinor,direction,at,channel) ||
                AutoBook.isSameChannelNearMiss(old.amountMinor,old.direction,old.occurredAt,amountMinor,direction,at))
        }?.first
        return NearbyDrafts(confirmed,similar)
    }

    private fun mergeSources(existing:AutoDraftEntity,channel:AutoBook.CaptureChannel?,vararg markers:String?):String =
        (existing.sources.split(',').map(String::trim)+listOfNotNull(channel?.name,*markers))
            .filter(String::isNotBlank).distinct().sorted().joinToString(",")

    // Multiple weak hits disable automatic confirmation but cannot point to an arbitrary row.
    private suspend fun postedReviewTargets(ledger:String,account:String?,amount:Long,direction:String,at:Long,
        key:String?,name:String?,text:String,now:Long,pkg:String?,prefix:ReceiptEvidence.Assessment?,
        e:ReceiptEvidence.Assessment?):List<String> {
        val nearby=findWeakPostedTwins(amount,direction,at,ledger,account,key,name)
        if(pkg !in kapi.core.auto.WalletOcrPolicy.packages)return nearby
        val alias=e?.takeIf {it.merchantProof?.grade==kapi.core.auto.MerchantConsensus.Grade.CORROBORATED}
            ?.fact(ReceiptEvidence.Field.MERCHANT)?.value
        return (nearby+truncatedWechatMatches(ledger,account,prefix)+
            walletPostedReviewMatches(ledger,amount,direction,text,now,account,alias)).distinct()
    }

    private suspend fun findWeakPostedTwins(amountMinor:Long,direction:String,at:Long,ledgerId:String,accountId:String?,
        incomingKey:String?,merchant:String?):List<String> {
        if(merchant.isNullOrBlank())return emptyList()
        val span=AutoBook.CROSS_SOURCE_WINDOW_MS
        return db.txnDao().sameAmountNear(ledgerId,accountId,amountMinor,direction,at-span,at+span+1)
            .filter {ledgerRow-> !ledgerRow.deleted &&
                AutoBook.sameReceiptCounterparty(ledgerRow.merchant,merchant) &&
                LedgerDedupe.compatibleIdentity(incomingKey,LedgerDedupe.identity(ledgerRow.externalKey,ledgerRow.note)) &&
                sameRecorder(ledgerRow,ledgerId)
            }.map {it.id}
    }

    /**
     * 按来源 App 猜账户。
     *
     * 猜错的可能性不小，所以只是给确认页一个**预选值**。账户错了比金额错了更难
     * 发现——金额看着就不对，账户要到对账那天才暴露。
     */
    private fun guessAccountId(pkg: String): String = when (pkg) {
        "com.tencent.mm" -> "A4"                    // 微信钱包
        "com.eg.android.AlipayGphone",
        "com.alipay.mobile.androidclient",
        "com.unionpay" -> "A3"                      // 支付宝 / 云闪付
        else -> "A2"                                // 其余多半是银行 App
    }

    /**
     * 旧实现留档（已无调用点）。
     *
     * 原来是拿商户名去**精确匹配**分类名：`db.categoryDao().byName(ledgerId, direction, 商户名)`。
     * 实际上永远匹配不上——商户叫「星巴克」，没有哪个分类叫「星巴克」。所以它等于
     * 没有自动分类，每一笔进账都是「未分类」。
     *
     * 真正的实现在 [AutoCategory]，规则表在 `core` 的 `CategoryRules`（那里才有单测钉着）。
     * 直接删掉是因为留着一个语义完全相反的同名函数，下一个人会以为它还在生效。
     */
    private suspend fun guessCategoryIdExactNameOnly(
        ledgerId: String, merchant: String?, direction: String,
    ): String? {
        val name = merchant?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return db.categoryDao().byName(ledgerId, direction, name)?.id
    }

    companion object {

        /** 草稿算"还活着"的窗口。正常路径（确认/自动入账/✕ 放弃）都会删草稿，
         * 活过这个窗口的只剩异常泄漏，不再当作"记录存在"的证据。 */
        private const val DRAFT_ALIVE_MS = 30 * 60_000L
        private val FULL_WECHAT_PAYMENT=Regex("WECHAT_TXN:4[0-9]{27}")
        private const val TAG = "AutoCapture"
        private const val DEFAULT_ACCOUNT_ID = "A1"
        private const val MAX_RAW = 2000
        internal const val RAW_SEPARATOR = "\n———\n"
    }
}
