package kapi.ledger.auto

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import kapi.ledger.BuildConfig
import kapi.ledger.R
import org.json.JSONObject

/** Prepared adapters, disabled until an exact application/signature/scenario grant is obtained.
 * No fake delivery/health scenario, signature spoofing, remote push, or embedded server secret.
 * Vendor payloads deliberately carry no amount, merchant, account or payment identifiers:
 * unlike standard publicVersion, OEM lock-screen redaction must be device-verified first. */
internal data class ReceiptVendorApproval(
    val approved: Boolean,
    val xiaomiAppId: String = "",
    val xiaomiBusiness: String = "",
    val vivoScene: String = "",
) {
    fun configured(family: ReceiptPhoneFamily): Boolean = approved && when (family) {
        ReceiptPhoneFamily.XIAOMI -> xiaomiAppId.isNotBlank() && xiaomiBusiness.isNotBlank()
        ReceiptPhoneFamily.VIVO -> vivoScene.isNotBlank()
        else -> false
    }
}

internal object ReceiptVendorNotifications {
    private fun approval() = ReceiptVendorApproval(BuildConfig.VENDOR_LIVE_APPROVED,
        BuildConfig.XIAOMI_LIVE_APP_ID, BuildConfig.XIAOMI_LIVE_BUSINESS, BuildConfig.VIVO_LIVE_SCENE)
    fun configured(family: ReceiptPhoneFamily) = approval().configured(family)

    /** ContentProvider call can be slow. Caller runs this on Dispatchers.IO, once per receipt. */
    fun prepare(context: Context, review: PendingIntent): Bundle? {
        val family = ReceiptLiveCompatibility.family()
        val grant = approval()
        if (!grant.configured(family)) return null
        if (family == ReceiptPhoneFamily.XIAOMI) {
            val allowed = runCatching { context.contentResolver.call(
                Uri.parse("content://miui.statusbar.notification.public"), "canShowFocus", null,
                Bundle().apply { putString("package", context.packageName) },
            )?.getBoolean("canShowFocus", false) == true }.getOrDefault(false)
            if (!allowed) return null
        }
        return extras(context, family, grant, review)
    }

    internal fun extras(context: Context, family: ReceiptPhoneFamily, grant: ReceiptVendorApproval,
        review: PendingIntent): Bundle? {
        if (!grant.configured(family)) return null
        val icon = Icon.createWithResource(context, R.drawable.ic_receipt_status)
        return when (family) {
            ReceiptPhoneFamily.XIAOMI -> Bundle().apply {
                putString("miui.focus.param", xiaomiPayload(grant.xiaomiBusiness))
                putBundle("miui.focus.pics", Bundle().apply { putParcelable("miui.focus.pic_receipt", icon) })
                putBundle("miui.focus.actions", Bundle().apply {
                    putParcelable("miui.focus.action_review", Notification.Action.Builder(icon, "核对账单", review).build())
                })
            }
            ReceiptPhoneFamily.VIVO -> Bundle().apply {
                putInt("notification.superx.operation", 0)
                putBoolean("notification.superx.showNotify", true)
                putInt("notification.superx.template", 1)
                putParcelable("notification.superx.clickResp", review)
                putString("notification.superx.scene", grant.vivoScene)
                putBundle("notification.superx.baseInfos", Bundle().apply {
                    putParcelable("notification.superx.baseInfos.icon", icon)
                    putCharSequence("notification.superx.baseInfos.title", "归账 · 待确认")
                    putCharSequence("notification.superx.baseInfos.content", "解锁后核对账单")
                })
            }
            else -> null
        }
    }

    /** Xiaomi 2026-01-29 template library: text component 2 + app icon; A1/B2 + small icon. */
    internal fun xiaomiPayload(business: String): String {
        require(business.isNotBlank())
        val picture = JSONObject().put("type", 1).put("pic", "miui.focus.pic_receipt")
        val island = JSONObject().put("islandProperty", 2).put("islandTimeout", 90)
            .put("bigIslandArea", JSONObject()
                .put("imageTextInfoLeft", JSONObject().put("type", 1).put("picInfo", picture))
                .put("imageTextInfoRight", JSONObject().put("type", 2).put("textInfo", JSONObject().put("title", "待确认"))))
            .put("smallIslandArea", JSONObject().put("picInfo", picture))
        val params = JSONObject().put("business", business).put("updatable", true)
            .put("timeout", 2).put("islandFirstFloat", false).put("enableFloat", false)
            .put("filterWhenNoPermission", false).put("reopen", "close")
            .put("ticker", "归账待确认").put("aodTitle", "归账 · 解锁后核对账单")
            .put("baseInfo", JSONObject().put("type", 2).put("title", "归账 · 待确认").put("content", "解锁后核对账单"))
            .put("picInfo", JSONObject().put("type", 1).put("action", "miui.focus.action_review"))
            .put("param_island", island)
        return JSONObject().put("param_v2", params).toString().also {
            require(it.toByteArray(Charsets.UTF_8).size <= 3072)
        }
    }
}
