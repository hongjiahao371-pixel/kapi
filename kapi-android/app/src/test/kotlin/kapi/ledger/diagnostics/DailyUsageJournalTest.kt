package kapi.ledger.diagnostics

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.time.Instant

class DailyUsageJournalTest {
    @Test fun busyDayAndRestartDoNotEvictPreviousDaysAndOldDaysExpire() {
        val dir=Files.createTempDirectory("daily-usage").toFile()
        try {
            var now=Instant.parse("2026-10-01T12:00:00Z").toEpochMilli()
            val log=DailyUsageJournal(dir,{now},128)
            log.append("MONITOR_STARTED");now+=86400000;log.append("SECOND_DAY")
            repeat(100){log.append("BUSY_${it}_"+"x".repeat(40))}
            val restarted=DailyUsageJournal(dir,{now},128)
            assertTrue(restarted.snapshot().contains("MONITOR_STARTED"));assertTrue(restarted.snapshot().contains("BUSY_99"))
            assertTrue(dir.listFiles()!!.sumOf {it.length()}<=4*128)
            now=Instant.parse("2026-10-15T12:00:00Z").toEpochMilli()
            assertFalse(restarted.snapshot().contains("MONITOR_STARTED"));assertTrue(restarted.snapshot().contains("BUSY_99"))
            val unrelated=dir.resolve("keep.txt").apply {writeText("keep")}
            restarted.clear();assertEquals("",restarted.snapshot());assertEquals("keep",unrelated.readText())
        } finally {dir.deleteRecursively()}
    }

    @Test fun metadataAllowlistDoesNotPersistBillFieldsOrCredentials() {
        val raw="trace=private-bill-identity stage=CONFIRMED reason=NONE elapsedMs=432 amount=99999 merchant=PRIVATE_SHOP api_key=sk-secret"
        val event=UsageEventFilter.fromLog("D","CaptureTrace",raw,null)!!.line()
        assertTrue(event.contains("CONFIRMED"));assertTrue(event.contains("elapsed_ms=432"))
        for(secret in listOf("private-bill-identity","99999","PRIVATE_SHOP","sk-secret","amount","merchant","api_key"))assertFalse(secret,event.contains(secret))
        assertNull(UsageEventFilter.fromLog("D","KapiA11y","商户全称 PRIVATE_SHOP -99999",null))
        val dispatched=UsageEventFilter.fromLog("D","KapiA11y","派发捕获 pageKey=PRIVATE_SHOP\n-99999",null)!!.line()
        assertEquals("CAPTURE_DISPATCHED platform=unknown",dispatched)
        val warning=UsageEventFilter.fromLog("E","KapiSync","https://secret.example/?key=sk-secret amount=99999",IllegalStateException("PRIVATE_SHOP"))!!.line()
        assertFalse(warning.contains("secret"));assertFalse(warning.contains("99999"));assertTrue(warning.contains("IllegalStateException"))
    }

    @Test fun receiptEvidenceUsesOnlyFixedMetadataVocabulary() {
        val raw="decision=REVIEW reason=FIELDS_NEED_REVIEW platform=WECHAT source=OCR verified=5 reviewCount=2 merchant=PRIVATE_SHOP amount=99999 order=PRIVATE_ID key=sk-secret"
        val event=UsageEventFilter.fromLog("D","ReceiptEvidence",raw,null)!!.line()
        for(value in listOf("REVIEW","FIELDS_NEED_REVIEW","verified=5","reviewCount=2"))assertTrue(event,event.contains(value))
        for(secret in listOf("PRIVATE_SHOP","99999","PRIVATE_ID","sk-secret","merchant=","amount="))assertFalse(event,event.contains(secret))
        assertNull(UsageEventFilter.fromLog("D","ReceiptEvidence",raw.replace("decision=REVIEW","decision=PRIVATE_SHOP"),null))
        val cell=UsageEventFilter.fromLog("D","ReceiptFieldRead","kind=DATE result=UNRESOLVED value=PRIVATE_DATE merchant=PRIVATE_SHOP",null)!!.line()
        assertEquals("RECEIPT_FIELD_READ kind=DATE result=UNRESOLVED",cell)
        assertNull(UsageEventFilter.fromLog("D","ReceiptFieldRead","kind=PRIVATE_SHOP result=UNRESOLVED",null))
    }

    @Test fun ocrAndWindowFailureReasonsRemainUsefulWithoutOriginalText() {
        val line="钱包截图识别 local-ocr elapsedMs=771 accepted=false loading=true chars=225 attempt=2 activity=com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI nodeChars=0 opaque=true extra=PRIVATE_SHOP"
        val event=UsageEventFilter.fromLog("D","KapiA11y",line,null)!!.line()
        for(expected in listOf("OCR_RESULT","platform=wechat","elapsed_ms=771","accepted=false","loading=true","attempt=2","nodeChars=0"))assertTrue(expected,event.contains(expected))
        assertFalse(event.contains("PRIVATE_SHOP"));assertFalse(event.contains("MMWebViewUI"))
        assertEquals("BACKGROUND_WINDOW_IGNORED",UsageEventFilter.fromLog("D","KapiA11y","事件 com.tencent.mm：忽略被覆盖窗口的页面状态 eventWindow=12",null)!!.name)
    }
}
