package kapi.ledger.pro

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.app.PendingIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import com.alipay.sdk.app.PayTask
import com.tencent.mm.opensdk.openapi.WXAPIFactory
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler
import com.tencent.mm.opensdk.modelbase.BaseReq
import com.tencent.mm.opensdk.modelbase.BaseResp
import com.tencent.mm.opensdk.modelpay.PayReq
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.URLDecoder
import kapi.ledger.BuildConfig
import kapi.ledger.container

object AndroidPaymentSdk {
    suspend fun launch(activity:Activity,checkout:PurchaseCheckout,config:PurchaseConfig) {
        kapi.ledger.privacy.PrivacyAccess.requireConsent()
        check(config.enabled) {"支付暂未开放"}
        when(checkout.kind) {
            "redirect"->{
                require(checkout.channel=="afdian")
                kapi.core.pro.AfdianCheckout.validate(checkout.value)
                withContext(Dispatchers.Main) {
                    // The browser owns login/payment state. Never inject scripts,
                    // intercept credentials, or interpret a web return as payment proof.
                    val browser=CustomTabsClient.getPackageName(activity,null)
                    if(browser!=null) {
                        val back=Intent(activity,kapi.ledger.ui.MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        val pending=PendingIntent.getActivity(activity,701,back,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        val tab=CustomTabsIntent.Builder().setShowTitle(true)
                            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                            .addMenuItem("返回归账并核对",pending).build()
                        tab.intent.setPackage(browser)
                        tab.launchUrl(activity,android.net.Uri.parse(checkout.value))
                    } else activity.startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(checkout.value)).addCategory(Intent.CATEGORY_BROWSABLE))
                }
            }
            "alipay_app"->{
                val params=checkout.value.split('&').associate {part->val pair=part.split('=',limit=2);require(pair.size==2);URLDecoder.decode(pair[0],"UTF-8") to URLDecoder.decode(pair[1],"UTF-8")}
                require(params["app_id"]==config.alipayAppId && params["method"]=="alipay.trade.app.pay" && params["sign_type"]=="RSA2")
                // SDK results only return control; the coordinator queries the signed order.
                withContext(Dispatchers.IO) {PayTask(activity).payV2(checkout.value,true)}
            }
            "wechat_app"->{
                val obj=Json.parseToJsonElement(checkout.value).jsonObject
                fun text(k:String)=obj.getValue(k).jsonPrimitive.content
                require(text("appid")==config.wechatAppId && text("package")=="Sign=WXPay" && text("sign_type")=="RSA")
                val api=WXAPIFactory.createWXAPI(activity,config.wechatAppId,true)
                try {
                    check(api.isWXAppInstalled) {"请先安装微信，再继续这笔订单"}
                    check(api.registerApp(config.wechatAppId)) {"微信支付配置尚未就绪"}
                    val req=PayReq().apply {appId=text("appid");partnerId=text("partnerid");prepayId=text("prepayid");packageValue=text("package");nonceStr=text("noncestr");timeStamp=text("timestamp");sign=text("sign")}
                    check(api.sendReq(req)) {"暂时无法打开微信，订单已保留，请勿重复付款"}
                } finally {api.detach()}
            }
            else->error("当前支付方式暂不可用")
        }
    }
}
/** An external return intent cannot grant rights. Only a fresh issuer proof can. */
class WechatPayCallbackActivity:Activity(),IWXAPIEventHandler {
    override fun onCreate(state:Bundle?) {super.onCreate(state);handle(intent)}
    override fun onNewIntent(value:Intent) {super.onNewIntent(value);setIntent(value);handle(value)}
    private fun handle(value:Intent?) {
        if(!kapi.ledger.privacy.PrivacyAccess.allowed || !BuildConfig.PAYMENTS_ENABLED || BuildConfig.WECHAT_PAYMENT_APP_ID.isBlank() || value==null){finish();return}
        if(!applicationContext.container.purchases.canHandleWechatReturn()){finish();return}
        val api=WXAPIFactory.createWXAPI(this,BuildConfig.WECHAT_PAYMENT_APP_ID,true)
        runCatching {api.handleIntent(value,this)};api.detach();finish()
    }
    override fun onReq(req:BaseReq?) {finish()}
    override fun onResp(resp:BaseResp?) {applicationContext.container.purchases.refreshInBackground(force=true);startActivity(Intent(this,kapi.ledger.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP));finish()}
}
