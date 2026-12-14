package kapi.ledger.diagnostics

import android.os.SystemClock
import kapi.core.auto.CaptureTimeline
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Local-only trace metadata. Draft associations are bounded and never exported as raw IDs. */
object CaptureDiagnostics {
    private val timeline=CaptureTimeline(SystemClock::elapsedRealtime)
    private val drafts=linkedMapOf<String,String>()
    private val evidenceCounts=linkedMapOf<String,Long>()
    @Synchronized fun evidence(value:kapi.core.auto.ReceiptEvidence.Assessment,source:String) {
        require(source in setOf("NATIVE","OCR","PIPELINE"))
        val key=value.verdict.name+"/"+value.reason.name
        evidenceCounts[key]=(evidenceCounts[key] ?: 0)+1
        val platform=when(value.packageName){"com.tencent.mm"->"WECHAT";"com.eg.android.AlipayGphone"->"ALIPAY";"com.unionpay"->"UNIONPAY";else->"OTHER"}
        val verified=value.fields.count {it.value.confidence==kapi.core.auto.ReceiptEvidence.Confidence.VERIFIED}
        DiagnosticLog.d("ReceiptEvidence","platform=$platform source=$source decision=${value.verdict.name} reason=${value.reason.name} verified=$verified reviewCount=${value.reviewFields.size}")
    }
    fun begin():String = UUID.randomUUID().toString().also {mark(it,CaptureTimeline.Stage.STARTED)}
    fun mark(id:String?,stage:CaptureTimeline.Stage,reason:CaptureTimeline.Reason=CaptureTimeline.Reason.NONE) {
        if(id==null)return
        val e=timeline.record(id,stage,reason)
        DiagnosticLog.d("CaptureTrace","trace=${e.trace} stage=${stage.name} reason=${reason.name} elapsedMs=${e.elapsedMs}")
    }
    @Synchronized fun bind(draft:String,trace:String?) {
        if(trace==null)return
        drafts[draft]=trace;while(drafts.size>128)drafts.remove(drafts.keys.first())
    }
    @Synchronized fun trace(draft:String):String = drafts.getOrPut(draft){begin()}.also {
        while(drafts.size>128)drafts.remove(drafts.keys.first())
    }
    fun draft(id:String?,stage:CaptureTimeline.Stage,reason:CaptureTimeline.Reason=CaptureTimeline.Reason.NONE) {
        if(id!=null)mark(trace(id),stage,reason)
    }
    @Synchronized fun snapshot():String = JSONObject().put("schema",2).put("rules",kapi.core.auto.WalletPageRules.VERSION)
        .put("evidence_rules",kapi.core.auto.ReceiptEvidence.VERSION).put("assessment_counts",JSONObject(evidenceCounts.toMap()))
        .put("privacy","Local metadata only; no bill fields, original text, credentials or raw draft IDs")
        .put("counts",JSONObject(timeline.counts())).put("events",JSONArray(timeline.events().map {e->
            JSONObject().put("trace",e.trace).put("stage",e.stage.name).put("reason",e.reason.name).put("elapsed_ms",e.elapsedMs)
        })).toString(2)
    @Synchronized fun clear(){drafts.clear();timeline.clear();evidenceCounts.clear()}
}
