package kapi.ledger

import android.content.Context
import androidx.room.Room
import kapi.ledger.auto.AutoBookStore
import kapi.ledger.auto.AutoCapturePipeline
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.LedgerImportExport
import kapi.ledger.data.LedgerRepository
import kapi.ledger.data.Migrations
import kapi.ledger.llm.LlmClient
import kapi.ledger.llm.LlmStore
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.sync.SyncClient
import kapi.ledger.sync.SyncCoordinator
import kapi.ledger.sync.SyncEngine

/**
 * 应用级容器。手工 DI，不引 Hilt。
 *
 * 这个 App 的依赖图就五六个节点，Hilt 带来的注解处理和构建复杂度换不来任何
 * 东西。等真有多个 module 再说。
 */
class AppContainer(context: Context) {
    init { kapi.ledger.data.AndroidBankPdfReader.initialize(context) }
    private val appIdentity = kapi.ledger.pro.ProAppIdentity.read(context)
    val proStore = kapi.ledger.pro.ProStore(
        context, appIdentity.mayInferGift && context.getDatabasePath(KapiDatabase.NAME).exists(),
        deviceKey = kapi.ledger.pro.ProDeviceKey(), allowMigration = appIdentity.mayMigrate,
        preserveLegacyGift = appIdentity.mayPreserveGift,
        trustedApp = appIdentity.trusted,
    )
    val purchases = kapi.ledger.pro.PurchaseCoordinator(context,proStore,
        kapi.ledger.pro.PurchaseConfig.build().let { it.copy(enabled = it.enabled && appIdentity.trusted) })
    val bookSelection = kapi.ledger.pro.BookSelection(context)
    val db: KapiDatabase = Room
        .databaseBuilder(context.applicationContext, KapiDatabase::class.java, KapiDatabase.NAME)
        // 显式挂迁移，且**刻意不挂** fallbackToDestructiveMigration()。
        // 少了 addMigrations 的后果是启动即崩（这次就撞上了）；挂上破坏性回退的
        // 后果更糟——升级时静默清空用户的全部账本。宁可启动崩到被人看见，
        // 也不能悄悄删数据。
        //
        // 顺序不能错：**必须在 build() 之前**。`build()` 返回的是 RoomDatabase
        // 而不是 Builder，挂在后面会报 "Unresolved reference 'addMigrations'"，
        // 而那行注释挡在中间，错误信息里根本看不出是顺序问题。
        .addMigrations(*Migrations.ALL)
        // 主库不允许在主线程上查询。这条一旦漏掉，UI 卡顿会以"随机"的形式出现。
        .build()

    val nasTlsTransport = kapi.ledger.sync.NasTlsTransport(context)
    val syncClient = SyncClient(http=nasTlsTransport)

    val syncEngine = SyncEngine(db, syncClient)

    val tokenStore = TokenStore(context)
    internal val updates by lazy {
        kapi.ledger.update.AppUpdates(context.applicationContext, kapi.ledger.update.UpdateClient(
            paired = { if (tokenStore.isPaired) tokenStore.baseUrl else null }, transport = nasTlsTransport)) { proStore.betaEligible }
    }
    val familyLinks = kapi.ledger.sync.FamilyLinks(context,tokenStore)
    val familyConnector = kapi.ledger.sync.FamilyConnector(db,syncClient,tokenStore,familyLinks)

    val editor = LocalEditWriter(db) {ledger ->familyLinks.identityFor(ledger)}

    val repository = LedgerRepository(db, editor) { familyLinks.deviceFor(bookSelection.selected.value) ?: tokenStore.deviceId.ifBlank { "local-device" } }.apply { bookSelection = this@AppContainer.bookSelection;hasPro = {proStore.enabled} }
    val bookManager = kapi.ledger.pro.BookManager(db, bookSelection, proStore) { tokenStore.deviceId }

    /** 导入/导出。写入一律走 [editor]，保证 pending 戳和同步路径完全一致。 */
    val transfer = LedgerImportExport(db, editor, knownPayment = { autoBookStore.seenTxnId(it)?.txnId },categoryPreferences=kapi.ledger.data.ImportCategoryPreferences(context)) { bookSelection.selected.value }.apply {canSaveTemplate={proStore.allows("import_templates")}}
    val fullBackup = kapi.ledger.data.FullBackup(db, editor)

    val syncCoordinator = SyncCoordinator(syncEngine, db, syncClient, tokenStore,context,familyLinks,familyConnector) {bookSelection.selected.value}

    val llmClient = LlmClient()

    val llmStore = LlmStore(context)

    val autoBookStore = AutoBookStore(context)
    val autoServiceHealth = kapi.ledger.auto.ServiceHealthStore(context)

    // 待确认草稿是用户尚未处理的数据，关闭卡片或进程退出不代表放弃。
    // 去重缓存可以过期，草稿不能按年龄清理；只在确认、明确忽略或证据合并时删除。

    val autoCapture = AutoCapturePipeline(
        db = db,
        repository = repository,
        editor = editor,
        autoStore = autoBookStore,
        // 设备 id 要在**读的时候**取：TokenStore 里的 deviceId 是配对时才写上的，
        // 写成构造参数会把还没配对的空串固化下来，之后每一笔的戳都会挂在空设备上。
        deviceId = { syncCoordinator.deviceId },
        familyMember = { familyLinks.memberFor(it) },
    )
}

class TokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kapi_sync", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, "") ?: ""
        set(v) = prefs.edit().putString(KEY_BASE_URL, v).apply()

    var deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, "") ?: ""
        set(v) = prefs.edit().putString(KEY_DEVICE_ID, v).apply()

    var token: String
        get() = (prefs.getString(KEY_TOKEN, "") ?: "").also { kapi.ledger.diagnostics.DiagnosticRedactor.rememberSecret(it) }
        set(v) { kapi.ledger.diagnostics.DiagnosticRedactor.rememberSecret(token)
            kapi.ledger.diagnostics.DiagnosticRedactor.rememberSecret(v)
            prefs.edit().putString(KEY_TOKEN, v).apply() }

    val isPaired: Boolean get() = token.isNotBlank() && baseUrl.isNotBlank() && deviceId.isNotBlank()

    fun installConnection(url:String,device:String,credential:String) {
        require(url.isNotBlank() && device.isNotBlank() && credential.isNotBlank())
        kapi.ledger.diagnostics.DiagnosticRedactor.rememberSecret(credential)
        check(prefs.edit().putString(KEY_BASE_URL,url).putString(KEY_DEVICE_ID,device).putString(KEY_TOKEN,credential).commit()) {
            "保存 NAS 连接失败，本机账本不受影响"
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_DEVICE_ID).apply()
    }

    private companion object {
        const val KEY_BASE_URL = "base_url"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_TOKEN = "token"
    }
}
