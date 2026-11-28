package com.hmilyld.zchat.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class CompressedImage(
    val bytes: ByteArray,
    val mime: String,
    val width: Int,
    val height: Int,
)

/**
 * 选图 → 解码 → 缩放 → WebP 压缩。
 *
 * 上限与协议严格对齐：`IMAGE` 明文最多 512 KiB（`docs/PROTOCOL.md` §4）。
 * 这里留一点头部空间，避免 mime/宽高字段把总量顶出上限。
 */
object ImageCompressor {

    private const val MAX_PAYLOAD_BYTES = 500 * 1024
    private const val MAX_DIMENSION = 1600
    private const val MIN_QUALITY = 40

    suspend fun compress(context: Context, uri: Uri): CompressedImage? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return@withContext null

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return@withContext null

        val scaled = scaleToFit(decoded)
        if (scaled !== decoded) decoded.recycle()

        var quality = 80
        var bytes = encode(scaled, quality)
        while (bytes.size > MAX_PAYLOAD_BYTES && quality > MIN_QUALITY) {
            quality -= 10
            bytes = encode(scaled, quality)
        }

        if (bytes.size > MAX_PAYLOAD_BYTES) {
            scaled.recycle()
            return@withContext null
        }

        val result = CompressedImage(
            bytes = bytes,
            mime = "image/webp",
            width = scaled.width,
            height = scaled.height,
        )
        scaled.recycle()
        result
    }

    private fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= MAX_DIMENSION) sample *= 2
        return sample
    }

    private fun scaleToFit(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_DIMENSION) return bitmap
        val ratio = MAX_DIMENSION.toFloat() / longest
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
