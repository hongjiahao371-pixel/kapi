package kapi.ledger.auto

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kapi.core.auto.PaymentLink
import kapi.core.auto.NoteComposer
import kapi.core.auto.CaptureTimeline.Stage
import kapi.core.auto.CaptureTimeline.Reason
import kapi.ledger.diagnostics.CaptureDiagnostics
import kapi.ledger.R
import kapi.core.llm.LocalTextParser
import kapi.core.llm.Money
import kapi.ledger.container
import kapi.ledger.data.availableIn
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.AccountEntity
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.LedgerRepository
import kapi.ledger.sync.LocalEditWriter
import androidx.room.withTransaction
import kapi.ledger.sync.asJsonString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.core.view.doOnLayout
import android.view.animation.PathInterpolator

/**
 * 识别到支付后的**悬浮确认窗**：从屏幕底部弹出，占 2/3 屏高，类别已归好，
 * 用户三选一——确认入账 / 不记了 / 忽略（留待确认）。
 *
 * ## 与草稿的关系（2026-10-02）
 *
 * 悬浮窗**不替代**草稿：[AutoCapturePipeline] 照旧建 [kapi.ledger.data.AutoDraftEntity]
 * （去重/合并/兜底语义全部不变），本窗只是把「待确认」提前推到用户眼前——
 * - 确认 → 走与 DraftsScreen.confirmNow 完全相同的落库路径，删草稿
 * - 不记了 → 删草稿
 * - 忽略 / ✕ / 90 秒超时 → 什么都不动，草稿留在待确认页兜底
 *
 * 因此悬浮窗挂掉、没授权、被用户随手划走，都**不会丢数据**。
 *
 * ## 权限
 *
 * TYPE_APPLICATION_OVERLAY 需要「显示在其它应用上层」特殊权限——清单里已声明
 * （悬浮球时代留下），但授权必须用户在系统设置里手动给。没授权时 [show] 直接
 * 返回，草稿走原有兜底；设置页有开关和授权入口。
 *
 * ## 为什么用裸 View 不用 Compose
 *
 * 服务窗口没有 Compose 的生命周期宿主，挂 ComposeView 要额外接
 * ViewCompositionStrategy 和 LifecycleOwner——为一个两按钮的确认条不值得。
 * 裸 View 的另一个好处：样式与主题解耦，深浅色都用同一套深色玻璃参数
 * （悬浮窗永远浮在别人的 App 上，背景不可控，深色卡对比度最稳）。
 */
class BillOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
        CaptureDiagnostics.draft(currentDraftId,Stage.PRESENTATION_FAILED,Reason.PIPELINE_EXCEPTION)
        kapi.ledger.diagnostics.DiagnosticLog.w("BillOverlay","卡片准备失败，草稿保留待确认",error)
    })
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: View? = null
    private var accessibilityWindow = false
    private var compactWindow = false
    private var bottomWindow = false
    private var dismissingWindow = false

    override fun onCreate() {
        super.onCreate()
        instance=this
    }

    /** 当前窗上那笔草稿。同一时刻只显示一笔——新草稿来了直接顶掉旧的（旧稿留待确认）。 */
    private var currentDraftId: String? = null
    private val confirmingDrafts=mutableSetOf<String>()
    private var cardRequestVersion = 0L

    private enum class Mode { CONFIRM, RECORDED }

    private var mode = Mode.CONFIRM

    /** 当前窗的原文指纹与弹出时刻：同一页的事件流会在几秒内反复触发，去重弹窗自己。 */
    private var lastShownKey: String? = null
    private var lastShownAtMs: Long = 0

    /** 用户在窗上改过的类目（null = 没改，确认时用 AutoCategory 的解析结果）。 */
    private var pickedCategory: CategoryEntity? = null
    private var categoryDecision:kapi.core.auto.CategoryIntelligence.Decision?=null

    /** 用户在窗上改过的备注（null = 没改）。 */
    private var pickedNote: String? = null

    /** 用户在窗上改过的金额（展示串，确认时经 Money.parse 回 minor；null = 没改）。 */
    private var pickedAmount: String? = null
    private var pickedMerchant:String? = null
    private var pickedTimeText:String? = null
    private var pickedTimeConfirmed = false
    private var confirmationFeedback: TextView? = null
    private enum class ConfirmationIssue { AMOUNT, TIME, OTHER }
    private var confirmationIssue: ConfirmationIssue? = null

    /** 用户在窗上选过的账户 id（null = 没改，沿用草稿/推断账户）。 */
    private var pickedAccountId: String? = null

    private var allAccounts: List<AccountEntity> = emptyList()

    private var visibleVisit: String? = null
    private var explicitlyEditing = false
    private var recordingAgain = false
    private data class MerchantCheck(val source: kapi.ledger.data.TxnEntity, val candidate: String, val visit: String)
    private var merchantCheck: MerchantCheck? = null
    private var comparingMerchant = false
    private var recordedSource: kapi.ledger.data.TxnEntity? = null

    private fun editing(): Boolean = !dismissingWindow && root != null && !compactWindow && (explicitlyEditing ||
        recordingAgain || currentDraftId?.let { it in confirmingDrafts } == true ||
            pickedCategory != null || pickedAmount != null || pickedNote != null || pickedAccountId != null ||
            pickedMerchant != null || pickedTimeText != null || pickedTimeConfirmed)

    private fun resetFields() {
        merchantCheck = null
        comparingMerchant = false
        recordedSource = null
        pickedCategory = null
        pickedNote = null
        pickedAmount = null
        pickedMerchant = null
        pickedTimeText = null
        pickedTimeConfirmed = false
        pickedAccountId = null
        categoryDecision = null
        allAccounts = emptyList()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if(mode==Mode.CONFIRM && root!=null)CaptureDiagnostics.draft(currentDraftId,Stage.DEFERRED,Reason.SERVICE_STOPPED)
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        removeWindow()
        if(instance===this) instance=null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!kapi.ledger.privacy.PrivacyAccess.allowed) { stopSelf(); return START_NOT_STICKY }
        val visit = intent?.getStringExtra("page_visit") ?: ReceiptLiveDismissals.visit(this)
        val presentation = intent?.getStringExtra("presentation_token")
        when (intent?.getStringExtra(EXTRA_MODE)) {
            "dismiss_capsule" -> dismissCapsule(intent.getStringExtra(EXTRA_DRAFT_ID),intent.getStringExtra("presentation_token"),
                intent.getStringExtra("page_visit"),intent.getLongExtra("expires_at",0L))
            "native_card" -> Unit // System card stays in place; a body tap never opens an overlay.
            "native_confirm" -> confirmNative(intent.getStringExtra(EXTRA_DRAFT_ID), intent.getStringExtra("review_token"), presentation)
            "expand" -> {
                intent.getStringExtra(EXTRA_DRAFT_ID)?.let {
                    if (ReceiptLiveNotification.owns(this, it, presentation)) {
                        container.autoBookStore.receiptSession.editing(it)
                        ReceiptLiveNotification.cancel(this)
                        showConfirm(it, forceDetailed = true)
                    }
                }
            }
            "close_recorded", "review_recorded", "compare_merchant" -> {
                if (presentation != null && presentation == ReceiptLiveNotification.currentPresentationToken(this) &&
                    ReceiptLiveNotification.currentDraftId(this) == null && visit == ReceiptLiveDismissals.visit(this)) {
                    val id = intent.getStringExtra("recorded_txn") ?: return START_NOT_STICKY
                    val expired = System.currentTimeMillis() >= intent.getLongExtra("expires_at", 0L)
                    if (!expired && intent.getStringExtra(EXTRA_MODE) != "close_recorded") {
                        val compare = intent.getStringExtra(EXTRA_MODE) == "compare_merchant"
                        val pending = merchantCheck?.takeIf { it.source.id == id && it.visit == visit }
                        if (compare && pending == null) {
                            ReceiptLiveNotification.cancel(this)
                            android.widget.Toast.makeText(this, "请重新打开账单详情核对商户", android.widget.Toast.LENGTH_SHORT).show()
                            return START_NOT_STICKY
                        }
                        if (!Settings.canDrawOverlays(this)) {
                            android.widget.Toast.makeText(this, "请先允许归账显示悬浮窗，再核对账单", android.widget.Toast.LENGTH_LONG).show()
                            return START_NOT_STICKY
                        }
                        ReceiptLiveNotification.cancel(this)
                        removeWindow()
                        showRecorded("", System.currentTimeMillis(), null, id, forceDetailed = true, pending = pending, compare = compare)
                    } else {
                        ReceiptLiveNotification.cancel(this)
                        if (mode == Mode.RECORDED && compactWindow && recordedSource?.id == id) dismissWindow()
                    }
                }
            }
            MODE_RECORDED -> {
                val text = intent.getStringExtra(EXTRA_RAW_TEXT) ?: return START_NOT_STICKY
                val at = intent.getLongExtra(EXTRA_OCCURRED_AT, System.currentTimeMillis())
                val pkg = intent.getStringExtra(EXTRA_PKG)
                if (visit == ReceiptLiveDismissals.visit(this)) showRecorded(text, at, pkg, intent.getStringExtra("recorded_txn"))
            }
            MODE_AUTOPOST -> {
                val draftId = intent.getStringExtra(EXTRA_DRAFT_ID) ?: return START_NOT_STICKY
                autoPostAndShow(draftId, visit)
            }
            else -> {
                val draftId = intent?.getStringExtra(EXTRA_DRAFT_ID)
                if (draftId != null && visit == ReceiptLiveDismissals.visit(this)) showConfirm(draftId)
            }
        }
        return START_NOT_STICKY
    }

    /** A dismissal for an older notification must never close the current receipt. No ledger write. */
    private fun dismissCapsule(draftId: String?, token: String?, pageVisit: String?, expiresAt: Long) {
        if (draftId == null) return
        if (draftId != ReceiptLiveNotification.currentDraftId(this) || token == null ||
            token != ReceiptLiveNotification.currentPresentationToken(this)) return
        // A notification timeout also sends deleteIntent. It is not a user's "later".
        if(expiresAt==0L || System.currentTimeMillis()<expiresAt)
            ReceiptLiveDismissals.record(this, draftId,pageVisit ?: ReceiptLiveDismissals.visit(this))
        if (draftId == currentDraftId) dismissWindow()
        ReceiptLiveNotification.cancel(this)
    }

    private fun confirmNative(id: String?, token: String?, presentation: String?) {
        if (id == null || token == null || !ReceiptLiveNotification.owns(this, id, presentation)) return
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { ReceiptInlineReview.confirm(this@BillOverlayService, id, token, presentation) } }
            if (!ReceiptLiveNotification.owns(this@BillOverlayService, id, presentation)) return@launch
            when (val outcome = result.getOrNull()) {
                is ReceiptInlineReview.Result.Saved -> {
                    if (currentDraftId == id) dismissWindow()
                    ReceiptLiveNotification.saved(this@BillOverlayService, outcome.draft)
                }
                is ReceiptInlineReview.Result.NeedsReview -> {
                    android.widget.Toast.makeText(this@BillOverlayService, outcome.message, android.widget.Toast.LENGTH_SHORT).show()
                    ReceiptLiveNotification.cancel(this@BillOverlayService)
                    showConfirm(id, forceDetailed = true) // A deliberate confirm tap opens review for essential missing fields.
                }
                ReceiptInlineReview.Result.Unchanged -> Unit
                null -> android.widget.Toast.makeText(this@BillOverlayService, "暂未保存，账单仍在待确认中", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 入口一：管线在 Drafted 之后调用（没记录过的账单）。无权限时静默跳过。 */
    private fun showConfirm(draftId: String, forceDetailed: Boolean = false) {
        CaptureDiagnostics.draft(draftId,Stage.PRESENTATION_REQUESTED)
        if (editing() && !(forceDetailed && currentDraftId == draftId)) {
            // Another receipt must not replace fields the user is currently editing. Its durable draft is the queue.
            CaptureDiagnostics.draft(draftId,Stage.DEFERRED,Reason.USER_EDITING);return
        }
        if(forceDetailed)container.autoBookStore.receiptSession.editing(draftId)
        if(forceDetailed)CaptureDiagnostics.draft(draftId,Stage.EDITING)
        val style = container.autoBookStore.popupStyle
        val capsule = !forceDetailed && style == AutoBookStore.POPUP_CAPSULE
        val minimal = !forceDetailed && style == AutoBookStore.POPUP_MINIMAL
        if (capsule && ReceiptLiveDismissals.contains(this, draftId)) {
            CaptureDiagnostics.draft(draftId,Stage.DEFERRED,Reason.USER_DISMISSED);return
        }
        if (!Settings.canDrawOverlays(this) && !capsule) {
            CaptureDiagnostics.draft(draftId,Stage.DEFERRED,Reason.WINDOW_ADD_FAILED)
            // Notification action remains useful even if overlay permission was revoked.
            packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { startActivity(it) }
            return
        }
        // 回跳美团沿用同一草稿；已展示的确认窗保留用户的金额/分类/备注选择。
        val refresh = mode == Mode.CONFIRM && currentDraftId == draftId && root != null && !compactWindow
        if (!refresh) {
            removeWindow()
            resetFields()
            if (ReceiptLiveNotification.currentPresentationToken(this) != null) ReceiptLiveNotification.cancel(this)
        }
        val request = ++cardRequestVersion
        val visit = ReceiptLiveDismissals.visit(this)
        visibleVisit = visit
        explicitlyEditing = forceDetailed
        mode = Mode.CONFIRM
        currentDraftId = draftId
        scope.launch {
            // Reload after dispatch. A correction, dismissal or duplicate could have
            // arrived before the service started. Keep this review local to this job.
            val review = withContext(Dispatchers.IO) {
                container.db.autoDraftDao().byId(draftId)?.let(container.autoCapture::forPresentation)
                    ?.let(::DraftReview)?.also {
                        if (it.queueCard && !forceDetailed) it.queueHint
                        if (capsule) it.merchantNeedsCheck
                    }
            } ?: run {CaptureDiagnostics.draft(draftId,Stage.DEFERRED,Reason.STALE_RESULT);return@launch}
            if (request != cardRequestVersion || currentDraftId != draftId) return@launch
            val draft = review.draft
            if(review.queueCard) {
                if(visit!=ReceiptLiveDismissals.visit(this@BillOverlayService) || ReceiptLiveDismissals.contains(this@BillOverlayService,draftId))return@launch
                val token=java.util.UUID.randomUUID().toString()
                val open=ReceiptLiveNotification.queueIntent(this@BillOverlayService,draftId,token)
                // The draft may have gained a duplicate or dispute since the card was shown.
                if (forceDetailed) {
                    removeWindow()
                    runCatching { open.send() }.onFailure {
                        android.widget.Toast.makeText(this@BillOverlayService, "请打开归账，在待确认中逐笔核对", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val hint = review.queueHint
                if (request != cardRequestVersion || currentDraftId != draftId ||
                    visit != ReceiptLiveDismissals.visit(this@BillOverlayService) ||
                    ReceiptLiveDismissals.contains(this@BillOverlayService, draftId)) return@launch
                if(capsule) {
                    val extras=withContext(Dispatchers.IO) { ReceiptVendorNotifications.prepare(this@BillOverlayService,open) }
                    if(request!=cardRequestVersion || currentDraftId!=draftId)return@launch
                    val posted = ReceiptLiveNotification.pending(this@BillOverlayService,draft,null,null,extras,
                        presentation=token,pageVisit=visit,queueTarget=open,queueHint=hint,draftReview=review)
                    pendingFallback(draft, visit, token, posted, status = hint.compact) {
                        runCatching { open.send() }
                    }
                } else showCapsule(draft.amountMinor,false,draft.originPackage,draft.rawText,status=hint.compact) {
                    runCatching { open.send() }
                }
                return@launch
            }
            if (review.requiresQueue || CaptureEntryPolicy.bankRefund(draft) ||
                kapi.core.auto.ReceiptSettlement.problem(draft.rawText.orEmpty())!=null) {
                ReceiptLiveNotification.cancel(this@BillOverlayService)
                CaptureDiagnostics.draft(draftId,Stage.DEFERRED,Reason.WRONG_PAGE)
                return@launch
            }
            // Keep the captured row intact for eligibility and the final transaction check.
            // The editor renders its in-progress amount, note and account from picked fields.
            if (minimal) {
                if (request != cardRequestVersion || currentDraftId != draftId || visit != ReceiptLiveDismissals.visit(this@BillOverlayService)) return@launch
                showCapsule(draft.amountMinor, false, draft.originPackage, draft.rawText) {
                    showConfirm(draftId, forceDetailed = true)
                }
                return@launch
            }
            if (capsule) {
                val presentation = java.util.UUID.randomUUID().toString()
                val vendorExtras = withContext(Dispatchers.IO) { ReceiptLiveNotification.vendorExtras(this@BillOverlayService, draftId, presentation) }
                if (request != cardRequestVersion || currentDraftId != draftId) return@launch
                removeWindow()
                val previewVersion = cardRequestVersion
                val preview = withContext(Dispatchers.IO) { ReceiptInlineReview.preview(this@BillOverlayService, review) }
                if (currentDraftId != draftId || previewVersion != cardRequestVersion || visit != ReceiptLiveDismissals.visit(this@BillOverlayService)) return@launch
                val posted = ReceiptLiveNotification.pending(this@BillOverlayService, draft, preview.category, preview.account, vendorExtras, preview,
                    presentation = presentation, pageVisit = visit, draftReview = review)
                pendingFallback(draft, visit, presentation, posted, category = preview.category) {
                    showConfirm(draftId, forceDetailed = true)
                }
                return@launch
            }
            val selectedAccountId = pickedAccountId ?: draft.accountId
            val decision = withContext(Dispatchers.IO) {
                runCatching {
                    AutoCategory.decision(
                        db = container.db,
                        ledgerId = draft.ledgerId,
                        merchant = draft.merchant,
                        rawText = container.autoBookStore.categoryText(draft,CaptureEntryPolicy.categoryText(review)),
                        direction = draft.direction, accountId=selectedAccountId,
                    )
                }.getOrNull()
            }
            if (request != cardRequestVersion || currentDraftId != draftId) return@launch
            val resolved=decision?.categoryId
            CaptureDiagnostics.draft(draftId,Stage.CLASSIFIED,if(decision==null || decision.needsReview)Reason.NEEDS_REVIEW else Reason.NONE)
            val categories = withContext(Dispatchers.IO) {
                container.db.categoryDao()
                    .observeForLedger(draft.ledgerId)
                    .first()
                    .filter { !it.deleted && it.kind == draft.direction }
            }
            val accounts = withContext(Dispatchers.IO) {
                container.db.accountDao().allForPush().filter { !it.deleted && !it.hidden && it.currency == "CNY" && it.availableIn(draft.ledgerId) }
            }
            val account = withContext(Dispatchers.IO) {
                selectedAccountId?.let { container.db.accountDao().byId(it) }
            }
            if (request != cardRequestVersion || currentDraftId != draftId) return@launch
            if (!forceDetailed && (visit != ReceiptLiveDismissals.visit(this@BillOverlayService) || editing())) return@launch
            categoryDecision = decision
            allAccounts = accounts
            showWindow(draft, pickedCategory?.id ?: resolved, categories, account?.name, refresh)
            explicitlyEditing = forceDetailed && root != null
        }
    }

    private fun canShowCapsule(): Boolean =
        kapi.ledger.privacy.PrivacyAccess.allowed && Settings.canDrawOverlays(this) &&
            getSystemService(android.os.PowerManager::class.java).isInteractive &&
            !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked

    /** Queue-only cards get the same fallback as ordinary drafts, with no confirm action.
     * Promotion still counts if another system activity happens to be in front of our card. */
    private fun pendingFallback(
        draft: AutoDraftEntity, visit: String, token: String, posted: Boolean,
        status: String? = null, category: String? = null, review: () -> Unit,
    ) {
        val version = cardRequestVersion
        fun current() = currentDraftId == draft.id && visibleVisit == visit &&
            visit == ReceiptLiveDismissals.visit(this) && !ReceiptLiveDismissals.contains(this, draft.id) &&
            container.autoBookStore.overlayConfirmEnabled &&
            container.autoBookStore.popupStyle == AutoBookStore.POPUP_CAPSULE &&
            container.repository.selectedLedger.value == draft.ledgerId &&
            (!posted || ReceiptLiveNotification.owns(this, draft.id, token))
        fun compact() {
            if (version != cardRequestVersion || !current() || !canShowCapsule()) return
            if (posted && ReceiptLiveNotification.promoted(this)) return
            showCapsule(draft.amountMinor, false, draft.originPackage, draft.rawText, status, category) {
                if (current() && canShowCapsule()) {
                    if (posted) ReceiptLiveNotification.cancel(this)
                    review()
                }
            }
        }
        if (posted) handler.postDelayed({ compact() }, 350) else compact()
    }

    private fun correctMerchant(card: View, comparison: MerchantCheck) {
        if (merchantCheck !== comparison || mode != Mode.RECORDED || recordingAgain || root !== card) return
        val original = comparison.source
        recordingAgain = true
        scope.launch {
            try {
                container.db.withTransaction {
                    check(container.db.txnDao().byId(original.id) == original &&
                        original.ledgerId == container.repository.selectedLedger.value &&
                        comparison.visit == ReceiptLiveDismissals.visit(this@BillOverlayService))
                    check(container.editor.editField(original.id, "merchant", comparison.candidate.asJsonString(),
                        container.familyLinks.deviceFor(original.ledgerId) ?: container.tokenStore.deviceId))
                }
                container.autoBookStore.merchantCorrections.remember(container.db,original.id,original.merchant)
                if (root === card) dismissWindow()
                android.widget.Toast.makeText(this@BillOverlayService, "已更正原账商户", android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (root === card) dismissWindow()
                android.widget.Toast.makeText(this@BillOverlayService, "未更正，请重新打开账单核对", android.widget.Toast.LENGTH_SHORT).show()
            } finally {
                recordingAgain = false
            }
        }
    }

    /**
     * 入口二：去重命中（这笔之前记过）之后调用。没有草稿行，信息从账单
     * 原文现解析；解析不出金额（非支付页/加载残屏）就静默跳过。
     */
    private fun showRecorded(text: String, at: Long, pkg: String?, txnId: String?, forceDetailed: Boolean = false,
        pending: MerchantCheck? = null, compare: Boolean = false) {
        if (editing() || recordingAgain) return
        val style = container.autoBookStore.popupStyle
        val capsule = !forceDetailed && txnId != null && style == AutoBookStore.POPUP_CAPSULE
        val minimal = !forceDetailed && txnId != null && style == AutoBookStore.POPUP_MINIMAL
        if (style == "off" || (!capsule && !Settings.canDrawOverlays(this))) return
        val request = ++cardRequestVersion
        val visit = ReceiptLiveDismissals.visit(this)
        val ledger = container.repository.selectedLedger.value
        scope.launch {
            val original = txnId?.let { id ->
                val row = container.db.txnDao().byId(id) ?: return@launch
                if (row.deleted || row.ledgerId != ledger || row.toAccountId != null ||
                    row.amountMinor <= 0 || !CaptureEntryPolicy.standard(row.direction) ||
                    !container.editor.canEdit(row)) return@launch
                row
            }
            val comparison = when {
                original == null -> null
                forceDetailed -> pending?.takeIf { it.source == original && it.visit == visit }
                else -> withContext(Dispatchers.Default) {
                    val page=kapi.core.auto.ReceiptEvidence.evaluate(pkg, text, at)
                    val suggestion=ReceiptFieldReview.merchantDifference(original,page)
                    if(suggestion==null) {
                        val saved=kapi.ledger.data.LedgerDedupe.identity(original.externalKey,original.note)
                        val reason=when {
                            original.merchant==page.fact(kapi.core.auto.ReceiptEvidence.Field.MERCHANT).value -> "SAME"
                            original.source !in setOf("A11Y","OCR","LOCAL_FALLBACK","LLM") -> "SOURCE"
                            page.parsed?.best?.amountMinor!=original.amountMinor -> "AMOUNT"
                            page.time?.selectedAt?.div(1000)!=original.occurredAt/1000 -> "TIME"
                            saved!=page.identity?.provider -> "KEY_MISMATCH"
                            saved==null -> "KEY_MISSING"
                            page.requiresReview -> "REVIEW"
                            page.merchantProof?.grade!=kapi.core.auto.MerchantConsensus.Grade.CORROBORATED -> "WEAK"
                            else -> "UNSUPPORTED"
                        }
                        kapi.ledger.diagnostics.DiagnosticLog.d("BillOverlay","merchantCheck="+reason)
                    }
                    suggestion?.let { MerchantCheck(original, it, visit) }
                }
            }
            if (compare && comparison == null) return@launch
            val result = if (original == null) LocalTextParser.parse(text, at) else null
            if (original == null && (result == null || !CaptureEntryPolicy.standard(result.direction.name) ||
                    result.amountConflict)) return@launch
            val direction = original?.direction ?: requireNotNull(result).direction.name
            val categories = container.db.categoryDao().observeForLedger(ledger).first()
                .filter { !it.deleted && it.kind == direction }
            val accounts = container.db.accountDao().observeForLedger(ledger).first()
                .filter { !it.deleted && !it.hidden && it.currency == "CNY" && it.availableIn(ledger) }
            val account = accounts.firstOrNull { it.id == original?.accountId }
            val storedCategory = categories.firstOrNull { it.id == original?.categoryId }
            // Merchant disagreement still vetoes corrections above and quick entry for
            // new drafts. A matched record displays the saved merchant exclusively.
            val recordedText = if (original == null) text else kapi.core.auto.MerchantConsensus.withoutReview(text)
            val rd = AutoDraftEntity(
                id = "", ledgerId = ledger,
                amountMinor = original?.amountMinor ?: requireNotNull(result).amountsMinor.first(),
                direction = direction, occurredAt = original?.occurredAt ?: requireNotNull(result).occurredAt,
                merchant = if (original != null) original.merchant else result?.merchant,
                note = if (original != null) original.note else NoteComposer.compose(text),
                accountId = account?.id, source = LocalEditWriter.SOURCE_LOCAL_FALLBACK,
                confidence = original?.confidence ?: requireNotNull(result).confidence,
                fingerprint = "", createdAt = System.currentTimeMillis(),
                originPackage = pkg, rawText = recordedText.take(2000), sources = "A11Y", evidenceCount = 1,
            )
            // Compact reminders show the original category only. Opening the editor
            // re-enters with forceDetailed and resolves missing categories there.
            val decision = if (storedCategory != null || capsule || minimal) null else withContext(Dispatchers.IO) {
                AutoCategory.decision(container.db, ledger, rd.merchant, text, direction, rd.accountId)
            }
            if (request != cardRequestVersion || visit != ReceiptLiveDismissals.visit(this@BillOverlayService) ||
                ledger != container.repository.selectedLedger.value || editing() ||
                style != container.autoBookStore.popupStyle || !container.autoBookStore.overlayConfirmEnabled ||
                CaptureEntryPolicy.needsIndividualReview(rd)) return@launch
            removeWindow()
            ReceiptLiveNotification.cancel(this@BillOverlayService)
            resetFields()
            mode = Mode.RECORDED
            currentDraftId = null
            merchantCheck = comparison
            comparingMerchant = compare
            recordedSource = original
            visibleVisit = visit
            categoryDecision = decision
            allAccounts = accounts
            if (original != null && (capsule || minimal)) {
                val service = this@BillOverlayService
                val category = storedCategory?.parentTextOrNull(categories)
                val token = java.util.UUID.randomUUID().toString()
                val expires = System.currentTimeMillis() + AUTO_HIDE_MS
                val submitted = capsule && ReceiptLiveNotification.recorded(service, original, category, account?.name,
                    token, visit, expires, comparison?.candidate)
                val version = cardRequestVersion
                fun current() = visibleVisit == visit && visit == ReceiptLiveDismissals.visit(service) &&
                    ledger == container.repository.selectedLedger.value && container.autoBookStore.overlayConfirmEnabled &&
                    style == container.autoBookStore.popupStyle && System.currentTimeMillis() < expires &&
                    (!submitted || token == ReceiptLiveNotification.currentPresentationToken(service))
                fun compact() {
                    if (version != cardRequestVersion || !current()) return
                    val promoted = submitted && ReceiptLiveNotification.promoted(service)
                    kapi.ledger.diagnostics.DiagnosticLog.d("BillOverlay", "已记录提醒 live=$submitted promoted=$promoted compare=${comparison != null}")
                    if (promoted || !Settings.canDrawOverlays(service)) return
                    showCapsule(rd.amountMinor, false, pkg, text, status = "已记录", category = storedCategory?.name) {
                        if (current()) {
                            if (submitted) ReceiptLiveNotification.cancel(service)
                            showRecorded(text, at, pkg, original.id, forceDetailed = true, pending = comparison)
                        }
                    }
                }
                if (submitted) handler.postDelayed({ compact() }, 350) else compact()
                return@launch
            }
            showWindow(rd, storedCategory?.id ?: decision?.categoryId, categories, account?.name)
        }
    }

    // ------------------------------------------------------------ 窗口

    private fun showWindow(
        draft: AutoDraftEntity,
        resolvedCategoryId: String?,
        categories: List<CategoryEntity>,
        accountName: String?,
        refresh: Boolean = false,
    ) {
        if (CaptureEntryPolicy.requiresQueue(draft)) return
        val existing = if (refresh && !dismissingWindow) root as? LinearLayout else null
        if (existing == null) removeWindow()
        val host=overlayHost(draft.originPackage,draft.rawText)
        val wm=host.first
        val screenH = resources.displayMetrics.heightPixels
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val card = buildCard(draft, resolvedCategoryId, categories, accountName, density) as LinearLayout
        fun trackInput(v: View) {
            if (v is EditText) v.setOnTouchListener { _, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) explicitlyEditing = true
                false
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) trackInput(v.getChildAt(i))
        }
        trackInput(card)
        if (existing != null) {
            // 保留同一个系统窗口，原地补全商品/分类，避免再次入场与闪烁。
            existing.removeAllViews()
            while (card.childCount > 0) {
                val child = card.getChildAt(0)
                card.removeViewAt(0)
                existing.addView(child)
            }
            return
        }

        // 高度 WRAP_CONTENT：窗口随内容伸缩（内部 ScrollView 自己封顶），
        // 重回「少内容少占屏、多内容不出屏」。
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            host.second,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        params.gravity = Gravity.BOTTOM
        // 刻意**不做**背景模糊：悬浮窗下面是用户正在看的账单详情页，
        // 模糊它等于把用户要看的内容糊掉（2026-10-02 用户反馈）。
        // 白卡的「玻璃感」由高不透明度+描边+投影表达，不吃背景。
        // WRAP_CONTENT is -2, not the measured height. Hide before adding the window,
        // then begin the slide only after its first layout gives us an actual height.
        card.alpha = 0f
        root = card
        bottomWindow = true
        try { wm.addView(card, params) } catch(e:RuntimeException) {
            root=null
            CaptureDiagnostics.draft(draft.id,Stage.PRESENTATION_FAILED,Reason.WINDOW_ADD_FAILED)
            kapi.ledger.diagnostics.DiagnosticLog.w("BillOverlay","确认窗未能显示，草稿保留待确认",e)
            // An OS notification is a second presentation path, never a second bill.
            if (draft.id.isNotBlank()) ReceiptLiveNotification.pending(this,draft,categories.find {it.id==resolvedCategoryId}?.name,accountName)
            return
        }
        kapi.ledger.diagnostics.DiagnosticLog.d("BillOverlay","显示确认窗 type=${host.second}")
        windowManager = wm
        accessibilityWindow=host.second==WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        enterWindow(card, fromBottom = true)
        // 90 秒无操作自动收起：草稿留在待确认，不丢数据
        fun expireIdleCard() {
            if (root !== card || dismissingWindow) return
            if (editing()) handler.postDelayed({ expireIdleCard() }, AUTO_HIDE_MS)
            else {
                CaptureDiagnostics.draft(currentDraftId, Stage.EXPIRED)
                dismissWindow()
            }
        }
        handler.postDelayed({ expireIdleCard() }, AUTO_HIDE_MS)
    }

    private fun enterWindow(view: View, fromBottom: Boolean) {
        var completed=false
        fun current() = root === view && view.isAttachedToWindow && !dismissingWindow
        fun visible() {
            if(current() && !completed) {
                completed=true
                if(mode==Mode.CONFIRM) CaptureDiagnostics.draft(currentDraftId,Stage.WINDOW_VISIBLE)
            }
        }
        view.doOnLayout {
            if (!current() || completed) return@doOnLayout
            view.translationY = if (fromBottom) view.height.toFloat() else -view.height.toFloat()
            view.postOnAnimation {
                if (current() && !completed) view.animate().alpha(1f).translationY(0f)
                    .setDuration(260).setInterpolator(PathInterpolator(.2f, .8f, .2f, 1f))
                    .withEndAction { visible() }.start()
            }
        }
        // Some OEMs defer an initially transparent overlay's first animation frame.
        // A dim layer must never remain over the wallet without its review card.
        // This only restores this same view; it neither re-captures nor re-posts a bill.
        handler.postDelayed({
            if(current() && !completed && (view.alpha < .99f || kotlin.math.abs(view.translationY) > .5f)) {
                view.animate().withEndAction(null).cancel()
                view.alpha=1f;view.translationY=0f
                view.requestLayout();view.invalidate()
                visible()
            }
        },1_000)
    }

    /** Replacements and service shutdown use immediate removal. User dismissal is animated.
     * An old animation callback may never remove a new receipt or run its completion action. */
    private fun dismissWindow(after: () -> Unit = {}) {
        val view = root ?: run { after(); return }
        if (dismissingWindow) return
        dismissingWindow = true
        ++cardRequestVersion
        handler.removeCallbacksAndMessages(null)
        view.animate().cancel()
        fun disable(v: View) {
            v.isEnabled = false
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) disable(v.getChildAt(i))
        }
        disable(view)
        val endY = if (bottomWindow) view.height.toFloat() else -view.height.toFloat()
        view.animate().alpha(0f).translationY(endY).setDuration(190)
            .setInterpolator(PathInterpolator(.4f, 0f, 1f, 1f)).withEndAction {
                if (root === view) { removeWindow(); after() }
            }.start()
    }

    private fun savedInPlace(amountMinor: Long) {
        val card = root as? LinearLayout ?: return
        if (dismissingWindow) return
        ++cardRequestVersion
        handler.removeCallbacksAndMessages(null)
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(card.windowToken, 0)
        card.animate().cancel()
        card.removeAllViews()
        resetFields()
        explicitlyEditing = false
        currentDraftId = null
        val params = card.layoutParams as WindowManager.LayoutParams
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { windowManager?.updateViewLayout(card, params) }
        val gap = (12 * resources.displayMetrics.density).toInt()
        card.setPadding(gap * 2, gap, gap * 2, gap)
        card.addView(TextView(this).apply {
            text = "已入账  " + ReceiptLiveNotification.amount(amountMinor)
            setTextColor(Color.parseColor("#15744D"))
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, gap, 0, gap)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        card.alpha = .65f
        card.translationY = gap.toFloat()
        card.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(180)
            .setInterpolator(PathInterpolator(.2f, .8f, .2f, 1f)).start()
        handler.postDelayed({ if (root === card) dismissWindow() }, 1600)
    }

    private fun closeReviewWindow() {
        if (mode == Mode.RECORDED && compactWindow && ReceiptLiveNotification.currentDraftId(this) == null) {
            visibleVisit?.let { ReceiptLiveNotification.cancelVisit(this, it) }
        }
        CaptureDiagnostics.draft(currentDraftId,Stage.DISMISSED,Reason.USER_DISMISSED)
        if (container.autoBookStore.popupStyle == AutoBookStore.POPUP_CAPSULE) currentDraftId?.let { id ->
            ReceiptLiveDismissals.record(this,id)
            if(ReceiptLiveNotification.currentDraftId(this)==id)ReceiptLiveNotification.cancel(this)
        }
        dismissWindow()
    }

    private fun removeWindow() {
        ++cardRequestVersion
        // 此 handler 只负责窗口自动收起。取消旧窗口的计时，避免关闭下一张账单的窗口。
        handler.removeCallbacksAndMessages(null)
        root?.let { view -> view.animate().cancel(); runCatching { windowManager?.removeView(view) } }
        root = null
        explicitlyEditing = false
        confirmationFeedback = null
        confirmationIssue = null
        windowManager=null
        accessibilityWindow=false
        compactWindow=false
        bottomWindow=false
        dismissingWindow=false
    }

    /** The cashier hides ordinary application overlays. Only a structurally verified
     * completed receipt uses the window token of our already authorized a11y service.
     * Password/confirmation screens never reach this host. Other cards retain their host. */
    private fun overlayHost(pkg:String?,text:String?):Pair<WindowManager,Int> {
        val reader=KapiAccessibilityService.instance
        val verifiedCashier = (pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE &&
            kapi.core.auto.AlipayPaymentResult.canonicalText(text.orEmpty())!=null) ||
            (pkg==kapi.core.auto.CheckoutFlow.WECHAT && kapi.core.auto.WechatMerchantPaymentResult.read(text.orEmpty())!=null)
        if(reader!=null && verifiedCashier) {
            return (reader.getSystemService(Context.WINDOW_SERVICE) as WindowManager) to
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
        return (getSystemService(Context.WINDOW_SERVICE) as WindowManager) to
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    }

    // ------------------------------------------------------------ 视图

    private fun buildCard(
        draft: AutoDraftEntity,
        resolvedCategoryId: String?,
        categories: List<CategoryEntity>,
        accountName: String?,
        density: Float,
    ): View {
        fun dp(v: Int): Int = (v * density).toInt()
        if(mode!=Mode.RECORDED && draft.currencyConversionJson==null) kapi.core.auto.ForeignReceipt.review(draft.rawText.orEmpty(),draft.createdAt)?.let {receipt->
            val day=java.time.Instant.ofEpochMilli(draft.occurredAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            return NativeCurrencyReview.card(this,receipt,day,fetch={code,done->scope.launch {
                try {done(Result.success(kapi.ledger.llm.ReferenceRateClient.fetch(code,day)))}
                catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:Exception){done(Result.failure(e))}
            }},onUse={fx->scope.launch {
                withContext(Dispatchers.IO) {container.db.withTransaction {
                    container.db.autoDraftDao().byId(draft.id)?.takeIf {it.currencyConversionJson==null}?.let {fresh->
                        container.db.autoDraftDao().upsert(fresh.copy(amountMinor=fx.baseAmountMinor,currencyConversionJson=fx.encode()))
                    }
                }}
                showConfirm(draft.id,forceDetailed=true)
            }},onDismiss={dismissWindow()})
        }
        val ctx = this
        val recorded = mode == Mode.RECORDED
        val fieldReview = if (recorded) null else ReceiptFieldReview.forManualConfirmation(draft)
        val creationTime = fieldReview?.creationTime
        val review = !recorded && PaymentLink.needsReview(draft.rawText)
        val commerceReview = review && (draft.rawText.orEmpty().contains("电商跨应用付款\n") || draft.originPackage in kapi.core.auto.CommerceOrder.PACKAGES || draft.originPackage == "com.eg.android.AlipayGphone" || draft.rawText.orEmpty().contains("京东") || draft.rawText.orEmpty().contains("淘宝") || draft.rawText.orEmpty().contains("天猫"))

        val card = LinearLayout(ctx)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(20), dp(8), dp(20), dp(20))
        val bg = GradientDrawable()
        bg.orientation=GradientDrawable.Orientation.TL_BR
        bg.colors=intArrayOf(Color.parseColor("#FFFFFFFF"),Color.parseColor("#FFF7F9FC"))
        bg.cornerRadius = dp(28).toFloat()
        bg.setStroke(Math.max(1, dp(1)), Color.parseColor("#14000000"))
        card.background = bg
        card.elevation = dp(5).toFloat()

        // 抓握条 40x4dp
        val grab = View(ctx)
        grab.layoutParams = LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(6)
            bottomMargin = dp(14)
        }
        val grabBg = GradientDrawable()
        grabBg.cornerRadius = dp(2).toFloat()
        grabBg.setColor(Color.parseColor("#33000000"))
        grab.background = grabBg
        card.addView(grab)

        fun title(text: String, size: Int, color: String, bold: Boolean = false): TextView =
            TextView(ctx).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
                setTextColor(Color.parseColor(color))
                this.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

        val comparison = merchantCheck
        if (recorded && comparingMerchant && comparison != null) {
            val source = comparison.source
            card.addView(title("核对商户", 17, "#171E2E", true).apply { gravity = Gravity.CENTER })
            fun line(label: String, value: String, color: String) {
                card.addView(title(label, 13, "#606A7C").apply { setPadding(0, dp(15), 0, dp(3)) })
                card.addView(title(value, 18, color, true))
            }
            line("原账商户", source.merchant.orEmpty(), "#171E2E")
            line("本页识别", comparison.candidate, "#246DEE")
            card.addView(title("仅更正商户名称，金额、分类和账户不变。", 13, "#606A7C").apply {
                setPadding(0, dp(12), 0, dp(18))
            })
            val actions = LinearLayout(ctx)
            fun choice(label: String, primary: Boolean, perform: () -> Unit) {
                actions.addView(title(label, 15, if (primary) "#FFFFFF" else "#485569", true).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor(if (primary) "#246DEE" else "#EDF1F7"))
                        cornerRadius = dp(24).toFloat()
                    }
                    setOnClickListener { if (root === card && !recordingAgain && !dismissingWindow) perform() }
                }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (primary) marginStart = dp(12) })
            }
            choice("保留原账", false) { closeReviewWindow() }
            choice("确认更正", true) { correctMerchant(card, comparison) }
            card.addView(actions)
            return card
        }

        // ---- 标题行：15sp 粗体居中（左右等权占位），✕ 靠右
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = kapi.ledger.ui.CategoryArt.resource(categories.firstOrNull { it.id == resolvedCategoryId }?.name)
        head.addView(android.widget.ImageView(ctx).apply {
            setImageResource(icon ?: R.drawable.ic_receipt_live_pending)
            scaleType = android.widget.ImageView.ScaleType.FIT_START
        }, LinearLayout.LayoutParams(0, dp(28), 1f))
        head.addView(
            title(if (recorded) "当前账单已记录" else if(kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId)) "家庭账本 · 请确认这笔账单" else "识别到一笔账单", 15, "#171E2E", bold = true),
        )
        head.addView(
            title("✕", 16, "#6C778A").apply {
                contentDescription = if (recorded) "关闭" else "关闭并保留待确认"
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, 0, 0)
                setOnClickListener { closeReviewWindow() }
                layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f)
            },
        )
        card.addView(head)

        val reviewHint = when {
            review -> "请先核对是否已有同一笔付款"
            fieldReview?.requiresTimeConfirmation == true -> "请核对交易日期和时间"
            accountName.isNullOrBlank() -> "请选择实际交易账户"
            categoryDecision?.needsReview == true -> "请核对分类后入账"
            else -> "关闭后保留在待确认"
        }
        if (!recorded && fieldReview?.message == null) card.addView(title(reviewHint, 12, "#59687A").apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        fieldReview?.message?.let {message->
            card.addView(title(message,13,"#A55B24").apply {
                setPadding(0,dp(12),0,dp(4))
            })
        }

        // ---- 已记录模式：浅黄提示条，把两种语义在视觉上彻底分开
        if (recorded || review) {
            val tip = title(if (commerceReview && draft.likelyDuplicateOf == null) "发现多笔可能关联的账，请先核对已有账单。暂不记不会新增；另记一笔会增加一笔支出。" else if (commerceReview) "发现一笔金额和付款时间相近的账，尚不能确认是同一笔。沿用原账不会新增；另记一笔会增加一笔支出。" else if (review) "微信已识别同金额付款，但还不能确认与本订单是同一笔。沿用微信不会新增；另记一笔会增加一笔支出。"
                else "关闭不会改动原账，点“再记一次”将新增一笔", 12, "#8A6D1F").apply {
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val tb = GradientDrawable()
            tb.cornerRadius = dp(10).toFloat()
            tb.setColor(Color.parseColor("#FFF8E1"))
            tip.background = tb
            card.addView(
                tip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).also { it.topMargin = dp(12) },
            )
        }

        // Keep the editable amount outside the scrolling field area. Focusing a later
        // field must not leave the user confirming a cropped or invisible amount.
        val amountHeader = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card.addView(amountHeader, LinearLayout.LayoutParams(-1, -2))
        val direction = draft.direction
        val directionColor = if (direction == "INCOME") "#2C7A55" else "#C9482F"
        val amountRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val amountRowLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).also { it.topMargin = dp(2); it.bottomMargin = dp(8) }
        amountRow.addView(title(if (direction == "INCOME") "+" else "-", 36, directionColor, bold = true))
        val amountEdit = EditText(ctx).apply {
            setText(pickedAmount ?: Money.toYuanDisplay(draft.amountMinor))
            contentDescription = "编辑金额"
            setSelectAllOnFocus(true)
            minWidth=dp(120);minimumHeight=dp(52)
            isSingleLine=true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 36f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(directionColor))
            setBackgroundResource(android.R.color.transparent)
            gravity = Gravity.CENTER
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(dp(4), dp(4), 0, dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        amountEdit.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) {
                pickedAmount = e?.toString()
                if (confirmationAmount(pickedAmount) != null && confirmationIssue == ConfirmationIssue.AMOUNT) {
                    clearConfirmationIssue()
                }
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        amountRow.addView(amountEdit)
        amountHeader.addView(title(if(recorded) "金额" else "金额 · 点击修改",12,"#66737C").apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        amountHeader.addView(amountRow, amountRowLp)

        // A weighted child can surrender space to the pinned amount and actions,
        // including when the keyboard shrinks the actual height of the window.
        val bodyScroll = object : android.widget.ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = (resources.displayMetrics.heightPixels * .58f).toInt()
                val mode = MeasureSpec.getMode(heightMeasureSpec)
                val allowed = if (mode == MeasureSpec.UNSPECIFIED) cap
                    else minOf(MeasureSpec.getSize(heightMeasureSpec), cap)
                super.onMeasure(widthMeasureSpec, if (mode == MeasureSpec.EXACTLY) heightMeasureSpec
                    else MeasureSpec.makeMeasureSpec(allowed, MeasureSpec.AT_MOST))
            }
        }.apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        bodyScroll.addView(body, LinearLayout.LayoutParams(-1, -2))
        card.addView(bodyScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        kapi.core.llm.CurrencyConversion.decode(draft.currencyConversionJson)?.let {fx->
            body.addView(title(fx.currency+" "+fx.originalAmount+" · "+(if(fx.kind=="IDENTIFIED")"币种已确认" else if(fx.kind=="SETTLED")"人民币实付" else "参考折合")+" · 汇率 "+fx.rateToCny+"（"+fx.rateDate+"）",12,"#66737C"))
        }
        var confirmationAction:View?=null
        var amountCalculationOpen=false
        fun refreshConfirmation() {confirmationAction?.let {v->v.isEnabled=!amountCalculationOpen;v.alpha=if(v.isEnabled) 1f else .38f}}
        val calculationSlot=LinearLayout(ctx).apply {orientation=LinearLayout.VERTICAL}
        lateinit var calculationButton:Button
        fun closeCalculation() {
            amountCalculationOpen=false;amountHeader.visibility=View.VISIBLE;calculationButton.visibility=View.VISIBLE
            calculationSlot.removeAllViews();refreshConfirmation()
        }
        calculationButton=NativeAmountCalculator.button(ctx,"计算金额") {
            (ctx.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(amountEdit.windowToken,0)
            amountCalculationOpen=true;amountHeader.visibility=View.GONE;calculationButton.visibility=View.GONE;refreshConfirmation()
            calculationSlot.removeAllViews()
            calculationSlot.addView(NativeAmountCalculator.panel(ctx,amountEdit.text.toString(),{value->amountEdit.setText(value);closeCalculation()},{closeCalculation()}))
        }.apply {contentDescription="打开金额计算器"}
        body.addView(calculationButton,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,dp(44)))
        body.addView(calculationSlot)

        // ---- 内嵌字段卡 #F7F8FA 圆角 12dp
        val fieldCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(2))
        }
        val fieldBg = GradientDrawable()
        fieldBg.setColor(Color.parseColor("#F7F8FA"))
        fieldBg.cornerRadius = dp(12).toFloat()
        fieldCard.background = fieldBg
        body.addView(
            fieldCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        fun divider() {
            val line = View(ctx)
            line.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1)),
            ).also { it.marginStart = dp(2); it.marginEnd = dp(2) }
            line.setBackgroundColor(Color.parseColor("#14000000"))
            fieldCard.addView(line)
        }

        fun rowLp(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )

        fun label(text: String): TextView = title(text, 14, "#666F80").apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        fun plainRow(labelText: String, valueText: String) {
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(0, dp(8), 0, dp(8))
            }
            r.addView(label(labelText))
            r.addView(
                title(valueText, 14, "#171E2E").apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            fieldCard.addView(r, rowLp())
        }

        fun editableRow(
            labelText:String, value:String, description:String, adaptForFullDate:Boolean=false, onChange:(String)->Unit,
        ): EditText {
            val config = ctx.resources.configuration
            val stacked = adaptForFullDate && (config.fontScale >= 1.25f || config.screenWidthDp <= 350)
            val row=LinearLayout(ctx).apply {
                orientation=if(stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity=if(stacked) Gravity.START else Gravity.CENTER_VERTICAL
                minimumHeight=dp(52)
                if(stacked) setPadding(0, dp(8), 0, dp(6))
            }
            val fieldLabel = label(labelText)
            if(stacked) row.addView(fieldLabel, LinearLayout.LayoutParams(-1, -2))
            else row.addView(fieldLabel)
            val edit=EditText(ctx).apply {
                setText(value);setTextSize(TypedValue.COMPLEX_UNIT_SP,14f);setTextColor(Color.parseColor("#171E2E"))
                setBackgroundResource(android.R.color.transparent);gravity=Gravity.END;isSingleLine=true
                contentDescription=description;hint="点击修改";setSelectAllOnFocus(true)
                addTextChangedListener(object:TextWatcher {
                    override fun afterTextChanged(e:Editable?) {onChange(e?.toString().orEmpty())}
                    override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int)=Unit
                    override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int)=Unit
                })
            }
            if(stacked) {
                edit.gravity=Gravity.START or Gravity.CENTER_VERTICAL
                edit.setPadding(0, dp(4), 0, dp(4))
                edit.minHeight=dp(42)
                row.addView(edit, LinearLayout.LayoutParams(-1, -2))
            } else row.addView(edit,LinearLayout.LayoutParams(0,-2,1f))
            fieldCard.addView(row,rowLp())
            return edit
        }

        // 可展开行：点整行切换面板显隐，箭头 › / ‹ 指示状态
        fun expandableRow(labelText: String, valueText: String, panel: View): TextView {
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(0, dp(8), 0, dp(8))
                isClickable = true
            }
            val value = title(valueText, 14, "#171E2E").apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val arrow = title("›", 16, "#9AA3B2")
            r.addView(label(labelText))
            r.addView(value)
            r.addView(arrow)
            r.setOnClickListener {
                val open = panel.visibility != View.VISIBLE
                panel.visibility = if (open) View.VISIBLE else View.GONE
                arrow.text = if (open) "‹" else "›"
            }
            fieldCard.addView(r, rowLp())
            return value
        }

        fun panelLp(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).also { it.bottomMargin = dp(10) }

        fun chipPanel(): Pair<HorizontalScrollView, LinearLayout> {
            val sv = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                visibility = View.GONE
            }
            val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            sv.addView(wrap)
            return sv to wrap
        }

        fun chip(text: String, selected: Boolean, onPick: () -> Unit): TextView =
            TextView(ctx).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                val r = GradientDrawable()
                r.cornerRadius = dp(16).toFloat()
                r.setColor(Color.parseColor(if (selected) "#1A2868D8" else "#FFFFFFFF"))
                r.setStroke(
                    Math.max(1, dp(1)),
                    Color.parseColor(if (selected) "#142868D8" else "#14000000"),
                )
                background = r
                setTextColor(Color.parseColor(if (selected) "#246DEE" else "#5A6475"))
                setOnClickListener { onPick() }
            }

        fun addChip(wrap: LinearLayout, view: TextView, margin: Int) {
            wrap.addView(view)
            view.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also { it.marginEnd = dp(margin) }
        }

        val (accountPanel, accountWrap) = chipPanel()
        val (categoryPanel, categoryWrap) = chipPanel()
        val minorPanel = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
        }
        val minorWrap = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        minorPanel.addView(minorWrap)

        // ---- 字段行：商户 / 时间 / 账户 / 类目
        if (recorded) {
            plainRow("商户", draft.merchant ?: "（未识别）")
            if (comparison != null) fieldCard.addView(chip("本页识别为「${comparison.candidate}」 · 核对商户", true) {
                if (root === card && !recordingAgain && !dismissingWindow)
                    showRecorded("", System.currentTimeMillis(), null, comparison.source.id, true, comparison, true)
            })
        }
        else {
            val merchantEdit=editableRow("商户",pickedMerchant ?: draft.merchant.orEmpty(),"编辑商户") {pickedMerchant=it}
            val hint=fieldReview?.assessment?.takeIf {it.parsed?.merchant==draft.merchant && pickedMerchant==null &&
                !CaptureEntryPolicy.merchantChosen(draft)}?.let(kapi.core.auto.MerchantName::shopHint)
            if(hint!=null)fieldCard.addView(chip("商品里的门店 · "+hint,false) {
                if(merchantEdit.text.toString()==draft.merchant) {
                    merchantEdit.setText(hint)
                    merchantEdit.setSelection(merchantEdit.text.length)
                }
            })
        }
        divider()
        val timeEvidence=kapi.core.auto.TransactionTime.resolve(draft.rawText.orEmpty(),draft.createdAt,draft.direction)
        val timeLabel = when {
            creationTime != null -> "创建时间（参考）"
            timeEvidence.precision=="DATE" -> "交易日期（时刻未提供）"
            draft.rawText?.contains("时间来源\n下单时间") == true -> "下单时间"
            draft.rawText?.contains("时间来源\n退款完成时间") == true -> "退款完成"
            else -> when(timeEvidence.source) {
                "PAYMENT" -> "支付时间"; "REFUND" -> "退款到账"; "CREATION" -> "创建时间"
                "READ_TIME" -> "读取时间（待核对）"; else -> "时间"
            }
        }
        if(recorded) {
            plainRow("原账时间",SimpleDateFormat("M月d日 HH:mm",Locale.CHINA).format(Date(draft.occurredAt)))
        } else {
            var timeReviewCheck: CheckBox? = null
            val timeEdit = editableRow(timeLabel,
                pickedTimeText ?: SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.CHINA).format(Date(draft.occurredAt)),
                "编辑交易时间", adaptForFullDate = true) {
                pickedTimeText = it
                pickedTimeConfirmed = false
                timeReviewCheck?.isChecked = false
            }
            if (creationTime != null) {
                plainRow("时间说明", "支付宝只提供创建时间。可直接按所示时间入账，也可以点时间修改。")
            } else if (fieldReview?.requiresTimeConfirmation == true) {
                plainRow("请核对", "请核对所填的实际交易日期和时间，正确时可直接勾选确认。")
                timeReviewCheck = CheckBox(ctx).apply {
                    text = "已核对交易日期和时间"
                    contentDescription = "确认交易时间"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(Color.parseColor("#246DEE"))
                    buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#246DEE"))
                    isChecked = pickedTimeConfirmed
                    setOnCheckedChangeListener { _, checked ->
                        if (checked && parseTransactionTime(timeEdit.text.toString()) == null) {
                            isChecked = false
                            showConfirmationIssue("请填写完整有效的交易日期和时间，如 2026-11-06 19:53", ConfirmationIssue.TIME)
                        } else {
                            pickedTimeConfirmed = checked
                            if (checked) {
                                pickedTimeText = timeEdit.text.toString()
                                if (confirmationIssue == ConfirmationIssue.TIME) clearConfirmationIssue()
                            }
                        }
                    }
                }
                fieldCard.addView(timeReviewCheck, rowLp())
            }
        }
        divider()

        val effectiveAccountId = pickedAccountId ?: draft.accountId ?: if(kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(draft.originPackage)) null else guessAccountId(draft.originPackage)
        val accountValue = expandableRow("账户", if((kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(draft.originPackage) || kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId)) && draft.accountId==null && pickedAccountId==null) "未识别，请选择" else accountName ?: "默认账户", accountPanel)
        fieldCard.addView(accountPanel, panelLp())
        fun renderAccountChips(selectedId: String?) {
            accountWrap.removeAllViews()
            for (acct in allAccounts) {
                val isSel = selectedId == acct.id
                val c = chip(acct.name, isSel) {
                    pickedAccountId = acct.id
                    accountValue.text = acct.name
                    renderAccountChips(acct.id)
                    if(!recorded) showConfirm(draft.id,forceDetailed=true)
                }
                addChip(accountWrap, c, 6)
            }
        }
        renderAccountChips(effectiveAccountId)
        divider()

        val resolved = categories.firstOrNull { it.id == resolvedCategoryId }
        val resolvedName = resolved?.let { it.parentTextOrNull(categories) ?: it.name }
        val categoryValue = expandableRow(
            "类目",
            (emojiPrefix(resolvedName, resolved?.icon) ?: "") + (resolvedName ?: "未分类"),
            categoryPanel,
        )
        var picked = resolved
        fun refreshChips() {
            refreshConfirmation()
            categoryWrap.removeAllViews()
            minorWrap.removeAllViews()
            minorPanel.visibility = View.GONE
            val majors = categories.filter { it.parentId == null }
            val minorsOf: (String) -> List<CategoryEntity> = { pid ->
                categories.filter { it.parentId == pid }
            }
            for (cat in majors) {
                val selected = picked?.id == cat.id ||
                    (picked == null && resolved?.topParentId(categories) == cat.id)
                val c = chip((emojiPrefix(cat.name, cat.icon) ?: "") + cat.name, selected) {
                    picked = cat
                    pickedCategory = cat
                    categoryValue.text = (emojiPrefix(cat.name) ?: "") + cat.name
                    refreshChips()
                }
                addChip(categoryWrap, c, 8)
            }
            // 细分类行：选中大类且它有子类时出现
            picked?.let { p ->
                val kids = minorsOf(p.id)
                if (kids.isNotEmpty()) {
                    minorPanel.visibility = View.VISIBLE
                    for (kid in kids) {
                        val selected = picked?.id == kid.id
                        val c = chip((emojiPrefix(kid.name, kid.icon) ?: "") + kid.name, selected) {
                            picked = kid
                            pickedCategory = kid
                            categoryValue.text = (emojiPrefix("${p.name}/${kid.name}") ?: "") + "${p.name}/${kid.name}"
                            refreshChips()
                        }
                        addChip(minorWrap, c, 6)
                    }
                }
            }
        }
        categoryDecision?.let {decision->
            val explanation=title("分类依据：${decision.reason}",12,"#66737C")
            fieldCard.addView(explanation,LinearLayout.LayoutParams(-1,-2).apply {topMargin=(8*density).toInt()})
            decision.candidates.mapNotNull {option->categories.firstOrNull {it.id==option.categoryId}}.forEach {candidate->
                val choice=chip("建议："+(candidate.parentTextOrNull(categories) ?: candidate.name),pickedCategory?.id==candidate.id) {
                    picked=candidate;pickedCategory=candidate
                    categoryValue.text=candidate.parentTextOrNull(categories) ?: candidate.name
                    explanation.text="分类依据：你的本次选择";refreshChips()
                }
                fieldCard.addView(choice,LinearLayout.LayoutParams(-2,-2).apply {topMargin=(6*density).toInt()})
            }
        }
        refreshChips()
        fieldCard.addView(categoryPanel, panelLp())
        fieldCard.addView(minorPanel, panelLp())

        // ---- 备注：独立输入框 #F5F6FA 圆角 10dp，内边距 12dp
        val noteEdit = EditText(ctx).apply {
            hint = "点此添加备注"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#171E2E"))
            setHintTextColor(Color.parseColor("#9AA3B2"))
            setBackgroundResource(android.R.color.transparent)
            val nb = GradientDrawable()
            nb.cornerRadius = dp(10).toFloat()
            nb.setColor(Color.parseColor("#F5F6FA"))
            background = nb
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setText(pickedNote ?: draft.note.orEmpty())
            maxLines = 2
        }
        noteEdit.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) {
                pickedNote = e?.toString()
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        body.addView(
            noteEdit,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also { it.topMargin = dp(14) },
        )

        confirmationIssue = null
        confirmationFeedback = title("", 13, "#B34732").apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        card.addView(confirmationFeedback, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Shared action proportions and condensed-light colors, without adding a blur pass.
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(labelText: String, primary: Boolean, onClick: () -> Unit) {
            val b = TextView(ctx).apply {
                text = labelText
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor(if (primary) "#FFFFFF" else "#5D6673"))
                val r = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    if (primary) intArrayOf(Color.parseColor("#246DEE"), Color.parseColor("#246DEE"))
                    else intArrayOf(Color.parseColor("#B3FFFFFF"), Color.parseColor("#52FFFFFF")))
                r.cornerRadius = dp(25).toFloat()
                r.setStroke(Math.max(1, dp(1)), Color.parseColor(if (primary) "#4DFFFFFF" else "#DFFFFFFF"))
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Color.parseColor("#1AFFFFFF")),r,null)
                if(primary) {confirmationAction=this;refreshConfirmation()}
                setOnTouchListener { v,event ->
                    when(event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(1.003f).scaleY(.982f).setDuration(100).start()
                        android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                            .setInterpolator(android.view.animation.OvershootInterpolator(.7f)).setDuration(180).start()
                    }
                    false // Native click and drag cancellation keep ownership of the touch.
                }
                setOnClickListener { onClick() }
            }
            val lp = LinearLayout.LayoutParams(0, dp(48), 1f)
            if (buttons.childCount == 0) lp.marginEnd = dp(12)
            b.layoutParams = lp
            buttons.addView(b)
        }
        if (recorded) {
            button("关闭", false) { closeReviewWindow() }
            button("再记一次", true) { if (card === root) onReRecord(draft, resolved) }
        } else {
            button(if (commerceReview && draft.likelyDuplicateOf == null) "暂不记" else if (commerceReview) "沿用原账" else if (review) "沿用微信" else "丢弃草稿", false) { onDiscard() }
            button(if (review) "另记一笔" else if(kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId)) "确认入家庭账本" else "确认入账", true) { onConfirm(draft) }
        }
        card.addView(
            buttons,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48),
            ).also { it.topMargin = dp(20) },
        )
        return card
    }

    // ------------------------------------------------------------ 动作

    /** 不记了：删草稿，什么都不记。已记录模式没有草稿，等于「不记」。 */
    private fun onDiscard() {
        val id = currentDraftId
        val actionWindow = root
        if (id == null) {
            dismissWindow()
            return
        }
        scope.launch {
            val keptDraft = withContext(Dispatchers.IO) {
                // 落「不记了」页面会话：这一页别再弹了（关窗动作自己会触发
                // 新的读屏事件），直到用户导航去别的页面再回来。
                val row = container.db.autoDraftDao().byId(id)
                val fp = row?.rawText?.let { kapi.core.auto.PaymentPageIdentity.key(it, System.currentTimeMillis()) } ?: row?.fingerprint
                if (!fp.isNullOrEmpty()) {
                    container.autoBookStore.markRejected(fp, System.currentTimeMillis())
                }
                if(PaymentLink.needsReview(row?.rawText)) row?.likelyDuplicateOf?.let { target ->
                    val alive=container.db.autoDraftDao().byId(target)!=null || container.db.txnDao().byId(target)?.let { !it.deleted }==true
                    // 用户明确选择同一笔后，两个来源的编号一起挂到原账；重开也不再新增。
                    if(alive) container.autoBookStore.retagDraftToTxn(id,target)
                }
                container.db.autoDraftDao().delete(id)
                if (PaymentLink.needsReview(row?.rawText)) row?.likelyDuplicateOf?.let {
                    container.db.autoDraftDao().byId(it)?.id
                } else null
            }
            container.autoBookStore.receiptSession.dismissed(id)
            if (root === actionWindow) {
                if (container.autoBookStore.popupStyle == AutoBookStore.POPUP_CAPSULE) ReceiptLiveNotification.cancel(this@BillOverlayService)
                dismissWindow {
                    if (keptDraft != null) {
                        if (container.autoBookStore.autoBookEligibleDrafts) autoPostAndShow(keptDraft)
                        else showConfirm(keptDraft)
                    }
                }
            }
        }
    }

    private fun parseTransactionTime(value: String): Long? = runCatching {
        java.time.LocalDateTime.parse(value.trim(),
            java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm[:ss]")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT))
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()?.takeIf { it in 946684800000L..4133980799000L }

    private fun confirmationAmount(text: String?): Long? =
        Money.parse(text)?.minor?.takeIf { it in 1..99_999_999_999L }

    private fun clearConfirmationIssue() {
        confirmationIssue = null
        confirmationFeedback?.let {
            it.text = ""
            it.visibility = View.GONE
        }
    }

    private fun showConfirmationIssue(message: String, issue: ConfirmationIssue = ConfirmationIssue.OTHER) {
        confirmationIssue = issue
        confirmationFeedback?.let {
            it.text = message
            it.visibility = View.VISIBLE
        }
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 确认入账：落库路径与 DraftsScreen.confirmNow 相同，类目/备注以窗上为准。 */
    private fun onConfirm(draft: AutoDraftEntity) {
        if (CaptureEntryPolicy.requiresQueue(draft)) {
            showConfirmationIssue("请打开归账，在待确认中逐笔核对"); return
        }
        if(kapi.core.auto.ReceiptSettlement.problem(draft.rawText.orEmpty())!=null) {
            showConfirmationIssue("这条不是已完成交易，请移除草稿");return
        }
        CaptureDiagnostics.draft(draft.id,Stage.CONFIRM_REQUESTED)
        if((kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(draft.originPackage) || kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId)) && draft.accountId==null && pickedAccountId==null) {
            showConfirmationIssue("请选择实际付款账户")
            return
        }
        if(pickedCategory==null && categoryDecision?.needsReview==true) {showConfirmationIssue("请先核对并选择分类");return}
        val actionWindow = root
        val pickedCategoryFinal = pickedCategory
        val pickedAccountFinal = pickedAccountId
        val noteFinal = pickedNote
        val amountFinal=confirmationAmount(pickedAmount ?: Money.toYuanDisplay(draft.amountMinor))
        if(amountFinal==null) {
            showConfirmationIssue("请填写大于 0 的有效金额", ConfirmationIssue.AMOUNT);return
        }
        val merchantFinal=pickedMerchant?.trim()?.takeIf {it.isNotEmpty()} ?: draft.merchant.takeIf {pickedMerchant==null}
        val timeFinal=if(pickedTimeText==null)draft.occurredAt else parseTransactionTime(pickedTimeText!!)
        if(timeFinal==null || timeFinal !in 946684800000L..4133980799000L) {
            showConfirmationIssue("请填写有效交易时间，如 2026-10-14 10:01:12", ConfirmationIssue.TIME);return
        }
        val fieldReview = ReceiptFieldReview.forManualConfirmation(draft)
        if (pickedAccountFinal==null && kapi.core.auto.ReceiptEvidence.Field.ACCOUNT in fieldReview.reviewFields) {
            showConfirmationIssue("请选择实际交易账户"); return
        }
        if(fieldReview.requiresTimeConfirmation && !pickedTimeConfirmed) {
            showConfirmationIssue("请核对交易时间，并勾选“已核对交易日期和时间”", ConfirmationIssue.TIME)
            return
        }
        if(kapi.core.auto.ReceiptEvidence.Field.MERCHANT in fieldReview.reviewFields && merchantFinal.isNullOrBlank()) {
            showConfirmationIssue("请先填写商户名称");return
        }
        val timeWasReviewed = pickedTimeText != null
        val creationTime = fieldReview.creationTime.takeUnless { timeWasReviewed }
        if(!confirmingDrafts.add(draft.id))return
        scope.launch {
            runCatching {
                val postedId = withContext(Dispatchers.IO) {
                    container.db.withTransaction {
                        val fresh = container.db.autoDraftDao().byId(draft.id)?.let(container.autoCapture::forPresentation)
                        ?: throw IllegalStateException("该笔已在别处处理")
                        if (kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(fresh.originPackage) ||
                            kapi.core.sync.SyncNamespace.isFamilyId(fresh.ledgerId)) {
                            check(fresh.accountId == draft.accountId && fresh.ledgerId == draft.ledgerId &&
                                (pickedAccountFinal!=null || kapi.core.auto.ReceiptEvidence.Field.ACCOUNT !in
                                    ReceiptFieldReview.forManualConfirmation(fresh).reviewFields)) { "交易账户已变化，请重新核对" }
                            val selected=requireNotNull(pickedAccountFinal ?: fresh.accountId) { "请选择实际交易账户" }
                            check(container.db.accountDao().byId(selected)?.let {
                                !it.deleted && !it.hidden && it.availableIn(fresh.ledgerId) && it.currency=="CNY"
                            }==true) { "该账户不可用，请重新选择" }
                        }
                        check(!BankCrossSource.needsComparison(container.db,fresh,container.editor)) {
                            "发现相近账单，请在待确认中核对"
                        }
                        check(!CaptureEntryPolicy.requiresQueue(fresh)) { "请在待确认中逐笔核对" }
                        if (CaptureEntryPolicy.needsIndividualReview(draft) || CaptureEntryPolicy.needsIndividualReview(fresh)) {
                            check(fresh == draft) { "账单信息已更新，请重新核对卡片" }
                        }
                        if (creationTime != null) {
                            check(ReceiptFieldReview.forManualConfirmation(fresh).creationTime == creationTime) {
                                "账单时间已更新，请重新核对"
                            }
                        }
                        val freshDecision = AutoCategory.decision(
                            db = container.db,
                            ledgerId = fresh.ledgerId,
                            merchant = merchantFinal,
                            rawText = container.autoBookStore.categoryText(fresh,CaptureEntryPolicy.categoryText(fresh)),
                            direction = fresh.direction, accountId=pickedAccountFinal ?: fresh.accountId,
                        )
                        check(pickedCategoryFinal!=null || !freshDecision.needsReview) {"分类依据发生变化，请重新核对"}
                        val categoryId=pickedCategoryFinal?.id ?: freshDecision.categoryId
                        val txn = container.editor.createTransaction(
                        amountMinor = amountFinal,
                        direction = fresh.direction,
                        accountId = pickedAccountFinal ?: fresh.accountId ?: "A1",
                        occurredAt = timeFinal,
                        ledgerId = fresh.ledgerId,
                        deviceId = container.familyLinks.deviceFor(fresh.ledgerId) ?: container.tokenStore.deviceId,
                        note = noteFinal ?: fresh.note,
                        merchant = merchantFinal,
                        categoryId = categoryId,
                        source = if (pickedCategoryFinal != null) LocalEditWriter.SOURCE_MANUAL
                            else LocalEditWriter.SOURCE_LOCAL_FALLBACK,
                        confidence = fresh.confidence,
                        timeEvidenceJson = if(timeWasReviewed)
                            kapi.core.auto.TransactionTime.encode(kapi.core.auto.TransactionTime.Evidence(timeFinal,"USER",capturedAt=fresh.createdAt))
                        else creationTime?.let(kapi.core.auto.TransactionTime::encode),
                        externalKey = kapi.core.auto.PaymentId.importIdentity(fresh.rawText.orEmpty()),
                        captureText=fresh.rawText,capturedAt=fresh.createdAt, restoreDeletedId=fresh.restoreTxnId,
                        currencyConversionJson=kapi.core.llm.CurrencyConversion.decode(fresh.currencyConversionJson)?.let {fx->
                            if(fx.baseAmountMinor==amountFinal)fx.encode()
                            else if(fx.currency=="CNY")kapi.core.llm.ForeignMoney.identifiedCny(kapi.core.llm.Money.toYuanDisplay(amountFinal),fx.rateDate).encode()
                            else kapi.core.llm.ForeignMoney.settled(fx.currency,fx.originalAmount,amountFinal,fx.rateDate).encode()
                        },
                        )
                        // 草稿 id → 账目 id：单号戳和重复弹卡会话都挂在草稿上，
                        // 不转挂的话同一页的后续判定认不出"就是刚记的这笔"。
                        container.autoBookStore.retagDraftToTxn(fresh.id, txn.id)
                        container.db.autoDraftDao().delete(fresh.id)
                        txn.id
                    }
                }
                container.autoBookStore.receiptSession.confirmed(draft.id,postedId)
                if(pickedMerchant!=null && merchantFinal!=draft.merchant && ReceiptFieldReview.assessment(draft)?.merchantProof!=null)
                    container.autoBookStore.merchantCorrections.remember(container.db,postedId,draft.merchant)
                CaptureDiagnostics.draft(draft.id,Stage.CONFIRMED)
                if (root === actionWindow) {
                    if (ReceiptLiveNotification.currentDraftId(this@BillOverlayService) == draft.id)
                        ReceiptLiveNotification.cancel(this@BillOverlayService)
                    savedInPlace(amountFinal)
                }
            }.onFailure {
                CaptureDiagnostics.draft(draft.id,Stage.FAILED,Reason.SAVE_FAILED)
                kapi.ledger.diagnostics.DiagnosticLog.w("BillOverlay", "确认入账失败：${it.javaClass.name}: ${it.message}", it)
                if (root === actionWindow) showConfirmationIssue("保存未完成，请核对待确认记录后重试")
            }
            confirmingDrafts.remove(draft.id)
        }
    }

    /**
     * 已记录模式的「再记一次」：绕过去重，按窗上信息（金额可改/类目可改/
     * 备注可改）直接入账。入账后落 90 天戳——别再反复提示。
     */
    private fun onReRecord(draft: AutoDraftEntity, displayedCategory: CategoryEntity?) {
        if (CaptureEntryPolicy.needsIndividualReview(draft)) return
        if (recordingAgain || dismissingWindow || mode != Mode.RECORDED || root == null) return
        val original = recordedSource
        val visit = visibleVisit
        val actionWindow = root
        val amount = confirmationAmount(pickedAmount ?: Money.toYuanDisplay(draft.amountMinor))
            ?: return showConfirmationIssue("请填写有效金额", ConfirmationIssue.AMOUNT)
        val account = pickedAccountId ?: draft.accountId ?: return showConfirmationIssue("请选择实际交易账户")
        if (pickedCategory == null && categoryDecision?.needsReview == true) return showConfirmationIssue("请先核对并选择分类")
        val category = pickedCategory ?: displayedCategory
        val note = pickedNote ?: draft.note
        if (original == null || visit != ReceiptLiveDismissals.visit(this) ||
            draft.ledgerId != container.repository.selectedLedger.value) return showConfirmationIssue("请重新打开原账单详情")
        recordingAgain = true
        scope.launch {
            try {
                val txn = container.db.withTransaction {
                    val current = container.db.txnDao().byId(original.id)
                    check(current == original && !current.deleted && container.editor.canEdit(current) &&
                        draft.ledgerId == container.repository.selectedLedger.value &&
                        visit == ReceiptLiveDismissals.visit(this@BillOverlayService)) { "原账单已变化，请重新打开详情" }
                    // A deliberate copy has its own ID. Keep the wallet transaction ID on the original only.
                    container.editor.createTransaction(
                        amountMinor = amount, direction = draft.direction, accountId = account,
                        occurredAt = draft.occurredAt, ledgerId = draft.ledgerId,
                        deviceId = container.familyLinks.deviceFor(draft.ledgerId) ?: container.tokenStore.deviceId,
                        note = note, merchant = draft.merchant, categoryId = category?.id,
                        source = LocalEditWriter.SOURCE_MANUAL, confidence = 1.0,
                        excludeFromBudget = original.excludeFromBudget,
                    )
                }
                val store = container.autoBookStore
                synchronized(store.dupSessionIds) {
                    if (original.id in store.dupSessionIds) store.dupSessionIds.add(txn.id)
                }
                if (root === actionWindow) dismissWindow()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                kapi.ledger.diagnostics.DiagnosticLog.w("BillOverlay", "再记一次失败：${e.javaClass.name}")
                if (root === actionWindow) showConfirmationIssue("未能新增，请核对原账单、账户和分类")
            } finally {
                recordingAgain = false
            }
        }
    }

    /** 来源 App → 平台级账户。与 AutoCapturePipeline.guessAccountId 同一张映射。 */
    private fun guessAccountId(pkg: String?): String = when (pkg) {
        "com.tencent.mm" -> "A4"
        "com.eg.android.AlipayGphone", "com.alipay.mobile.androidclient", "com.unionpay" -> "A3"
        else -> "A2"
    }

    // ============================================================ 简约模式
    //
    // 弹窗偏好 = 「顶部简约提醒」时走这条通路：**不弹确认窗，直接入账**，
    // 然后在屏幕顶部滑下一条轻提示（分类+金额+账户+时间），底部一行
    // 「今天已记录 N 次，共支出 ¥X · 点击查看」。形态对标商汤咔皮记账
    // 的默认弹窗（2026-10-03 真机实测）——用户被"每进一次详情页就弹
    // 2/3 屏"惹恼过，两种形态都保留，设置里二选一。
    //
    // 入账路径与确认按钮（[onConfirm]）逐字段一致：同样的 AutoCategory
    // 解析、同样的 LocalEditWriter source——只有"谁点的确认"不同。

    /**
     * 自动入账一稿并弹顶部横幅。草稿已被并/删时静默退出（无事可做）。
     * 任何失败都只打日志：草稿还留在待确认页，数据不丢。
     */
    private fun autoPostAndShow(draftId: String, visit: String = ReceiptLiveDismissals.visit(this)) {
        val request = cardRequestVersion
        fun canPresent() = request == cardRequestVersion && visit == ReceiptLiveDismissals.visit(this) && !editing()
        scope.launch {
            val family=withContext(Dispatchers.IO) {container.db.autoDraftDao().byId(draftId)?.let {kapi.core.sync.SyncNamespace.isFamilyId(it.ledgerId)}==true}
            fun keepForReview() {
                if (canPresent() && container.autoBookStore.overlayConfirmEnabled &&
                    (Settings.canDrawOverlays(this@BillOverlayService) ||
                        container.autoBookStore.popupStyle == AutoBookStore.POPUP_CAPSULE)) showConfirm(draftId)
            }
            if (family || !container.autoBookStore.autoBookEligibleDrafts) { keepForReview(); return@launch }
            val needsReview = withContext(Dispatchers.IO) {
                container.db.autoDraftDao().byId(draftId)?.let { CaptureEntryPolicy.needsIndividualReview(it) || ReceiptFieldReview.needsReview(it) || it.amountMinor<=0 || it.currencyConversionJson!=null || kapi.core.auto.ForeignReceipt.review(it.rawText.orEmpty())!=null || AutoCategory.decision(container.db,it.ledgerId,it.merchant,CaptureEntryPolicy.categoryText(it),it.direction,it.accountId).needsReview || PaymentLink.needsReview(it.rawText) || it.restoreTxnId != null || kapi.core.auto.TransactionTime.historyNeedsReview(it.rawText.orEmpty(),it.direction,it.createdAt) || (kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(it.originPackage) && it.accountId==null) } == true
            }
            if (needsReview) { keepForReview(); return@launch }
            val postedResult = withContext(Dispatchers.IO) {
                runCatching {
                    container.db.withTransaction {
                        if (!container.autoBookStore.autoBookEligibleDrafts) return@withTransaction null
                        val fresh = container.db.autoDraftDao().byId(draftId)
                        ?: return@withTransaction null
                        if (CaptureEntryPolicy.needsIndividualReview(fresh) ||
                            kapi.core.sync.SyncNamespace.isFamilyId(fresh.ledgerId)) return@withTransaction null
                        if (ReceiptFieldReview.needsReview(fresh) || fresh.restoreTxnId != null || PaymentLink.needsReview(fresh.rawText) || kapi.core.auto.TransactionTime.historyNeedsReview(fresh.rawText.orEmpty(),fresh.direction,fresh.createdAt) || (kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(fresh.originPackage) && fresh.accountId==null)) return@withTransaction null
                        if (BankCrossSource.needsComparison(container.db,fresh,container.editor)) return@withTransaction null
                        if (kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(fresh.originPackage) &&
                            fresh.accountId?.let { container.db.accountDao().byId(it) }?.let {
                                !it.hidden && !it.deleted && it.currency=="CNY" && it.availableIn(fresh.ledgerId)
                            }!=true) return@withTransaction null
                        val classification=AutoCategory.decision(container.db,fresh.ledgerId,fresh.merchant,CaptureEntryPolicy.categoryText(fresh),fresh.direction,fresh.accountId)
                        if(classification.needsReview) return@withTransaction null
                        val categoryId=classification.categoryId
                        val txn = container.editor.createTransaction(
                        amountMinor = fresh.amountMinor,
                        direction = fresh.direction,
                        accountId = fresh.accountId ?: "A1",
                        occurredAt = fresh.occurredAt,
                        ledgerId = fresh.ledgerId,
                        deviceId = container.familyLinks.deviceFor(fresh.ledgerId) ?: container.tokenStore.deviceId,
                        note = fresh.note,
                        merchant = fresh.merchant,
                        categoryId = categoryId,
                        source = LocalEditWriter.SOURCE_LOCAL_FALLBACK,
                        confidence = fresh.confidence,
                        externalKey = kapi.core.auto.PaymentId.importIdentity(fresh.rawText.orEmpty()),
                        captureText=fresh.rawText,capturedAt=fresh.createdAt,
                        )
                        container.db.autoDraftDao().delete(fresh.id)
                        // 草稿 id → 账目 id：单号戳和重复弹卡会话都挂在草稿上，
                        // 不转挂的话同一页的后续判定认不出"就是刚记的这笔"。
                        container.autoBookStore.retagDraftToTxn(fresh.id, txn.id)
                        Triple(txn.id,fresh.originPackage,fresh.rawText)
                    }
                }.onFailure {
                    kapi.ledger.diagnostics.DiagnosticLog.w(
                        "BillOverlay",
                        "简约模式自动入账失败：${it.javaClass.name}: ${it.message}",
                        it,
                    )
                }.getOrNull()
            } ?: return@launch
            container.autoBookStore.receiptSession.confirmed(draftId,postedResult.first)
            if (canPresent() && container.autoBookStore.overlayConfirmEnabled) showPosted(postedResult.first,postedResult.second,postedResult.third)
        }
    }

    /** 入账完成后弹顶部横幅。读不到账目行（不该发生）就什么都不显示。 */
    private fun showPosted(txnId: String,originPackage:String?=null,rawText:String?=null) {
        val request = ++cardRequestVersion
        val visit = ReceiptLiveDismissals.visit(this)
        visibleVisit = visit
        scope.launch {
            val data = withContext(Dispatchers.IO) {
                runCatching {
                    val txn = container.db.txnDao().byId(txnId) ?: return@runCatching null
                    val categoryName = txn.categoryId?.let { container.db.categoryDao().byId(it) }?.name
                    val accountName = container.db.accountDao().byId(txn.accountId)?.name
                    val cal = java.util.Calendar.getInstance().apply {
                        set(java.util.Calendar.HOUR_OF_DAY, 0)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }
                    val summary = container.db.txnDao().daySummary(
                        LocalEditWriter.SOURCE_LOCAL_FALLBACK,
                        cal.timeInMillis,
                        cal.timeInMillis + 24 * 3600_000L,
                    )
                    Triple(txn, (categoryName ?: "已入账") to accountName, summary)
                }.getOrNull()
            } ?: return@launch
            if (request != cardRequestVersion || visit != ReceiptLiveDismissals.visit(this@BillOverlayService) || editing()) return@launch
            categoryDecision = null
            val (txn, catAcc, summary) = data
            if (container.autoBookStore.popupStyle == AutoBookStore.POPUP_CAPSULE) {
                showCapsule(txn.amountMinor, true, originPackage, rawText, category=catAcc.first) {
                    packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { startActivity(it) }
                    dismissWindow()
                }
            } else showBannerWindow(buildBanner(txn, catAcc.first, catAcc.second, summary),originPackage,rawText)
        }
    }

    /** Compact fallback sits below the status bar; this is an app overlay, not a system island. */
    private fun showCapsule(amount: Long, saved: Boolean, pkg: String?, rawText: String?, status:String?=null, category:String?=null, review: () -> Unit) {
        if (!canShowCapsule()) return
        removeWindow()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6)); elevation = dp(8).toFloat()
            background = GradientDrawable().apply { setColor(Color.parseColor("#F2222937")); cornerRadius = dp(28).toFloat(); setStroke(dp(1), Color.parseColor("#40FFFFFF")) }
        }
        val badge = ImageView(this).apply {
            setImageBitmap(ReceiptLiveNotification.badge(this@BillOverlayService, category, saved || mode == Mode.RECORDED))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val main = TextView(this).apply {
            text = (status ?: if (saved) "已记录" else "待确认") + "  " +
                (if(amount<=0)kapi.core.auto.ForeignReceipt.review(rawText.orEmpty())?.let {(it.currency ?: "币种待确认")+" "+it.amount} ?: "金额待核对" else ReceiptLiveNotification.amount(amount))
            setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        capsule.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(0, 0, dp(8), 0)
            addView(badge, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
            addView(main)
            contentDescription = main.text
            setOnClickListener { dismissWindow { review() } }
        })
        capsule.addView(TextView(this).apply {
            text = "×"; textSize = 22f; setTextColor(Color.parseColor("#BBC6D8")); gravity = Gravity.CENTER
            contentDescription = "收起账单胶囊"; minimumWidth = dp(44); minimumHeight = dp(44)
            setOnClickListener { closeReviewWindow() }
        })
        val host = overlayHost(pkg, rawText)
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            host.second, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; params.y = dp(12)
        root = capsule; windowManager = host.first; accessibilityWindow = host.second == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        compactWindow = true
        capsule.alpha = 0f
        if(runCatching { host.first.addView(capsule, params) }.isFailure) {
            root=null;windowManager=null
            if(!saved)CaptureDiagnostics.draft(currentDraftId,Stage.PRESENTATION_FAILED,Reason.WINDOW_ADD_FAILED)
            return
        }
        enterWindow(capsule, fromBottom = false)
        if (ValueAnimator.areAnimatorsEnabled()) {
            badge.scaleX = .72f
            badge.scaleY = .72f
            badge.rotation = if (saved) -12f else -7f
            badge.doOnLayout {
                if (root === capsule && badge.isAttachedToWindow && !dismissingWindow) {
                    badge.animate().scaleX(1f).scaleY(1f).rotation(0f)
                        .setStartDelay(70).setDuration(290)
                        .setInterpolator(OvershootInterpolator(1.1f)).start()
                }
            }
        }
        handler.postDelayed({ dismissWindow() }, if (saved) BANNER_AUTO_HIDE_MS else AUTO_HIDE_MS)
    }

    /** 顶部横幅：白卡一条，两行内容 + 当日汇总行，6 秒自动收起。 */
    private fun buildBanner(
        txn: kapi.ledger.data.TxnEntity,
        categoryName: String,
        accountName: String?,
        summary: kapi.ledger.data.DayAutoSummary?,
    ): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val ctx = this

        val income = txn.direction == "INCOME"
        val amountText = (if (income) "+¥" else "-¥") +
            java.lang.String.format(Locale.CHINA, "%.2f", txn.amountMinor / 100.0)
        val amountColor = if (income) "#14B8A6" else "#E5484D"
        val subLine = buildString {
            accountName?.let { append(it) }
            append(" · ")
            append(SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(txn.occurredAt)))
            txn.merchant?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
        }
        val summaryText = summary?.takeIf { it.n > 0 }?.let {
            "今天已记录 ${it.n} 次，共支出 ¥${java.lang.String.format(Locale.CHINA, "%.2f", it.total / 100.0)}"
        } ?: "今天第 1 笔，点击查看"

        val outer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        outer.setPadding(dp(14), dp(30), dp(14), dp(4))

        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card.setPadding(dp(14), dp(10), dp(14), dp(8))
        val bg = GradientDrawable()
        bg.orientation=GradientDrawable.Orientation.TL_BR
        bg.colors=intArrayOf(Color.parseColor("#FFFFFFFF"),Color.parseColor("#FFF7F9FC"))
        bg.cornerRadius = dp(20).toFloat()
        bg.setStroke(Math.max(1, dp(1)), Color.parseColor("#14000000"))
        card.background = bg
        card.elevation = dp(6).toFloat()

        fun text(s: String, size: Int, color: String, bold: Boolean = false) = TextView(ctx).apply {
            this.text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(Color.parseColor(color))
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        val row1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row1.gravity = Gravity.CENTER_VERTICAL
        row1.addView(
            text((emojiPrefix(categoryName) ?: "") + categoryName, 15, "#171E2E", bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        row1.addView(text(amountText, 16, amountColor, bold = true))
        card.addView(row1)

        card.addView(
            text(subLine, 12, "#8A93A3").apply {
                setPadding(0, dp(3), 0, 0)
                maxLines = 1
            },
        )

        val footer = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        footer.gravity = Gravity.CENTER_VERTICAL
        val dot = View(ctx)
        val dotBg = GradientDrawable()
        dotBg.cornerRadius = dp(3).toFloat()
        dotBg.setColor(Color.parseColor("#14B8A6"))
        dot.background = dotBg
        dot.layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).also { it.marginEnd = dp(6) }
        footer.addView(dot)
        footer.addView(text(summaryText + " · 点击查看", 12, "#5A6475"))
        card.addView(
            footer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also {
                it.topMargin = dp(8)
            },
        )

        // 横幅整体可点：打开 App（账本页），横幅收起
        outer.addView(card)
        card.setOnClickListener {
            runCatching {
                packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }
            }
            dismissWindow()
        }
        return outer
    }

    /** 顶部滑入的横幅窗口：与确认窗共用 [root]/[removeWindow] 的单窗状态。 */
    private fun showBannerWindow(view: View,originPackage:String?=null,rawText:String?=null) {
        removeWindow()
        val host=overlayHost(originPackage,rawText)
        val wm=host.first
        val density = resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            host.second,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.y = 0
        view.alpha = 0f
        root = view
        windowManager = wm
        try { wm.addView(view, params) } catch(e:RuntimeException) {
            root=null;windowManager=null
            kapi.ledger.diagnostics.DiagnosticLog.w("BillOverlay","记账提醒未能显示",e)
            return
        }
        accessibilityWindow=host.second==WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        enterWindow(view, fromBottom = false)
        handler.postDelayed({ dismissWindow() }, BANNER_AUTO_HIDE_MS)
    }

    private fun CategoryEntity.parentTextOrNull(categories: List<CategoryEntity>): String? =
        parentId?.let { pid -> categories.firstOrNull { it.id == pid }?.let { "${it.name}/$name" } } ?: name

    /**
     * 分类名的 emoji 前缀（对标咔皮的彩色分类图标）。emoji 表没有的名字
     * 返回 null，显示退回纯文字——不硬塞问号。
     */
    private fun emojiPrefix(name: String?, icon: String? = null): String? =
        kapi.ledger.ui.CategoryEmoji.glyphOf(name, icon)?.plus(" ")

    private fun CategoryEntity.topParentId(categories: List<CategoryEntity>): String =
        parentId ?: id

    companion object {
        private var instance:BillOverlayService?=null

        /** Only retire the previous visit. Never delete its draft or interrupt an editor. */
        internal fun retireVisit(context: Context, visit: String) {
            val app = context.applicationContext
            Handler(Looper.getMainLooper()).post {
                ReceiptLiveNotification.cancelVisit(app, visit)
                instance?.takeIf { it.visibleVisit == visit && !it.editing() }?.dismissWindow()
            }
        }

        internal fun dismissAccessibilityWindow() {
            instance?.takeIf {it.accessibilityWindow}?.removeWindow()
        }
        private const val EXTRA_MODE = "mode"
        private const val MODE_CONFIRM = "confirm"
        private const val MODE_RECORDED = "recorded"
        private const val MODE_AUTOPOST = "autopost"
        private const val EXTRA_DRAFT_ID = "draft_id"
        private const val EXTRA_RAW_TEXT = "raw_text"
        private const val EXTRA_OCCURRED_AT = "occurred_at"
        private const val EXTRA_PKG = "pkg"
        private const val AUTO_HIDE_MS = 90_000L

        /** 简约横幅停留时长。确认窗是 90 秒等人操作；横幅没人操作，短停即走。 */
        private const val BANNER_AUTO_HIDE_MS = 1_800L

        /** 管线 Drafted 之后调用（没记录过的账单）。无悬浮窗权限时静默跳过。 */
        fun show(context: Context, draftId: String, visit: String = ReceiptLiveDismissals.visit(context)) {
            val intent = Intent(context, BillOverlayService::class.java)
                .putExtra("page_visit", visit)
                .putExtra(EXTRA_MODE, MODE_CONFIRM)
                .putExtra(EXTRA_DRAFT_ID, draftId)
            CaptureDiagnostics.draft(draftId,Stage.PRESENTATION_REQUESTED)
            runCatching {context.startService(intent)}.onFailure {
                CaptureDiagnostics.draft(draftId,Stage.PRESENTATION_FAILED,Reason.SERVICE_STOPPED)
            }
        }

        /** 去重命中（已记录）之后调用：弹「当前账单已记录」。 */
        fun showRecorded(context: Context, rawText: String, occurredAt: Long, pkg: String?, visit: String = ReceiptLiveDismissals.visit(context), txnId: String? = null) {
            val intent = Intent(context, BillOverlayService::class.java)
                .putExtra("page_visit", visit)
                .putExtra(EXTRA_MODE, MODE_RECORDED)
                .putExtra("recorded_txn", txnId)
                .putExtra(EXTRA_RAW_TEXT, rawText)
                .putExtra(EXTRA_OCCURRED_AT, occurredAt)
                .putExtra(EXTRA_PKG, pkg)
            context.startService(intent)
        }

        /**
         * 简约模式（弹窗偏好=顶部简约提醒）入口：草稿**自动入账**并弹顶部横幅。
         * 入账路径与确认按钮完全相同，只是不用人点。
         */
        fun autoPost(context: Context, draftId: String, visit: String = ReceiptLiveDismissals.visit(context)) {
            val intent = Intent(context, BillOverlayService::class.java)
                .putExtra("page_visit", visit)
                .putExtra(EXTRA_MODE, MODE_AUTOPOST)
                .putExtra(EXTRA_DRAFT_ID, draftId)
            context.startService(intent)
        }
    }
}
