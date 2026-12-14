package kapi.core.llm

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class VisionApiTest {
    private fun config(url:String,model:String=" gemini-example ") = LlmConfig(url," sample-key ",model,false)
    @Test fun brokersFollowEndpointNotModel() {
        listOf("gemini-3.1-flash-lite","claude-example","gpt-example").forEach {
            val e=VisionApi.endpoint(config(" https://api.cakker.cn/v1/ ",it))
            assertEquals(VisionApi.Protocol.CHAT,e.protocol);assertEquals("https://api.cakker.cn/v1/chat/completions",e.url)
        }
    }
    @Test fun rootsPrefixesFullUrlsAndQueryArePreserved() {
        mapOf("https://example.com" to "https://example.com/v1/chat/completions",
            "https://example.com/compatible-mode/v1/" to "https://example.com/compatible-mode/v1/chat/completions",
            "https://example.com/v1/chat/completions/?region=a%2Fb" to "https://example.com/v1/chat/completions?region=a%2Fb",
            "https://generativelanguage.googleapis.com/v1beta/openai" to "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
        ).forEach { (a,b)->assertEquals(b,VisionApi.endpoint(config(a)).url) }
    }
    @Test fun nativeProtocolsAndExplicitBrokerPaths() {
        assertEquals("https://api.anthropic.com/v1/messages",VisionApi.endpoint(config("https://api.anthropic.com")).url)
        assertEquals(VisionApi.Protocol.CHAT,VisionApi.endpoint(config("https://api.anthropic.com/v1/chat/completions")).protocol)
        assertEquals(VisionApi.Protocol.CLAUDE,VisionApi.endpoint(config("https://broker.example/v1/messages")).protocol)
        assertEquals(VisionApi.Protocol.RESPONSES,VisionApi.endpoint(config("https://broker.example/v1/responses")).protocol)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-example:generateContent",VisionApi.endpoint(config("https://generativelanguage.googleapis.com")).url)
        assertEquals("https://broker.example/v1/models/gemini-example:generateContent?region=cn",VisionApi.endpoint(config("https://broker.example/v1/models/old:generateContent?region=cn")).url)
    }
    @Test fun invalidUrlsFailWithoutEchoingSecrets() {
        listOf("", "example.com/v1", "file:///tmp/a", "https://secret@example.com/v1", "https://example.com/#secret").forEach {
            assertTrue(runCatching{VisionApi.endpoint(config(it))}.isFailure)
        }
    }
    @Test fun chatPayloadAlwaysCarriesImageAndNoTemperature() {
        val r=VisionApi.request(config("https://broker.example/v1"),"sys","extract","aW1hZ2U=","image/png")
        assertEquals(mapOf("Authorization" to "Bearer sample-key"),r.headers)
        assertEquals(JsonPrimitive("gemini-example"),r.body["model"])
        assertNull(r.body["temperature"])
        assertTrue(r.body.toString().contains("data:image/png;base64,aW1hZ2U="))
        assertFalse(r.body.toString().contains("sample-key"))
    }
    @Test fun nativeAuthAndImagesHaveCorrectShape() {
        val claude=VisionApi.request(config("https://a.example/v1/messages"),"sys","extract","aW1hZ2U=")
        assertEquals("sample-key",claude.headers["x-api-key"]);assertNull(claude.headers["Authorization"])
        assertEquals("2023-06-01",claude.headers["anthropic-version"])
        assertTrue(claude.body.toString().contains("\"media_type\":\"image/jpeg\""))
        val google=VisionApi.request(config("https://a.example/v1/models/m:generateContent"),"sys","extract","aW1hZ2U=")
        assertEquals(mapOf("x-goog-api-key" to "sample-key"),google.headers)
        assertNull(google.body["model"]);assertNotNull(google.body["systemInstruction"])
        assertTrue(google.body.toString().contains("\"inline_data\""))
        val responses=VisionApi.request(config("https://a.example/v1/responses"),"sys","extract","aW1hZ2U=")
        assertEquals(JsonPrimitive(false),responses.body["store"])
        assertTrue(responses.body.toString().contains("\"input_image\""));assertNotNull(responses.body["max_output_tokens"])
    }
    @Test fun azureQueryAndKeyHeader() {
        val r=VisionApi.request(config("https://tenant.openai.azure.com/openai/deployments/vision/chat/completions?api-version=2024-10-21"),"","ping")
        assertTrue(r.endpoint.url.endsWith("?api-version=2024-10-21"))
        assertEquals(mapOf("api-key" to "sample-key"),r.headers)
    }
    @Test fun responseFormatsIgnoreThinkingAndTools() {
        assertEquals("ok",VisionApi.readContent("""{"choices":[{"message":{"content":"ok"}}]}""",VisionApi.Protocol.CHAT))
        assertEquals("ok",VisionApi.readContent("""{"choices":[{"message":{"content":[{"type":"text","text":"ok"},{"type":"thinking","text":"bad"}]}}]}""",VisionApi.Protocol.CHAT))
        assertEquals("ok",VisionApi.readContent("""{"content":[{"type":"thinking","thinking":"bad"},{"type":"text","text":"ok"}]}""",VisionApi.Protocol.CLAUDE))
        assertEquals("ok",VisionApi.readContent("""{"output":[{"type":"reasoning","content":[]},{"type":"message","content":[{"type":"output_text","text":"ok"}]}]}""",VisionApi.Protocol.RESPONSES))
        assertEquals("ok",VisionApi.readContent("""{"candidates":[{"content":{"parts":[{"text":"bad","thought":true},{"text":"ok"}]}}]}""",VisionApi.Protocol.GEMINI))
    }
    @Test fun malformedRefusalOrEmptyResponseIsNotSuccess() {
        listOf("<html>bad</html>","{}","{\"choices\":[{\"message\":{\"content\":null}}]}","{\"choices\":[{\"message\":{\"content\":false}}]}").forEach {
            assertNull(VisionApi.readContent(it,VisionApi.Protocol.CHAT))
        }
        assertNull(VisionApi.readContent("""{"output":[{"type":"message","content":[{"type":"refusal","refusal":"no"}]}]}""",VisionApi.Protocol.RESPONSES))
    }
    @Test fun retryOnlyExplicitTokenParameterRejection() {
        val error="""{"error":{"param":"max_tokens","message":"Unsupported parameter max_tokens: use max_completion_tokens"}}"""
        assertTrue(VisionApi.needsCompletionTokens(400,error,VisionApi.Protocol.CHAT))
        assertFalse(VisionApi.needsCompletionTokens(403,error,VisionApi.Protocol.CHAT))
        assertFalse(VisionApi.needsCompletionTokens(400,error,VisionApi.Protocol.CLAUDE))
        assertFalse(VisionApi.needsCompletionTokens(400,"""{"error":{"message":"Image unsupported"}}""",VisionApi.Protocol.CHAT))
        assertFalse(VisionApi.needsCompletionTokens(400,"not supported max_tokens max_completion_tokens",VisionApi.Protocol.CHAT))
    }
}
