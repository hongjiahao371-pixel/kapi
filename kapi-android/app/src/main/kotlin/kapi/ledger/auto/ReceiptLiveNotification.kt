package kapi.ledger.auto

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kapi.ledger.ui.CategoryArt
import kapi.ledger.ui.categoryHue
import kapi.ledger.ui.categoryShape
import kapi.core.auto.MerchantName
import kapi.core.auto.PeerPaymentReceipt
import kapi.core.auto.WechatPaymentResult
import kapi.ledger.R
import kapi.ledger.data.AutoDraftEntity

/** One short, user-selected review task. Promotion is a request, never a promise.
 * No polling, foreground-service loop, payment text upload or progress simulation. */
internal object ReceiptLiveNotification {
    const val ID = 4107
    private const val CHANNEL = "receipt_review"
    fun amount(minor: Long): String = "¥${minor / 100}.${(minor % 100).toString().padStart(2, '0')}"
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    // System UI receives a bitmap, so render the same tile, white ink and inset as CategoryArtwork.
    // The status bar uses its own single-colour silhouette even when the screen is locked.
    internal fun badge(context: Context, category: String?, saved: Boolean): Bitmap {
        val resource = CategoryArt.resource(category)
        val mark = resource ?: if (saved) R.drawable.ic_receipt_status_saved else R.drawable.ic_receipt_status
        val background = if (resource != null) categoryHue(resource).color.toArgb()
            else context.getColor(if (saved) R.color.receipt_live_saved else R.color.receipt_live_pending)
        val side = (48 * context.resources.displayMetrics.density).toInt().coerceIn(96, 192)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val shape = categoryShape.createOutline(Size(side.toFloat(), side.toFloat()), LayoutDirection.Ltr, Density(1f))
        canvas.drawPath((shape as androidx.compose.ui.graphics.Outline.Generic).path.asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background })
        val inset = (side * .1625f + .5f).toInt()
        checkNotNull(context.getDrawable(mark)).mutate().apply {
            setTint(Color.WHITE)
            setBounds(inset, inset, side - inset, side - inset)
            draw(canvas)
        }
        return bitmap
    }

    private fun channel(context: Context): NotificationManager = manager(context).also {
        it.createNotificationChannel(NotificationChannel(CHANNEL, "账单核对", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "主动选择实况胶囊后，提醒核对识别到的账单"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setSound(null, null); enableVibration(false)
        })
    }
    private fun review(context: Context, id: String, presentation: String): PendingIntent {
        val intent = Intent(context, BillOverlayService::class.java)
            .setAction("${context.packageName}.REVIEW_RECEIPT")
            .setData(Uri.parse("guizhang-review://${context.packageName}/$id/$presentation"))
            .putExtra("presentation_token",presentation)
            .putExtra("mode", "expand").putExtra("draft_id", id)
        return PendingIntent.getService(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    internal fun dismissal(context: Context, id: String, token: String = currentPresentationToken(context).orEmpty(),
        pageVisit: String = ReceiptLiveDismissals.visit(context), expiresAt: Long = 0L): PendingIntent = PendingIntent.getService(context, 0,
        Intent(context, BillOverlayService::class.java).setAction("${context.packageName}.DISMISS_RECEIPT")
            .setData(Uri.parse("guizhang-dismiss://${context.packageName}/$id/$token/$expiresAt"))
            .putExtra("mode", "dismiss_capsule").putExtra("draft_id", id)
            .putExtra("presentation_token",token).putExtra("page_visit",pageVisit).putExtra("expires_at",expiresAt),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun card(context: Context, id: String): PendingIntent = PendingIntent.getService(context, 0,
        Intent(context, BillOverlayService::class.java).setAction("${context.packageName}.RECEIPT_CARD")
            .setData(Uri.parse("guizhang-card://${context.packageName}/$id"))
            .putExtra("mode", "native_card").putExtra("draft_id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    internal fun confirmation(context: Context, id: String, token: String,
        presentation: String = currentPresentationToken(context).orEmpty()): PendingIntent = PendingIntent.getService(context, 0,
        Intent(context, BillOverlayService::class.java).setAction("${context.packageName}.CONFIRM_RECEIPT")
            .setData(Uri.parse("guizhang-confirm://${context.packageName}/$id/$token/$presentation"))
            .putExtra("presentation_token",presentation)
            .putExtra("mode", "native_confirm").putExtra("draft_id", id).putExtra("review_token", token),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    internal fun currentDraftId(context: Context): String? = context.getSharedPreferences("receipt_live_state", Context.MODE_PRIVATE).getString("draft", null)
    internal fun currentPresentationToken(context: Context): String? = context.getSharedPreferences("receipt_live_state", Context.MODE_PRIVATE).getString("presentation",null)
    private fun markCurrent(context: Context, id: String?, token: String? = null, visit: String? = null) {
        context.getSharedPreferences("receipt_live_state", Context.MODE_PRIVATE).edit()
            .putString("draft", id).putString("presentation", token).putString("visit", visit).apply()
    }
    private fun action(title: String, pending: PendingIntent): Notification.Action = Notification.Action.Builder(null, title, pending).apply {
        if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true)
    }.build()
    internal fun vendorExtras(context: Context, id: String, presentation: String) =
        ReceiptVendorNotifications.prepare(context, review(context, id, presentation))
    internal fun owns(context: Context, id: String, presentation: String?): Boolean {
        val state = context.getSharedPreferences("receipt_live_state", Context.MODE_PRIVATE).all
        return !presentation.isNullOrBlank() && state["draft"] == id && state["presentation"] == presentation &&
            state["visit"] == ReceiptLiveDismissals.visit(context)
    }
    internal fun cancelVisit(context: Context, visit: String) {
        val state = context.getSharedPreferences("receipt_live_state", Context.MODE_PRIVATE)
        if (state.getString("visit", null) == visit) cancel(context)
    }
    private fun Notification.Builder.promote(context: Context, label: String) {
        if (ReceiptLiveCompatibility.promotionAllowed(context)) {
            addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                .setShortCriticalText(label)
        }
    }

    // A recorded card owns a presentation, never a draft. Neither action can submit a transaction.
    fun recorded(context: Context, txn: kapi.ledger.data.TxnEntity, category: String?, account: String?,
        token: String, visit: String, expires: Long, pageMerchant: String? = null): Boolean = runCatching {
        val nm = channel(context)
        val lifetime = expires - System.currentTimeMillis()
        if (!nm.areNotificationsEnabled() || visit != ReceiptLiveDismissals.visit(context) || lifetime <= 0) return false
        fun target(mode: String): PendingIntent = PendingIntent.getService(context, 0,
            Intent(context, BillOverlayService::class.java)
                .setData(Uri.parse("guizhang-recorded://${context.packageName}/$token/$mode"))
                .putExtra("mode", mode).putExtra("presentation_token", token)
                .putExtra("page_visit", visit).putExtra("expires_at", expires)
                .putExtra("recorded_txn", txn.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val close = target("close_recorded")
        val detail = target("review_recorded")
        val time = java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(txn.occurredAt))
        val family = kapi.core.sync.SyncNamespace.isFamilyId(txn.ledgerId)
        val text = if (pageMerchant != null) "原账：${txn.merchant} · 商户待核对\n${category ?: "未分类"} · ${account ?: "原账户"}"
            else "${category ?: "未分类"} · ${account ?: "原账户"}\n$time"
        val builder = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status_saved)
            .setLargeIcon(Icon.createWithBitmap(badge(context, category, saved = true)))
            .setColor(context.getColor(R.color.receipt_live_saved))
            .setSubText(if (family) "家庭账本 · 已记录" else "已记录")
            .setContentTitle("${amount(txn.amountMinor)} · ${pageMerchant ?: txn.merchant?.takeIf { it.isNotBlank() } ?: if (txn.direction == "INCOME") "收入" else "支出"}")
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_STATUS).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status_saved)
                .setContentTitle("归账 · 已记录").setContentText("解锁后查看").build())
            .setContentIntent(card(context, token)).setDeleteIntent(close).setTimeoutAfter(lifetime)
            .addAction(action("关闭", close))
        if (pageMerchant != null) builder.addAction(action("核对商户", target("compare_merchant")))
        builder.addAction(action("再记一次", detail))
        builder.promote(context, "已记录")
        nm.notify(ID, builder.build())
        markCurrent(context, null, token, visit)
        true
    }.getOrDefault(false)

    private val peerHeader = Regex("^(商家转账|微信红包|转账)[-－—](来自|转给|发给)(.{1,45})$")

    /** A parsed counterparty is a display hint only, never a replacement merchant. */
    private fun peerTitle(draft: AutoDraftEntity): String? {
        if (draft.originPackage != WechatPaymentResult.PACKAGE || draft.source != "A11Y" ||
            draft.sources.split(',').any { it.isNotBlank() && it.trim() != "A11Y" } ||
            draft.currencyConversionJson != null || draft.likelyDuplicateOf != null ||
            CaptureEntryPolicy.needsIndividualReview(draft)) return null
        // Older drafts may contain the exact same capture many times.
        // Distinct versions (including conflicting titles) still need review.
        val raw = draft.rawText?.split(AutoCapturePipeline.RAW_SEPARATOR)?.distinct()?.singleOrNull() ?: return null
        val peer = PeerPaymentReceipt.read(raw) ?: return null
        if (peer.direction.name != draft.direction || peer.amountMinor != draft.amountMinor) return null
        val header = raw.lineSequence().mapNotNull { peerHeader.matchEntire(it.trim()) }.singleOrNull() ?: return null
        if (peer.merchant != header.value || (header.groupValues[2] == "来自") != (draft.direction == "INCOME")) return null
        val other = header.groupValues[3].trim()
        if (other.isBlank() || other.any(Char::isISOControl) || other in setOf("我", "本人", "对方", "微信") ||
            MerchantName.isInterfaceLabel(other) || MerchantName.isMetadataRow(other)) return null
        return header.value
    }

    /** Only presentation changes. Keep the full candidate on the draft for explicit review. */
    internal fun reviewMerchant(draft: AutoDraftEntity): String {
        val chosen = CaptureEntryPolicy.merchantChosen(draft)
        if (!chosen && CaptureEntryPolicy.merchantDisputed(draft)) return "商户待核对"
        if (draft.merchant.isNullOrBlank()) return peerTitle(draft) ?: "商户待核对"
        val name = draft.merchant?.trim()?.takeUnless {
            it.isEmpty() || it.any(Char::isISOControl) ||
                !chosen && (MerchantName.isInterfaceLabel(it) || MerchantName.isMetadataRow(it))
        } ?: return "商户待核对"
        return name
    }

    internal fun queueMessage(draft: AutoDraftEntity): String {
        if (CaptureEntryPolicy.bankRefund(draft)) return "银行已处理，请核对实际到账时间和金额"
        val duplicate = CaptureEntryPolicy.weakMatch(draft)
        val checkName = !CaptureEntryPolicy.merchantChosen(draft) &&
            (CaptureEntryPolicy.merchantDisputed(draft) || draft.sources.split(',').any {
                it.trim() == CaptureEntryPolicy.WEAK_MERCHANT || it.trim() == CaptureEntryPolicy.HISTORY
            })
        val collection = draft.direction=="INCOME" && draft.originPackage==kapi.core.auto.AlipayPaymentResult.PACKAGE &&
            draft.rawText.orEmpty().let { "收钱码收款" in it && "创建时间" in it && "收款方式" in it &&
                "到账时间" !in it && "收款时间" !in it && "支付时间" !in it }
        return when {
            collection && duplicate -> "收钱码收入，请核对重复记录和到账时间"
            collection -> "收钱码收入，仅有创建时间，请核对付款人和到账时间"
            duplicate && checkName -> "发现相似账单，请核对商户和重复记录"
            duplicate -> "发现相似账单，请核对是否重复"
            checkName -> "请核对商户、金额和收支方向"
            else -> "请逐笔核对金额和收支信息"
        }
    }

    internal fun queueIntent(context:Context,id:String,token:String):PendingIntent =
        PendingIntent.getActivity(context,0,Intent(context,kapi.ledger.ui.MainActivity::class.java)
            .setAction(context.packageName+".OPEN_QUEUE")
            .setData(Uri.parse("guizhang-queue://${context.packageName}/$id/$token"))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    // The promoted card only shows two short lines on ColorOS. Keep the timestamp
    // independent of user-defined names. Warnings are prepended by pending().
    internal fun receiptLines(occurredAt: Long, category: String?, account: String?,
        preview: ReceiptInlineReview.Preview?, fontScale: Float): List<String> {
        val pattern = if (preview?.showSeconds == true) "MM/dd HH:mm:ss" else "MM/dd HH:mm"
        val time = java.text.SimpleDateFormat(pattern, java.util.Locale.CHINA).format(java.util.Date(occurredAt))
        val clock = when {
            preview?.creationTime != null -> "创建 $time"
            preview?.timeLabel == "识别时间" -> "识别时间 $time"
            else -> time
        }
        val path = "分类：${category?.takeIf(String::isNotBlank) ?: "待核对"}"
        val wallet = account?.takeIf(String::isNotBlank) ?: "账户待核对"
        val summary = "$path · $wallet"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 100f }
        fun fits(value: String) = value.length <= 32 && value.none(Char::isISOControl) &&
            paint.measureText(value) * fontScale.coerceAtLeast(1f) <= 10.5f * paint.textSize
        return buildList {
            when {
                fits(summary) -> { add(summary); add(clock) }
                fits(path) -> { add(path); add(clock); add("账户：$wallet") }
                else -> { add(clock); add(path); add("账户：$wallet") }
            }
            if (preview?.creationTime != null) add("创建时间仅供参考，请核对实际付款时间")
        }
    }

    // ColorOS reserves two lines for both text and bigText. A third line
    // causes an ellipsis even when the entire timestamp fits on line two.
    // Keep the explanation in the editor and never suppress a review warning.
    internal fun categoryExplanation(preview: ReceiptInlineReview.Preview?, phone: ReceiptPhoneFamily): String? {
        if (phone == ReceiptPhoneFamily.OPPO || phone == ReceiptPhoneFamily.ONEPLUS ||
            phone == ReceiptPhoneFamily.REALME) return null
        val reason = preview?.categoryReason?.takeIf { it.isNotBlank() && it != preview.warning } ?: return null
        return if (reason.startsWith("依据")) reason else "依据：$reason"
    }

    fun pending(context: Context, draft: AutoDraftEntity, category: String?, account: String?, vendorExtras: android.os.Bundle? = null,
        preview: ReceiptInlineReview.Preview? = null, lifetimeMillis: Long = 90_000,
        presentation: String = java.util.UUID.randomUUID().toString(),
        pageVisit: String = ReceiptLiveDismissals.visit(context),queueTarget:PendingIntent?=null): Boolean {
        require(lifetimeMillis in 1..90_000)
        if (pageVisit != ReceiptLiveDismissals.visit(context) || ReceiptLiveDismissals.contains(context, draft.id)) return false
        val nm = channel(context)
        if (!nm.areNotificationsEnabled()) {
            kapi.ledger.diagnostics.CaptureDiagnostics.draft(draft.id,kapi.core.auto.CaptureTimeline.Stage.PRESENTATION_FAILED,kapi.core.auto.CaptureTimeline.Reason.NOTIFICATION_DISABLED)
            return false
        }
        val public = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status)
            .setContentTitle("归账 · 一笔账单待确认").setContentText("解锁后核对账单").build()
        val family=kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId)
        // Some OEMs show only the first two lines. Keep essential warnings, amount,
        // category, account and time ahead of the explanation for a suggested category.
        val displayedMerchant = reviewMerchant(draft)
        val reviewName = draft.merchant.isNullOrBlank() || displayedMerchant == "商户待核对"
        val text = if (queueTarget != null) queueMessage(draft) else listOfNotNull(
            if (reviewName && displayedMerchant != "商户待核对" && preview?.warning == "商户名称需要核对")
                "对方来自账单标题，请核对名称和账户" else preview?.warning,
            if (family) "将保存至家庭账本，家庭成员可见" else null,
            kapi.core.llm.CurrencyConversion.decode(draft.currencyConversionJson)?.let {it.currency+" "+it.originalAmount+" · "+(if(it.kind=="IDENTIFIED")"币种已确认" else if(it.kind=="SETTLED")"人民币实付" else "参考换算，待核对")+" · "+it.rateDate},
            receiptLines(draft.occurredAt, category, account, preview,
                context.resources.configuration.fontScale).joinToString("\n"),
            categoryExplanation(preview, ReceiptLiveCompatibility.family()),
        ).joinToString("\n")
        val pendingState = if (queueTarget != null || reviewName) "待核对" else "待确认"
        val builder = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status)
            .setLargeIcon(Icon.createWithBitmap(badge(context, category, saved = false)))
            .setColor(context.getColor(R.color.receipt_live_pending))
            .setContentTitle("${if(draft.amountMinor<=0)kapi.core.auto.ForeignReceipt.review(draft.rawText.orEmpty())?.let {(it.currency ?: "币种待确认")+" "+it.amount} ?: "金额待核对" else amount(draft.amountMinor)} · $displayedMerchant")
            .setSubText(if (family) "家庭账本 · $pendingState" else pendingState)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_STATUS).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setContentIntent(queueTarget ?: card(context, draft.id))
            .setDeleteIntent(dismissal(context, draft.id,presentation,pageVisit,System.currentTimeMillis()+lifetimeMillis))
            .setTimeoutAfter(lifetimeMillis)
        if(queueTarget!=null || reviewName)builder.addAction(action("去核对",queueTarget ?: review(context, draft.id, presentation))) else {
            builder.addAction(action("修改", review(context, draft.id, presentation)))
            // Missing essential fields still lead to review; the primary action never disappears.
            val confirmLabel = if (preview?.creationTime != null && preview.warning == null) "按创建时间入账" else "确认入账"
            builder.addAction(action(confirmLabel, if(preview != null) confirmation(context, draft.id, preview.token, presentation) else review(context, draft.id, presentation)))
        }
        builder.promote(context, pendingState)
        vendorExtras?.let { builder.addExtras(it) }
        return runCatching {
            nm.notify(ID, builder.build())
            kapi.ledger.diagnostics.DiagnosticLog.d("KapiA11y","wallet-notification-submitted")
            markCurrent(context,draft.id,presentation,pageVisit)
            kapi.ledger.diagnostics.CaptureDiagnostics.draft(draft.id,kapi.core.auto.CaptureTimeline.Stage.NOTIFICATION_SUBMITTED)
            if(runCatching {nm.activeNotifications.any {it.id==ID}}.getOrDefault(false))
                kapi.ledger.diagnostics.CaptureDiagnostics.draft(draft.id,kapi.core.auto.CaptureTimeline.Stage.NOTIFICATION_REGISTERED)
            if(promoted(context))kapi.ledger.diagnostics.CaptureDiagnostics.draft(draft.id,kapi.core.auto.CaptureTimeline.Stage.ISLAND_PROMOTED)
            true
        }.onFailure {
            kapi.ledger.diagnostics.CaptureDiagnostics.draft(draft.id,kapi.core.auto.CaptureTimeline.Stage.PRESENTATION_FAILED)
        }.getOrDefault(false)
    }
    fun promoted(context: Context): Boolean = Build.VERSION.SDK_INT >= 36 && runCatching {
        manager(context).activeNotifications.any { it.id == ID && (it.notification.flags and Notification.FLAG_PROMOTED_ONGOING) != 0 }
    }.getOrDefault(false)
    fun saved(context: Context, draft: AutoDraftEntity) {
        markCurrent(context, null, visit = ReceiptLiveDismissals.visit(context))
        val nm = channel(context)
        val builder = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status_saved)
            .setLargeIcon(Icon.createWithBitmap(badge(context, null, saved = true)))
            .setColor(context.getColor(R.color.receipt_live_saved))
            .setContentTitle("${amount(draft.amountMinor)} · 已记录").setContentText("账单已保存，可稍后在归账查看")
            .setCategory(Notification.CATEGORY_STATUS).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(1800)
            .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status_saved)
                .setContentTitle("归账 · 已入账").build())
            .setContentIntent(PendingIntent.getActivity(context, 0,
                context.packageManager.getLaunchIntentForPackage(context.packageName)!!, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        builder.promote(context, "已记录")
        runCatching { nm.notify(ID, builder.build()) }
    }
    fun cancel(context: Context) { markCurrent(context, null); runCatching { manager(context).cancel(ID) } }
}
