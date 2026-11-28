package com.hmilyld.zchat.feature.chat

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

sealed interface DocumentResult {
    data class Success(val name: String, val mime: String, val bytes: ByteArray) : DocumentResult
    data class Failure(val tooLarge: Boolean) : DocumentResult
}

/**
 * 读取用户选中的文档。上限由调用方传入（与协议 `MAX_FILE_BYTES` 同源），
 * 超限立刻中止，不会把大文件读进内存。
 */
object DocumentReader {

    suspend fun read(context: Context, uri: Uri, maxBytes: Int): DocumentResult =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val name = queryDisplayName(resolver, uri) ?: "file"
            val mime = resolver.getType(uri) ?: "application/octet-stream"

            try {
                val out = ByteArrayOutputStream()
                val stream = resolver.openInputStream(uri)
                    ?: return@withContext DocumentResult.Failure(tooLarge = false)

                stream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) {
                            return@withContext DocumentResult.Failure(tooLarge = true)
                        }
                        out.write(buffer, 0, read)
                    }
                }
                DocumentResult.Success(name = name, mime = mime, bytes = out.toByteArray())
            } catch (e: Exception) {
                DocumentResult.Failure(tooLarge = false)
            }
        }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}
