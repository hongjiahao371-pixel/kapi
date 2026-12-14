package kapi.ledger.ui

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Save only a small reference in activity state; a full ledger can exceed the Bundle limit. */
internal object PendingDocumentExport {
    private fun directory(context: Context) = File(context.cacheDir, "document-exports")
    private fun file(context: Context, token: String): File {
        require(UUID.fromString(token).toString() == token) { "导出暂存标识无效，请重试" }
        return File(directory(context), "$token.export")
    }
    suspend fun stage(context: Context, text: String): String = withContext(Dispatchers.IO) {stage(context,text.toByteArray(Charsets.UTF_8))}
    suspend fun stage(context: Context, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val dir = directory(context)
        check(dir.isDirectory || dir.mkdirs()) { "无法暂存导出文件，请检查剩余空间" }
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val token = UUID.randomUUID().toString()
        val target = file(context, token)
        try { target.writeBytes(bytes) } catch (t: Throwable) { target.delete(); throw t }
        token
    }
    suspend fun write(context: Context, token: String, uri: Uri) = withContext(Dispatchers.IO) {
        val source = file(context, token)
        try {
            require(source.isFile) { "导出暂存已被清理，请重新导出" }
            requireNotNull(context.contentResolver.openOutputStream(uri)) { "这个位置写不进去，换一个试试" }.use { output ->
                source.inputStream().use { it.copyTo(output) }
            }
        } finally { source.delete() }
    }
    suspend fun discard(context: Context, token: String) = withContext(Dispatchers.IO) { file(context, token).delete(); Unit }
}
