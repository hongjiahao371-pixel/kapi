package kapi.ledger.pro

import android.content.Context
import kapi.core.pro.ProLicense
import kapi.core.pro.ProOrderReceipt
import kotlinx.serialization.json.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ProStatus(val enabled:Boolean,val source:String,val holder:String="",val permanent:Boolean=false,val validUntil:Long=0)
class ProStore(
    context: Context,
    legacyDatabase: Boolean,
    private val publicKey: String = ProLicense.PUBLIC_KEY,
    private val deviceKey: ProDeviceKey? = null,
    allowMigration: Boolean = true,
    preserveLegacyGift: Boolean = true,
    private val trustedApp: Boolean = true,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val prefs=context.applicationContext.getSharedPreferences("guizhang_pro",Context.MODE_PRIVATE)
    private data class Stored(
        val gift: Boolean = false,
        val license: String = "",
        val receipts: String = "{}",
    ) {
        fun payload() = buildJsonObject {
            put("version", 2)
            put("legacy_gift", gift)
            put("license", license)
            put("order_proofs", receipts)
        }.toString()
    }
    private var unsealedUpgrade: Stored? = null
    @Volatile private var checkedSeal: Pair<String, Boolean>? = null

    init {
        if (deviceKey == null) {
            if (!prefs.contains("policy_v1")) {
                save(readFields().let { it.copy(gift = it.gift || legacyDatabase) })
            }
        } else if (trustedApp && !prefs.contains("policy_v2")) {
            // A genuine pre-migration install can carry forward its existing gift and purchases.
            // New installs ignore v1 preferences, including any imported database or old gift flag.
            val prior = if (allowMigration) runCatching { readFields() }.getOrDefault(Stored()) else Stored()
            val migrated = prior.copy(gift = preserveLegacyGift &&
                (prior.gift || (allowMigration && !prefs.contains("policy_v1") && legacyDatabase)))
            if (!save(migrated)) unsealedUpgrade = migrated
        }
    }

    private fun readFields() = Stored(
        prefs.getBoolean("legacy_gift", false),
        prefs.getString("license", "").orEmpty(),
        prefs.getString("order_proofs", "{}") ?: "{}",
    )

    private fun read(): Stored {
        if (!trustedApp) return Stored()
        val key = deviceKey ?: return readFields()
        val fields = runCatching { readFields() }.getOrElse { return Stored() }
        val seal = runCatching { prefs.getString("state_seal", null) }.getOrNull()
            ?: return unsealedUpgrade ?: Stored()
        val payload = fields.payload()
        val cacheKey = "$seal\n$payload"
        val valid = checkedSeal?.takeIf { it.first == cacheKey }?.second
            ?: key.verifies(payload, seal).also { if (it) checkedSeal = cacheKey to true }
        return if (valid) fields else Stored()
    }

    private fun save(fields: Stored): Boolean = runCatching {
        if (!trustedApp) return false
        val payload = fields.payload()
        val seal = deviceKey?.seal(payload)
        val edit = prefs.edit().putBoolean("initialized", true).putBoolean("policy_v1", true)
            .putBoolean("legacy_gift", fields.gift).putString("license", fields.license)
            .putString("order_proofs", fields.receipts)
        if (seal != null) edit.putBoolean("policy_v2", true).putString("state_seal", seal)
        check(edit.commit())
        if (seal != null) checkedSeal = "$seal\n$payload" to true
        unsealedUpgrade = null
        true
    }.getOrDefault(false)

    private fun receipts(fields: Stored): JsonObject = runCatching {
        Json.parseToJsonElement(fields.receipts).jsonObject
    }.getOrDefault(JsonObject(emptyMap()))

    private fun verified(receipts: JsonObject) = receipts.mapNotNull { (id, value) ->
        runCatching { ProOrderReceipt.verify(value.jsonPrimitive.content, id, publicKey = publicKey) }.getOrNull()
    }

    fun installationCode(): String? = if (trustedApp) runCatching { deviceKey?.installationCode() }.getOrNull() else null

    private fun license(code: String) = ProLicense.verify(code, publicKey)?.takeIf { info ->
        !info.id.startsWith("order-") && (info.installation == null || info.installation == installationCode())
    }

    private fun invited(code: String) = license(code)?.let {
        it.installation != null && it.id.startsWith("beta-")
    } == true
    val betaEligible get() = read().let { it.gift || invited(it.license) }

    // Only the same-signer, on-device handoff calls these. Never import a seal
    // or a private key. The receiving installation creates its own seal.
    @Synchronized internal fun exportRights(): String {
        val saved = read()
        check(deviceKey != null && trustedApp && saved == readFields() &&
            deviceKey.verifies(saved.payload(), prefs.getString("state_seal", "").orEmpty()))
        val info = license(saved.license)
        check(saved.license.isBlank() || info != null)
        check(info?.installation == null || betaEligible) // regular bound licenses need reissue
        return buildJsonObject {
            put("gift", betaEligible)
            put("license", if (info?.installation == null) saved.license else "")
            put("orders", saved.receipts)
            put("clock", prefs.getLong("purchase_clock",0))
        }.toString()
    }

    @Synchronized internal fun receiveRights(payload:String) {
        check(deviceKey != null && trustedApp)
        val data = Json.parseToJsonElement(payload).jsonObject
        val saved = Stored(data.getValue("gift").jsonPrimitive.boolean,
            data.getValue("license").jsonPrimitive.content, data.getValue("orders").jsonPrimitive.content)
        require(saved.license.isEmpty() || license(saved.license)?.installation == null && license(saved.license) != null)
        val orders = Json.parseToJsonElement(saved.receipts).jsonObject
        require(orders.size == verified(orders).size)
        val current = read()
        require(current == Stored() || current == saved)
        val clock = maxOf(data.getValue("clock").jsonPrimitive.long, prefs.getLong("purchase_clock",0))
        check(prefs.edit().putLong("purchase_clock",clock).commit())
        check(save(saved) && read() == saved)
        refresh()
    }

    private fun load():ProStatus {
        val stored = read()
        val info = license(stored.license)
        if (info != null && invited(stored.license)) return ProStatus(true,"内测永久赠送",info.holder,true)
        if (info != null) return ProStatus(true,"永久 Pro",info.holder,true)
        if (stored.gift) return ProStatus(true,"内测永久赠送","内测用户",true)
        val receipts=verified(receipts(stored));val access=ProOrderReceipt.access(receipts)
        val now=maxOf(nowSeconds(),prefs.getLong("purchase_clock",0),receipts.maxOfOrNull {it.issuedAt} ?: 0)
        if(now>prefs.getLong("purchase_clock",0))prefs.edit().putLong("purchase_clock",now).apply()
        if(access.permanent)return ProStatus(true,"永久 Pro","已核验购买",true)
        if(access.active(now))return ProStatus(true,"限时 Pro","已核验购买",false,access.validUntil)
        return ProStatus(false,if(access.validUntil>0) "Pro 已到期 · 免费功能可用" else if(receipts.any {it.state=="REFUNDED"}) "购买已退款 · 免费功能可用" else "免费版", validUntil = access.validUntil)
    }
    private val mutable=MutableStateFlow(load())
    val status=mutable.asStateFlow()
    private val expiryScope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
    private var expiryJob:Job?=null
    init {scheduleExpiry()}
    val enabled get()=load().enabled
    val permanent get()=load().permanent
    fun allows(feature:String)=kapi.core.pro.ProPolicy.allows(feature,enabled)
    fun requireFeature(feature:String)=kapi.core.pro.ProPolicy.require(feature,enabled)
    private fun scheduleExpiry() {
        expiryJob?.cancel();val value=mutable.value
        if(value.enabled&&!value.permanent&&value.validUntil>0)expiryJob=expiryScope.launch {
            delay(((value.validUntil-nowSeconds()).coerceIn(1,86400))*1000);refresh()
        }
    }
    fun refresh(){mutable.value=load();scheduleExpiry()}
    @Synchronized fun activatePaidOrder(response:String,expectedOrderID:String,nonce:String,ownerToken:String? = null):Boolean=runCatching {
        val (proof,info)=ProOrderReceipt.response(response,expectedOrderID,nonce,publicKey)
        require(info.scope.isEmpty() || ownerToken != null && info.scope == sha256Hex(ownerToken.toByteArray(Charsets.UTF_8)))
        val stored = read()
        val receipts = receipts(stored)
        require(ProOrderReceipt.accepts(verified(receipts),info))
        val next=JsonObject(receipts.toMutableMap().apply {put(expectedOrderID,JsonPrimitive(proof))})
        check(save(stored.copy(receipts = next.toString())))
        refresh()
        true
    }.getOrDefault(false)
    @Synchronized fun activate(code:String):Boolean {
        if (license(code.trim()) == null) return false
        val stored = read()
        if (!save(stored.copy(license = code.trim(), gift = stored.gift || invited(stored.license)))) return false
        refresh();return true
    }
}
