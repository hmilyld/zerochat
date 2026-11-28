package com.hmilyld.zchat.core.crypto

import java.security.MessageDigest

/** 私有字节工具：只在本模块与测试中使用。 */
internal object Bytes {

    fun concat(vararg parts: ByteArray): ByteArray {
        var total = 0
        for (part in parts) total += part.size
        val out = ByteArray(total)
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    /** 8 字节大端，协议里所有计数器/长度都用这个编码。 */
    fun longToBytes(value: Long): ByteArray {
        val out = ByteArray(8)
        for (i in 0 until 8) {
            out[7 - i] = ((value ushr (8 * i)) and 0xFF).toByte()
        }
        return out
    }

    fun bytesToLong(bytes: ByteArray, offset: Int = 0): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }

    fun u32ToLong(bytes: ByteArray): Long =
        ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)

    fun u32ToInt(bytes: ByteArray): Int = u32ToLong(bytes).toInt()

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "hex length must be even" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = ((HEX_INDEX[hex[i * 2].code] shl 4) or HEX_INDEX[hex[i * 2 + 1].code]).toByte()
        }
        return out
    }

    fun wipe(vararg arrays: ByteArray) {
        for (array in arrays) array.fill(0)
    }

    private const val HEX = "0123456789abcdef"

    private val HEX_INDEX = IntArray(128) { -1 }.also { table ->
        HEX.forEachIndexed { i, c -> table[c.code] = i }
        "ABCDEF".forEachIndexed { i, c -> table[c.code] = i + 10 }
    }
}
