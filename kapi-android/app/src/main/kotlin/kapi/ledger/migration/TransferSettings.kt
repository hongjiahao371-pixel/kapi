package kapi.ledger.migration

import java.io.*
import kapi.ledger.KapiApp
import kapi.core.llm.LlmConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/** Explicit local allowlist. Never copy privacy consent, device keystores,
 * notification actions or a cached authorization bit from preferences. */
internal object TransferSettings {
    private val names = setOf("kapi_auto", "guizhang_books", "kapi_sync", "nas_tls_transport",
        "guizhang_family", "guizhang_purchase", "import-category-mapping-v1", "app-updates")
    private val cursor = Regex("family_sync_[0-9a-f]{24}")

    fun encode(app: KapiApp): ByteArray {
        val bytes = ByteArrayOutputStream()
        val c = app.container
        val all = names + c.familyLinks.state.value.shared.map { "family_sync_" + it.namespaceId }
        c.autoBookStore.preserveEntryPolicy()
        DataOutputStream(bytes).use { out ->
            out.blob(c.proStore.exportRights().toByteArray())
            val model = c.llmStore.load()
            out.blob(Json.encodeToString(model.copy(baseUrl=model.baseUrl.trim(),model=model.model.trim(),apiKey=model.apiKey.trim())).toByteArray())
            out.writeInt(all.size)
            for (name in all.sorted()) {
                out.writeUTF(name)
                val entries = app.getSharedPreferences(name,0).all
                    .filterKeys { name != "app-updates" || it == "auto" }
                out.writeInt(entries.size)
                for ((k,v) in entries.toSortedMap()) {
                    out.writeUTF(k)
                    when (v) {
                        is String -> { out.writeByte(0); out.blob(v.toByteArray()) }
                        is Boolean -> { out.writeByte(1); out.writeBoolean(v) }
                        is Int -> { out.writeByte(2); out.writeInt(v) }
                        is Long -> { out.writeByte(3); out.writeLong(v) }
                        is Float -> { out.writeByte(4); out.writeFloat(v) }
                        is Set<*> -> {
                            out.writeByte(5); out.writeInt(v.size)
                            v.map { it as String }.sorted().forEach(out::writeUTF)
                        }
                        else -> error("preference type")
                    }
                }
            }
        }
        return bytes.toByteArray()
    }

    fun apply(app: KapiApp, bytes: ByteArray) {
        val input = DataInputStream(bytes.inputStream())
        val rights = input.blob().decodeToString()
        val config = Json.decodeFromString<LlmConfig>(input.blob().decodeToString())
        fun count() = input.readInt().also { require(it in 0..100000) }
        val seen = mutableSetOf<String>()
        repeat(count()) {
            val name = input.readUTF()
            require(seen.add(name) && (name in names || cursor.matches(name)))
            val prefs = app.getSharedPreferences(name,0)
            val edit = prefs.edit().clear()
            repeat(count()) {
                val k = input.readUTF()
                when(input.readUnsignedByte()) {
                    0 -> edit.putString(k, input.blob().decodeToString())
                    1 -> edit.putBoolean(k, input.readBoolean())
                    2 -> edit.putInt(k, input.readInt())
                    3 -> edit.putLong(k, input.readLong())
                    4 -> edit.putFloat(k, input.readFloat())
                    5 -> edit.putStringSet(k, List(count()) {input.readUTF()}.toSet())
                    else -> error("preference type")
                }
            }
            check(edit.commit())
        }
        require(seen.containsAll(names) && input.read() == -1)
        app.container.llmStore.receiveSettings(config)
        app.container.proStore.receiveRights(rights)
    }
}
