package kapi.ledger.update

import kapi.core.update.AndroidRelease
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl

internal data class UpdateRoute(val label: String, val url: String, val nas: Boolean = false, val api: Boolean = false)
internal data class UpdatePlan(val release: AndroidRelease, val routes: List<UpdateRoute>, val localOnly: Boolean = false, val previewUnavailable: Boolean = false)

internal object UpdateRoutes {
    const val API = "https://api.github.com/repos/hongjiahao371-pixel/kapi/releases/"
    fun asset(index: ByteArray, name: String): UpdateRoute? {
        val obj = Json.parseToJsonElement(index.decodeToString()).jsonObject
        val id = obj.getValue("assets").jsonArray.map { it.jsonObject }
            .singleOrNull { it["name"]?.jsonPrimitive?.content == name }
            ?.get("id")?.jsonPrimitive?.longOrNull ?: return null
        require(id > 0)
        return UpdateRoute("官方备用线路", API + "assets/" + id, api = true)
    }
    fun nas(origin: String, legacy: Boolean, apk: Boolean): UpdateRoute {
        val uri = origin.toHttpUrl()
        require(uri.username.isEmpty() && uri.password.isEmpty() && uri.query == null &&
            uri.fragment == null && uri.encodedPath == "/")
        val suffix = (if (legacy) "legacy-" else "") + (if (apk) "apk" else "release.json")
        return UpdateRoute("已配对 NAS", origin.trimEnd('/') + "/android/" + suffix, nas = true)
    }
    fun select(local: Pair<AndroidRelease, UpdateRoute>?, stable: Pair<AndroidRelease, UpdateRoute?>?,
               preview: Pair<AndroidRelease, UpdateRoute?>? = null): UpdatePlan {
        val remote = listOfNotNull(stable, preview).maxByOrNull { it.first.code }
        val r = listOfNotNull(remote?.first, local?.first).maxByOrNull { it.code }
            ?: throw UpdateFailure("暂时无法连接更新源，请检查网络后重试。")
        val sources = buildList {
            if (local?.first == r) add(local.second)
            if (remote?.first == r) remote.second?.let { add(it) }
            add(UpdateRoute("GitHub 直连", r.url))
        }
        return UpdatePlan(r, sources, remote == null)
    }
}
