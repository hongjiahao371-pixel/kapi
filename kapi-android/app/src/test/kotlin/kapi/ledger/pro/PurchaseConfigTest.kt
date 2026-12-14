package kapi.ledger.pro

import org.junit.Assert.*
import org.junit.Test

class PurchaseConfigTest {
    private fun disclosure(url:String)=PurchaseConfig(false,url,"","").gatewayDisclosure

    @Test fun identifiesTheActualGatewayAndItsHost() {
        assertEquals("ngrok HTTPS（example.ngrok-free.dev）",disclosure("https://example.ngrok-free.dev"))
        assertEquals("ngrok HTTPS（example.ngrok-free.app）",disclosure("https://example.ngrok-free.app"))
        assertEquals("Cloudflare HTTPS（example.workers.dev）",disclosure("https://example.workers.dev"))
        assertEquals("发行方 HTTPS（orders.example.com）",disclosure("https://orders.example.com"))
    }

    @Test fun doesNotMislabelLookalikeDomainsOrDisplayUrlSecrets() {
        assertEquals("发行方 HTTPS（example.ngrok-free.dev.invalid）",disclosure("https://example.ngrok-free.dev.invalid"))
        assertEquals("发行方 HTTPS（example.com）",disclosure("https://example.com/?private=never-display"))
        assertEquals("发行方 HTTPS 订单入口",disclosure("https://secret@example.com"))
        assertEquals("发行方 HTTPS 订单入口",disclosure("http://example.ngrok-free.dev"))
        assertEquals("发行方 HTTPS 订单入口",disclosure(""))
    }
}
