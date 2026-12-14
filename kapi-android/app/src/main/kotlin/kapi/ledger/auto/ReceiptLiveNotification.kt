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
import androidx.annotation.DrawableRes
import androidx.core.graphics.drawable.toBitmap
import kapi.ledger.R
import kapi.ledger.data.AutoDraftEntity

/** One short, user-selected review task. Promotion is a request, never a promise.
 * No polling, foreground-service loop, payment text upload or progress simulation. */
internal object ReceiptLiveNotification {
    const val ID = 4107
    private const val CHANNEL = "receipt_review"
    fun amount(minor: Long): String = "¥${minor / 100}.${(minor % 100).toString().padStart(2, '0')}"
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    // Some system templates treat drawable resources as tinted glyphs. Render the full-color
    // artwork before handing it to System UI; the separate small icon still supplies the glyph.
    private fun artwork(context: Context, @DrawableRes resource: Int): Icon =
        Icon.createWithBitmap(checkNotNull(context.getDrawable(resource)).toBitmap())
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
    fun pending(context: Context, draft: AutoDraftEntity, category: String?, account: String?, vendorExtras: android.os.Bundle? = null,
        preview: ReceiptInlineReview.Preview? = null, lifetimeMillis: Long = 90_000,
        presentation: String = java.util.UUID.randomUUID().toString(),
        pageVisit: String = ReceiptLiveDismissals.visit(context)): Boolean {
        require(lifetimeMillis in 1..90_000)
        if (pageVisit != ReceiptLiveDismissals.visit(context) || ReceiptLiveDismissals.contains(context, draft.id)) return false
        val nm = channel(context)
        if (!nm.areNotificationsEnabled()) {
            kapi.ledger.diagnostics.CaptureDiagnostics.draft(draft.id,kapi.core.auto.CaptureTimeline.Stage.PRESENTATION_FAILED,kapi.core.auto.CaptureTimeline.Reason.NOTIFICATION_DISABLED)
            return false
        }
        val public = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status)
            .setContentTitle("归账 · 一笔账单待确认").setContentText("解锁后核对账单").build()
        val timeFormat = if (preview?.creationTime?.precision == "SECOND") "MM/dd HH:mm:ss" else "MM/dd HH:mm"
        val time = java.text.SimpleDateFormat(timeFormat, java.util.Locale.CHINA).format(java.util.Date(draft.occurredAt))
        val family=kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId)
        val text = listOfNotNull(preview?.warning, if(family) "将保存至家庭账本，家庭成员可见" else null,"分类：${category?.takeIf { it.isNotBlank() } ?: "待核对"}",
            kapi.core.llm.CurrencyConversion.decode(draft.currencyConversionJson)?.let {it.currency+" "+it.originalAmount+" · "+(if(it.kind=="IDENTIFIED")"币种已确认" else if(it.kind=="SETTLED")"人民币实付" else "参考换算，待核对")+" · "+it.rateDate},
            preview?.categoryReason?.takeIf {it.isNotBlank()}?.let {"依据：$it"},
            "${account ?: "账户待核对"} · ${preview?.timeLabel ?: "交易时间"} $time").joinToString("\n")
        val builder = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status)
            .setLargeIcon(artwork(context, kapi.ledger.ui.CategoryArt.resource(category?.substringAfterLast('/')?.trim())
                ?: R.drawable.ic_receipt_live_pending))
            .setColor(context.getColor(R.color.receipt_live_pending))
            .setContentTitle("${if(draft.amountMinor<=0)kapi.core.auto.ForeignReceipt.review(draft.rawText.orEmpty())?.let {(it.currency ?: "币种待确认")+" "+it.amount} ?: "金额待核对" else amount(draft.amountMinor)} · ${draft.merchant ?: "待核对商户"}").setSubText(if(family)"家庭账本 · 待确认" else "待确认")
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_STATUS).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setContentIntent(card(context, draft.id))
            .setDeleteIntent(dismissal(context, draft.id,presentation,pageVisit,System.currentTimeMillis()+lifetimeMillis))
            .setTimeoutAfter(lifetimeMillis)
        builder.addAction(action("修改", review(context, draft.id, presentation)))
        // Missing essential fields still lead to review; the primary action never disappears.
        val confirmLabel = if (preview?.creationTime != null && preview.warning == null) "按创建时间入账" else "确认入账"
        builder.addAction(action(confirmLabel, if(preview != null) confirmation(context, draft.id, preview.token, presentation) else review(context, draft.id, presentation)))
        if (ReceiptLiveCompatibility.promotionAllowed(context)) {
            // Public 36.1 extras key; older Android 16 builds safely ignore it.
            builder.addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                .setShortCriticalText("待确认")
        }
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
            .setLargeIcon(artwork(context, R.drawable.ic_receipt_live_saved))
            .setColor(context.getColor(R.color.receipt_live_saved))
            .setContentTitle("${amount(draft.amountMinor)} · 已记录").setContentText("账单已保存，可稍后在归账查看")
            .setCategory(Notification.CATEGORY_STATUS).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(1800)
            .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_receipt_status_saved)
                .setContentTitle("归账 · 已入账").build())
            .setContentIntent(PendingIntent.getActivity(context, 0,
                context.packageManager.getLaunchIntentForPackage(context.packageName)!!, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        if (ReceiptLiveCompatibility.promotionAllowed(context)) builder.addExtras(android.os.Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
        }).setShortCriticalText("已记录")
        runCatching { nm.notify(ID, builder.build()) }
    }
    fun cancel(context: Context) { markCurrent(context, null); runCatching { manager(context).cancel(ID) } }
}
