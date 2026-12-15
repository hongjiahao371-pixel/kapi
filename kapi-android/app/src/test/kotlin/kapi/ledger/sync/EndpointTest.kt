package kapi.ledger.sync
import org.junit.Assert.*
import org.junit.Test

class EndpointTest {
    @Test fun privateAddressesOnly() {
        for(h in listOf("10.0.0.1","172.16.0.1","172.31.254.9","192.168.1.1")) assertTrue(NasTlsTransport.privateIp(h))
        for(h in listOf("1.1.1.1","172.32.0.1","172.15.1.2","127.0.0.1","localhost","192.168.1.256","192.168.1")) assertFalse(NasTlsTransport.privateIp(h))
    }
    @Test fun normalSetupStillRejectsUnrelatedHostsAndHttp() {
        val c=NasTlsTransport.Config("http://192.168.1.10:8787","https://192.168.1.11:8789","")
        for(target in listOf(c.target,"http://192.168.1.10:8787","https://192.168.1.10:8789/private")) {
            assertThrows(IllegalArgumentException::class.java) { NasTlsTransport.validate(c.copy(target=target)) }
        }
    }
}
