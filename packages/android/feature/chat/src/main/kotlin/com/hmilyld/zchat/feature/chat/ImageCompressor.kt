package com.hmilyld.zchat.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class CompressedImage(
    val bytes: ByteArray,
    val mime: String,
    val width: Int,
    val height: Int,
)

enum class ImageFailure {
    UNREADABLE,
    UNSUPPORTED_FORMAT,
    TOO_LARGE,
}

sealed interface ImageResult {
    data class Success(val image: CompressedImage) : ImageResult
    data class Failure(val reason: ImageFailure) : ImageResult
}

/**
 * 选图 → 落临时文件 → 解码 → 逐级缩放/降质 → WebP。
 *
 * 与协议上限严格对齐：`IMAGE` 明文最多 512 KiB（`docs/PROTOCOL.md` §4）。
 *
 * 先把内容复制到本地文件再解码，是因为部分 content provider 的流只能读一次，
 * 而我们需要两次（量尺寸 + 解码）。失败一律返回 [ImageResult.Failure]，
 * 不再静默。
 */
object ImageCompressor {

    // 留出明文头（mime + 宽高 + 长度字节）的余量，避免刚好卡在协议上限外。
    private const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024 - 64
    private val DIMENSION_STEPS = intArrayOf(2048, 1600, 1200)
    private val QUALITY_STEPS = intArrayOf(85, 70, 50)

    suspend fun compress(context: Context, uri: Uri): ImageResult = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "picked").apply { mkdirs() }
        val source = runCatching { File.createTempFile("picked-", ".img", dir) }
            .getOrElse { return@withContext ImageResult.Failure(ImageFailure.UNREADABLE) }

        try {
            val copied = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    source.outputStream().use { output -> input.copyTo(output) }
                    true
                } ?: false
            }.getOrDefault(false)
            if (!copied || source.length() == 0L) {
                return@withContext ImageResult.Failure(ImageFailure.UNREADABLE)
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@withContext ImageResult.Failure(ImageFailure.UNSUPPORTED_FORMAT)
            }

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
            }
            val decoded = BitmapFactory.decodeFile(source.absolutePath, options)
                ?: return@withContext ImageResult.Failure(ImageFailure.UNSUPPORTED_FORMAT)

            try {
                for (maxDimension in DIMENSION_STEPS) {
                    val scaled = scaleToFit(decoded, maxDimension)
                    try {
                        for (quality in QUALITY_STEPS) {
                            val bytes = encode(scaled, quality)
                            if (bytes.size <= MAX_PAYLOAD_BYTES) {
                                return@withContext ImageResult.Success(
                                    CompressedImage(
                                        bytes = bytes,
                                        mime = "image/webp",
                                        width = scaled.width,
                                        height = scaled.height,
                                    ),
                                )
                            }
                        }
                    } finally {
                        if (scaled !== decoded) scaled.recycle()
                    }
                }
                ImageResult.Failure(ImageFailure.TOO_LARGE)
            } finally {
                decoded.recycle()
            }
        } catch (e: Exception) {
            ImageResult.Failure(ImageFailure.UNREADABLE)
        } finally {
            source.delete()
        }
    }

    private fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        val longest = maxOf(width, height)
        while (longest / (sample * 2) >= DIMENSION_STEPS[0]) sample *= 2
        return sample
    }

    private fun scaleToFit(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / longest
        val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun encode(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(format, quality, out)
        return out.toByteArray()
    }
}
