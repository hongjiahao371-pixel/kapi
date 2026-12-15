package kapi.ledger.update
import kapi.core.update.AndroidRelease
import org.junit.Assert.*
import org.junit.Test

class UpdateRoutesTest {
    private val local = UpdateRoutes.nas("https://nas.example:9443", false, true)
    private val api = UpdateRoute("API", "https://api.github.com/", api = true)
    private val r = AndroidRelease("0.1.208", 2073308, "kapi.ledger", 512, "a", "b", "https://github.com/example")
    @Test fun sameArtifactPrefersNas() {
        val plan = UpdateRoutes.select(r to local, r to api)
        assertEquals(listOf(local, api), plan.routes.take(2))
        assertEquals(r.url, plan.routes.last().url)
        assertFalse(plan.localOnly)
    }
    @Test fun mismatchedContentNeverUsesNasAsFallback() {
        for (other in listOf(r.copy(code=2073306), r.copy(digest="c"))) {
            assertFalse(UpdateRoutes.select(other to local, r to api).routes.any { it.nas })
        }
    }
    @Test fun newerNasAndOffline() {
        assertTrue(UpdateRoutes.select(r to local, null).localOnly)
        assertEquals(r, UpdateRoutes.select(r to local, r.copy(code=12) to api).release)
        assertTrue(runCatching { UpdateRoutes.select(null, null) }.isFailure)
    }
    @Test fun endpointsStripNothingSensitive() {
        assertEquals("https://nas.example:9443/android/apk",local.url)
        assertEquals("https://nas.example/android/legacy-release.json",UpdateRoutes.nas("https://nas.example",true,false).url)
        for (s in listOf("https://nas.example/family/key", "https://nas.example/?id=secret", "https://user@nas.example"))
            assertTrue(runCatching { UpdateRoutes.nas(s, false, false) }.isFailure)
    }
    @Test fun apiIgnoresUntrustedAssetUrls() {
        val index = """{"assets":[{"id":123,"name":"release.json","url":"https://other.invalid/"}]}""".toByteArray()
        assertEquals(UpdateRoutes.API+"assets/123",UpdateRoutes.asset(index,"release.json")!!.url)
        assertNull(UpdateRoutes.asset(index,"legacy-release.json"))
    }
}
