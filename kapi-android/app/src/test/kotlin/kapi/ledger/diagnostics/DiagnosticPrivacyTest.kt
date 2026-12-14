package kapi.ledger.diagnostics

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class DiagnosticPrivacyTest {
    @Test fun rejectedPageReasonUsesFixedCodesWithoutLeakingItsAmountsOrMerchant() {
        val result=UsageEventFilter.fromLog("W","KapiA11y",
            "com.eg.android.AlipayGphone 不是一笔支付：整屏有 2 个带金额的独立条目（私人商户 -0.08 / 支出140.92元），这是一屏记录不是一笔支付",null)!!
        assertEquals("PAGE_REJECTED",result.name)
        assertEquals(mapOf("platform" to "alipay","reason" to "MULTIPLE_AMOUNTS"),result.fields)
        for(secret in listOf("私人商户","0.08","140.92"))assertFalse(result.line().contains(secret))
        val unknown=UsageEventFilter.fromLog("W","KapiA11y","不是一笔支付：私人字段",null)!!
        assertEquals("OTHER_GUARD",unknown.fields["reason"])
        assertFalse(unknown.line().contains("私人字段"))
    }
    @Test fun credentialsAndUrlSecretsAreRemovedIncludingOldCustomKeys() {
        DiagnosticRedactor.rememberSecret("custom-old-credential-abc")
        DiagnosticRedactor.rememberSecret("custom-new-credential-def")
        val text = "key custom-old-credential-abc custom-new-credential-def sk-abcdefghijk Bearer random-bearer-value " +
            "{\"api_key\":\"unknown-password\"} token=token-hidden https://user:password@api.example/v1?key=secret-query contact@test.example key=unknown-generic-key 密码=unknown-chinese-pass"
        val result = DiagnosticRedactor.clean(text)
        listOf("custom-old-credential-abc", "custom-new-credential-def", "sk-abcdefghijk", "random-bearer-value",
            "unknown-password", "token-hidden", "user:password", "secret-query", "contact@test.example key=unknown-generic-key 密码=unknown-chinese-pass").forEach { assertFalse(it, result.contains(it)) }
        assertTrue(result.contains("api.example"))
    }
    @Test fun ordinaryLogsOmitScreenPreviewsButConsentedContentPreservesFieldOrder() {
        val text = "丢弃[A11Y/com.tencent.mm]：无字段｜原文前 120 字=商户|金额|支付时间"
        assertFalse(DiagnosticRedactor.clean(text).contains("商户|金额"))
        assertFalse(DiagnosticRedactor.clean("这一屏的原始行序：\n私人商品").contains("私人商品"))
        val raw = "商户\n金额\n支付时间\n交易单号\n42000000002026110100000000001"
        val result = DiagnosticRedactor.clean(raw, true)
        assertTrue(result.startsWith("商户\n金额\n支付时间\n交易单号\n"))
        assertFalse(result.contains("42000000002026110100000000001"))
        assertEquals(result, DiagnosticRedactor.clean(raw, true))
    }
    @Test fun freshFileModificationTimeDoesNotKeepExpiredEntries() {
        val directory = Files.createTempDirectory("diagnostic-age").toFile()
        try {
            val log = DiagnosticJournal(directory)
            log.append("${java.time.Instant.now().minusSeconds(8 * 86400)} I/Test expired-record\nold-page-content")
            log.append("${java.time.Instant.now()} I/Test recent-record\nnew-page-content")
            val result = log.read()
            assertFalse(result.contains("expired-record"));assertFalse(result.contains("old-page-content"))
            assertTrue(result.contains("recent-record"));assertTrue(result.contains("new-page-content"))
        } finally {directory.deleteRecursively()}
    }
    @Test fun ringSurvivesRestartRotatesAndExpiresWithoutTouchingOtherFiles() {
        val directory = Files.createTempDirectory("diagnostic-journal").toFile()
        try {
            val unrelated = directory.resolve("unrelated.txt").apply { writeText("keep") }
            val log = DiagnosticJournal(directory, 80)
            log.append("a".repeat(50));log.append("b".repeat(50));log.append("c".repeat(50))
            val persisted = DiagnosticJournal(directory, 80).read()
            assertFalse(persisted.contains("a".repeat(50)));assertTrue(persisted.contains("b".repeat(50)));assertTrue(persisted.contains("c".repeat(50)))
            assertTrue(directory.resolve("events.log").length() + directory.resolve("previous.log").length() <= 160)
            directory.resolve("events.log").setLastModified(System.currentTimeMillis() - 8 * 24 * 60 * 60 * 1000L)
            assertFalse(log.read().contains("c".repeat(50)))
            log.clear();assertEquals("",log.read());assertEquals("keep",unrelated.readText())
        } finally { directory.deleteRecursively() }
    }
}
