package kapi.ledger.update

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kapi.ledger.privacy.PrivacyStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppUpdatesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val isolated get() = object : ContextWrapper(target) {
        override fun getPackageName() = "kapi.ledger"
        override fun getCacheDir() = File(target.cacheDir, "update-test")
        override fun getSharedPreferences(name: String, mode: Int) = target.getSharedPreferences("test-$name", mode)
    }

    @Test fun optInThrottleAndWithdrawal() {
        check(target.packageName == "kapi.ledger.verify")
        val prefs = isolated.getSharedPreferences("app-updates", Context.MODE_PRIVATE)
        val privacy = PrivacyStore(target)
        privacy.accept()
        val now = System.currentTimeMillis()
        prefs.edit().clear().commit()
        instrumentation.runOnMainSync {
            val manager = AppUpdates(isolated)
            manager.foreground(now)
            assertEquals(Phase.IDLE, manager.state.value.phase)
            assertFalse(prefs.contains("lastAttempt"))
            prefs.edit().putBoolean("auto", true).putLong("lastAttempt", now).commit()
            val restored = AppUpdates(isolated)
            restored.foreground(now + 86_399_999L)
            assertEquals(Phase.IDLE, restored.state.value.phase)
            restored.foreground(now + 86_400_000L)
            assertEquals(Phase.CHECKING, restored.state.value.phase)
            assertFalse(restored.state.value.show)
            restored.pause()
            assertFalse(restored.state.value.auto)
            assertEquals(Phase.IDLE, restored.state.value.phase)
            privacy.useLocalOnly()
            try {
                restored.setAuto(true)
                restored.open()
                assertFalse(restored.state.value.auto)
                assertEquals(Phase.IDLE, restored.state.value.phase)
                assertTrue(restored.state.value.error.orEmpty().contains("本地模式"))
            } finally { privacy.accept() }
        }
    }

    @Test fun corruptCacheCannotReachInstaller() {
        check(target.packageName == "kapi.ledger.verify")
        val file = File(isolated.cacheDir, "bad.apk")
        file.parentFile!!.mkdirs()
        file.writeText("bad")
        try {
            val release = kapi.core.update.AndroidRelease("9.0.0", 9999999, "kapi.ledger", 3,
                "0".repeat(64), kapi.ledger.pro.ProAppIdentity.RELEASE_CERT, "")
            assertTrue(runCatching { verifyApk(isolated, file, release) }.exceptionOrNull() is UpdateFailure)
        } finally { file.delete() }
    }
}
