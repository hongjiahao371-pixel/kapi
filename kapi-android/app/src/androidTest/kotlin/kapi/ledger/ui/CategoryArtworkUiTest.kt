package kapi.ledger.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kapi.ledger.KapiApp
import kapi.ledger.container
import kotlinx.coroutines.runBlocking
import kapi.ledger.data.CategoryEntity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CategoryArtworkUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext

    private fun prepare() {
        check(ctx.packageName == "kapi.ledger.verify")
        inst.runOnMainSync { (ctx.applicationContext as KapiApp).useLocalOnly() }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(450)
        val picture = requireNotNull(inst.uiAutomation.takeScreenshot())
        try {
            File(ctx.filesDir, "icons-$name.png").outputStream().use {
                assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { picture.recycle() }
    }

    @Test fun nativeVectorGridAndAliases() {
        prepare()
        assertEquals(CategoryArt.resource("买菜"), CategoryArt.resource(" 日用 ／ 买菜 "))
        assertEquals(CategoryArt.resource("正餐"), CategoryArt.resource("餐饮 / 正餐"))
        assertNotNull(CategoryArt.resource("买菜"))
        assertNull(CategoryArt.resource("自建未知类别"))
        assertNotEquals(CategoryArt.resource("退款"), CategoryArt.resource("二手"))
        assertNotEquals(CategoryArt.resource("利息"), CategoryArt.resource("报销"))
        val names = CategoryArt.supportedNames.distinctBy { CategoryArt.resource(it) }
        assertTrue(names.size >= 100)
        val samples = mapOf(
            "餐饮" to CategoryHue.Orange, "交通" to CategoryHue.Blue,
            "购物" to CategoryHue.Purple, "居住" to CategoryHue.Amber,
            "娱乐" to CategoryHue.Indigo, "医疗" to CategoryHue.Rose,
            "教育" to CategoryHue.Green, "通讯" to CategoryHue.Azure
        )
        samples.forEach { (name, hue) -> assertEquals(name, hue, categoryHue(CategoryArt.resource(name))) }
        names.forEach { assertEquals(1f, categoryHue(CategoryArt.resource(it)).color.alpha, 0f) }
        val dark = mutableStateOf(false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> a.setContent {
                KapiTheme(dark.value) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.statusBarsPadding().padding(8.dp)) {
                            names.chunked(8).forEach { row ->
                                Row(Modifier.fillMaxWidth()) {
                                    row.forEach { name ->
                                        Box(Modifier.weight(1f).aspectRatio(1f)) {
                                            CategoryArtwork(name, modifier = Modifier.padding(4.dp).fillMaxSize(), size = 36.dp)
                                        }
                                    }
                                    repeat(8-row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            } }
            capture("light")
            compose.runOnIdle { dark.value = true }
            capture("dark")
        }
    }

    @Test fun pickerKeepsOwnGlyphAndSelection() {
        prepare()
        val items = listOf("餐饮","交通","购物","居住","娱乐","医疗","教育","通讯","日用","人情","其他","育儿","旅行","宠物","定制",
            "早餐","正餐","咖啡茶饮","买菜","外卖","水果","火锅","烘焙","零食")
            .mapIndexed { i,n -> CategoryEntity("icon-$i",ledgerId="L1",name=n,kind="EXPENSE",
                parentId=if(i>=15) "icon-0" else null,icon=if(n=="定制") "🪴" else null) }
        var selected by mutableStateOf<String?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> a.setContent {
                KapiTheme { KapiMotionPolicy {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().systemBarsPadding()) {
                            CategoryPickerContent(items, true, selected, { selected=it.id }, {_,_,_->null}, {})
                        }
                    }
                } }
            } }
            val first = compose.onNodeWithText("餐饮").fetchSemanticsNode().boundsInRoot
            val fourth = compose.onNodeWithText("居住").fetchSemanticsNode().boundsInRoot
            val config = ctx.resources.configuration
            if (config.fontScale > 1.5f && config.screenWidthDp <= 360) {
                assertTrue("Large text must reflow", fourth.top >= first.bottom)
            }
            capture("picker")
            val grid = compose.onAllNodes(hasScrollToIndexAction())[0]
            grid.performScrollToNode(hasText("自定义"))
            compose.onNodeWithText("自定义").assertIsDisplayed()
            compose.onNodeWithText("🪴").assertIsDisplayed()
            grid.performScrollToIndex(0)
            compose.onNodeWithText("餐饮").performClick()
            compose.onNodeWithText("买菜").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("icon-18",selected) }
            compose.onNodeWithText("买菜").assertIsSelected()
            // Let the tap ripple fade before capturing the selected state.
            compose.mainClock.advanceTimeBy(750)
            capture("detail")
        }
    }
    @Test fun searchClearAndBackKeepTheChosenCategory() {
        prepare()
        val items = listOf(
            CategoryEntity("food", ledgerId="L1", name="餐饮", kind="EXPENSE"),
            CategoryEntity("meal", ledgerId="L1", name="正餐", kind="EXPENSE", parentId="food"),
            CategoryEntity("tea", ledgerId="L1", name="茶饮", kind="EXPENSE", parentId="food"),
            CategoryEntity("bonus", ledgerId="L1", name="奖金", kind="INCOME")
        )
        var selected by mutableStateOf<String?>("meal")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> a.setContent {
                KapiTheme { KapiMotionPolicy {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().systemBarsPadding()) {
                            CategoryPickerContent(items, true, selected, { selected=it.id }, {_,_,_->null}, {})
                        }
                    }
                } }
            } }
            compose.onNodeWithText("餐饮").assertIsSelected()
            compose.onNode(hasSetTextAction()).performTextInput("奖金")
            compose.onNodeWithText("没有找到这个分类").assertExists()
            compose.onNodeWithContentDescription("清空搜索").performClick()
            compose.onNodeWithText("餐饮").assertIsSelected()
            compose.onNodeWithText("餐饮").performClick()
            compose.onNodeWithText("正餐").assertIsSelected()
            compose.onNodeWithContentDescription("返回大类").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("茶饮")
            compose.onNode(hasText("茶饮") and isSelectable()).assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("tea",selected) }
        }
    }

    @Test fun ledgerAndStatsKeepTheSameCategories() {
        prepare()
        val store = ctx.container
        val device = "art-fixture"
        val ids = mutableListOf<String>()
        val pairs = listOf("餐饮" to "小满食堂", "交通" to "城市地铁", "水果" to "四季果铺",
            "超市" to "邻里超市", "购物" to "生活百货", "咖啡茶饮" to "巷口咖啡")
        try {
            runBlocking {
                store.repository.ensureSeeded()
                store.bookSelection.select("L1")
                val base = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                pairs.forEachIndexed { index,(name,merchant) ->
                    val cat = requireNotNull(store.db.categoryDao().byName("L1","EXPENSE",name)) { name }
                    val t = store.editor.createTransaction(
                        listOf(2850L,300L,1850L,6890L,4900L,1690L)[index],"EXPENSE","A1",
                        base+(18-index)*3_600_000L,"L1",device,merchant=merchant,categoryId=cat.id,
                        id="art-test-"+java.util.UUID.randomUUID())
                    ids.add(t.id)
                }
            }
            val before = runBlocking { ids.map { store.db.txnDao().byId(it) } }
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(8000) { compose.onAllNodesWithText("小满食堂").fetchSemanticsNodes().isNotEmpty() }
                capture("home")
                compose.onNodeWithText("统计").performClick()
                compose.waitUntil(8000) { compose.onAllNodesWithText("支出构成").fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText("交通"))
                capture("stats")
            }
            assertEquals(before,runBlocking { ids.map { store.db.txnDao().byId(it) } })
        } finally { runBlocking { ids.forEach { store.editor.softDelete(it,device) } } }
    }
}
