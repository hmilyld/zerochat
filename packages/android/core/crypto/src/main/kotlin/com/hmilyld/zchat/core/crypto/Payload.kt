package com.hmilyld.zchat.core.crypto

import java.nio.charset.StandardCharsets

/**
 * 明文封装（`docs/PROTOCOL.md` §4.1）。图片头是类型化的，不再靠
 * `IMAGE:` 前缀 + `\0` 扫描解析。
 */
object Payload {

    private val ALLOWED_IMAGE_MIME = setOf("image/jpeg", "image/webp", "image/png")

    sealed interface Decoded {
        data class Text(val text: String) : Decoded
        class Image(
            val mime: String,
            val width: Int,
            val height: Int,
            val bytes: ByteArray,
        ) : Decoded

        class File(
            val name: String,
            val mime: String,
            val bytes: ByteArray,
        ) : Decoded
    }

    fun encodeText(text: String): ByteArray {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= Zc1.MAX_TEXT_BYTES) {
            "text exceeds ${Zc1.MAX_TEXT_BYTES} bytes"
        }
        return bytes
    }

    fun decodeText(bytes: ByteArray): String {
        require(bytes.size <= Zc1.MAX_TEXT_BYTES) { "text frame too large" }
        return String(bytes, StandardCharsets.UTF_8)
    }

    fun encodeImage(mime: String, width: Int, height: Int, bytes: ByteArray): ByteArray {
        require(mime in ALLOWED_IMAGE_MIME) { "unsupported mime: $mime" }
        val mimeBytes = mime.toByteArray(StandardCharsets.US_ASCII)
        require(mimeBytes.size <= 255) { "mime too long" }
        require(width in 0..0xFFFF && height in 0..0xFFFF) { "invalid dimensions" }

        val total = 1 + mimeBytes.size + 2 + 2 + bytes.size
        require(total <= Zc1.MAX_IMAGE_BYTES) {
            "image plaintext exceeds ${Zc1.MAX_IMAGE_BYTES} bytes"
        }

        val out = ByteArray(total)
        var offset = 0
        out[offset++] = mimeBytes.size.toByte()
        mimeBytes.copyInto(out, offset); offset += mimeBytes.size
        out[offset++] = (width ushr 8).toByte()
        out[offset++] = width.toByte()
        out[offset++] = (height ushr 8).toByte()
        out[offset++] = height.toByte()
        bytes.copyInto(out, offset)
        return out
    }

    fun encodeFile(name: String, mime: String, bytes: ByteArray): ByteArray {
        val safeName = name.take(120).toByteArray(StandardCharsets.UTF_8).let {
            if (it.size <= 255) it else it.copyOf(255)
        }
        val mimeBytes = mime.ifEmpty { "application/octet-stream" }
            .toByteArray(StandardCharsets.US_ASCII)
        require(mimeBytes.size <= 255) { "mime too long" }

        val total = 1 + safeName.size + 1 + mimeBytes.size + bytes.size
        require(total <= Zc1.MAX_FILE_BYTES) { "file plaintext exceeds ${Zc1.MAX_FILE_BYTES} bytes" }

        val out = ByteArray(total)
        var offset = 0
        out[offset++] = safeName.size.toByte()
        safeName.copyInto(out, offset); offset += safeName.size
        out[offset++] = mimeBytes.size.toByte()
        mimeBytes.copyInto(out, offset); offset += mimeBytes.size
        bytes.copyInto(out, offset)
        return out
    }

    fun decodeFile(bytes: ByteArray): Decoded.File {
        require(bytes.size >= 2) { "empty file payload" }
        val nameLen = bytes[0].toInt() and 0xFF
        require(nameLen in 1..(bytes.size - 2)) { "invalid name length" }
        var offset = 1
        val name = String(bytes, offset, nameLen, StandardCharsets.UTF_8)
        offset += nameLen

        val mimeLen = bytes[offset].toInt() and 0xFF
        offset += 1
        require(mimeLen in 1..(bytes.size - offset)) { "invalid mime length" }
        val mime = String(bytes, offset, mimeLen, StandardCharsets.US_ASCII)
        offset += mimeLen

        return Decoded.File(name = name, mime = mime, bytes = bytes.copyOfRange(offset, bytes.size))
    }

    fun decodeImage(bytes: ByteArray): Decoded.Image {
        require(bytes.isNotEmpty()) { "empty image payload" }
        val mimeLen = bytes[0].toInt() and 0xFF
        require(mimeLen in 1..(bytes.size - 5)) { "invalid mime length" }
        var offset = 1
        val mime = String(bytes, offset, mimeLen, StandardCharsets.US_ASCII)
        require(mime in ALLOWED_IMAGE_MIME) { "unsupported mime: $mime" }
        offset += mimeLen

        val width = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
        offset += 2
        val height = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
        offset += 2

        val imageBytes = bytes.copyOfRange(offset, bytes.size)
        return Decoded.Image(mime = mime, width = width, height = height, bytes = imageBytes)
    }
}
