package kapi.ledger.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kapi.ledger.sync.NasTlsTransport
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okio.buffer
import okio.source
import kapi.core.update.AndroidRelease
import kapi.ledger.privacy.PrivacyAccess
import kapi.ledger.pro.ProAppIdentity
import kapi.ledger.pro.sha256Hex

internal class UpdateFailure(message: String) : IOException(message)

internal class UpdateClient(
    private val paired: () -> String? = { null },
    private val transport: NasTlsTransport? = null,
) {
    private val http by lazy {
        OkHttpClient.Builder().followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                PrivacyAccess.requireConsent()
                val r = chain.request()
                if (!r.url.isHttps || r.url.port != 443 || r.url.host !in setOf(
                    "github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"
                )) throw IOException("Unexpected update host")
                chain.proceed(r)
            }.build()
    }
    private val active = java.util.concurrent.ConcurrentHashMap.newKeySet<Call>()
    fun cancel() = active.forEach { it.cancel() }

    private fun nasOrigin(): String? {
        val base = paired() ?: return null
        val origin = NasTlsTransport.origin(base)
        if (!origin.startsWith("https://") && transport?.config(origin) == null) return null
        return origin
    }

    private suspend fun <T> fetch(route: UpdateRoute, metadata: Boolean, read: suspend (ResponseBody) -> T): T {
        PrivacyAccess.requireConsent()
        val request = Request.Builder().url(route.url).header("Cache-Control", "no-cache").apply {
            if (route.api) header("Accept", "application/octet-stream")
        }.build()
        // No ledger headers, member paths, tokens or cookies. A NAS never follows redirects.
        val call = if (route.nas) {
            val origin = nasOrigin() ?: throw IOException("Not paired")
            if (!route.url.startsWith(origin + "/android/")) throw IOException("Pairing changed")
            checkNotNull(transport).newCall(request).also {
                if (!it.request().url.isHttps) throw IOException("TLS required")
            }
        } else http.newCall(request)
        call.timeout().timeout(when { !metadata -> 600L; route.nas -> 3L; else -> 6L }, TimeUnit.SECONDS)
        active.add(call)
        try {
            coroutineContext.ensureActive()
            return call.execute().use {
                if (it.code != 200) throw IOException("Update server unavailable")
                read(it.body ?: throw IOException("Empty response"))
            }
        } finally { active.remove(call) }
    }

    private suspend fun metadata(route: UpdateRoute, limit: Int = AndroidRelease.MAX_METADATA) =
        fetch(route, true) { body ->
            val source = body.source()
            if (source.request(limit + 1L)) throw UpdateFailure("更新清单过大，已停止检查。")
            source.readByteArray()
        }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        coroutineContext.ensureActive()
        Result.failure(e)
    }

    private suspend fun official(pkg: String, beta: Boolean = false): Pair<AndroidRelease, UpdateRoute?> {
        val direct = AndroidRelease.endpoint(pkg, beta)
        val api = attempt {
            val index = metadata(UpdateRoute("官方版本索引", UpdateRoutes.API + if (beta) "tags/android-beta" else "latest"), 262144)
            val manifest = UpdateRoutes.asset(index, direct.substringAfterLast('/'))
            if (manifest == null && pkg == "kapi.ledger.debug")
                throw UpdateFailure("当前发布未提供内测升级包。请保留原应用，等待同渠道更新。")
            val r = decode(metadata(requireNotNull(manifest)), pkg, beta)
            r to UpdateRoutes.asset(index, r.url.substringAfterLast('/'))
        }
        api.getOrNull()?.let { return it }
        val failure = api.exceptionOrNull()
        if (failure is UpdateFailure) throw failure
        return decode(metadata(UpdateRoute("GitHub 直连", direct)), pkg, beta) to null
    }

    suspend fun plan(pkg: String, preview: Boolean = false): UpdatePlan = coroutineScope {
        val legacy = pkg == "kapi.ledger.debug"
        val nearby = async {
            attempt {
                val origin = nasOrigin() ?: return@attempt null
                val r = decode(metadata(UpdateRoutes.nas(origin, legacy, false)), pkg)
                r to UpdateRoutes.nas(origin, legacy, true)
            }
        }
        val beta = if (preview && !legacy) async { attempt { official(pkg, true) }.getOrNull() } else null
        val remote = attempt { official(pkg) }
        val candidate = beta?.await()
        val local = nearby.await()
        if (candidate == null && local.getOrNull() == null && remote.isFailure) {
            throw (remote.exceptionOrNull() as? UpdateFailure ?: local.exceptionOrNull() as? UpdateFailure
                ?: UpdateFailure("未能连接更新源，请检查网络后重试。"))
        }
        UpdateRoutes.select(local.getOrNull(), remote.getOrNull(), candidate)
            .copy(previewUnavailable = beta != null && candidate == null)
    }

    fun decode(bytes: ByteArray, pkg: String, beta: Boolean = false): AndroidRelease = try {
        AndroidRelease.verify(bytes, pkg, ProAppIdentity.RELEASE_CERT, beta)
    } catch (_: Exception) { throw UpdateFailure("更新清单校验失败，已拒绝此版本。") }

    suspend fun download(plan: UpdatePlan, target: File, progress: (String, Int) -> Unit): String {
        for (route in plan.routes) {
            val result = attempt {
                progress(route.label, 0)
                transfer(plan.release, route, target) { progress(route.label, it) }
            }
            if (result.isSuccess) return route.label
        }
        throw UpdateFailure("可用线路均未下载成功，请检查网络和剩余空间后重试。")
    }

    private suspend fun transfer(release: AndroidRelease, route: UpdateRoute, target: File, progress: (Int) -> Unit) {
        val part = File(target.parentFile, target.name + ".part")
        try {
            fetch(route, false) { body ->
                val length = body.contentLength()
                if (length >= 0 && length != release.size) throw UpdateFailure("安装包长度不匹配，请重新检查更新。")
                val sha = java.security.MessageDigest.getInstance("SHA-256")
                var received = 0L
                var last = -1
                val buf = ByteArray(65536)
                part.outputStream().buffered().use { output ->
                    val input = body.byteStream()
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buf)
                        if (count < 0) break
                        received += count
                        if (received > release.size) throw UpdateFailure("下载内容异常，已停止。")
                        sha.update(buf, 0, count)
                        output.write(buf, 0, count)
                        val pct = (received * 100 / release.size).toInt()
                        if (pct != last) { last = pct; progress(pct) }
                    }
                }
                if (received != release.size || okio.ByteString.of(*sha.digest()).hex() != release.digest) throw IOException("Invalid APK")
            }
            coroutineContext.ensureActive()
            if (!part.renameTo(target)) throw IOException("Cannot save APK")
        } finally { part.delete() }
    }
}

@Suppress("DEPRECATION")
internal fun verifyApk(context: Context, file: File, release: AndroidRelease) {
    fun invalid(): Nothing = throw UpdateFailure("安装包校验失败，请重新下载。")
    if (!file.isFile || file.length() != release.size) invalid()
    val digest = file.source().buffer().use { input ->
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
        okio.ByteString.of(*hash.digest()).hex()
    }
    if (digest != release.digest) invalid()
    val pm = context.packageManager
    val modern = Build.VERSION.SDK_INT >= 28
    val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    fun PackageInfo.signer() = (if (modern) signingInfo?.apkContentsSigners else signatures)
        ?.singleOrNull()?.let { sha256Hex(it.toByteArray()) }
    fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    val installed = pm.getPackageInfo(context.packageName, flags)
    val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: invalid()
    if (release.certificate != ProAppIdentity.RELEASE_CERT || installed.signer() != release.certificate ||
        apk.signer() != release.certificate || apk.packageName != context.packageName ||
        apk.packageName != release.packageName || apk.code() != release.code || apk.versionName != release.version ||
        !release.newerThan(installed.code()) || (apk.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT
    ) invalid()
}
