package kapi.ledger.auto

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import java.util.Locale

/** Brand names only select guidance. Runtime permission and actual promotion select presentation. */
internal enum class ReceiptPhoneFamily(val displayName: String, val liveName: String) {
    OPPO("OPPO", "流体云"), ONEPLUS("一加", "流体云"), REALME("realme", "流体云"),
    XIAOMI("小米 / Redmi", "超级岛 / 焦点通知"), VIVO("vivo / iQOO", "原子岛 / 原子通知"),
    HONOR("荣耀", "YOYO 胶囊"), SAMSUNG("三星", "Now Bar / 实况通知"),
    HUAWEI("华为", "实况窗"), OTHER("当前手机", "系统实况");

    companion object {
        fun detect(manufacturer: String, brand: String): ReceiptPhoneFamily {
            val names = setOf(manufacturer.lowercase(Locale.ROOT), brand.lowercase(Locale.ROOT))
            return when {
                names.any { it == "realme" } -> REALME
                names.any { it in setOf("oneplus", "one plus") } -> ONEPLUS
                names.any { it in setOf("xiaomi", "redmi", "poco") } -> XIAOMI
                names.any { it in setOf("vivo", "iqoo") } -> VIVO
                names.any { it == "honor" } -> HONOR
                names.any { it == "huawei" } -> HUAWEI
                names.any { it == "samsung" } -> SAMSUNG
                names.any { it == "oppo" } -> OPPO
                else -> OTHER
            }
        }
    }
}

internal data class ReceiptLiveCapability(
    val family: ReceiptPhoneFamily,
    val notificationsEnabled: Boolean,
    val standardAvailable: Boolean,
    val promotionAllowed: Boolean,
    val vendorConfigured: Boolean,
) {
    fun explanation(): String = when {
        !notificationsEnabled -> "通知未开启。开启通知后可接收账单提醒；系统是否上岛仍由手机决定。"
        standardAvailable && promotionAllowed && family in setOf(ReceiptPhoneFamily.OPPO, ReceiptPhoneFamily.ONEPLUS, ReceiptPhoneFamily.REALME) ->
            "系统实况已开启。支付保护等提示可能排在前面，点开顶部流体云可查看其他卡片。未上岛时，允许悬浮窗即可显示归账胶囊。"
        standardAvailable && promotionAllowed -> "系统实况已开启。${family.liveName}是否展示由手机和场景要求决定。未上岛时，允许悬浮窗即可显示归账胶囊。"
        standardAvailable -> "系统实况未开启。可到下方设置查看${family.liveName}的实时活动开关；当前使用悬浮胶囊。"
        vendorConfigured -> "${family.liveName}已配置厂商接入参数，仍需该机型授权和验证；当前保留悬浮胶囊。"
        family in setOf(ReceiptPhoneFamily.XIAOMI, ReceiptPhoneFamily.VIVO, ReceiptPhoneFamily.HONOR, ReceiptPhoneFamily.HUAWEI) ->
            "${family.liveName}需要厂商开放相应应用和场景。当前使用悬浮胶囊，账单仍可正常核对。"
        else -> "当前系统未开放标准实况接口，使用悬浮胶囊；账单仍可正常核对。"
    }
}

internal object ReceiptLiveCompatibility {
    fun family() = ReceiptPhoneFamily.detect(Build.MANUFACTURER, Build.BRAND)
    fun promotionAllowed(context: Context): Boolean = Build.VERSION.SDK_INT >= 36 && runCatching {
        context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications()
    }.getOrDefault(false)

    fun read(context: Context): ReceiptLiveCapability = ReceiptLiveCapability(
        family(), runCatching { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }.getOrDefault(false),
        Build.VERSION.SDK_INT >= 36, promotionAllowed(context), ReceiptVendorNotifications.configured(family()),
    )

    /** Some Android 16 ROMs lack the promotion page. Try ordinary notification settings, then app info. */
    fun openSettings(context: Context): Boolean {
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= 36) add(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            add(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(android.net.Uri.parse("package:${context.packageName}")))
        }
        return intents.any { intent -> runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        }.getOrDefault(false) }
    }
}
