package kapi.ledger.ui

import android.os.Bundle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kapi.ledger.container
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver

private sealed interface Screen {
    data object Search : Screen
    data object Ledger : Screen
    data object Drafts : Screen
    data class CategoryTransactions(val categoryId:String?,val name:String,val from:Long,val until:Long) : Screen
    data object Stats : Screen
    data object AutoSettings : Screen
    data object FamilySettings : Screen
    data object NasSettings : Screen
    data object TransferSettings : Screen
    data object Diagnostics : Screen
    data object Settings : Screen
    data object Privacy : Screen
    data object Add : Screen
    data object LlmSettings : Screen
    data object Accounts : Screen
    data object Budget : Screen
    data object Rules : Screen
    data object Backup : Screen
    data object Investments : Screen
    data object Assets : Screen
    data object Review : Screen
    data class LedgerHistory(val query: String) : Screen
    data object Pro : Screen
    data object Books : Screen
    data object Insights : Screen
    data object NasManagement : Screen
    data object Recurring : Screen
}

private val restorableScreens = listOf(
    Screen.Ledger, Screen.Search, Screen.Drafts, Screen.Stats, Screen.AutoSettings, Screen.NasSettings, Screen.FamilySettings,
    Screen.TransferSettings, Screen.Settings, Screen.Add, Screen.LlmSettings, Screen.Accounts,
    Screen.Budget, Screen.Rules, Screen.Backup, Screen.Assets, Screen.Investments, Screen.Review, Screen.Pro,
    Screen.Books, Screen.Insights, Screen.NasManagement, Screen.Recurring, Screen.Diagnostics, Screen.Privacy,
)
private val screenStackSaver = listSaver<List<Screen>, String>(
    save = { stack -> stack.map { screen -> when (screen) {
        is Screen.CategoryTransactions -> "CategoryTransactions|${screen.from}|${screen.until}|${android.net.Uri.encode(screen.categoryId.orEmpty())}|${android.net.Uri.encode(screen.name)}"
        is Screen.LedgerHistory -> "LedgerHistory|${android.net.Uri.encode(screen.query)}"
        else -> screen.javaClass.simpleName
    } } },
    restore = { names -> names.mapNotNull { name -> when {
        name.startsWith("CategoryTransactions|") -> runCatching {
            val p = name.split('|', limit = 5)
            Screen.CategoryTransactions(android.net.Uri.decode(p[3]).ifBlank { null }, android.net.Uri.decode(p[4]), p[1].toLong(), p[2].toLong())
        }.getOrNull()
        name.startsWith("LedgerHistory|") -> Screen.LedgerHistory(android.net.Uri.decode(name.substringAfter('|')))
        else -> restorableScreens.firstOrNull { it.javaClass.simpleName == name }
    } }.ifEmpty { listOf(Screen.Ledger) } },
)

class MainActivity : ComponentActivity() {
    private var queueRequest by mutableStateOf<android.net.Uri?>(null)
    private fun readQueueRequest(source:android.content.Intent?) {
        if(source?.action!=packageName+".OPEN_QUEUE")return
        queueRequest=source.data?.takeIf { it.scheme=="guizhang-queue" && it.host==packageName &&
            it.pathSegments.size==2 && it.pathSegments.first().length in 1..128 }
    }
    override fun onNewIntent(intent:android.content.Intent) {
        super.onNewIntent(intent)
        readQueueRequest(intent)
    }
    override fun onResume() {
        super.onResume()
        kapi.ledger.auto.KapiAccessibilityService.instance?.pauseForLedgerUi()
        // Track activity visibility even before consent; the coordinator gates all network work.
        if (kapi.ledger.privacy.PrivacyAccess.migrationPaused) return
        applicationContext.container.purchases.onForeground()
        applicationContext.container.updates.foreground()
    }

    override fun onPause() {
        applicationContext.container.purchases.onBackground()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if(savedInstanceState==null)readQueueRequest(intent)
        setContent {
            KapiTheme {
                KapiMotionPolicy { KapiRoot(queueRequest) {queueRequest=null} }
            }
        }
    }
}

/** 页面自己铺不透明背景；底栏和模糊源在路由动画之外保持稳定。 */
private data class Page(val screen: Screen, val depth: Int)
private sealed interface NavigationIntent {
    data class Open(val screen: Screen) : NavigationIntent
    data class Tab(val screen: Screen) : NavigationIntent
    data object Back : NavigationIntent
}

@Composable
fun KapiRoot(queueRequest:android.net.Uri?=null,onQueueRead:()->Unit={}) {
    val app = LocalContext.current.applicationContext as kapi.ledger.KapiApp
    val handoff by app.handoff.screen.collectAsState()
    if (handoff.isNotEmpty()) {
        kapi.ledger.migration.HandoffScreen(app,handoff)
        return
    }
    val privacyMode by app.privacy.mode.collectAsState()
    if (privacyMode == kapi.ledger.privacy.PrivacyMode.REVIEW) {
        PrivacyWelcomeScreen(onAccept = app::acceptPrivacy, onLocalOnly = app::useLocalOnly)
        return
    }
    val container = LocalContext.current.container
    val factory = remember(container) {
        LedgerViewModelFactory(container.repository, container.syncCoordinator, container.autoBookStore)
    }
    val vm: LedgerViewModel = viewModel(factory = factory)
    val savedPages = rememberSaveableStateHolder()
    var backStack by rememberSaveable(stateSaver = screenStackSaver) { mutableStateOf(listOf<Screen>(Screen.Ledger)) }
    val current = backStack.last()
    fun key(screen: Screen) = screen.javaClass.simpleName
    val tabs = remember { listOf(Screen.Ledger to "账本", Screen.Stats to "统计", Screen.Settings to "设置") }
    val tabOrder = tabs.map { it.first }
    val page = Page(current, backStack.lastIndex)
    val navigation = updateTransition(page, label = "navigationRoute")
    var moving by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<NavigationIntent?>(null) }
    fun apply(intent: NavigationIntent) {
        val next = when (intent) {
            NavigationIntent.Back -> if (backStack.size > 1) backStack.dropLast(1) else backStack
            is NavigationIntent.Open -> if (backStack.last() != intent.screen) backStack + intent.screen else backStack
            is NavigationIntent.Tab -> if (backStack.last() in tabOrder) listOf(intent.screen) else backStack
        }
        if (next != backStack) {
            if (intent == NavigationIntent.Back) savedPages.removeState(key(backStack.last()))
            moving = true
            backStack = next
        }
    }
    fun request(intent: NavigationIntent) {
        // Keep the latest tap, then apply it after the current transition disposes its outgoing page.
        // A quick back/open can otherwise compose two SaveableStateProviders with the same key.
        if (moving) pending = intent else apply(intent)
    }
    LaunchedEffect(navigation.currentState, navigation.targetState, navigation.isRunning, page) {
        if (navigation.currentState == page && navigation.targetState == page && !navigation.isRunning) {
            moving = false
            val next = pending
            pending = null
            if (next != null) apply(next)
        }
    }
    val pop: () -> Unit = { request(NavigationIntent.Back) }
    fun push(screen: Screen) = request(NavigationIntent.Open(screen))
    fun goToTab(screen: Screen) = request(NavigationIntent.Tab(screen))

    LaunchedEffect(Unit) { container.repository.ensureSeeded();container.bookManager.reconcile() }
    BackHandler(enabled = backStack.size > 1) { pop() }
    val draftCount by remember(container) { container.db.autoDraftDao().observeCount() }.collectAsState(initial = 0)
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    val largeDockLabels = density.fontScale >= 1.65f
    val dockControlHeight = if (largeDockLabels) 60.dp else 50.dp
    val dockHeight = Glass.BAR_HEIGHT + (dockControlHeight - 50.dp)
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val detailPadding = PaddingValues(top = topInset, bottom = bottomInset + 16.dp)
    val dark = LocalKapiDark.current
    val ledgerList = rememberLazyListState()
    val draftsList = rememberLazyListState()
    var focusDraft by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(queueRequest) {
        if(queueRequest!=null) {
            focusDraft=queueRequest.pathSegments.first()
            if(current!=Screen.Drafts)push(Screen.Drafts)
            onQueueRead()
        }
    }
    val statsList = rememberLazyListState()
    val settingsScroll = rememberScrollState()
    val rootInk = kapiVisual()
    val reduced = LocalKapiReducedMotion.current
    // Only consumed vertical drag scrolls count. Ignore IME, list restoration and nested dialogs.
    val scrolling by remember(current) { derivedStateOf {
        when (current) {
            Screen.Ledger -> ledgerList.isScrollInProgress
            Screen.Stats -> statsList.isScrollInProgress
            Screen.Settings -> settingsScroll.isScrollInProgress
            else -> false
        }
    } }
    var immersed by remember(current) { mutableStateOf(false) }
    val scroll = remember(current, density, reduced) {
        object : NestedScrollConnection {
            var distance = 0f
            val hideAfter = with(density) { 28.dp.toPx() }
            val revealAfter = with(density) { 8.dp.toPx() }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (reduced || source != NestedScrollSource.UserInput || consumed.y == 0f) return Offset.Zero
                if (distance * consumed.y < 0) distance = 0f
                distance += consumed.y
                if (distance <= -hideAfter) immersed = true
                if (distance >= revealAfter) immersed = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(scrolling, immersed, reduced) {
        if (!scrolling || reduced) {
            scroll.distance = 0f
            if (immersed && !reduced) kotlinx.coroutines.delay(480)
            immersed = false
        }
    }
    val dockVisible = current in tabOrder && !imeVisible && !immersed
    val dockSpace by androidx.compose.animation.core.animateDpAsState(
        if (immersed) 10.dp else dockHeight + 22.dp,
        animationSpec = tween(if (reduced) 0 else if (immersed) 180 else 250),
        label = "dockSpace",
    )
    val rootPadding = PaddingValues(top = topInset, bottom = dockSpace + bottomInset)
    // Move released space inside the scrollable content. Its scroll range stays stable
    // when the dock returns, so the last bill and settings action cannot get clipped.
    val scrollTail = (dockHeight + 22.dp - dockSpace).coerceAtLeast(0.dp)

    // Incoming/outgoing pages already paint their light field. The root only fills
    // uncovered transition pixels, avoiding another full-screen gradient pass.
    Box(Modifier.fillMaxSize().background(rootInk.canvas)
        .then(if (current in tabOrder) Modifier.nestedScroll(scroll) else Modifier)) {
        val visitedTabs = remember { linkedSetOf<Screen>(Screen.Ledger) }
        if(current in tabOrder) visitedTabs.add(current)
        // Retain visited roots and stack ancestors. Only the transition's two pages
        // are measured/placed; hidden pages never draw or receive touch/semantics.
        val retained = (visitedTabs.map { Page(it,0) } + backStack.mapIndexed { depth, screen -> Page(screen,depth) } + navigation.currentState)
            .distinctBy { it.screen }
        RetainedNavigation(navigation, retained, tabOrder, Modifier.fillMaxSize()) { page ->
            savedPages.SaveableStateProvider(key(page.screen)) {
                Box(Modifier.fillMaxSize()) {
                    LiquidBackground(Modifier.fillMaxSize(), dark = dark) {
                        when (page.screen) {
                            Screen.Ledger, Screen.Search -> LedgerScreen(vm = vm, container = container,
                                onDelete = { vm.deleteTransaction(it) },
                                onOpenHistory = { push(Screen.LedgerHistory(it)) },
                                contentPadding = if (page.screen == Screen.Search) PaddingValues(top = topInset) else rootPadding,
                                listState = if (page.screen == Screen.Search) rememberLazyListState() else ledgerList,
                                onOpenBooks = { push(Screen.Books) },
                                onOpenReader = { push(Screen.AutoSettings) },
                                searching = page.screen == Screen.Search,
                                scrollTail = if (page.screen == Screen.Search) 0.dp else scrollTail,
                                onSearch = { push(Screen.Search) }, onBack = pop)
                            Screen.Stats -> StatsScreen(vm = vm, container = container,
                                contentPadding = rootPadding, scrollTail = scrollTail, listState = statsList, onOpenAdvanced = {push(Screen.Insights)},
                                onOpenCategory={id,name,from,until->push(Screen.CategoryTransactions(id,name,from,until))})
                            is Screen.CategoryTransactions -> (page.screen as Screen.CategoryTransactions).let { destination ->
                                CategoryTransactionsScreen(vm,destination.categoryId,destination.name,destination.from,destination.until,pop)
                            }
                            Screen.Settings, Screen.AutoSettings, Screen.NasSettings, Screen.FamilySettings, Screen.TransferSettings, Screen.Diagnostics -> SyncSettingsScreen(
                                vm = vm, onBack = pop,
                                detail = when (page.screen) {
                                    Screen.AutoSettings -> "自动记账"
                                    Screen.NasSettings -> "NAS 同步"
                                    Screen.FamilySettings -> "家庭账本"
                                    Screen.TransferSettings -> "导入与导出"
                                    Screen.Diagnostics -> "诊断与反馈"
                                    else -> null
                                },
                                onOpenDetail = { name -> push(when (name) {
                                    "自动记账" -> Screen.AutoSettings
                                    "NAS 同步" -> Screen.NasSettings
                                    "家庭账本" -> Screen.FamilySettings
                                    "诊断与反馈" -> Screen.Diagnostics
                                    else -> Screen.TransferSettings
                                }) },
                                contentPadding = if (page.screen == Screen.Settings) rootPadding else PaddingValues(bottom = bottomInset),
                                onOpenLlmSettings = { push(Screen.LlmSettings) }, onOpenAccounts = { push(Screen.Accounts) },
                                onOpenBudget = { push(Screen.Budget) }, onOpenRules = { push(Screen.Rules) },
                                onOpenBackup = { push(Screen.Backup) }, onOpenAssets = { push(Screen.Assets) }, onOpenInvestment = { push(Screen.Investments) },
                                onOpenReview = { push(Screen.Review) }, onOpenRecurring = { push(Screen.Recurring) },
                                onOpenPrivacy={push(Screen.Privacy)},
                                onOpenPro={push(Screen.Pro)}, onOpenBooks={push(Screen.Books)}, onOpenAdvanced={push(Screen.Insights)}, onOpenNasManagement={push(Screen.NasManagement)},
                                llmStore = container.llmStore, onOpenDrafts = { if (Screen.Drafts in backStack) pop() else push(Screen.Drafts) }, draftCount = draftCount,
                                autoBookStore = container.autoBookStore, transfer = container.transfer,
                                deviceId = container.tokenStore.deviceId, scrollTail = if (page.screen == Screen.Settings) scrollTail else 0.dp,
                                scrollState = if (page.screen == Screen.Settings) settingsScroll else rememberScrollState())
                            Screen.Drafts -> DraftsScreen(container = container, focusDraft=focusDraft, contentPadding = detailPadding,
                                onOpenAutoSettings = {
                                    if (Screen.AutoSettings in backStack) pop() else push(Screen.AutoSettings)
                                }, onBack = pop, listState = draftsList)
                            Screen.Add -> AddTransactionScreen(vm = vm, onDone = pop,
                                llmStore = container.llmStore, llmClient = container.llmClient,
                                onOpenLlmSettings = { push(Screen.LlmSettings) },
                                findDuplicateTxn = { m, a, d, t -> container.repository.findDuplicateTxn(m, a, d, t) })
                            Screen.LlmSettings -> LlmSettingsScreen(store = container.llmStore, client = container.llmClient, onDone = pop)
                            Screen.Accounts -> AccountsScreen(container = container, onDone = pop)
                            Screen.Budget -> BudgetScreen(container = container, onDone = pop)
                            Screen.Rules -> RulesScreen(container = container, onDone = pop)
                            Screen.Backup -> FullBackupScreen(container, pop)
                            Screen.Assets -> AssetsScreen(container, pop)
                            Screen.Investments -> InvestmentScreen(container,pop)
                            Screen.Review -> BillReviewScreen(container, vm, pop)
                            is Screen.LedgerHistory -> BillReviewScreen(container, vm, pop,
                                initialQuery = page.screen.query, showLedgerContext = true)
                            Screen.Privacy -> PrivacySettingsScreen(pop)
                            Screen.Pro -> ProScreen(container,pop)
                            Screen.Books -> BooksScreen(container,pop) {push(Screen.Pro)}
                            Screen.Insights -> AdvancedStatsScreen(container,pop) {push(Screen.Pro)}
                            Screen.NasManagement -> NasManagementScreen(container,pop,{push(Screen.Pro)},{push(Screen.NasSettings)})
                            Screen.Recurring -> RecurringScreen(container, pop)
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = dockVisible,
            enter = slideInVertically(tween(if (reduced) 0 else 250, easing = CubicBezierEasing(.18f,.8f,.22f,1f))) { it },
            exit = slideOutVertically(tween(if (reduced) 0 else 180)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            BottomBar(current = backStack.first(), tabs = tabs,
                onSelect = { if (current in tabOrder) goToTab(it) },
                onRecord = { if (current in tabOrder) push(Screen.Add) },
                dockHeight = dockHeight, controlHeight = dockControlHeight, largeLabels = largeDockLabels)
        }
        kapi.ledger.update.UpdateUi(container.updates, current == Screen.Ledger && dockVisible,
            Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + dockHeight + 18.dp))
    }
}

private class NavigationPageLifecycle : androidx.lifecycle.LifecycleOwner {
    val registry=androidx.lifecycle.LifecycleRegistry(this)
    override val lifecycle: androidx.lifecycle.Lifecycle get()=registry
    init {registry.currentState=androidx.lifecycle.Lifecycle.State.CREATED}
}

/** Keep composed navigation pages; move render layers instead of rebuilding layouts every visit. */
@Composable
private fun RetainedNavigation(
    navigation: androidx.compose.animation.core.Transition<Page>,
    pages: List<Page>,
    tabs: List<Screen>,
    modifier: Modifier,
    content: @Composable (Page) -> Unit,
) {
    val from=navigation.currentState
    val to=navigation.targetState
    val forward=to.depth>from.depth
    val back=to.depth<from.depth
    val tab=to.depth==from.depth
    val sign=if(tabs.indexOf(to.screen)>=tabs.indexOf(from.screen)) 1f else -1f
    val easing=CubicBezierEasing(.2f,0f,0f,1f)
    val duration=if (LocalKapiReducedMotion.current) 0 else when { back && from.screen==Screen.Add ->320;to.screen==Screen.Add && !back->380;forward->360;back->320;else->250 }
    androidx.compose.ui.layout.Layout(modifier=modifier,content={
        pages.forEach { page -> androidx.compose.runtime.key(page.screen) {
            val incoming=page.screen==to.screen
            val outgoing=page.screen==from.screen
            val x by navigation.animateFloat(transitionSpec={tween(duration,easing=easing)},label="pageX") { state ->
                when {state.screen==page.screen->0f;tab->if(incoming) sign/32f else 0f
                    (back && from.screen==Screen.Add) || (!back && to.screen==Screen.Add)->0f
                    incoming->if(back) -.14f else 1f
                    else->if(back) 1f else -.14f}
            }
            val y by navigation.animateFloat(transitionSpec={tween(duration,easing=easing)},label="pageY") { state ->
                if(state.screen==page.screen) 0f else if((incoming && to.screen==Screen.Add && !back) || (outgoing && from.screen==Screen.Add && back)) 1f else 0f
            }
            val scale by navigation.animateFloat(transitionSpec={tween(duration,easing=easing)},label="pageScale") { state ->
                when {
                    state.screen == page.screen || tab -> 1f
                    (outgoing && to.screen==Screen.Add && !back) || (incoming && from.screen==Screen.Add && back) -> .965f
                    (outgoing && forward) || (incoming && back) -> .985f
                    else -> 1f
                }
            }
            val opacity by navigation.animateFloat(transitionSpec={
                if(tab && duration > 0) tween(if(incoming)200 else 160,easing=easing) else tween(duration,easing=easing)
            },label="pageOpacity") { state -> if(!tab || state.screen==page.screen) 1f else 0f }
            val parentOwner=androidx.lifecycle.compose.LocalLifecycleOwner.current
            val owner=remember { NavigationPageLifecycle() }
            val desired=if(incoming) androidx.lifecycle.Lifecycle.State.RESUMED else if(outgoing) androidx.lifecycle.Lifecycle.State.STARTED else androidx.lifecycle.Lifecycle.State.CREATED
            val latestDesired by androidx.compose.runtime.rememberUpdatedState(desired)
            androidx.compose.runtime.DisposableEffect(owner,parentOwner) {
                val observer=androidx.lifecycle.LifecycleEventObserver {_,_->
                    owner.registry.currentState=minOf(latestDesired,parentOwner.lifecycle.currentState)
                }
                parentOwner.lifecycle.addObserver(observer)
                onDispose {parentOwner.lifecycle.removeObserver(observer);owner.registry.currentState=androidx.lifecycle.Lifecycle.State.DESTROYED}
            }
            androidx.compose.runtime.SideEffect {owner.registry.currentState=minOf(desired,parentOwner.lifecycle.currentState)}
            androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                Box(Modifier.fillMaxSize().then(if (incoming) Modifier else Modifier.clearAndSetSemantics {}).graphicsLayer {
                    translationX=x*size.width;translationY=y*size.height;scaleX=scale;scaleY=scale;alpha=opacity
                }) {content(page)}
            }
        } }
    }) { measurables,constraints ->
        val visible=measurables.mapIndexedNotNull { index,m ->
            val screen=pages[index].screen
            if(screen==from.screen || screen==to.screen) index to m.measure(constraints) else null
        }
        layout(constraints.maxWidth,constraints.maxHeight) {
            visible.forEach { (index,p) ->
                val isTarget=pages[index].screen==to.screen
                p.place(0,0,zIndex=if(isTarget) (if(back) 0f else 1f) else (if(back) 1f else 0f))
            }
        }
    }
}

/** Floating dock: one softly tinted tray leaves headroom for light on the transparent nav tabs. */
@Composable
private fun BottomBar(
    current: Screen,
    tabs: List<Pair<Screen, String>>,
    onSelect: (Screen) -> Unit,
    onRecord: () -> Unit,
    dockHeight: Dp,
    controlHeight: Dp,
    largeLabels: Boolean,
    modifier: Modifier = Modifier,
) {
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val recordWeight = 1.18f + (LocalDensity.current.fontScale - 1f).coerceIn(0f, .6f) * .44f
    val index = tabs.indexOfFirst { it.first == current }.coerceAtLeast(0)
    val position = animateFloatAsState(index.toFloat(),
        tween(if (LocalKapiReducedMotion.current) 0 else 250, easing = CubicBezierEasing(.2f, 0f, 0f, 1f)),
        label = "dockSelection")
    val visual = kapiVisual()
    Box(modifier.fillMaxWidth().padding(horizontal = KapiPageMargin).padding(bottom = 10.dp + bottomInset)) {
        Row(Modifier.fillMaxWidth().height(dockHeight).kapiPanelSurface(floating = true)
            .drawWithCache {
                val glow = Brush.radialGradient(listOf(visual.accent.copy(alpha = .13f), Color.Transparent),
                    center = Offset(size.width * .24f, size.height * 1.19f), radius = size.width * .32f)
                onDrawBehind { drawRect(glow) }
            }.padding(7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RecordDockField(onClick = onRecord, controlHeight = controlHeight,
                largeLabels = largeLabels, modifier = Modifier.weight(recordWeight))
            Spacer(Modifier.width(6.dp))
            // A single indicator follows the page transition. Reading the animation
            // in the draw pass keeps tab layout and touch targets stationary.
            Row(Modifier.weight(3.55f - recordWeight).height(controlHeight).drawWithCache {
                val slot = size.width / tabs.size
                val inset = 2.dp.toPx()
                val radius = CornerRadius(size.height / 2)
                val face = if (visual.dark) visual.raised else Color.White
                val rim = visual.line.copy(alpha = if (visual.dark) .8f else .54f)
                val width = (slot - 2 * inset).coerceAtLeast(0f)
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(.7.dp.toPx())
                onDrawBehind {
                    val i = if (layoutDirection == LayoutDirection.Rtl) tabs.lastIndex - position.value else position.value
                    val origin = Offset(slot * i + inset, inset)
                    val extent = Size(width, size.height - 2 * inset)
                    drawRoundRect(face, origin, extent, radius)
                    drawRoundRect(rim, origin, extent, radius, style = stroke)
                }
            }, verticalAlignment = Alignment.CenterVertically) {
                for (tab in tabs) {
                    NavIcon(label = tab.second, selected = current == tab.first,
                        icon = iconFor(tab.first, selected = current == tab.first),
                        onClick = { onSelect(tab.first) }, controlHeight = controlHeight,
                        largeLabels = largeLabels, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun RecordDockField(
    onClick: () -> Unit, controlHeight: Dp, largeLabels: Boolean, modifier: Modifier = Modifier,
) {
    val v = kapiVisual()
    KapiTapSurface(onClick = onClick, modifier = modifier.height(controlHeight).testTag("ledger-record"),
        shape = KapiPrimaryActionShape, fill = Color.Transparent, onClickLabel = "记一笔",
        dockContact = true) {
        Row(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
            androidx.compose.ui.graphics.lerp(v.activeFill, v.surface, .27f),
            androidx.compose.ui.graphics.lerp(v.activeFill, v.accent, if (v.dark) .08f else .055f)
        )), KapiPrimaryActionShape).padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            if (!largeLabels) {
                Icon(Icons.Filled.Edit, contentDescription = null, tint = v.accent, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text("记一笔", style = MaterialTheme.typography.bodyMedium, color = if (v.dark) v.ink else v.accent,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NavIcon(label: String, selected: Boolean, icon: ImageVector,
    onClick: () -> Unit, controlHeight: Dp, largeLabels: Boolean, modifier: Modifier = Modifier) {
    val v = kapiVisual()
    val fg = if (!selected) v.secondary else if (v.dark) v.ink else v.accent
    KapiTapSurface(onClick = onClick,
        modifier = modifier.height(controlHeight).padding(horizontal = 2.dp).semantics { this.selected = selected },
        role = Role.Tab, shape = KapiPrimaryActionShape, fill = Color.Transparent, dockContact = true) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(if (largeLabels) 16.dp else 19.dp))
            Spacer(Modifier.height(2.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = fg, textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun iconFor(screen: Screen, selected: Boolean): ImageVector = when (screen) {
    Screen.Search, is Screen.Ledger ->
        if (selected) Icons.Filled.ReceiptLong else Icons.Outlined.ReceiptLong
    is Screen.Drafts ->
        if (selected) Icons.Filled.FactCheck else Icons.Outlined.FactCheck
    is Screen.CategoryTransactions -> Icons.Filled.PieChart
    is Screen.Stats ->
        if (selected) Icons.Filled.PieChart else Icons.Outlined.PieChart
    is Screen.Settings ->
        if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
    is Screen.Add -> Icons.Filled.Add
    is Screen.LlmSettings -> Icons.Filled.Psychology
    is Screen.Accounts -> Icons.Filled.AccountBalanceWallet
    is Screen.Budget -> Icons.Filled.Savings
    is Screen.Rules -> Icons.Filled.Rule
    is Screen.Investments -> Icons.Filled.AccountBalanceWallet
    is Screen.Assets -> Icons.Filled.AccountBalanceWallet
    is Screen.Backup -> Icons.Filled.Settings
    is Screen.Review, is Screen.LedgerHistory -> Icons.Filled.FactCheck
    is Screen.Recurring -> Icons.Filled.Savings
    Screen.AutoSettings -> Icons.Filled.Settings
    Screen.NasSettings -> Icons.Filled.Settings
    Screen.Pro, Screen.Books, Screen.NasManagement -> Icons.Filled.Settings
    Screen.Insights -> Icons.Filled.PieChart
    Screen.TransferSettings, Screen.Diagnostics, Screen.FamilySettings, Screen.Privacy -> Icons.Filled.Settings
}
