package kapi.ledger.diagnostics

import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet

/** Runs before persistence, and again at export to cover keys configured after an event. */
object DiagnosticRedactor {
    private val secrets = CopyOnWriteArraySet<String>()
    fun rememberSecret(value: String?) {
        val secret = value?.trim().orEmpty()
        if (secret.length < 4) return
        if (secrets.size >= 32) secrets.firstOrNull()?.let { secrets.remove(it) }
        secrets.add(secret)
    }
    private fun fingerprint(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
    fun clean(raw: String, pageContent: Boolean = false): String {
        var text = raw
        if (!pageContent) {
            text = text.replace(Regex("(?s)[｜|]原文前[^=]*=.*$"), "｜页面内容已省略")
            if (text.startsWith("这一屏的原始行序")) text = "页面原始行序已省略；可开启短时现场记录"
            text = text.replace(Regex("pageKey=.*"), "pageKey=<页面内容已省略>")
        }
        for (secret in secrets.sortedByDescending { it.length }) text = text.replace(secret, "<密钥已隐藏>")
        text = text.replace(Regex("(?i)Bearer\\s+[^\\s,;\"']+"), "Bearer <已隐藏>")
            .replace(Regex("(?i)\\bsk-[A-Za-z0-9_-]{8,}"), "<API密钥已隐藏>")
            .replace(Regex("(?i)([\"']?(?:api[_ -]?key|key|密钥|秘钥|令牌|密码|access[_ -]?token|refresh[_ -]?token|token|password|secret|authorization)[\"']?\\s*[:=]\\s*)[\"']?[^\\s,;\"'&}]+[\"']?"), "$1<已隐藏>")
            .replace(Regex("https?://[^\\s\"'<>]+")) { match ->
                val host = runCatching { URI(match.value).host }.getOrNull()
                if (host.isNullOrBlank()) "<地址已隐藏>" else "<地址主机=$host>"
            }
            .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "<邮箱已隐藏>")
            .replace(Regex("(?<![A-Za-z0-9])[A-Za-z]{0,6}\\d{10,}[A-Za-z0-9]*(?![A-Za-z0-9])")) { "<编号:${fingerprint(it.value)}>" }
            .replace(Regex("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b")) { "<标识:${fingerprint(it.value)}>" }
        return text
    }
}
