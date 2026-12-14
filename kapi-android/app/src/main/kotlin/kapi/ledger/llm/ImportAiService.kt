package kapi.ledger.llm

import kapi.core.io.AiImportAnalysis
import kapi.core.llm.LlmConfig
import kotlinx.coroutines.CancellationException

/** Advice never edits the preview or ledger. Only an explicit review can adopt it. */
class ImportAiService(private val client:LlmClient) {
    data class Result(val suggestions:List<AiImportAnalysis.Suggestion>,val attempted:Set<Int>,val error:String?=null)
    suspend fun analyze(plan:AiImportAnalysis.Plan,config:LlmConfig,onProgress:(Int,Int)->Unit):Result {
        val advice=mutableListOf<AiImportAnalysis.Suggestion>();val attempted=hashSetOf<Int>();var done=0
        onProgress(0,plan.coveredRows)
        for(batch in plan.batches) {
            try {
                advice+=client.analyzeImport(config,batch)
                attempted+=batch.groups.flatMap {it.members};done+=batch.groups.sumOf {it.members.size}
                onProgress(done,plan.coveredRows)
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {return Result(advice,attempted,e.message ?: "AI 分析未完成，可继续使用本地匹配")}
        }
        return Result(advice,attempted)
    }
}
