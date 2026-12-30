package kapi.core.auto

/** A payment channel does not establish the user's funding account. */
object PaymentAccountPolicy {
    fun requiresExplicitAccount(origin:String?):Boolean = origin in BankReceipt.packages || origin in setOf(
        CommerceOrder.PDD, UnionPayReceipt.PACKAGE, WechatPaymentResult.PACKAGE,
        AlipayPaymentResult.PACKAGE, "com.alipay.mobile.androidclient"
    )
}
