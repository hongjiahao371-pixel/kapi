package kapi.core.update

import org.junit.Assert.*
import org.junit.Test

class AndroidReleaseTest {
    private val manifest = javaClass.getResourceAsStream("/android-release-206.json")!!.bufferedReader().use { it.readText() }
    private val pin = "55bac697d6e2c6212519e59515ee4629b2168966ff2638e35c58a3bd0e96d009"
    private fun read(text: String = manifest, pkg: String = "kapi.ledger", cert: String = pin) =
        AndroidRelease.verify(text.toByteArray(), pkg, cert)
    @Test fun signedReleaseOnlyUpgrades() {
        val r = read()
        assertEquals("0.1.206", r.version)
        assertTrue(r.newerThan(2073305))
        assertFalse(r.newerThan(2073306))
        assertFalse(r.newerThan(2073307))
    }
    @Test fun tamperingAndOversizeFailClosed() {
        for (s in listOf(manifest.replace("2073306","2073308"), manifest.replace("github.com","example.org"),
            manifest.replace("53887285","1"), manifest + manifest, " ".repeat(16384) + manifest, "{}")) {
            assertTrue(runCatching { read(s) }.isFailure)
        }
    }
    @Test fun channelsAndPinsAreIsolated() {
        assertTrue(runCatching { read(pkg = "kapi.ledger.debug") }.isFailure)
        assertTrue(runCatching { read(cert = "0".repeat(64)) }.isFailure)
        assertTrue(AndroidRelease.endpoint("kapi.ledger.debug").endsWith("/legacy-release.json"))
        assertTrue(runCatching { AndroidRelease.endpoint("kapi.ledger.verify") }.isFailure)
    }
}
