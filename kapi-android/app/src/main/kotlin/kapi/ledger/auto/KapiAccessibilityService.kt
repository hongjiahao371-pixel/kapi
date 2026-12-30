package kapi.ledger.auto

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kapi.ledger.diagnostics.DiagnosticLog as Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kapi.core.auto.CommerceOrder
import kapi.core.auto.CommerceOcrSession
import kapi.core.auto.CheckoutFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kapi.core.auto.AutoBook
import kapi.core.auto.PaymentId
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.PaymentShape
import kapi.ledger.container
import kapi.ledger.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kapi.core.auto.CaptureTimeline.Stage
import kapi.core.auto.CaptureTimeline.Reason
import kapi.ledger.diagnostics.CaptureDiagnostics
import java.util.concurrent.ConcurrentHashMap

/**
 * 无障碍读屏自动记账。**只读不写。**
 *
 * ## 为什么这里绝不碰 `performAction` / `dispatchGesture`
 *
 * 两个原因，第二个是硬的：
 *
 *  1. 隐私。用户装的是记账 App，不是脚本工具。一个能点按钮的无障碍服务，
 *     能力上和"自动下单"只有一步之遥——用户凭什么信它只读了屏幕？
 *  2. 平台规则。Google Play 禁止无障碍服务"自主发起、规划及执行动作"，
 *     但明确允许"确定性的、基于规则的自动化"。只读就落在允许这一侧，
 *     能点就落在禁止这一侧。我们走侧载分发，但这条路以后想上架，
 *     差别就在这一个决定上。
 *
 * 所以这个类里**不存在**任何会改变屏幕状态的调用。这不是疏忽，是它存在的意义。
 *
 * ## 微信、支付宝到底能不能读（**分设备**，2026-09-30 / 2026-10-01 两次真机实测）
 *
 * ### 2026-09-30　OPPO PMA110 / Android 17 / 微信 8.0.78：**能读**
 *
 * 微信照常派发无障碍事件，节点树读得到（`am start` 冷启动读到 88 个节点）；用户手动走
 * 我→服务→钱包→账单 也能读到金额和商户名。工行、招行、交行、中行、云闪付、支付宝同样可读。
 *
 * ### 2026-10-01　realme RMX3852 / Android 16 / 微信 8.0.78（**同一个微信版本**）：**读不到**
 *
 * **微信在这台机器上完全不向无障碍暴露界面**，而且不是 WebView 页的问题，是全部页面：
 *
 * ```
 * 画面：转账详情页，内容极其完整
 *       转账-转给示例 / −1.00 / 当前状态 等待对方确认收钱 /
 *       转账时间 2025年06月01日 10:00:00 / 支付方式 中国银行储蓄卡(1234) /
 *       转账单号 示例单号
 * 无障碍树：
 *       <node index="0" text="" package="com.tencent.mm"
 *             content-desc="" bounds="[0,0][0,0]" />
 * ```
 *
 * 一个**零尺寸**的空节点。逐页验过：
 * | 页面 | 窗口 | 节点/文字 |
 * |---|---|---|
 * | 转账详情 | `plugin.webview.ui.tools.MMWebViewUI` | 1 / 0 |
 * | plugin 页 | `plugin.mall.ui.MallIndexUIv2` | 1 / 0 |
 * | **原生聊天列表** | `ui.LauncherUI` | 1 / 0 |
 *
 * 同一个 `uiautomator dump` 和本服务**两个互相独立的读取方**给出同一结果
 * （本服务打的是 `com.tencent.mm 的屏幕上没有可读文字`），
 * 所以不是"我们读错了"，是**树里确实什么都没有**。
 *
 * ### 同版本、不同结果 ⇒ 变量在设备/ROM 上，不在微信版本上
 *
 * 两台机器微信都是 8.0.78，读出来一个 88 节点一个 1 节点。
 * **所以"微信能读"不是一条可以照搬的结论**，它是有前提的。
 *
 * ### 对照组是必需的：同一时刻支付宝读得好好的
 *
 * 同一台机器、同一时刻：
 * - 系统设置：**39 节点 / 9 文字**
 * - 支付宝首页：**290 节点 / 45 文字**，本服务实际读到 68 节点，
 *   并正确判成 `不是一笔支付：整屏 68 个节点，没有任何金额`（首页确实不是支付页）
 * - 微信：**1 节点 / 0 文字**
 *
 * 读屏通路本身没坏，支付宝就是证明。**遇到"读不到"时，先跑一个已知能通的 App 做对照**，
 * 否则分不清是"对方不暴露"还是"我们这边坏了"——这正是 [lastTraced] 那段要求的做法。
 *
 * 尚未查清变量：同版本不同结果，是厂商 ROM 的差异、还是与本机某个设置有关。
 * **下结论前先复测**：
 * ```
 * adb shell dumpsys window | grep mCurrentFocus
 * adb shell uiautomator dump /sdcard/x.xml && adb shell cat /sdcard/x.xml
 * ```
 *
 * 通知栏那条路对微信仍然是**唯一**可用通路，不是"补充"。
 *
 * ### 早先的两次误判，都留在这里当反面教材
 *
 * ① 写「微信/支付宝会调 `setImportantForAccessibility(NO)` 屏蔽子树、失效率很高」。
 * 错因是测法：三轮「拉起微信」都用 `adb shell monkey -p com.tencent.mm -c LAUNCHER 1`，
 * 而 App 已在前台时 `monkey` **不产生窗口切换事件**——拿着自己造出来的 0 条事件
 * 断言了"对方屏蔽读屏"。拉前台要用 `am start -n <pkg>/<activity>`。
 *
 * ② 反过来把 OPPO 那一台的结果当成普遍结论写进本注释，于是 2026-10-01 在 realme 上
 * 排查时，第一反应是"权限没接上"，绕了一圈。**一次成功的实测不等于一条规律。**

 */
class KapiAccessibilityService : AccessibilityService() {

    // Accessibility tree requests are synchronous Binder calls. Some OEM wallet
    // windows can take seconds to answer; they must never block the service UI loop.
    private val readerDispatcher = Dispatchers.IO.limitedParallelism(1)
    // A transient framework exception in a delayed read must not take down the
    // process and every future event. Fatal VM errors still go to the default handler.
    private val failures = kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
        if (error !is Exception) throw error
        Log.w(TAG, "本次读屏任务结束 " + error.javaClass.simpleName)
    }
    private val scope = CoroutineScope(SupervisorJob() + readerDispatcher + failures)
    private val reader = ReaderLoop<AccessibilityEvent>(scope, { it.recycle() }) { first, queue, current ->
        // Preserve navigation/click order, but coalesce repaint floods.
        val navigation = mutableListOf<AccessibilityEvent>()
        var repaint: AccessibilityEvent? = null
        fun take(event: AccessibilityEvent) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                repaint?.recycle()
                repaint = event
            } else navigation += event
        }
        take(first)
        repeat(31) { queue.tryReceive().getOrNull()?.let(::take) }
        for (event in navigation + listOfNotNull(repaint)) {
            try {
                if (current() && activeReader()) {
                    handledEvents++
                    processAccessibilityEvent(event)
                }
            } catch (e: Exception) { Log.w(TAG, "页面事件读取失败 " + e.javaClass.simpleName) }
            finally { event.recycle() }
        }
    }

    /**
     * 每个来源 App 的上次处理时刻。
     *
     * 去抖是必要的，不是优化：支付成功页上的动画会持续触发
     * `TYPE_WINDOW_CONTENT_CHANGED`，一秒钟能来十几次。虽然 [AutoBook] 的指纹
     * 去重能挡住重复，但**每次都去遍历节点树 + 跑一遍正则**的开销是真的，
     * 而这是系统级服务，开销记在用户的电池上。
     *
     * ConcurrentHashMap 而不是普通 HashMap：回调在主线程、解析在后台线程，
     * 普通 map 跨线程读会偶发死循环或读到半截状态。
     */
    private val lastHandled = ConcurrentHashMap<String, Long>()

    /**
     * 「读不到」这类警告的节流表。
     *
     * 和 [lastHandled] 分开是因为两种节流的目的不同：那个是**省开销**（1.5 秒），
     * 这个是**别刷屏**（30 秒）。用户停在微信里不动时，窗口事件会一直来，
     * 用同一个 1.5 秒的窗口打日志，几十秒就能刷出上百行，反而把有用的那行埋掉。
     */
    private val lastWarned = ConcurrentHashMap<String, Long>()

    /**
     * 每个 App 上次**安排**延迟重读的时刻。用来给补读限速。
     *
     * 和 [lastHandled]（去抖，派发成功才占位）目的不同：这个记的是"多久没安排过了"，
     * 不管那次重读有没有记到东西。理由见 [onAccessibilityEvent] 里那段——
     * 页面一秒能来十几次内容变化事件，每次都遍历一遍节点树是用户可见的掉帧。
     */

    private fun warnThrottled(pkg: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastWarned[pkg] ?: 0L
        if (now - last < WARN_COOLDOWN_MS) return
        lastWarned[pkg] = now
        Log.w(TAG, message)
    }

    /**
     * 「事件到达」的节流表。
     *
     * 存在的唯一理由是让 [onAccessibilityEvent] 的入口**无条件留痕**。
     *
     * ## 为什么必须留
     *
     * 那个方法里有 5 个 `return`，命中任何一个都是"一行日志都没有"：
     * 拿不到包名、事件类型不关心、拿不到 store、不在白名单、用户关了开关、去抖中。
     * 于是在外面看，"服务被微信屏蔽了"和"微信根本不在我们的白名单里"、
     * "用户把开关关了"、"刚好在去抖窗口里"——**四种完全不同的情况长得一模一样**。
     *
     * 2026-09-30 22:27 就是这么白查的：用户在微信里点开了账单详情页、停 5 秒、
     * 返回再停 3 秒，日志里 KapiA11y **一条都没有**，而同一时刻系统自己的
     * AccessibilityManagerService 在打 `onUserStateChangedLocked`——说明事件确实发生了。
     * 到底是微信不派发、还是我们自己在入口就 return 了，单看空日志**分不出来**。
     *
     * 所以这一行是判定「事件到底进没进来」的唯一证据：
     * 有这行 = 系统派发了，锅在下游；没这行 = 事件压根没来。
     *
     * ## 但"没这行"绝不能直接写成"对方屏蔽"（2026-09-30 踩过）
     *
     * 当时就是从这一行没出现，推断出"微信整屏屏蔽读屏"，还写进了注释和记忆。
     * 真相是**测法**：`adb shell monkey -p <pkg> -c LAUNCHER 1` 在 App 已经在
     * 前台时**不产生窗口切换事件**，而无障碍只在界面变化时回调，于是测多少秒都是 0。
     * 换成 `am start -n <pkg>/<activity>`，同一个微信读到了 88 个节点。
     *
     * 推论：**"没收到"的第一嫌疑人永远是自己的测法。** 下结论前必须先证明
     * 「我这套测法能测出东西」——拿一个已知能通的输入（另一个 App、或换一个拉起方式）
     * 跑一遍，对照成立之后，空日志才终于能说明问题。
     *
     * ## 入口行和「为什么提前返回」必须各占一份额度
     *
     * 曾经两条共用 [lastTraced] 里同一个 pkg 的额度，而入口行是先写的那一条——
     * 于是 [readScreen] 里每一句提前返回的理由（不在白名单、开关被关、读不到屏幕）
     * 都在写完入口行**同一毫秒内**被 5 秒窗口吞掉。
     *
     * 后果不是"少几行日志"，而是**这一整段设计的意义被自己废掉**：
     * 它的全部作用就是让"事件进来了但我们提前返回"和"事件压根没来"在日志里可区分，
     * 而共用额度之后这两种情况又变成了同一个样子——只剩一行孤零零的入口行。
     * 2026-10-01 在 realme 上就是这样：只看到 `事件 com.tencent.mm：type=32`，
     * 既看不出是哪种提前返回，也看不出后面其实还有一句"屏幕上没有可读文字"要等
     * 30 秒的 warn 节流放行。查这一条花掉的功夫，超过了它本该省下的。
     *
     * 所以 [slot] 把两者分开计数。
     *
     * ## 为什么不直接去掉节流
     *
     * 支付成功页的动画一秒能派发十几次 `TYPE_WINDOW_CONTENT_CHANGED`，
     * 不节流的话用户停在支付页两分钟就能刷出上千行，把真正有用的那几行埋掉。
     */
    private val lastTraced = ConcurrentHashMap<String, Long>()

    private fun traceThrottled(pkg: String, message: String, slot: String = "why") {
        val key = "$pkg|$slot"
        val now = System.currentTimeMillis()
        val last = lastTraced[key] ?: 0L
        if (now - last < TRACE_COOLDOWN_MS) return
        lastTraced[key] = now
        Log.d(TAG, "事件 $pkg：$message")
    }

    @Volatile private var healthSession: String? = null
    @Volatile private var handledEvents = 0L
    @Volatile private var bootstrap: Job? = null
    private var nextHealthEventAt = 0L
    private val recovery get() = (application as kapi.ledger.KapiApp).readerRecovery

    override fun onServiceConnected() {
        super.onServiceConnected()
        // The framework may connect an existing service object again. Never
        // share pending reads or copied events across two binder connections.
        instance?.pauseReader()
        instance = this
        connectionState.value = true
        if (ensureReader()) recovery.stop()
        Log.i(TAG, "无障碍服务已连接")
    }

    private fun canRead() = instance === this && kapi.ledger.privacy.PrivacyAccess.allowed &&
        container.autoBookStore.accessibilityEnabled
    private fun activeReader(): Boolean {
        val session = healthSession ?: return false
        val frame = eventFrame.get()
        return (frame == null || frame.session == session) && canRead()
    }

    /** Main thread only. Repeated checks repair a stopped consumer without replaying the page. */
    internal fun ensureReader(): Boolean {
        if (!canRead()) return false
        if (!screenReceiverRegistered) {
            try {
                ContextCompat.registerReceiver(this, screenReceiver, IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                }, ContextCompat.RECEIVER_NOT_EXPORTED)
                screenReceiverRegistered = true
            } catch (e: RuntimeException) {
                // The next foreground check will retry. Normal events still work.
                Log.w(TAG, "解锁监听暂不可用 " + e.javaClass.simpleName)
            }
        }
        val fresh = healthSession == null
        if (fresh) {
            healthSession = container.autoServiceHealth.connected()
            nextHealthEventAt = 0L
            kapi.ledger.diagnostics.DiagnosticLog.recordHealth(this)
        }
        reader.ensure()
        if (fresh) restoreCurrentWindow()
        return reader.running
    }

    private fun restoreCurrentWindow(newBinding: Boolean = true) {
        val session = healthSession ?: return
        bootstrap?.cancel()
        bootstrap = scope.launch {
            var firstWindow: Int? = null
            restoreForeground(
                active = { session == healthSession && screenAvailable() },
                foreground = {
                    val root = activeRoot()
                    val id = root?.windowId
                    if (id == null || id < 0 ||
                        root.window?.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) null
                    else {
                        if (firstWindow == null) firstWindow = id
                        if (id == firstWindow) root.packageName?.toString() else null
                    }
                },
                onConnected = { if (newBinding) nativePaymentVisits.connected(it) },
                onVisible = { pkg ->
                    if (session == healthSession && pkg in container.autoBookStore.watchedPackages &&
                        walletJob?.isActive != true && captureJobs.isEmpty()) {
                        if (pkg in CommerceOrder.PACKAGES) scheduleCommerce(pkg)
                        else if (pkg in kapi.core.auto.WalletOcrPolicy.packages || pkg in kapi.core.auto.BankReceipt.packages)
                            readCurrentWalletScreen(pkg, System.currentTimeMillis())
                    }
                },
            )
        }
    }

    internal fun pauseReader() {
        healthSession = null
        reader.stop()
        walletGeneration++
        walletWarmup?.cancel()
        pauseForLedgerUi()
        cancelPendingCards()
        walletFrames.clear()
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver) }
            catch (e: RuntimeException) { Log.w(TAG, "解锁监听已移除 " + e.javaClass.simpleName) }
            screenReceiverRegistered = false
        }
    }

    private fun detach(kind: ServiceHealthTimeline.Kind) {
        val owned = instance === this
        val session = healthSession
        if (owned) {
            instance = null
            connectionState.value = false
        }
        pauseReader()
        if (!owned) return
        container.autoServiceHealth.stopped(session, kind)
        BillOverlayService.dismissAccessibilityWindow()
        lastHandled.clear()
        lastWarned.clear()
        recovery.inspect()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        Log.w(TAG, "无障碍服务被系统解绑，等候系统重新连接")
        detach(ServiceHealthTimeline.Kind.UNBOUND)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        Log.i(TAG, "无障碍服务已销毁")
        detach(ServiceHealthTimeline.Kind.DESTROYED)
        scope.cancel()
        super.onDestroy()
    }

    override fun onInterrupt() {
        Log.i(TAG,"无障碍服务被中断")
        // 什么都不用做：这是一个只读服务，没有正在进行的操作需要中断。
    }

    /** 上一次派发的页面身份（友商式单次触发的锚点）。 */
    private var lastNativePage: WalletWindow? = null
    private var lastDispatchedPageId: String? = null
        set(value) {
            if (value==null) lastNativePage=null
            field=value
        }
    private val captureJobs=ConcurrentHashMap<String,Job>()
    private val paymentForeground = kapi.core.auto.PaymentForegroundSession()
    private val nativePaymentVisits by lazy { NativePaymentVisits(this) }
    private var lastReadWindowId = -1
    private var lastReadHasEditableAmount = false

    private fun applicationForeground(): String? = runCatching {
        val root=activeRoot()
        if(root?.window?.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)
            root.packageName?.toString()
        else activeWindows().filter { it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }?.root?.packageName?.toString()
    }.getOrNull()

    private fun observeReceiptForeground(application: String?) {
        if(application !in kapi.core.auto.WalletOcrPolicy.packages)walletVisual.stop()
        if(application !in kapi.core.auto.WalletOcrPolicy.packages)walletFrames.clear()
        if (application !in kapi.core.auto.WalletOcrPolicy.packages) walletJob?.cancel()
        if(!paymentForeground.observe(application))return
        captureJobs.values.forEach {it.cancel()};captureJobs.clear()
        lastDispatchedPageId=null
        lastHandled.clear()
        pageSettler.cancelAll()
        container.autoBookStore.clearRejected();container.autoBookStore.clearDupSession()
        container.autoBookStore.receiptSession.leave()
        cancelPendingCards(); ReceiptLiveDismissals.leavePage(this)
        Log.d(TAG,"前台应用已切换，结束本次支付页面提示会话")
    }
    private val checkoutFlow = CheckoutFlow()
    private val pendingCheckoutCards = ConcurrentHashMap<String, Job>()

    private val commerceSession = CommerceOcrSession()
    private var commerceJob: Job? = null
    private var commerceApp: String? = null
    private val pageSettler by lazy {WalletPageSettler(scope,read={pkg->
        withContext(readerDispatcher) {
            screenAvailable() && readCurrentWalletScreen(pkg,System.currentTimeMillis(),permitPartialReview=true)
        }
    })}
    private var screenReads=0L
    private var walletWarmup: Job? = null
    private var walletJob: Job? = null
    private var walletJobPage: WalletWindow? = null
    private val walletActivities = WalletActivityContexts()
    @Volatile private var walletGeneration = 0L
    private val walletFrames by lazy {WalletFrameOcr(scope,report={Log.d(TAG,"钱包截图识别 $it")})}
    private val walletFallback by lazy {
        WalletOcrFallback(
            current = { if (mayTakeAutomaticScreenshot()) walletWindow() else null },
            capture = { CommerceScreenReader.windowFrame(this, it) },
            firstCapture = { CommerceScreenReader.windowFrame(this,it,CommerceScreenReader.FIRST_WINDOW_TIMEOUT_MS) },
            alipayInitialCapture = if (android.os.Build.VERSION.SDK_INT >= 34) {
                { id -> CommerceScreenReader.windowFrame(this,id,CommerceScreenReader.ALIPAY_FIRST_WINDOW_MS) }
            } else null,
            timeoutRetryCapture = if (android.os.Build.VERSION.SDK_INT >= 34) {
                { id -> CommerceScreenReader.windowFrame(this, id, CommerceScreenReader.FIRST_WINDOW_TIMEOUT_MS) }
            } else null,
            onOrdinary = ::leaveWalletReceipt,
            onSubmitted = { page,text -> walletVisual.submitted(page,text) },
            onEmptyBody = {
                if(walletWarmup?.isActive!=true) walletWarmup=scope.launch(Dispatchers.IO) {
                    kapi.ledger.llm.OcrRecognizer.prepareLineReader()
                }
            },
            submit = { pkg, text, now -> readScreen(pkg, now, text, forceReview = true) },
            report = { Log.d(TAG, "钱包截图识别 $it") },
            recognizeFrame = {page,frame,checks->walletFrames.read(page.pkg,frame,checks)},
            onUnreadable = { page ->
                if (page.samePage(walletWindow())) readScreen(page.pkg, System.currentTimeMillis(), forceReview = true)
            },
        )
    }
    private val walletVisual by lazy {
        WalletVisualRecovery(scope,current={if (mayTakeAutomaticScreenshot()) walletWindow() else null},
            capture={CommerceScreenReader.windowFrame(this,it)},
            fingerprint={walletFrames.fingerprint(it)},
            frames=walletFrames,
            recognize={page,frame,checks,snapshot->walletFrames.read(page.pkg,frame,checks,snapshot)},
            submit={pkg,text,now->readScreen(pkg,now,text,forceReview=true)},
            busy={walletJob?.isActive==true},
            ordinary={ leaveWalletReceipt() },report={Log.d(TAG,"钱包截图识别 $it")})
    }

    private fun leaveWalletReceipt() {
        lastDispatchedPageId=null
        container.autoBookStore.receiptSession.leave()
        container.autoBookStore.clearRejected()
        container.autoBookStore.clearDupSession()
        cancelPendingCards()
        ReceiptLiveDismissals.leavePage(this)
    }

    private fun walletWindow(nativeText: String? = null): WalletWindow? {
        if (!screenAvailable() || !container.autoBookStore.accessibilityEnabled) return null
        val root = activeRoot() ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (pkg !in kapi.core.auto.WalletOcrPolicy.packages || pkg !in container.autoBookStore.watchedPackages) return null
        // Notification shade, keyboard, our own confirmation window and a competing overlay
        // cannot provide independent payment evidence. Android 11–13 display captures are
        // additionally restricted to an unobscured application window.
        if (root.window?.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) return null
        if (CommerceScreenReader.containsPassword(root)) return null
        val target = root.windowId
        if (activeWindows().any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && it.id != target }) return null
        if (android.os.Build.VERSION.SDK_INT < 34 && activeWindows().any {
                it.id != target && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM && it.isActive }) return null
        val text = nativeText ?: collectTexts(pkg)?.joinToString("\n") { it.text } ?: return null
        val opaqueRoot=root.className == null && root.childCount == 0 && !root.isVisibleToUser && text.isBlank()
        val activity = kapi.core.auto.WalletOcrPolicy.recoveredActivity(pkg, walletActivities.activity(pkg,target),opaqueRoot)
        return WalletWindow(pkg, activity, target, walletGeneration, text,
            kapi.core.auto.WalletOcrPolicy.preferPixels(pkg,container.autoBookStore.preferAutomaticScreenshot),opaqueRoot)
    }

    internal fun mayTakeAutomaticScreenshot(): Boolean =
        activeReader() && container.autoBookStore.allowAutomaticScreenshot

    /** One dispatch path for both preferences; screenshots never bypass payment/dedup gates. */
    private fun readCurrentWalletScreen(pkg: String, now: Long, permitPartialReview: Boolean = false, departingLauncher:Boolean=false): Boolean {
        if (!activeReader()) return false
        val boundSession = healthSession ?: return false
        // Only this read can supply the corroborating geometry. Never cache a
        // transfer decision across two bills rendered in the same WebView.
        var incomeMatches=false
        val nativeNodes = if (pkg in kapi.core.auto.WalletOcrPolicy.packages)
            collectTexts(pkg) { incomeMatches=true } else null
        if (boundSession != healthSession) return false
        var nativeSession: String? = null
        val nativeText=nativeNodes?.joinToString("\n") { it.text }
        nativeText?.let { native ->
            // Keep a late covered-window event from retiring a newer card.
            // Navigation settles this read, but must not block the next detail.
            if (pkg == kapi.core.auto.AlipayPaymentResult.PACKAGE &&
                activeRoot()?.windowId == lastReadWindowId &&
                kapi.core.auto.PaymentPageIdentity.isStatementNavigation(pkg,
                    walletActivities.activity(pkg,lastReadWindowId),native)) {
                walletJob?.cancel()
                walletVisual.stop()
                leaveWalletReceipt()
                return true
            }
            if(kapi.core.auto.PaymentPageIdentity.isKnownNonDetail(native)) {
                leaveWalletReceipt()
            }
            else nativeSession = container.autoBookStore.receiptSession.detail(pkg,lastReadWindowId,native,now,false)
        }
        val page = if (pkg in kapi.core.auto.WalletOcrPolicy.packages)
            walletWindow(nativeText) else null
        walletVisual.observe(page?.takeIf { mayTakeAutomaticScreenshot() })
        // Don't parse the same Alipay repaint repeatedly while capturing it.
        // A new field, generation, window or permission still takes the full path.
        if(pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE && !nativeText.isNullOrBlank() &&
            !lastReadHasEditableAmount && mayTakeAutomaticScreenshot() &&
            walletJob?.isActive==true && page?.samePage(walletJobPage)==true) return true
        if (kapi.core.auto.WalletOcrPolicy.preferPixels(pkg,container.autoBookStore.preferAutomaticScreenshot)) {
            if (page != null && kapi.core.auto.WalletOcrPolicy.candidate(page.pkg, page.activity, page.nodeText, true)) {
                scheduleWalletFallback(page,departingLauncher)
                return true
            }
        }
        val reviewedIncome=incomeMatches && page!=null && page.pkg==pkg &&
            page.windowId==lastReadWindowId && page.nodeText==nativeText && !lastReadHasEditableAmount
        val handled = readScreen(pkg, now, forceReview = reviewedIncome ||
            (permitPartialReview && walletJob?.isActive != true) ||
            (pkg==kapi.core.auto.WechatPaymentResult.PACKAGE && kapi.core.auto.PeerPaymentReceipt.read(nativeText.orEmpty())!=null),
            nativeNodes = nativeNodes, nativePage = page, verifiedIncoming = reviewedIncome)
        // readScreen also returns false for an already consumed receipt.
        // Don't start OCR just for that repaint. Never suppress an opaque page,
        // a different receipt or an infrastructure retry.
        if (page != null && page.samePage(lastNativePage) &&
            nativeSession != null && lastDispatchedPageId == "$pkg/receipt/$nativeSession" &&
            container.autoBookStore.receiptSession.snapshot()?.let {
                it.id == nativeSession && it.phase in setOf(
                    kapi.core.auto.ReceiptSession.Phase.CAPTURING, kapi.core.auto.ReceiptSession.Phase.PENDING,
                    kapi.core.auto.ReceiptSession.Phase.EDITING, kapi.core.auto.ReceiptSession.Phase.CONFIRMED,
                    kapi.core.auto.ReceiptSession.Phase.DISMISSED)
            } == true) {
            if (walletJobPage?.let { it.pkg == pkg && it.windowId == page.windowId && it.generation == page.generation } == true)
                walletJob?.cancel()
            if (handled) Log.d(TAG,"native-accepted nodeChars=${page.nodeText.length}")
            return true
        }
        if (!handled) scheduleWalletFallback(page,departingLauncher)
        return handled
    }

    private fun scheduleWalletFallback(expected: WalletWindow? = null, departingLauncher:Boolean=false) {
        if (!mayTakeAutomaticScreenshot()) return
        val page = expected ?: walletWindow() ?: return
        if (!kapi.core.auto.WalletOcrPolicy.candidate(page.pkg, page.activity, page.nodeText, page.preferScreenshot)) {
            traceThrottled(page.pkg,"钱包截图未启动：页面资格不符，activity=${page.activity} nativeChars=${page.nodeText.length} nativeLines=${page.nodeText.lines().size}",slot="wallet-eligibility")
            // A stale/excluded container must never authorize screenshots. Complete
            // native bill evidence can still go to explicit review, without an image.
            if(kapi.core.auto.WalletOcrPolicy.reviewableDetail(page.pkg,page.nodeText) &&
                kapi.core.auto.ReceiptEvidence.evaluate(page.pkg,page.nodeText).parsed?.merchant.isNullOrBlank())
                readScreen(page.pkg,System.currentTimeMillis(),forceReview=true)
            return
        }
        if (walletJob?.isActive == true && page.samePage(walletJobPage)) return
        // Repaint events do not reopen an exhausted OCR visit. The short visual
        // recovery above can still notice different pixels in this same window.
        if(walletFallback.finished(page))return
        // Only prepare the local model after wallet, screen and privacy checks.
        // No extra screenshot and no wait on the serialized event reader.
        if (walletWarmup?.isActive!=true) walletWarmup=scope.launch(Dispatchers.IO) {
            try { kapi.ledger.llm.OcrRecognizer.prepareWalletEngine() }
            catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){Log.d(TAG,"OCR 预热跳过 ${e.javaClass.simpleName}")}
        }
        walletJob?.cancel(); walletJobPage = page
        walletJob = scope.launch(readerDispatcher) {
            try { walletFallback.run(page,departingLauncher) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.w(TAG, "钱包截图兜底失败：${e.javaClass.simpleName}") }
        }
    }
    private var commerceFrames=0L
    private var commerceOcrPasses=0L

    override fun dump(fd:java.io.FileDescriptor, writer:java.io.PrintWriter, args:Array<String>) {
        super.dump(fd,writer,args)
        writer.println("Guizhang capture: screenReads=$screenReads commerceFrames=$commerceFrames commerceOcrPasses=$commerceOcrPasses")
        writer.println("readerRunning=${reader.running} sessionActive=${activeReader()} eventCount=$handledEvents")
        writer.println("interactive=${screenAvailable()} commerceActive=${commerceJob?.isActive==true}")
        if(args.contains("capture-state")) {
            writer.println("walletActivities=$walletActivities generation=$walletGeneration lastReadWindow=$lastReadWindowId")
            writer.println("walletJobActive=${walletJob?.isActive==true} page=${walletWindow()?.let { p ->
                "pkg=${p.pkg} window=${p.windowId} activity=${p.activity} nativeChars=${p.nodeText.length} nativeLines=${p.nodeText.lines().size} hasAmount=${kapi.core.auto.PaymentGate.hasAmount(p.nodeText)} candidate=${kapi.core.auto.WalletOcrPolicy.candidate(p.pkg,p.activity,p.nodeText,p.preferScreenshot)} readable=${kapi.core.auto.WalletOcrPolicy.readable(p.pkg,p.nodeText)} settleActive=${pageSettler.active(p.pkg)}"
            }}")
        }
    }
    /** Opening the ledger is distinct from a service overlay covering an order. */
    internal fun pauseForLedgerUi() {
        bootstrap?.cancel()
        bootstrap = null
        walletVisual.stop()
        captureJobs.values.forEach {it.cancel()};captureJobs.clear()
        walletJob?.cancel()
        commerceJob?.cancel()
        pageSettler.cancelAll()
    }
    private var screenReceiverRegistered=false
    private val screenReceiver=object:BroadcastReceiver() {
        override fun onReceive(context:Context?, intent:Intent?) {
            if (!activeReader()) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Log.i(TAG, "屏幕已锁定")
                    pauseForLedgerUi()
                }
                Intent.ACTION_USER_PRESENT -> {
                    if (!reader.running) ensureReader()
                    restoreCurrentWindow(newBinding = false)
                }
            }
        }
    }
    private fun screenAvailable(): Boolean =
        activeReader() && (getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive &&
        !(getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked

    /** A disappearing system connection can return null or fail a Binder call. */
    private fun updateEventTimeout(timeout: Long) {
        if (!activeReader()) return
        try {
            val info = serviceInfo ?: return
            if (info.notificationTimeout == timeout) return
            info.notificationTimeout = timeout
            serviceInfo = info
        } catch (e: RuntimeException) {
            traceThrottled(packageName, "事件间隔暂未更新 " + e.javaClass.simpleName, "timeout")
        }
    }

    /** 通知覆盖时只取最上层真实应用窗口，绝不从后台应用或通知文字取账单。 */
    private fun readRoot(eventPkg:String): AccessibilityNodeInfo? {
        val active=activeRoot() ?: return null
        val pkg=active.packageName?.toString()
        if(pkg==eventPkg) return active
        if(eventPkg==CommerceOrder.PDD && (pkg?.startsWith("com.android.systemui")==true || pkg==packageName)) {
            return activeWindows().filter { it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .maxByOrNull { it.layer }?.root?.takeIf { it.packageName?.toString()==eventPkg }
        }
        return active
    }

    private fun scheduleCommerce(pkg:String) {
        if (!activeReader()) return
        if(commerceJob?.isActive==true && commerceApp==pkg) return
        commerceJob?.cancel();commerceSession.reset();commerceApp=pkg
        // 拼多多点击后立即替换 WebView，延迟事件中的 source 会失效。
        // 仅在拼多多前台取消系统事件延迟；读屏仍由本服务的节流控制。
        updateEventTimeout(if (pkg == CommerceOrder.PDD) 0L else 100L)
        commerceJob=scope.launch(readerDispatcher) {
            var previous:Int?=null;var processed:Int?=null;var passes=0
            var nativeKey:String?=null;var nativePasses=0
            while(true) {
                delay(1_500)
                val store=container.autoBookStore
                if(!store.accessibilityEnabled || pkg !in store.watchedPackages) return@launch
                // Check before touching any window tree or bitmap, including SystemUI overlays.
                if(!screenAvailable()) return@launch
                val foreground=readRoot(pkg)?.packageName?.toString()
                if(foreground!=pkg) {
                    // 暂时覆盖订单的通知/确认窗不能结束真实订单关联；不读取覆盖层。
                    if(foreground==packageName || foreground?.startsWith("com.android.systemui")==true || foreground==null) continue
                    return@launch
                }
                if((getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked) return@launch
                if(pkg==CommerceOrder.PDD) {
                    val native=collectTexts(pkg)?.joinToString("\n") { it.text }.orEmpty()
                    if(kapi.core.auto.ReceiptSettlement.problem(native)!=null) {
                        traceThrottled(pkg,"售后流程未通过到账证据核对，不派发记账提醒",slot="settlement-guard")
                        commerceSession.reset();nativeKey=null;nativePasses=0;lastDispatchedPageId=null
                        store.clearRejected();store.clearDupSession();continue
                    }
                    if(kapi.core.auto.ForeignReceipt.review(native)!=null) {readScreen(pkg,System.currentTimeMillis(),native);continue}
                    val detail=CommerceOrder.read(pkg,native)
                    val key=detail?.canonicalText()
                    if(key!=null) {
                        if(key!=nativeKey){nativeKey=key;nativePasses=0}
                        if(nativePasses<2){nativePasses++;commerceSession.offer(pkg,native,System.currentTimeMillis())?.let { readScreen(pkg,System.currentTimeMillis(),it) }}
                        continue
                    }
                    if(CommerceOrder.isKnownNonDetail(native) || CommerceOrder.isDisqualified(native)) {
                        commerceSession.reset();lastDispatchedPageId=null;store.clearRejected();store.clearDupSession();nativeKey=null;nativePasses=0
                        continue
                    }
                }
                val bitmap=runCatching { CommerceScreenReader.frame(this@KapiAccessibilityService) }.getOrNull() ?: continue
                commerceFrames++
                try {
                    val signature=withContext(Dispatchers.Default) { CommerceScreenReader.signature(bitmap) }
                    // Taobao can scroll without ANY accessibility event. Cheap image comparison detects
                    // visual navigation; unchanged screens get at most two local OCR passes.
                    if(signature!=previous) { previous=signature;continue }
                    if(signature!=processed) { processed=signature;passes=0 }
                    if(passes>=2) continue
                    commerceOcrPasses++
                    val text=runCatching { withContext(Dispatchers.Default) { CommerceScreenReader.text(bitmap) } }.getOrNull() ?: continue
                    passes++
                    if(activeRoot()?.packageName?.toString()!=pkg) return@launch
                    if(CommerceOrder.isKnownNonDetail(text) || CommerceOrder.isDisqualified(text)) {
                        commerceSession.reset();lastDispatchedPageId=null
                        store.clearRejected();store.clearDupSession()
                    }
                    if(kapi.core.auto.ReceiptSettlement.problem(text)!=null) {commerceSession.reset();lastDispatchedPageId=null;continue}
                    if(kapi.core.auto.ForeignReceipt.review(text)!=null) {readScreen(pkg,System.currentTimeMillis(),text);continue}
                    val detail=CommerceOrder.read(pkg,text)
                    Log.d(TAG,"电商字段 id=${detail!=null} paid=${detail?.paid} amount=${detail?.amount!=null} time=${detail?.time!=null} shop=${detail?.merchant!=null} goods=${detail?.product!=null}")
                    val canonical=commerceSession.offer(pkg,text,System.currentTimeMillis())
                    Log.d(TAG,"电商本地读取 $pkg complete=${canonical!=null}")
                    if(canonical!=null) readScreen(pkg,System.currentTimeMillis(),canonical)
                } finally { bitmap.recycle() }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !canRead()) return
        if ((!reader.running || healthSession == null) && !ensureReader()) return
        val healthNow = android.os.SystemClock.elapsedRealtime()
        if (healthNow >= nextHealthEventAt) {
            nextHealthEventAt = healthNow + 30_000
            val session = healthSession
            val observedAt = System.currentTimeMillis()
            scope.launch { container.autoServiceHealth.event(session, observedAt) }
        }
        // The framework recycles event after returning: queue only an owned copy.
        // No root/source/window Binder request may run from this callback.
        reader.offer(AccessibilityEvent.obtain(event))
    }

    // Cache Binder-backed window reads only inside one synchronous event. A new
    // event, screenshot callback or suspended capture gets fresh roots; never carry
    // one receipt's nodes across navigation or into confirmation.
    private class EventFrame(service:KapiAccessibilityService, val session: String) {
        var rootReads=0;var windowReads=0
        val root:AccessibilityNodeInfo? by lazy { rootReads++;service.rootInActiveWindow }
        val windows:List<android.view.accessibility.AccessibilityWindowInfo> by lazy {windowReads++;service.windows}
    }
    private val eventFrame=ThreadLocal<EventFrame>()
    private fun activeRoot():AccessibilityNodeInfo? {
        val frame=eventFrame.get()
        return if(frame!=null)frame.root else rootInActiveWindow
    }
    private fun activeWindows():List<android.view.accessibility.AccessibilityWindowInfo> = eventFrame.get()?.windows ?: windows
    private fun processAccessibilityEvent(event: AccessibilityEvent) {
        val session = healthSession ?: return
        val frame=EventFrame(this, session)
        val started=android.os.SystemClock.elapsedRealtime()
        eventFrame.set(frame)
        try {processEventFrame(event)} finally {
            eventFrame.remove()
            if(event.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName?.toString() in kapi.core.auto.WalletOcrPolicy.packages)
                Log.d(TAG,"钱包窗口读取 elapsedMs=${android.os.SystemClock.elapsedRealtime()-started} rootReads=${frame.rootReads} windowReads=${frame.windowReads}")
        }
    }
    private fun processEventFrame(event: AccessibilityEvent) {
        val type = event.eventType
        val navigation=type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type==AccessibilityEvent.TYPE_WINDOWS_CHANGED
        // Window-only transitions (native cashier receipts) can have no package name.
        // Use the active root, never a background app, for those navigation events.
        val pkg = event.packageName?.toString()
            ?: (if(navigation) activeRoot()?.packageName?.toString() else null)
            ?: return
        // 入口无条件留痕。理由见 [lastTraced]：没有这一行，
        // 「微信屏蔽读屏」和「我们自己提前 return」在日志里完全同形。
        // slot="entry" 让它和下面 readScreen 里的失败理由各占一份节流额度——
        // 共用额度会把"为什么提前返回"吞掉，这一行的意义就没了。
        traceThrottled(pkg, "type=$type", slot = "entry")

        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_SCROLLED &&
            type != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            traceThrottled(pkg, "type=$type 不是关心的三种，忽略")
            return
        }
        // 白名单、开关、去抖、读屏、落库都在 readScreen 里。
        // 这里只负责"要不要为这一屏再补一次延迟重读"。
        val now = System.currentTimeMillis()
        val store=container.autoBookStore
        if(!store.accessibilityEnabled || !screenAvailable()) return
        var refreshedWalletVisit = false
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg in kapi.core.auto.WalletOcrPolicy.packages) {
            val activity = event.className?.toString().orEmpty()
            if (activity.startsWith("$pkg.") ||
                (pkg == kapi.core.auto.AlipayPaymentResult.PACKAGE && activity.startsWith("com.alipay."))) {
                val active=activeRoot()
                walletActivities.observe(pkg,event.windowId,activity)
                if(active?.packageName?.toString()==pkg && active.windowId==event.windowId) {
                    nativePaymentVisits.observeCashierWindow(pkg,activity,event.windowId)
                    walletGeneration++
                    walletJob?.cancel()
                    pageSettler.newVisit(pkg)
                    refreshedWalletVisit = true
                } else {
                    traceThrottled(pkg,"忽略被覆盖窗口的页面状态 activity=$activity eventWindow=${event.windowId} activeWindow=${active?.windowId}",slot="wallet-covered-window")
                }
            }
        }
        // WeChat reuses web/merchant containers for tabs and successive receipts.
        // These transitions may report only a generic window event or an explicit
        // click, without another Activity-class event. Empty node text cannot supply
        // a new page key, so rearm this bounded OCR visit on navigation/user action.
        val activeWalletWindow = activeRoot()?.takeIf { it.packageName?.toString()==pkg }?.windowId
        val opaqueWindowChanged = type==AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            activeWalletWindow!=null && activeWalletWindow!=walletJobPage?.windowId
        val explicitWalletNavigation=type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || opaqueWindowChanged || type==AccessibilityEvent.TYPE_VIEW_CLICKED
        val navigationPage=if(!refreshedWalletVisit && pkg==kapi.core.auto.WechatPaymentResult.PACKAGE && explicitWalletNavigation)walletWindow() else null
        if (!refreshedWalletVisit && explicitWalletNavigation && navigationPage?.let {
            (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                walletActivities.canRearmFromState(event.windowId, it.windowId)) &&
                kapi.core.auto.WalletOcrPolicy.rearmOnNavigation(it.pkg,it.activity,it.opaqueNativeRoot)
        }==true) {
            walletGeneration++
            walletJob?.cancel()
            pageSettler.newVisit(pkg)
            Log.d(TAG,"钱包网页访问更新 generation=$walletGeneration type=$type")
        }
        // A launcher content event can be the only evidence that the user left WeChat.
        // Observe the real application window before dropping unwatched repaint events.
        observeReceiptForeground(applicationForeground())
        // Other apps' scrolling/repainting cannot contain a watched payment. Keep navigation
        // events so a checkout returning through WeChat and leaving an OCR app is still observed.
        if(!navigation && pkg !in store.watchedPackages) return
        // 点击事件可能晚于窗口切换到达；用事件来源确认点击，不依赖瞬时活动窗口。
        if(pkg==CommerceOrder.PDD && type==AccessibilityEvent.TYPE_VIEW_CLICKED) {
            // contentDescription 属于事件快照；页面跳转后 source 节点可能已经失效。
            val source=event.source
            val row=source?.parent?.takeIf { it.isClickable && it.contentDescription?.toString()?.trim()?.startsWith("支付方式")==true }
            val paymentClick=(event.contentDescription?.toString().orEmpty()+event.text.joinToString()+
                source?.text?.toString().orEmpty()+source?.contentDescription?.toString().orEmpty()+
                row?.contentDescription?.toString().orEmpty()).contains("多多支付")
            Log.d(TAG,"拼多多点击：付款详情=$paymentClick" + if(paymentClick)"，关联上下文=${commerceSession.armPddPayment(now)}" else "")
        }
        val rawForeground=activeRoot()?.packageName?.toString()
        val foreground=if(rawForeground?.startsWith("com.android.systemui")==true)
            activeWindows().filter { it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }?.root?.packageName?.toString() ?: rawForeground else rawForeground
        if(foreground in CommerceOrder.PACKAGES) {
            val active=foreground!!
            checkoutFlow.observe(active,"",now)
            if(container.autoBookStore.accessibilityEnabled && active in container.autoBookStore.watchedPackages) scheduleCommerce(active)
            return
        }
        if(foreground != null && foreground != packageName && !foreground.startsWith("com.android.systemui")) {
            commerceJob?.cancel();commerceApp=null;commerceSession.reset()
            updateEventTimeout(100L)
        }
        val capturePkg=if(navigation && foreground in store.watchedPackages) foreground!! else pkg
        if(capturePkg !in store.watchedPackages) return
        val departingLauncher=type==AccessibilityEvent.TYPE_VIEW_CLICKED &&
            navigationPage?.activity==kapi.core.auto.WalletOcrPolicy.OPAQUE_NATIVE_RECOVERY
        if (readCurrentWalletScreen(capturePkg, now, departingLauncher=departingLauncher)) return

        // List repaint timers cannot own a subsequent receipt's recovery. Navigation
        // invalidates the old visit above; bounded reads use fresh foreground nodes.
        pageSettler.schedule(capturePkg,capturePkg in kapi.core.auto.WalletOcrPolicy.packages)
    }

    /**
     * 读一次当前屏并决定要不要交给管线。
     *
     * @return 已经派发了一次捕获（无论成不成功）时为 true。
     */
    private fun readScreen(pkg: String, now: Long, commerceText:String?=null, forceReview:Boolean=false, nativeNodes:List<PaymentShape.Node>?=null,currencyConversionJson:String?=null,nativePage:WalletWindow?=null, verifiedIncoming:Boolean=false): Boolean {
        val session = healthSession ?: return false
        if (!activeReader()) return false
        // 用真实前台窗口，不能把后台 App 的内容事件误当成一次跳转。
        val foreground = runCatching { activeRoot()?.packageName?.toString() }.getOrNull()
        if (foreground != null) checkoutFlow.observe(foreground,"",now)
        val store = runCatching { container.autoBookStore }.getOrElse {
            traceThrottled(pkg, "拿不到 autoBookStore：${it.javaClass.simpleName}")
            return false
        }
        if (pkg !in store.watchedPackages) {
            traceThrottled(pkg, "不在监听名单里（当前 ${store.watchedPackages.size} 个 App）")
            return false
        }
        if (!store.accessibilityEnabled) {
            traceThrottled(pkg, "读屏通路在设置里被关了")
            return false
        }


        // Tree access stays on the serialized reader dispatcher; storage remains asynchronous.
        if(pkg in CommerceOrder.PACKAGES && commerceText==null) return true
        var nodes = commerceText?.lines()?.map { PaymentShape.Node(it) } ?: nativeNodes ?: collectTexts(pkg)
        if (nodes == null) {
            // 这一条是**最贵**的失败：对方主动屏蔽读屏。
            // 注意 collectTexts 返回 null 有两种原因，这里只兜"真读不到"那一种——
            // 窗口还没切完那种情况它自己已经打过日志了，不然这里会对着
            // 「刚切到微信、屏幕上还画着工行」这种正常情况报一句"微信屏蔽读屏"，
            // 把排查引到完全错误的方向上。
            warnThrottled(pkg, "读不到 $pkg 的屏幕，无障碍这条路对它无效")
            return false
        }
        val sourceText = nodes.joinToString("\n") { it.text }
        val refund=kapi.core.auto.AlipayRefundReceipt.canonical(pkg,sourceText)
            ?: kapi.core.auto.MeituanOrder.completedRefund(pkg,sourceText)
        if(refund!=null)nodes=refund.lines().map {PaymentShape.Node(it)}
        val bank=if (pkg in kapi.core.auto.BankReceipt.packages) {
            if (foreground!=pkg || lastReadHasEditableAmount || commerceText!=null || currencyConversionJson!=null) return false
            kapi.core.auto.BankReceipt.read(pkg,sourceText) ?: run {
                // A list behind the next navigation must retire the previous card.
                if (lastDispatchedPageId?.startsWith("$pkg/bank/")==true &&
                    nodes.any {it.text in setOf("账单列表","筛选","交易列表","收支明细","查询条件","明细列表","我的账户","账户总览",
                        "账户详情","最近交易明细","查看更多交易明细","明细查询","查询明细","收支列表")})
                    leaveWalletReceipt()
                return false
            }
        } else null
        val originalText=bank?.text ?: refund ?: sourceText
        if(kapi.core.auto.ReceiptSettlement.problem(originalText)!=null)return false
        if(pkg in kapi.core.auto.WalletPaymentCompletion.packages &&
            kapi.core.auto.WalletReceiptRecognition.status(pkg,kapi.core.auto.ScreenFields.collapse(originalText.lines())).blocked) {
            // A cashier screen may arm a future visit, but must never dispatch a receipt.
            if(pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE)nativePaymentVisits.observeAlipayCashier(originalText)
            else nativePaymentVisits.observeCashier(originalText,lastReadHasEditableAmount)
            return false
        }
        val currencyReceipt=if(bank==null && currencyConversionJson==null)kapi.core.auto.ForeignReceipt.review(originalText,now) else null
        if(currencyReceipt!=null && pkg in kapi.core.auto.WalletOcrPolicy.packages &&
            listOf("ImageGallery","ImagePreview","Chatting","SelectConversation","Photo","Album").any {walletActivities.activity(pkg,lastReadWindowId).contains(it)})return false
        if(bank==null)kapi.ledger.diagnostics.DiagnosticLog.page(TAG, pkg, originalText)
        var nativeVisit: String? = null
        if(currencyReceipt!=null && lastReadWindowId>=0 &&
            listOf("交易详情","账单详情","支付详情","订单详情","退款详情").none(originalText::contains)) {
            val nominal=kapi.core.llm.Money.parse(currencyReceipt.amount)?.minor ?: 100L
            nativeVisit=nativePaymentVisits.receipt(lastReadWindowId,pkg,currencyReceipt.canonical(nominal))
        }
        val completion=if(currencyReceipt==null)kapi.core.auto.WalletPaymentCompletion.read(pkg,originalText) else null
        if(completion!=null) {
            if(lastReadWindowId>=0) {
                nativeVisit=nativePaymentVisits.receipt(lastReadWindowId,pkg,completion.canonicalText)
                traceThrottled(pkg,"原生支付完成窗口=$lastReadWindowId，会话=${nativeVisit.take(8)}",slot="native-visit")
            }
            nodes=completion.canonicalText.lines().map {PaymentShape.Node(it)}
        } else if(pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE) nativePaymentVisits.observeAlipayCashier(originalText)
        else if(pkg==kapi.core.auto.WechatPaymentResult.PACKAGE) {
            nativePaymentVisits.observeCashier(originalText,lastReadHasEditableAmount)
            kapi.core.auto.PeerPaymentReceipt.read(originalText)?.text?.let { receipt->
                nodes=receipt.lines().map {PaymentShape.Node(it)}
            }
        }
        val flowId = checkoutFlow.observe(pkg, originalText, now)
        val last = lastHandled[pkg] ?: 0L
        if (now - last < COOLDOWN_MS) return false
        if (nodes.none { it.text.isNotBlank() }) {
            warnThrottled(pkg, "$pkg 的屏幕上没有可读文字")
            return false
        }

        if (pkg == kapi.core.auto.MeituanOrder.PACKAGE) {
            val original = nodes.joinToString("\n") { it.text }
            val detail = kapi.core.auto.MeituanOrder.read(original)
            if (detail == null) {
                if (kapi.core.auto.PaymentPageIdentity.isKnownNonDetail(original)) {
                    lastDispatchedPageId = null
                    store.clearRejected()
                    store.clearDupSession()
                }
                traceThrottled(pkg, "美团页面缺少已支付单笔订单字段")
                return false
            }
            nodes = detail.canonicalText().lines().map { PaymentShape.Node(it) }
        }

        val text = if(bank!=null || currencyReceipt!=null)originalText else when (val w = PaymentShape.inspect(nodes)) {
            is PaymentShape.Verdict.ManyTransactions -> {
                val partialWallet = kapi.core.auto.PaymentPageIdentity.keepsReceiptSession(originalText,pkg)
                if (!partialWallet) lastDispatchedPageId = null
                // 列表先被形状闸拦下，不会走后面的整屏闸；仍需结束「不记了」会话。
                // 半加载的详情树不算离开，只有明确的列表/主页才解除抑制。
                if (kapi.core.auto.PaymentPageIdentity.isKnownNonDetail(nodes.joinToString("\n") { it.text })) {
                    leaveWalletReceipt()
                }
                val reason=listOf("独立条目","没有金额","没有任何金额","账户状态或促销位","加载中","消息预览","列表")
                    .firstOrNull(w.why::contains) ?: "结构不符"
                Log.w(TAG, "$pkg 不是一笔支付：$reason，节点数=${nodes.size}")
                if (!partialWallet) store.clearDupSession()
                return false
            }
            is PaymentShape.Verdict.OneTransaction -> {
                Log.d(TAG, "$pkg 单笔候选，节点数=${nodes.size}")
                w.text
            }
        }

        // 整屏必须先认出账单详情。离开账单页时重置单次触发会话，返回才可再读。
        val rules=kapi.core.auto.WalletPageRules.evaluate(pkg,text)
        rules.evidence?.let {CaptureDiagnostics.evidence(it,if(commerceText==null)"NATIVE" else "OCR")}
        val fieldReview=rules.evidence?.requiresReview==true
        val screenGate = rules.verdict
        if (currencyReceipt==null && screenGate is kapi.core.auto.PaymentGate.Verdict.NotPayment &&
            !(pkg == CheckoutFlow.WECHAT && flowId != null && kapi.core.auto.PaymentLink.isCheckoutResult(text))) {
            if (kapi.core.auto.PaymentPageIdentity.isKnownNonDetail(text)) {
                leaveWalletReceipt()
            }
            if (!kapi.core.auto.PaymentPageIdentity.keepsReceiptSession(text,pkg)) store.clearDupSession()
            traceThrottled(pkg, screenGate.why)
            val reason = when (rules.evidence?.reason) {
                ReceiptEvidence.Reason.AMOUNT_UNVERIFIED, ReceiptEvidence.Reason.AMOUNT_CONFLICT -> Reason.MISSING_FIELDS
                else -> Reason.WRONG_PAGE
            }
            CaptureDiagnostics.mark("wallet-gate",Stage.RULE_REJECTED,reason)
            return false
        }

        // 只有真的派发了才占掉去抖名额。判成"不是一笔"的那一屏，
        // 不该拦住紧接着打开的下一屏——那正是列表页 → 详情页的必经之路。
        val missingWalletMerchant = pkg in kapi.core.auto.WalletOcrPolicy.packages &&
            (currencyReceipt?.preview() ?: rules.evidence?.parsed?.best)?.merchant.isNullOrBlank()
        val reviewedTransfer = verifiedIncoming && forceReview && commerceText==null &&
            pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE && nativePage?.nodeText==sourceText &&
            rules.evidence?.requiresReview==true
        if (currencyReceipt==null && commerceText == null && missingWalletMerchant && !reviewedTransfer &&
            !(forceReview && kapi.core.auto.WalletOcrPolicy.reviewableDetail(pkg,text))) {
            traceThrottled(pkg, "支付页商户信息不完整，等待受限端侧截图兜底")
            return false
        }
        lastHandled[pkg] = now

        // 友商式触发（2026-10-05）：**一个页面只读一次**。页面身份 = 包名+页键，
        // 与上次派发相同就是还停在同一页——后续事件一律不再派发，不管上次
        // 的结果是弹窗、被关掉还是被门拒。换到别的页面（页键变化）才读下一页；
        // 离开后再回到本页，页键先变走再变回，就是全新的一次。
        // 这是钱迹/小星的模型：它们"打开特定界面时读一次"，关了不重弹、
        // 重进才再弹——用户 2026-10-05 点名要这个语义。
        val capturedNativeEvidence=if(commerceText!=null && pkg in kapi.core.auto.WalletOcrPolicy.packages)walletJobPage?.nodeText else null
        val receiptSessionId = if(pkg in kapi.core.auto.WalletOcrPolicy.packages) {
            if(nativeVisit!=null)store.receiptSession.opaque(pkg,nativeVisit)
            else store.receiptSession.detail(pkg,walletJobPage?.windowId?.takeIf { commerceText!=null } ?: lastReadWindowId,text,now,commerceText!=null)
        } else null
        val sessionKey = bank?.fingerprint() ?: receiptSessionId?.let { "receipt/$it" } ?: kapi.core.auto.PaymentPageIdentity.key(text, now)
        // 同一订单进入付款详情时新增了真实交易编号，应补充一次账户/支付时间。
        // 用户关闭抑制仍以 sessionKey（原订单）判断；页面事件不会反复弹卡。
        val pddPayment=if(pkg==CommerceOrder.PDD) kapi.core.auto.PaymentId.ofKind(text,kapi.core.auto.PaymentId.Kind.PDD_TXN)?.value else null
        val pageId = "$pkg/" + sessionKey +
            (if (pkg == CheckoutFlow.WECHAT && flowId != null) "/checkout/$flowId" else "") +
            (pddPayment?.let { "/payment/$it" } ?: "") +
            (nativeVisit?.let { "/native/$it" } ?: "")
        // The same native receipt may gain readable nodes after screenshot OCR. Its
        // opaque visit identity survives small OCR/name differences; a genuinely new
        // cashier visit still has a different identity and is allowed through.
        if (pageId == lastDispatchedPageId || kapi.core.auto.WalletOcrPolicy.sameNativePage(lastDispatchedPageId, pkg, nativeVisit)) {
            Log.d(TAG, "同一页面已读过一次（单次触发），不重复派发")
            return false
        }
        if(receiptSessionId!=null && !store.receiptSession.claim(receiptSessionId)) {
            Log.d(TAG,"账单处理会话已消费，重绘及另一识别通路不再触发提醒")
            return false
        }
        // Cancel delayed presentation, not a transaction already writing the previous draft.
        cancelPendingCards()
        ReceiptLiveDismissals.beginPage(this,pageId)
        val visit = ReceiptLiveDismissals.visit(this)
        lastDispatchedPageId = pageId
        lastNativePage = nativePage?.takeIf { receiptSessionId!=null && !it.preferScreenshot && it.nodeText.isNotBlank() }

        // 「不记了」页面会话（2026-10-05）：用户刚在这页点过关闭/不记，
        // 同账单同页的后续事件一律不派发——窗口关闭动作自己都会触发新事件，
        // 不拦的话立刻重建草稿再弹一次（"关了马上又弹"）。期间出现**不同
        // 指纹**的派发 = 用户导航去了别的页面 → 会话解除，之后重新回到
        // 这张详情页就是全新的一次，照常弹窗。
        val fpNow = sessionKey
        val store2 = store
        if (store2 != null) {
            if (store2.isRejectedSession(fpNow, now, REJECT_SESSION_MS)) {
                Log.d(TAG, "不记了会话生效：$pkg 此页刚被用户关闭，不派发")
                return false
            }
            if (store2.rejectedFp != null && store2.rejectedFp != fpNow) {
                store2.clearRejected()
            }
        }

        if (session != healthSession || !activeReader()) return false
        val trace=receiptSessionId ?: CaptureDiagnostics.begin()
        CaptureDiagnostics.mark(trace,Stage.RULE_ACCEPTED)
        val dispatchWindow=walletJobPage?.windowId?.takeIf {commerceText!=null} ?: lastReadWindowId
        val dispatchGeneration=walletGeneration
        Log.d(TAG, "派发捕获，文本长度=${text.length}")
        val job=scope.launch {
            runCatching {
                if (session != healthSession || !screenAvailable()) return@launch
                val outcome = captureWithRecovery(
                    AutoCapturePipeline.CaptureInput(
                        channel = AutoBook.CaptureChannel.A11Y,
                        originPackage = pkg,
                        rawText = text,
                        occurredAt = now,
                        checkoutFlowId = flowId,
                        nativePaymentVisitId = nativeVisit,
                        receiptNativeEvidence = capturedNativeEvidence,
                        traceId=trace,
                        currencyConversionJson=currencyConversionJson,
                    ),receiptSessionId,dispatchWindow,dispatchGeneration,visit
                ) ?: return@launch
                // Bank details may be replaced in-place in a single WebView.
                if (bank!=null && !withContext(readerDispatcher) {
                    activeRoot()?.windowId==dispatchWindow && applicationForeground()==pkg &&
                        collectTexts(pkg)?.joinToString("\n") { it.text }?.let {
                            kapi.core.auto.BankReceipt.read(pkg,it)?.fingerprint()==sessionKey
                        }==true
                }) return@launch
                // A recognition result that outlives its owning visit must never open UI.
                if (session != healthSession || !activeReader() ||
                    ReceiptLiveDismissals.visit(applicationContext) != visit ||
                    (receiptSessionId!=null && !store.receiptSession.isCurrent(receiptSessionId))) {
                    kapi.ledger.diagnostics.DiagnosticLog.d(TAG,"wallet-review reason=VISIT_CHANGED")
                    return@launch
                }
                if(receiptSessionId!=null) {
                    val draft=when(outcome) {
                        is AutoCapturePipeline.Outcome.Drafted->outcome.draftId
                        is AutoCapturePipeline.Outcome.Merged->outcome.draftId
                        is AutoCapturePipeline.Outcome.Linked->outcome.draftId
                        else->null
                    }
                    if(draft!=null && !store.receiptSession.pending(receiptSessionId,draft)) {
                        kapi.ledger.diagnostics.DiagnosticLog.d(TAG,"wallet-review reason=STALE_DRAFT")
                        return@launch
                    }
                    val saved=when(outcome) {
                        is AutoCapturePipeline.Outcome.Posted->outcome.txnId
                        is AutoCapturePipeline.Outcome.Ignored->outcome.duplicateOf.takeIf {outcome.duplicate}
                        is AutoCapturePipeline.Outcome.Linked->outcome.txnId
                        else->null
                    }
                    if(saved!=null)store.receiptSession.existing(receiptSessionId,saved)
                    else if(draft==null)store.receiptSession.snapshot()?.let {store.receiptSession.skipped(receiptSessionId,it.attempt)}
                }
                // **这次停留刚产出过账**：按账单身份开新会话（覆盖旧的）。
                // 详情页每隔几秒就重发事件，下一拍必然命中"重复"——没有这个
                // 锚，横幅刚说完"记好了"就跟着弹「已记录」卡。锚的是 id 不
                // 是页面文本：加载中途文本会从半页变全页，文本锚会失效。
                when (outcome) {
                    is AutoCapturePipeline.Outcome.Posted ->
                        store?.anchorDupSession(listOf(outcome.txnId), now)
                    is AutoCapturePipeline.Outcome.Drafted ->
                        store?.anchorDupSession(listOf(outcome.draftId), now)
                    is AutoCapturePipeline.Outcome.Merged ->
                        store?.anchorDupSession(listOf(outcome.draftId), now)
                    is AutoCapturePipeline.Outcome.Linked ->
                        store?.anchorDupSession(listOf(outcome.draftId ?: outcome.txnId), now)
                    is AutoCapturePipeline.Outcome.Transfer ->
                        store?.anchorDupSession(listOf(outcome.txnId), now)
                    else -> Unit
                }
                // 新草稿走原有弹窗偏好。已有记录仅在独立详情页提供手动再记入口。
                if (
                    container.autoBookStore.autoBookEligibleDrafts ||
                        container.autoBookStore.overlayConfirmEnabled &&
                        (android.provider.Settings.canDrawOverlays(this@KapiAccessibilityService) ||
                            container.autoBookStore.popupStyle==AutoBookStore.POPUP_CAPSULE)
                ) {
                    val draftId = when (outcome) {
                        is AutoCapturePipeline.Outcome.Drafted -> outcome.draftId
                        is AutoCapturePipeline.Outcome.Merged -> outcome.draftId
                        is AutoCapturePipeline.Outcome.Linked -> outcome.draftId
                        else -> null
                    }
                    if (outcome is AutoCapturePipeline.Outcome.Linked && flowId != null) {
                        pendingCheckoutCards.remove(flowId)?.cancel()
                    }
                    if (draftId != null) {
                        if (pkg == kapi.core.auto.MeituanOrder.PACKAGE && flowId != null) {
                            pendingCheckoutCards.remove(flowId)?.cancel()
                        }
                        if (pkg == CheckoutFlow.WECHAT && flowId != null && outcome !is AutoCapturePipeline.Outcome.Linked) {
                            // 支付结果瞬态先存稿，留 8 秒给美团回跳补商品；超时只呈现微信原稿。
                            pendingCheckoutCards.remove(flowId)?.cancel()
                            pendingCheckoutCards[flowId] = scope.launch {
                                delay(8_000)
                                if (session != healthSession || !activeReader()) return@launch
                                pendingCheckoutCards.remove(flowId)
                                presentDraft(draftId, forceReview || missingWalletMerchant || fieldReview, visit)
                            }
                        } else presentDraft(draftId, forceReview || missingWalletMerchant || fieldReview, visit)

                    }
                    if (outcome is AutoCapturePipeline.Outcome.Ignored && outcome.duplicate &&
                        nativeVisit == null && completion == null && receiptSessionId != null &&
                        store.overlayConfirmEnabled &&
                        (store.popupStyle == AutoBookStore.POPUP_CAPSULE ||
                            android.provider.Settings.canDrawOverlays(this@KapiAccessibilityService)) &&
                        screenAvailable() && applicationForeground() == pkg) {
                        val existingId = outcome.duplicateOf ?: return@launch
                        if (store.claimRecordedDetail(existingId, rules.evidence, now)) {
                            BillOverlayService.showRecorded(applicationContext, text, now, pkg, visit, existingId)
                            Log.d(TAG, "已入账详情请求显示已记录提醒")
                        }
                    }
                }
            }.onFailure {
                if(receiptSessionId!=null)store.receiptSession.cancel(receiptSessionId)
                CaptureDiagnostics.mark(trace,Stage.FAILED,if(it is kotlinx.coroutines.CancellationException)Reason.PAGE_LEFT else Reason.PIPELINE_EXCEPTION)
                Log.w(TAG, "读屏捕获失败：${it.javaClass.name}")
            }
        }
        captureJobs[trace]=job
        job.invokeOnCompletion {captureJobs.remove(trace,job)}
        return true
    }

    /** Retry only the owned, still-foreground receipt. Never screenshot a new page to recover an old one. */
    private suspend fun captureWithRecovery(input:AutoCapturePipeline.CaptureInput,id:String?,window:Int,generation:Long,visit:String):AutoCapturePipeline.Outcome? {
        val session=container.autoBookStore.receiptSession
        return kapi.core.auto.ReceiptCaptureRunner(session).run(id,
            capture={
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!activeReader() || visit != ReceiptLiveDismissals.visit(applicationContext))
                    throw kotlinx.coroutines.CancellationException("receipt page left")
                container.autoCapture.capture(input)
            },
            retryable={it is AutoCapturePipeline.Outcome.Ignored && it.retryable},
            report={stage,reason->CaptureDiagnostics.mark(input.traceId,stage,reason)},
            eligible={withContext(readerDispatcher) {
                val store=container.autoBookStore
                if(visit!=ReceiptLiveDismissals.visit(applicationContext) || !screenAvailable() || !store.accessibilityEnabled || input.originPackage !in store.watchedPackages ||
                    applicationForeground()!=input.originPackage || walletGeneration!=generation)false
                else {
                    val root=readRoot(requireNotNull(input.originPackage))
                    if(root?.windowId!=window)false else {
                        val nodes=collectTexts(input.originPackage)?.joinToString("\n"){it.text}.orEmpty()
                        if(nodes.isBlank())true
                        else session.detail(input.originPackage,window,nodes,input.occurredAt,false)==id
                    }
                }
            }})
    }

    private fun cancelPendingCards() {
        pendingCheckoutCards.forEach { (key, job) ->
            if (pendingCheckoutCards.remove(key, job)) job.cancel()
        }
    }

    private suspend fun presentDraft(draftId: String, forceReview: Boolean, visit: String) {
        val review = withContext(Dispatchers.IO) {
            container.db.autoDraftDao().byId(draftId)?.let(::DraftReview)?.also { it.queueCard }
        } ?: return
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!activeReader() || visit != ReceiptLiveDismissals.visit(applicationContext)) return
        val draft = review.draft
        if (review.requiresQueue || CaptureEntryPolicy.bankRefund(draft)) {
            if(container.autoBookStore.overlayConfirmEnabled && review.queueCard) {
                kapi.ledger.diagnostics.DiagnosticLog.d(TAG,"wallet-review reason=QUEUE_ONLY")
                BillOverlayService.show(applicationContext,draftId,visit)
            } else kapi.ledger.diagnostics.DiagnosticLog.d(TAG,"wallet-review reason=QUEUE_DEFERRED")
            return
        }
        // A platform-only receipt can offer a manual card but must never reach autoPost.
        if (forceReview || CaptureEntryPolicy.needsIndividualReview(draft) || draft.restoreTxnId != null ||
            kapi.core.auto.PaymentLink.needsReview(draft.rawText) || (draft.originPackage==CommerceOrder.PDD && draft.accountId==null)) {
            if (container.autoBookStore.overlayConfirmEnabled) BillOverlayService.show(applicationContext, draftId, visit)
        } else if (container.autoBookStore.autoBookEligibleDrafts) {
            BillOverlayService.autoPost(applicationContext, draftId, visit)
        } else if (container.autoBookStore.overlayConfirmEnabled) BillOverlayService.show(applicationContext, draftId, visit)
    }

    /**
     * 把当前屏幕上的文字收集起来，交给 [PaymentShape] 判"一笔还是一屏"。
     *
     * **刻意只收集文字，不取坐标。** 上一版按金额节点的邻域裁剪出一小块，
     * 坐标全是从 `uiautomator dump` 抄的——而 dump 的节点划分和原始无障碍树
     * 并不一样（它把「转账成功」和「1.00」拆成两个节点，原始树里是合在一起的），
     * 于是那条路径在真机上**一次都没触发过**。按看不见的形状去裁剪，
     * 裁出来的东西也就没法验证。
     *
     * 真正需要拦的是"一屏记录"，而那件事数条目就够，不需要知道位置。
     *
     * 预算不是微优化：
     *  - [MAX_NODES]：微信会话列表那种页面节点能到几千个，遍历本身就会让
     *    主线程掉帧，而无障碍回调跑在主线程上，掉帧就是用户看到界面卡住。
     *  - [MAX_NODES_TOTAL]：一次性最多收集多少个有文字的节点。
     *
     * 遍历用**显式栈**而不是递归：某些 App 的节点树很深，递归会真的爆栈。
     *
     * @param eventPkg 触发这次回调的包名。用来核对读到的到底是哪一屏，见下面的说明。
     */
    private fun collectTexts(eventPkg: String, onReviewedIncome: (() -> Unit)? = null): List<PaymentShape.Node>? {
        if (!activeReader()) return null
        screenReads++
        val root: AccessibilityNodeInfo = try {
            readRoot(eventPkg) ?: return null
        } catch (t: Throwable) {
            // 个别 App 会在这里抛（它们主动屏蔽读屏）。静默返回，不让服务挂掉。
            Log.d(TAG, "拿不到当前窗口：${t.javaClass.simpleName}")
            return null
        }

        // ## 窗口切换的那一瞬间，读到的可能是上一个 App 的屏幕
        //
        // 2026-09-30 22:55 实测抓到的现场：
        // ```
        // 22:55:52.933  事件 com.icbc      形状像一笔：88 个节点（已支付¥13.00）
        // 22:55:52.987  事件 com.tencent.mm 形状像一笔：88 个节点（已支付¥13.00）
        // ```
        // 同一屏内容，**被记成了两个来源**。原因是 App 刚被拉起、窗口还没画完时，
        // `event.packageName` 已经是新 App，而 `activeRoot()` 返回的还是
        // 屏幕上**实际画着的那一屏**——也就是上一个 App。
        //
        // 危险在于它**不报错**：工行那笔消费被当成微信的账走完了全流程。今天只是
        // 被指纹去重挡了（同通道 + 同样文本 → 同一个指纹），换个金额、换一屏、
        // 或者事件晚半秒到达，就是一条**凭空多出来的假账**，而用户看不出它从哪来。
        //
        // 所以必须核对，核对不上就整个丢掉。宁可漏一次（用户自己会补），
        // 不能记错一次（假账污染统计且用户不会发现）。
        val rootPkg = runCatching { root.packageName?.toString() }.getOrNull()
        if (rootPkg != null && rootPkg != eventPkg) {
            warnThrottled(
                eventPkg,
                "事件说 $eventPkg，但屏幕上画的是 $rootPkg——窗口还没切完，这一屏丢掉",
            )
            return null
        }

        val bank=eventPkg in kapi.core.auto.BankReceipt.packages
        if (bank && (rootPkg!=eventPkg || root.window?.type!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)) return null
        val out = ArrayList<PaymentShape.Node>(32)
        val visual = mutableListOf<kapi.core.llm.ScreenshotBillParser.Line>()
        lastReadWindowId=root.windowId
        lastReadHasEditableAmount=false
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        if(bank) {
            val pane=BankDetailLayer.select(root,eventPkg) ?: return null
            if(pane!==root) Log.d(TAG,"stage=BANK_DETAIL_LAYER")
            stack.addLast(pane)
        } else stack.addLast(root)
        var visited = 0
        var emptyStatementNote = false
        while (stack.isNotEmpty()) {
            val meituan = eventPkg == kapi.core.auto.MeituanOrder.PACKAGE || eventPkg == CommerceOrder.PDD
            if (visited++ > (if (meituan) 900 else MAX_NODES) || out.size > (if (meituan) 350 else MAX_NODES_TOTAL)) {
                if(bank)return null // Truncation may have dropped the second transaction or a pending state.
                break
            }
            val node = stack.removeLast() ?: continue
            // A password field cannot become capture text, diagnostics or OCR input.
            if(node.isPassword && (node.isVisibleToUser || node.isFocused))return null
            if (bank) {
                // Keep bank field labels and values in document order, excluding off-screen rows.
                for (i in node.childCount-1 downTo 0) node.getChild(i)?.let { stack.addLast(it) }
                if(!node.isVisibleToUser)continue
                if(node.packageName?.toString()?.let { it!=eventPkg }==true)return null
                // The personal statement embeds an empty note control in the
                // receipt itself. Never read a typed note, editor or login form.
                if(node.isEditable) {
                    if(eventPkg!="cmb.pb" || emptyStatementNote || node.isFocused || node.isAccessibilityFocused ||
                        node.childCount!=0 || !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank() ||
                        out.lastOrNull()?.text!="备注" || out.none { it.text=="银行交易类型" })return null
                    emptyStatementNote=true
                    continue
                }
            }
            if(node.isVisibleToUser && node.isEditable)lastReadHasEditableAmount=true
            val label = node.text?.toString()?.trim()
            if (!label.isNullOrEmpty()) out.add(PaymentShape.Node(label))
            val content = node.contentDescription?.toString()?.trim()
            if (!content.isNullOrEmpty() && content != label) out.add(PaymentShape.Node(content))
            // CMB's monthly list may exceed the traversal cap. A confirmed
            // list retires its card but is never passed to the receipt parser.
            if(eventPkg=="cmb.pb" && label=="支出" && out.size<40 &&
                out.any { it.text=="收支" } && out.any { it.text=="结余" } && out.any { it.text=="收入" })
                return listOf(PaymentShape.Node("收支列表"))
            // The credit-card list contains editable range filters after its
            // summary. Retire the previous card before entering those fields.
            if(eventPkg=="com.bankcomm.Bankcomm" && label=="筛选" &&
                out.any { it.text=="本期账单" } && out.any { it.text=="账单总额" })
                return listOf(PaymentShape.Node("账单列表"))
            if(eventPkg in kapi.core.auto.WalletOcrPolicy.packages && node.isVisibleToUser) {
                val bounds=Rect();node.getBoundsInScreen(bounds)
                val value=label?.takeIf(String::isNotBlank) ?: content
                if(!value.isNullOrBlank() && !bounds.isEmpty) visual.add(kapi.core.llm.ScreenshotBillParser.Line(value,bounds.left,bounds.top,bounds.right,bounds.bottom))
            }
            if(!bank)for (i in 0 until node.childCount) node.getChild(i)?.let { stack.addLast(it) }
        }
        if(visual.isNotEmpty() && kapi.core.auto.PaymentPageIdentity.isDetail(out.joinToString("\n") { it.text })) {
            val text=out.joinToString("\n") { it.text }
            val geometry=kapi.core.llm.ScreenshotBillParser.rows(visual)
            if (eventPkg == kapi.core.auto.AlipayPaymentResult.PACKAGE) {
                val snapshotTime=System.currentTimeMillis()
                if(onReviewedIncome!=null && !lastReadHasEditableAmount &&
                    kapi.core.auto.AlipayNativeRows.verifiedIncomingTransfer(text,geometry,snapshotTime)) {
                    onReviewedIncome()
                    return out
                }
                kapi.core.auto.AlipayNativeRows.verified(text,geometry,snapshotTime)?.let { rows ->
                    return rows.lines().map { PaymentShape.Node(it) }
                }
            }
            // Preserve the original tree order for fields. Only a geometrically verified
            // heading is shared with OCR, and only on a complete, paid wallet detail.
            kapi.core.llm.ScreenshotBillParser.confirmedDisplayHeading(text,geometry,eventPkg,System.currentTimeMillis())?.let {
                out.add(0,PaymentShape.Node("商户全称：$it"))
            }
        }
        return out
    }

        /**
         * 同一个 App 的去抖间隔。
         *
         * 比 [AutoBook.MIN_WINDOW_MS] 短得多：去抖是为了省掉重复的**遍历和正则**，
         * 而重复的**丢弃**交给指纹窗口。这里 1.5 秒足以让一次支付页的连续重绘
         * 归成一次，又不会漏掉用户回到账单页再翻一屏的动作。
         */
    companion object {
        private const val TAG = "KapiA11y"
        private const val COOLDOWN_MS = 1_500L

        /** 「不记了」页面会话保鲜期：同页不重弹；导航离开会提前解除。 */
        private const val REJECT_SESSION_MS = 10 * 60_000L



        private const val WARN_COOLDOWN_MS = 30_000L

        /**
         * 「事件到达」的日志节流。比 [WARN_COOLDOWN_MS] 短，因为这一条是**常驻**的——
         * 用户只要停在支付页，日志就得隔几秒续一行，否则看不出"到底还在不在收事件"。
         */
        private const val TRACE_COOLDOWN_MS = 5_000L

        private const val MAX_NODES = 400
        private const val MAX_NODES_TOTAL = 120

        @Volatile
        var instance: KapiAccessibilityService? = null
            private set

        val connectionState = kotlinx.coroutines.flow.MutableStateFlow(false)

        /** 界面上用来显示"已连接 / 未连接"。 */
        val isRunning: Boolean get() = instance != null
    }
}
