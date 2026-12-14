package kapi.ledger.sync

import android.content.Context
import android.os.Build
import androidx.room.withTransaction
import kapi.core.sync.*
import kapi.ledger.TokenStore
import kapi.ledger.data.*
import kapi.ledger.diagnostics.DiagnosticRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import java.net.URI

@Serializable data class FamilyLink(val spaceId:String,val name:String,val baseUrl:String,val deviceId:String,val token:String) {
    // A newly configured NAS must never inherit another server's cached queue.
    val namespaceId:String get()=java.security.MessageDigest.getInstance("SHA-256").digest(baseUrl.toByteArray())
        .take(12).joinToString("") {"%02x".format(it.toInt() and 255)}
}
@Serializable data class FamilyProfile(val rootUrl:String="",val primaryUrl:String="",val memberId:String="",val memberName:String="",val shared:List<FamilyLink> = emptyList(),val pendingPersonal:FamilyLink?=null,val editAll:Boolean=false)

class FamilyLinks(context:Context, private val tokens:TokenStore) {
    private val prefs=context.getSharedPreferences("guizhang_family",Context.MODE_PRIVATE)
    private val json=Json {ignoreUnknownKeys=true;encodeDefaults=true}
    private val mutable=MutableStateFlow(load())
    val state=mutable.asStateFlow()
    private fun load():FamilyProfile = prefs.getString("profile",null)?.let {raw ->runCatching {json.decodeFromString<FamilyProfile>(raw)}.getOrDefault(FamilyProfile())}
        .orEmptyProfile().copy(editAll=false).also {profile ->
        profile.shared.forEach {DiagnosticRedactor.rememberSecret(it.token)};profile.pendingPersonal?.let {DiagnosticRedactor.rememberSecret(it.token)}
    }
    fun save(input:FamilyProfile) {
        val profile=input.copy(editAll=false)
        profile.shared.forEach {DiagnosticRedactor.rememberSecret(it.token)};profile.pendingPersonal?.let {DiagnosticRedactor.rememberSecret(it.token)}
        check(prefs.edit().putString("profile",json.encodeToString(profile)).commit()) {"保存家庭连接失败，请保留本机账本并重试"}
        mutable.value=profile
    }
    fun active():List<FamilyLink> = state.value.takeIf {tokens.isPaired && it.primaryUrl==tokens.baseUrl}?.shared.orEmpty()
    fun deviceFor(ledgerId:String):String? = active().firstOrNull {ledgerId.startsWith(SyncNamespace(it.namespaceId).prefix)}?.deviceId
    fun memberFor(ledgerId:String):String? = active().firstOrNull {ledgerId.startsWith(SyncNamespace(it.namespaceId).prefix)}?.let {state.value.memberId}
    fun identityFor(ledgerId:String):FamilyIdentity?=memberFor(ledgerId)?.let {
        FamilyIdentity(it,state.value.memberName)
    }
    private fun FamilyProfile?.orEmptyProfile()=this ?: FamilyProfile()
}

/** Staging the returned credentials makes an interrupted join recoverable. */
class FamilyConnector(private val db:KapiDatabase,private val client:SyncClient,private val tokens:TokenStore,private val links:FamilyLinks) {
    private fun root(input:String):String {
        val trimmed=input.trim().trimEnd('/');val url=if(trimmed.startsWith("https://")||trimmed.startsWith("http://"))trimmed else "http://$trimmed"
        val parsed=URI(url)
        require(parsed.scheme in setOf("http","https") && !parsed.host.isNullOrBlank() && parsed.userInfo==null && parsed.rawQuery==null && parsed.rawFragment==null) {"请输入有效的 NAS 地址"}
        require(!parsed.path.contains("/family/space/")) {"请填写 NAS 首页地址，不要填写个人空间的内部路径"}
        return url
    }
    private fun connection(root:String,value:JsonObject,kind:String):FamilyLink {
        fun text(key:String)=value.getValue(key).jsonPrimitive.content
        val id=text("space_id");SyncNamespace(id)
        require(text("kind")==kind)
        val expected="/family/space/"+(if(kind=="SHARED")"shared/" else "private/")+id
        require(text("base_path")==expected) {"NAS 返回了不正确的家庭空间地址"}
        return FamilyLink(id,text("name"),root+expected,text("device_id"),text("token")).also {require(it.deviceId.isNotBlank()&&it.token.isNotBlank());DiagnosticRedactor.rememberSecret(it.token)}
    }
    suspend fun validatedReconnection(url:String,token:String):FamilyProfile? {
        val current=links.state.value
        if(current.memberId.isBlank())return null
        require(url==current.primaryUrl) {"请连接原来的个人空间；不能用配对码替换成其他人的账本"}
        val response=client.familyPost(current.rootUrl,"/v1/family/connections",buildJsonObject {put("device_name",Build.MODEL.take(70));put("protocol","family-spaces-v1")},token)
        require(response.getValue("member").jsonObject.getValue("id").jsonPrimitive.content==current.memberId) {"该配对码不属于你的家庭身份，原有账本已保留"}
        val shared=response.getValue("shared").jsonArray.map {connection(current.rootUrl,it.jsonObject,"SHARED")}
        require(shared.map {it.spaceId}.toSet()==current.shared.map {it.spaceId}.toSet()) {"家庭空间发生变化，请先核对 NAS 备份"}
        return current.copy(shared=shared,editAll=false)
    }

    suspend fun connectShared() {
        // A refresh validates the saved credentials; it must not pair another
        // synthetic device each time the user presses this button.
        val saved=links.active()
        if(saved.isNotEmpty()) {
            for(link in saved)client.changes(link.baseUrl,link.token,0,1)
            return
        }
        require(tokens.isPaired) {"请先连接你的个人 NAS 账本，或使用家庭邀请码加入"}
        val server=if(links.state.value.primaryUrl==tokens.baseUrl && links.state.value.rootUrl.isNotBlank())links.state.value.rootUrl
            else root(tokens.baseUrl.substringBefore("/family/space/private/"))
        val response=client.familyPost(server,"/v1/family/connections",buildJsonObject {put("device_name",Build.MODEL.take(70));put("protocol","family-spaces-v1")},tokens.token)
        val member=response.getValue("member").jsonObject
        val shared=response.getValue("shared").jsonArray.map {connection(server,it.jsonObject,"SHARED")}
        require(shared.isNotEmpty()) {"NAS 尚未创建家庭账本"}
        links.save(FamilyProfile(server,tokens.baseUrl,member.getValue("id").jsonPrimitive.content,member.getValue("name").jsonPrimitive.content,shared,editAll=false))
    }
    suspend fun join(server:String,code:String) {
        require(!tokens.isPaired) {"这台手机已有 NAS 身份，请使用“连接家庭账本”；不要用别人的邀请码替换当前身份"}
        require(links.state.value.memberId.isBlank()) {"此安装已经绑定家庭成员，不能直接换成另一个人；原有账本已保留"}
        val url=root(server)
        require(code.matches(Regex("[a-f0-9]{24}"))) {"请输入家庭成员提供的完整邀请码"}
        DiagnosticRedactor.rememberSecret(code)
        val response=client.familyPost(url,"/v1/family/join",buildJsonObject {put("code",code);put("device_name",Build.MODEL.take(70));put("protocol","family-spaces-v1")})
        val member=response.getValue("member").jsonObject
        val personal=connection(url,response.getValue("personal").jsonObject,"PERSONAL")
        val shared=response.getValue("shared").jsonArray.map {connection(url,it.jsonObject,"SHARED")}
        DiagnosticRedactor.rememberSecret(code)
        links.save(FamilyProfile(url,personal.baseUrl,member.getValue("id").jsonPrimitive.content,member.getValue("name").jsonPrimitive.content,shared,personal,false))
        finishPendingJoin()
    }
    suspend fun finishPendingJoin() {
        val profile=links.state.value
        val personal=profile.pendingPersonal ?: return
        tokens.installConnection(personal.baseUrl,personal.deviceId,personal.token)
        db.withTransaction {
            val state=db.syncStateDao().get() ?: SyncStateEntity()
            val clock=LamportClock(state.lamportCounter)
            fun seed(row:SyncedRow,values:Map<String,String>):SyncedRow {
                var current=row.copy(serverFv=emptyMap(),delFv=FieldVersion(),pending=emptyMap())
                if(!row.isVisible()) current=LocalMerge.applyLocalEdit(current,DELETED_FIELD,"true",clock,personal.deviceId,"")
                else for((field,value) in values) current=LocalMerge.applyLocalEdit(current,field,value,clock,personal.deviceId,"")
                return current
            }
            // Only the new member's personal space receives their existing local history.
            // Family namespaced records are deliberately excluded from this rebind.
            for(row in db.txnDao().allForFamilyRebind()) if(!SyncNamespace.isFamilyId(row.ledgerId))
                db.txnDao().update(seed(row.toSyncedRow(),row.businessValues()).toEntity(row))
            for(row in db.accountDao().allForPush()) if(!SyncNamespace.isFamilyId(row.ledgerId))
                db.accountDao().update(seed(row.toSyncedRow(),row.businessValues()).toAccount(row))
            for(row in db.categoryDao().allForPush()) if(!SyncNamespace.isFamilyId(row.ledgerId))
                db.categoryDao().update(seed(row.toSyncedRow(),row.businessValues()).toCategory(row))
            ConfigSync(db).capture(personal.deviceId)
            val personalSpace=SyncSpace(db)
            for(doc in db.syncDocumentDao().all()) if(personalSpace.owns(doc)) {
                val row=doc.toSyncedRow()
                db.syncDocumentDao().put(seed(row,mapOf("payload" to doc.payload.asJsonString())).toDocument())
            }
            val after=db.syncStateDao().get() ?: state
            db.syncStateDao().put(after.copy(baseUrl=personal.baseUrl,deviceId=personal.deviceId,cursor=0,lamportCounter=maxOf(clock.current,after.lamportCounter),lastError=null,lastSyncAt=0))
        }
        links.save(profile.copy(pendingPersonal=null))
    }
}
