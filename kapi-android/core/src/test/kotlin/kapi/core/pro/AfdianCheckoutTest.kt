package kapi.core.pro
import org.junit.Test
import org.junit.Assert.*
class AfdianCheckoutTest {
 private val id="a".repeat(32)
 private val sku=java.net.URLEncoder.encode("[{\"sku_id\":\"${"c".repeat(32)}\",\"count\":1}]","UTF-8")
 private val link="https://afdian.com/order/create?plan_id=${"b".repeat(32)}&product_type=1&custom_order_id=$id&sku=$sku"
 @Test fun officialBoundOrderAccepted(){AfdianCheckout.validate(link,id)}
 @Test fun wrongOriginAndCrossOrderRefused(){
  for(bad in listOf(link.replace("https:","http:"),link.replace("afdian.com/","afdian.com.evil.invalid/"),link+"&redirect=https://evil.invalid",link+"&plan_id=${"c".repeat(32)}",link.replace(id,"c".repeat(32)))) {
   assertTrue(bad,runCatching{AfdianCheckout.validate(bad,id)}.isFailure)
  }
 }
 @Test fun saleRequiresOneExplicitSku(){
  for(bad in listOf(link.substringBefore("&sku="),link.replace(sku,sku.replace("%3A1","%3A2")),link+"&month=1")) {
   assertTrue(runCatching{AfdianCheckout.validate(bad,id)}.isFailure)
  }
 }
}
