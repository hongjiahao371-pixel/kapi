package kapi.ledger.auto

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.container
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.LedgerRepository
import kapi.ledger.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Actual WindowManager views and frames on a phone; never writes to a formal ledger. */
@RunWith(AndroidJUnit4::class)
class BillOverlayMotionTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context get() = inst.targetContext
    private val rootField = BillOverlayService::class.java.getDeclaredField("root").apply { isAccessible = true }
    private val instanceField = BillOverlayService::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private fun root(service: BillOverlayService) = rootField.get(service) as? View
    private fun await(check: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        while (!check() && SystemClock.uptimeMillis() < until) SystemClock.sleep(8)
        assertTrue("Timed out waiting for actual overlay", check())
    }
    private fun withService(test: (BillOverlayService) -> Unit) {
        check(context.packageName == "kapi.ledger.verify")
        kapi.ledger.privacy.PrivacyStore(context).accept()
        runBlocking { context.container.repository.ensureSeeded() }
        val style = context.container.autoBookStore.popupStyle
        context.container.autoBookStore.popupStyle = AutoBookStore.POPUP_CAPSULE
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        context.stopService(Intent(context, BillOverlayService::class.java))
        inst.waitForIdleSync()
        inst.runOnMainSync {
            context.startService(Intent(context, BillOverlayService::class.java).putExtra("mode", "dismiss_capsule"))
        }
        await { instanceField.get(null) != null }
        val service = instanceField.get(null) as BillOverlayService
        try { test(service) } finally {
            context.stopService(Intent(context, BillOverlayService::class.java))
            inst.waitForIdleSync()
            context.container.autoBookStore.popupStyle = style
            scenario.close()
        }
    }
    private fun show(service: BillOverlayService, refresh: Boolean = false): View {
        val now = System.currentTimeMillis()
        val draft = AutoDraftEntity(UUID.randomUUID().toString(), LedgerRepository.DEFAULT_LEDGER_ID,
            1094, "EXPENSE", now, merchant = "动画验收虚拟商户", accountId = "A1", source = "A11Y",
            confidence = .95, fingerprint = UUID.randomUUID().toString(), createdAt = now)
        BillOverlayService::class.java.declaredMethods.single { it.name == "showWindow" }.apply {
            isAccessible = true
        }.invoke(service, draft, null, emptyList<kapi.ledger.data.CategoryEntity>(), "现金", refresh)
        return checkNotNull(root(service))
    }
    private fun dismiss(service: BillOverlayService, after: () -> Unit = {}) {
        BillOverlayService::class.java.declaredMethods.single { it.name == "dismissWindow" }.apply {
            isAccessible = true
        }.invoke(service, after)
    }
    private fun trace(view: View): JSONArray {
        val frames = JSONArray()
        view.viewTreeObserver.addOnPreDrawListener {
            frames.put(JSONObject().put("t", SystemClock.uptimeMillis()).put("y", view.translationY)
                .put("alpha", view.alpha).put("height", view.height))
            true
        }
        return frames
    }
    private fun screenshot(name: String) {
        inst.uiAutomation.takeScreenshot()?.let { bitmap ->
            context.openFileOutput("motion-$name.png", 0).use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }
    @Test fun bottomCardActuallySlidesAndCloseButtonAnimatesOut() = withService { service ->
        lateinit var view: View
        lateinit var frames: JSONArray
        inst.runOnMainSync { view = show(service); frames = trace(view) }
        await { view.isAttachedToWindow && view.alpha >= .999f && view.translationY == 0f }
        assertTrue("Need rendered entry frames", frames.length() >= 3)
        val first = frames.getJSONObject(0)
        assertTrue("Start from measured card height, not WRAP_CONTENT=-2", first.getDouble("y") > 50)
        assertTrue(first.getDouble("alpha") < .1)
        assertTrue((0 until frames.length()).any {
            val f = frames.getJSONObject(it)
            f.getDouble("alpha") in .1.. .9 && f.getDouble("y") > 0
        })
        val entry = JSONArray(frames.toString())
        screenshot("bottom-visible")
        val exit = JSONArray()
        fun close(v: View): TextView? {
            if (v is TextView && v.text.toString() == "✕") return v
            if (v is ViewGroup) for (i in 0 until v.childCount) close(v.getChildAt(i))?.let { return it }
            return null
        }
        inst.runOnMainSync {
            view.viewTreeObserver.addOnPreDrawListener {
                exit.put(JSONObject().put("y", view.translationY).put("alpha", view.alpha)); true
            }
            assertTrue(checkNotNull(close(view)).performClick())
            assertSame("Closing must not remove the window immediately", view, root(service))
            assertFalse(view.isEnabled)
        }
        SystemClock.sleep(60)
        screenshot("bottom-closing")
        await { root(service) == null }
        assertTrue("Rendered exit must move and fade", (0 until exit.length()).any {
            val f = exit.getJSONObject(it)
            f.getDouble("y") > 1 && f.getDouble("alpha") in .01.. .99
        })
        context.openFileOutput("motion-bottom-frames.json", 0).use {
            it.write(JSONObject().put("entry", entry).put("exit", exit).toString(2).toByteArray())
        }
    }
    @Test fun refreshingCardKeepsSameWindowWithoutReplayingEntry() = withService { service ->
        lateinit var original: View
        inst.runOnMainSync { original = show(service) }
        await { original.alpha >= .999f && original.translationY == 0f }
        inst.runOnMainSync {
            assertSame(original, show(service, refresh = true))
            assertEquals(1f, original.alpha, .001f)
            assertEquals(0f, original.translationY, .001f)
            assertTrue(original.isEnabled)
        }
        SystemClock.sleep(350)
        assertSame(original, root(service))
    }
    @Test fun interruptedExitCannotRemoveNextReceiptOrRunStaleCompletion() = withService { service ->
        lateinit var old: View
        inst.runOnMainSync { old = show(service) }
        await { old.alpha >= .999f }
        var staleCompletion = false
        lateinit var next: View
        inst.runOnMainSync { dismiss(service) { staleCompletion = true }; next = show(service) }
        await { next.alpha >= .999f }
        SystemClock.sleep(250)
        assertSame(next, root(service))
        assertFalse(staleCompletion)
        assertFalse(old.isAttachedToWindow)
        assertTrue(next.isEnabled)
    }
    @Test fun capsuleFinishesExitBeforeReviewAndSavedCapsuleCanClose() = withService { service ->
        var reviewed = false
        lateinit var capsule: ViewGroup
        lateinit var frames: JSONArray
        lateinit var badge: android.widget.ImageView
        lateinit var badgeScales: JSONArray
        fun showCapsule(saved: Boolean) {
            BillOverlayService::class.java.declaredMethods.single { it.name == "showCapsule" }.apply {
                isAccessible = true
            }.invoke(service, 1094L, saved, null, null, null, { reviewed = true })
            capsule = checkNotNull(root(service)) as ViewGroup
            frames = trace(capsule)
            badge = (capsule.getChildAt(0) as ViewGroup).getChildAt(0) as android.widget.ImageView
            badgeScales = JSONArray()
            capsule.viewTreeObserver.addOnPreDrawListener { badgeScales.put(badge.scaleX.toDouble()); true }
        }
        inst.runOnMainSync { showCapsule(false) }
        await { capsule.alpha >= .999f }
        assertTrue(frames.getJSONObject(0).getDouble("y") < -50)
        await { badge.scaleX == 1f && badge.rotation == 0f }
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            assertTrue("Badge must render intermediate scale frames", (0 until badgeScales.length()).any {
                badgeScales.getDouble(it) in .75.. .98
            })
        }
        screenshot("capsule-visible")
        inst.runOnMainSync {
            assertTrue(capsule.getChildAt(0).performClick())
            assertFalse("Review must wait for the exit", reviewed)
            assertSame(capsule, root(service))
        }
        await { reviewed }
        assertNull(root(service))
        inst.runOnMainSync { showCapsule(true) }
        await { capsule.alpha >= .999f }
        await { badge.scaleX == 1f && badge.rotation == 0f }
        screenshot("capsule-saved")
        inst.runOnMainSync {
            assertTrue(capsule.getChildAt(1).performClick())
            assertSame(capsule, root(service))
            assertFalse(capsule.isEnabled)
        }
        await { root(service) == null }
    }
    private fun findText(view: View, text: String): TextView? {
        if (view is TextView && view.text.toString() == text) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findText(view.getChildAt(i), text)?.let { return it }
        return null
    }
    private fun exerciseAction(confirm: Boolean) = withService { service ->
        val c = context.container
        c.autoBookStore.popupStyle = AutoBookStore.POPUP_DETAILED
        val now = System.currentTimeMillis()
        val merchant = "操作动画验收" + UUID.randomUUID()
        val draft = AutoDraftEntity(UUID.randomUUID().toString(), LedgerRepository.DEFAULT_LEDGER_ID,
            1094, "EXPENSE", now, merchant = merchant, accountId = "A1", source = "A11Y",
            confidence = .95, fingerprint = UUID.randomUUID().toString(), createdAt = now)
        val before = runBlocking { c.db.txnDao().allNotDeleted().map { it.id }.toSet() }
        runBlocking { c.db.autoDraftDao().upsert(draft) }
        try {
            inst.runOnMainSync { BillOverlayService.show(context, draft.id) }
            await { root(service)?.let { it.alpha >= .999f } == true }
            val view = checkNotNull(root(service))
            val exit = JSONArray()
            inst.runOnMainSync {
                view.viewTreeObserver.addOnPreDrawListener {
                    exit.put(JSONObject().put("y", view.translationY).put("alpha", view.alpha)); true
                }
                assertTrue(checkNotNull(findText(view, if (confirm) "确认入账" else "不记了")).performClick())
            }
            await { root(service) == null }
            assertTrue((0 until exit.length()).any {
                val frame = exit.getJSONObject(it)
                frame.getDouble("y") > 1 && frame.getDouble("alpha") in .01.. .99
            })
            runBlocking {
                assertNull(c.db.autoDraftDao().byId(draft.id))
                val txns = c.db.txnDao().allNotDeleted()
                if (confirm) {
                    val saved = txns.single { it.merchant == merchant }
                    assertEquals(1094L, saved.amountMinor)
                    assertEquals(before, txns.map { it.id }.toSet() - saved.id)
                } else assertEquals(before, txns.map { it.id }.toSet())
            }
        } finally {
            runBlocking {
                c.db.autoDraftDao().delete(draft.id)
                c.db.txnDao().allNotDeleted().filter { it.merchant == merchant }.forEach {
                    c.db.txnDao().update(it.copy(deleted = true))
                }
            }
        }
    }
    @Test fun confirmationWritesOnceAndAnimatesOut() = exerciseAction(confirm = true)
    @Test fun discardDeletesOnlyTheDraftAndAnimatesOut() = exerciseAction(confirm = false)
    @Test fun topBannerSlidesFromAboveAndReturnsUpward() = withService { service ->
        lateinit var banner: View
        lateinit var frames: JSONArray
        inst.runOnMainSync {
            banner = TextView(context).apply {
                text = "归账 · 已记录 ¥10.94"; textSize = 20f
                setPadding(40, 50, 40, 50); setBackgroundColor(android.graphics.Color.WHITE)
            }
            BillOverlayService::class.java.declaredMethods.single { it.name == "showBannerWindow" }.apply {
                isAccessible = true
            }.invoke(service, banner, null, null)
            frames = trace(banner)
        }
        await { banner.alpha >= .999f && banner.translationY == 0f }
        assertTrue(frames.getJSONObject(0).getDouble("y") < -50)
        screenshot("top-visible")
        inst.runOnMainSync { dismiss(service) }
        SystemClock.sleep(70)
        assertTrue(banner.translationY < 0)
        assertTrue(banner.alpha < 1f)
        await { root(service) == null }
    }
}
