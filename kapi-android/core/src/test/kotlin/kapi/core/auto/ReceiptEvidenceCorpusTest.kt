package kapi.core.auto

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Shared, fixed expectations plus layout transformations; no production-rule-generated oracle. */
class ReceiptEvidenceCorpusTest {
    @Test fun corpusAndLayoutVariantsAgreeAcrossNativeAndOcrDecisions() {
        val corpus=Json.parseToJsonElement(checkNotNull(javaClass.getResourceAsStream("/receipt-corpus-v1.json")).bufferedReader().readText()).jsonObject
        for(c in corpus.getValue("cases").jsonArray.map {it.jsonObject}) {
            val id=c.getValue("id").jsonPrimitive.content;val pkg=c.getValue("platform").jsonPrimitive.content
            val raw=c.getValue("text").jsonPrimitive.content;val verdict=c.getValue("verdict").jsonPrimitive.content
            val variants=listOf(raw,raw.lines().reversed().joinToString("\n"),raw.lines().flatMap {listOf(it,it)}.joinToString("\n"),raw.lines().joinToString("\n") {line->
                val label=listOf("商户全称","当前状态","交易状态","支付时间","支付方式","付款方式","交易单号","转账时间","转账单号").firstOrNull {line.startsWith(it+" ")}
                if(label==null)line else label+"："+line.drop(label.length+1)
            })
            for((index,text) in variants.withIndex()) {
                val e=ReceiptEvidence.evaluate(pkg,text)
                assertEquals("$id variant=$index reason=${e.reason}",verdict,e.verdict.name)
                c["amountMinor"]?.jsonPrimitive?.long?.let {assertEquals("$id variant=$index",it,e.parsed?.best?.amountMinor)}
                c["direction"]?.jsonPrimitive?.content?.let {assertEquals("$id variant=$index",it,e.parsed?.direction?.name)}
                c["reviewFields"]?.jsonArray?.forEach {assertTrue(id,ReceiptEvidence.Field.valueOf(it.jsonPrimitive.content) in e.reviewFields)}
                assertEquals(id,e.canPrompt,WalletPageRules.evaluate(pkg,text).verdict==PaymentGate.Verdict.LooksLikePayment)
                assertEquals("$id OCR variant=$index",e.canPrompt,WalletOcrPolicy.acceptedForWindow(pkg,"WalletOrderInfoUI",text,text)!=null)
                if(e.canPrompt)assertNull("$id gallery must not prompt",WalletOcrPolicy.acceptedForWindow(pkg,"ImageGalleryUI","",text,true))
            }
        }
    }
}
