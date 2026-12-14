package kapi.ledger.diagnostics

import java.io.File

/** Two bounded private files; no database, screenshot, preferences or system log collection. */
internal class DiagnosticJournal(private val directory: File, private val limit: Int = 512 * 1024) {
    private var nextExpiryCheck = 0L
    private val current get() = File(directory, "events.log")
    private val previous get() = File(directory, "previous.log")
    @Synchronized fun append(line: String) {
        directory.mkdirs()
        expire()
        val bytes = (line.take(16_000) + "\n").toByteArray(Charsets.UTF_8).take(limit).toByteArray()
        if (current.length() + bytes.size > limit) {
            previous.delete()
            check(current.renameTo(previous)) { "diagnostic rotation failed" }
        }
        current.appendBytes(bytes)
    }
    @Synchronized fun read(): String {
        expire(force = true)
        return listOf(previous, current).filter { it.isFile }.joinToString("\n") { it.readText() }
    }
    @Synchronized fun clear() { current.delete(); previous.delete() }
    private fun expire(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now < nextExpiryCheck) return
        nextExpiryCheck = now + 60 * 60 * 1000L
        val cutoff = now - 7 * 24 * 60 * 60 * 1000L
        for (file in listOf(previous, current).filter { it.isFile }) {
            if (file.lastModified() < cutoff) { file.delete(); continue }
            fun timestamp(line: String): Long? {
                if (!Regex("^\\d{4}-\\d{2}-\\d{2}T\\S+ [DIWE]/").containsMatchIn(line)) return null
                return runCatching { java.time.Instant.parse(line.substringBefore(' ')).toEpochMilli() }.getOrNull()
            }
            val oldest = file.bufferedReader().use { it.readLine()?.let(::timestamp) }
            if (oldest != null && oldest < cutoff) {
                var keep = false
                val retained = file.readLines().filter { line ->
                    timestamp(line)?.let { keep = it >= cutoff }
                    keep
                }
                if (retained.isEmpty()) file.delete() else file.writeText(retained.joinToString("\n", postfix="\n"))
            }
        }
    }
}
