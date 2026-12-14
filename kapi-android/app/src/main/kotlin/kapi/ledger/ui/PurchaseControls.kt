package kapi.ledger.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kapi.ledger.pro.*
import kapi.core.pro.ProPolicy
import kapi.core.pro.ProOrderReceipt

@Composable
internal fun PurchaseControls(purchases:PurchaseCoordinator,rights:ProStore,loadCatalogueOnEnter:Boolean=true,checkoutLauncher:suspend (Activity,PurchaseCheckout,PurchaseConfig)->Unit = AndroidPaymentSdk::launch) {
    val ui by purchases.state.collectAsStateWithLifecycle();val pro by rights.status.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope();val context=LocalContext.current
    var preview by remember {mutableStateOf<Pair<String,String>?>(null)}
    var tradeNo by remember {mutableStateOf("")}
    var recovery by remember {mutableStateOf("")};var message by remember {mutableStateOf("")}
    var exporting by remember {mutableStateOf<String?>(null)}
    var showRecovery by remember {mutableStateOf(false)}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {uri->
        val code=exporting;exporting=null
        if(uri!=null && code!=null) scope.launch {message=runCatching {withContext(Dispatchers.IO) {checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {it.write(code)}};"购买凭据已保存，请私下保管"}.getOrElse {"保存失败，请重试"}}
    }
    LaunchedEffect(purchases,loadCatalogueOnEnter){if(loadCatalogueOnEnter)purchases.loadCatalogue()}
    val pending=ui.current?.takeIf {it.state=="CREATED"}
    ui.current?.let { order ->
        val expired = !pro.enabled && pro.validUntil > 0
        val title = when (order.state) {
            "PAID" -> if (expired) "上一期 Pro 已到期" else if (pro.enabled) "Pro 已自动开通" else "付款已核验"
            "REFUNDED" -> "这笔购买已退款"
            "CLOSED", "EXPIRED" -> "本次订单未开通"
            else -> if (ui.autoChecking) "正在确认付款" else "付款结果待确认"
        }
        val detail = when (order.state) {
            "PAID" -> if (expired) "续费核验成功后，Pro 功能会恢复。" else if (pro.enabled) "付款已核验，权益已生效。" else null
            "REFUNDED" -> "基础记账和其他有效权益继续可用。"
            "CLOSED", "EXPIRED" -> null
            else -> if (ui.autoChecking) "请勿重复付款。" else "付款后返回归账会自动核对。"
        }
        SurfaceCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = if (expired) Ink else BrandDeep)
                ProOrderReceipt.offer(order.productID)?.let { Text(it.title + " · " + it.priceLabel, color = InkSoft) }
                detail?.let { Text(it, color = InkSoft, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
    val loadingOffers = purchases.config.enabled && !ui.catalogueLoaded && ui.error == null
    for (offer in if (pro.permanent || loadingOffers) emptyList() else ProPolicy.offers) {
        val available=ui.offers.any {it.id==offer.id} && ui.ready
        SettingsChoiceRow(
            offer.title+" · "+offer.priceLabel,
            when {
                !available -> "暂未开放购买"
                offer.permanent -> "一次买断，不自动扣费"
                else -> "有效期 "+offer.durationDays+" 天，手动续费"
            },
            available && offer.id==(pending?.productID ?: ui.selectedProductID),
            onClick={if(available && !ui.busy && pending==null)purchases.selectProduct(offer.id)}
        )
    }
    val selectedOffer=ProOrderReceipt.offer(pending?.productID ?: ui.selectedProductID)
    val purchaseFeedback = when {
        ui.error != null -> ui.error
        loadingOffers && !pro.permanent -> "正在获取购买方案…"
        !ui.ready && !pro.permanent -> ui.message
        else -> null
    }
    purchaseFeedback?.let { Text(it, color = InkSoft, style = MaterialTheme.typography.bodyMedium) }
    // Preview is local. Dismissing it must not create a merchant order.
    fun previewPurchase(channel:String){preview=channel to (pending?.productID ?: ui.selectedProductID)}
    fun canBuy(channel:String)=!ui.busy && !pro.permanent && channel in ui.channels &&
        (pending==null || pending.channel==channel && (pending.productID==ProPolicy.PRODUCT_ID || ui.offers.any {it.id==pending.productID}))
    fun buyLabel(channel: String, title: String): String {
        val action = when {
            pending?.channel == channel -> "继续上次付款"
            !pro.enabled && pro.validUntil > 0 && selectedOffer?.permanent == false -> "续费 Pro"
            else -> title
        }
        return "$action · " + (selectedOffer?.priceLabel ?: "请核对方案")
    }
    if (!pro.permanent && "afdian" in ui.channels) {
        AppPrimaryButton(enabled = canBuy("afdian"), onClick = { previewPurchase("afdian") },
            modifier = Modifier.fillMaxWidth()) { Text(buyLabel("afdian", "爱发电开通")) }
    }
    if (!pro.permanent && "alipay" in ui.channels) {
        AppSecondaryButton(enabled = canBuy("alipay"), onClick = { previewPurchase("alipay") },
            modifier = Modifier.fillMaxWidth()) { Text(buyLabel("alipay", "支付宝购买")) }
    }
    if (!pro.permanent && "wechat" in ui.channels) {
        AppSecondaryButton(enabled = canBuy("wechat"), onClick = { previewPurchase("wechat") },
            modifier = Modifier.fillMaxWidth()) { Text(buyLabel("wechat", "微信支付")) }
    }
    if(ui.busy) {LinearProgressIndicator(Modifier.fillMaxWidth());Text(if(ui.autoChecking) "正在确认付款结果，核验成功后自动开通" else "正在核对购买信息，请勿重复付款",color=InkSoft)}
    if(ui.current!=null) {
        AppTextButton(enabled = !ui.busy, onClick = { scope.launch { purchases.refreshPurchase() } }) {
            Text(if (pending == null) "重新核对订单" else "我已付款，核对结果")
        }
        AppTextButton(enabled=!ui.busy && purchases.recoveryCode()!=null,onClick={exporting=purchases.recoveryCode();save.launch("归账购买凭据.txt")}) {Text("保存购买凭据")}
        if(showRecovery && ui.current?.channel=="afdian") {
            Text("归账订单："+ui.current!!.id.ifBlank {"正在恢复创建请求"},style=MaterialTheme.typography.bodySmall,color=InkSoft)
            FormField(tradeNo,{tradeNo=it},label={Text("未查到付款？填写爱发电订单号")},singleLine=true)
            AppTextButton(enabled=!ui.busy && tradeNo.isNotBlank(),onClick={scope.launch {purchases.reconcileAfdian(tradeNo.trim())}}) {Text("按爱发电订单号核对")}
        }

    }
    AppTextButton(onClick={showRecovery=!showRecovery}) {Text(if(showRecovery) "收起恢复与订单帮助" else "换机恢复 / 订单帮助")}
    if(showRecovery) {
    Text("恢复购买",style=MaterialTheme.typography.titleMedium)
    FormField(recovery,{recovery=it},label={Text("购买凭据（GZB1 开头）")},singleLine=false,maxLines=3)
    AppTextButton(enabled=!ui.busy && recovery.isNotBlank(),onClick={scope.launch {if(purchases.restore(recovery.trim()))recovery=""}}) {Text("核对并恢复购买")}
    Text("购买凭据用于换机或重装恢复，请勿公开。退款在下次联网核验后生效，基础记账、已有数据和导出保持可用。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
    }
    if(message.isNotEmpty()) Text(message,color=InkSoft)
    preview?.let {(channel,productID)->
        val offer=ProOrderReceipt.offer(productID)
        val term=if(offer?.permanent==true) "一次性买断" else "有效期 "+offer?.durationDays+" 天"
        val action = if (pro.validUntil > 0L && !pro.enabled && offer?.permanent == false) "确认续费 " else "确认开通 "
        FormDialog(onDismissRequest={preview=null},title={Text(action+(offer?.title ?: "Pro"))},text={Text((offer?.priceLabel ?: "")+"，"+term+"，不自动扣费。继续后将打开"+(when(channel){"wechat"->"微信";"afdian"->"爱发电官方网页";else->"支付宝"})+"完成付款；支付渠道会接收订单号与金额，不接收你的账单明细。归账订单服务通过 "+purchases.config.gatewayDisclosure+" 转发订单号、金额和购买凭据以核验权益。返回归账后会核对实际付款结果。")},confirmButton={DialogConfirmButton(onClick={preview=null;scope.launch {
            val activity=generateSequence(context as Context?) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
            message=runCatching {
                checkNotNull(activity)
                // Revalidate the exact previewed offer and signed quote before opening a wallet.
                val value=purchases.prepare(channel,productID) ?: return@launch
                check(value.productID==productID && value.channel==channel) {"购买方案已变化，请重新核对"}
                purchases.beginWalletLaunch(channel)
                checkoutLauncher(activity,value,purchases.config)
                "付款后返回归账会自动确认并开通，无需手动激活"
            }.getOrElse {it.message ?: "未能打开支付应用，订单已保留"}
            purchases.refreshInBackground(force=true)
        }}){Text("继续付款")}},dismissButton={DialogDismissButton(onClick={preview=null}){Text("暂不付款")}})
    }
}
