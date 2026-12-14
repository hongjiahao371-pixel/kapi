package kapi.core.auto

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CategoryDeepRegressionTest {
    @Test fun sharedDailyLifeAndAmbiguityCases() {
        val raw = javaClass.getResource("/category-cases.json")!!.readText()
        val results = mutableListOf<JsonObject>()
        val errors = mutableListOf<String>()
        for (row in Json.parseToJsonElement(raw).jsonArray) {
            val c = row.jsonObject
            val expected = (c["expected"] as JsonPrimitive).contentOrNull
            val actual = CategoryRules.classify(c["merchant"]!!.jsonPrimitive.content,
                c["raw"]!!.jsonPrimitive.content, c["income"]!!.jsonPrimitive.boolean)?.text
            results += buildJsonObject {
                put("name", c["name"]!!); put("expected", expected?.let(::JsonPrimitive) ?: JsonNull)
                put("actual", actual?.let(::JsonPrimitive) ?: JsonNull); put("correct", expected == actual)
            }
            if (expected != actual) errors += "${c["name"]!!.jsonPrimitive.content}: expected=$expected actual=$actual"
        }
        java.io.File("build/reports/category-scenario-audit.json").apply { parentFile.mkdirs() }
            .writeText(JsonArray(results).toString())
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }
}
