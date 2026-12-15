package kapi.ledger.update
import kapi.core.update.AndroidRelease
import org.junit.Assert.*
import org.junit.Test

class PreviewTest {
    private val pkg="kapi.ledger"
    private val stable=AndroidRelease("0.1.209",2073408,pkg,512,"a","b","https://github.com/a")
    private val beta=stable.copy(version="0.1.209-beta.99",code=2073407)
    @Test fun releaseAfterLastBeta() {
        for(i in 1..99) AndroidRelease.checkChannel(pkg,"0.1.209-beta."+i,2073308L+i,true)
        AndroidRelease.checkChannel(pkg,stable.version,stable.code,false)
        assertTrue(stable.newerThan(beta.code))
        assertFalse(beta.newerThan(stable.code))
        assertEquals(stable,UpdateRoutes.select(null,stable to null,beta to null).release)
        assertEquals(beta,UpdateRoutes.select(null,stable.copy(code=2073308) to null,beta to null).release)
        assertEquals(stable,UpdateRoutes.select(stable to UpdateRoute("NAS","",true),null,beta to null).release)
    }
    @Test fun noChannelConfusion() {
        fun rejected(v:String,n:Long,b:Boolean,p:String=pkg) =
            assertTrue(runCatching { AndroidRelease.checkChannel(p,v,n,b) }.isFailure)
        rejected(beta.version,beta.code,false)
        rejected(stable.version,stable.code,true)
        rejected(beta.version,stable.code,true)
        rejected(beta.version,beta.code,true,"kapi.ledger.debug")
        rejected("0.1.209-beta.0",2073308,true)
        rejected("0.1.209-beta.100",2073408,true)
        assertTrue(runCatching { AndroidRelease.endpoint("kapi.ledger.debug",true) }.isFailure)
    }
}
