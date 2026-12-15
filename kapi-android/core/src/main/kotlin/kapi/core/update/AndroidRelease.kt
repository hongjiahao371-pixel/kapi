package kapi.core.update

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kapi.core.pro.ProLicense
import kotlinx.serialization.json.*

/** The publisher signs the literal JSON payload, including key order. */
data class AndroidRelease(
    val version: String, val code: Long, val packageName: String,
    val size: Long, val digest: String, val certificate: String, val url: String,
) {
    fun newerThan(installed: Long) = code > installed

    companion object {
        const val MAX_METADATA = 16384
        private const val ROOT = "https://github.com/hongjiahao371-pixel/kapi/releases/"
        private val envelope = Regex("""\{"payload":(\{[^{}]+\}),"signature":"([A-Za-z0-9_-]{90,100})"\}""")
        private fun legacy(pkg: String) = when (pkg) {
            "kapi.ledger" -> false
            "kapi.ledger.debug" -> true
            else -> error("Unsupported package")
        }
        fun endpoint(pkg: String, beta: Boolean = false): String {
            if (beta) {
                require(!legacy(pkg))
                return ROOT + "download/android-beta/beta-release.json"
            }
            return ROOT + "latest/download/" +
            if (legacy(pkg)) "legacy-release.json" else "release.json"
        }

        fun checkChannel(pkg: String, version: String, code: Long, beta: Boolean) {
            val match = requireNotNull(Regex("""([0-9]{1,6})\.([0-9]{1,6})\.([0-9]{1,6})(?:-beta\.([1-9][0-9]?))?""").matchEntire(version))
            val (major, minor, patch, preview) = match.destructured
            require(beta == preview.isNotEmpty())
            if (beta) require(!legacy(pkg) && major == "0" && minor == "1" && patch.toInt() >= 209)
            if (major == "0" && minor == "1" && patch.toInt() >= 209) {
                require(code == 2073308L + (patch.toLong() - 209) * 100 + (preview.toIntOrNull() ?: 100))
            }
        }

        fun verify(bytes: ByteArray, pkg: String, certificate: String, beta: Boolean = false): AndroidRelease {
            require(bytes.size in 1..MAX_METADATA)
            val (payload, sig) = requireNotNull(envelope.matchEntire(bytes.decodeToString(throwOnInvalidSequence = true).trim())).destructured
            val key = KeyFactory.getInstance("EC").generatePublic(
                X509EncodedKeySpec(Base64.getDecoder().decode(ProLicense.PUBLIC_KEY)))
            require(Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(("Guizhang Android release v1\n" + payload).toByteArray())
                verify(Base64.getUrlDecoder().decode(sig))
            })
            val obj = Json.parseToJsonElement(payload).jsonObject
            fun field(name: String) = obj.getValue(name).jsonPrimitive.content
            val version = field("version")
            checkChannel(pkg, version, field("version_code").toLong(), beta)
            val filename = "guizhang-android-" + version + if (legacy(pkg)) "-Upgrade.apk" else ".apk"
            val url = ROOT + "download/" + (if (beta) "android-beta" else "android-v" + version) + "/" + filename
            require(field("package_name") == pkg && field("certificate_sha256") == certificate)
            require(field("filename") == filename && field("github_url") == url)
            return AndroidRelease(version, field("version_code").toLong(), pkg, field("size").toLong(),
                field("sha256"), certificate, url).also {
                require(it.code in 1..Int.MAX_VALUE.toLong() && it.size in 1..268435456L)
                require(it.digest.matches(Regex("[0-9a-f]{64}")))
            }
        }
    }
}
