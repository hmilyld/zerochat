package com.hmilyld.zchat.core.network

/**
 * `TEXT` / `IMAGE` 帧的 payload：`seq:8 || ciphertext`（`docs/PROTOCOL.md` §2.2）。
 * 把"序号在帧里、非在密文里"这条线格式集中在一处，避免两端各写一遍。
 */
object MessagePayload {

    const val SEQ_BYTES = 8

    fun encode(seq: Long, ciphertext: ByteArray): ByteArray {
        require(seq >= 0) { "sequence must be non-negative" }
        val out = ByteArray(SEQ_BYTES + ciphertext.size)
        for (i in 0 until SEQ_BYTES) {
            out[SEQ_BYTES - 1 - i] = ((seq ushr (8 * i)) and 0xFF).toByte()
        }
        ciphertext.copyInto(out, SEQ_BYTES)
        return out
    }

    fun seqOf(payload: ByteArray): Long {
        require(payload.size >= SEQ_BYTES) { "message payload shorter than sequence" }
        var value = 0L
        for (i in 0 until SEQ_BYTES) {
            value = (value shl 8) or (payload[i].toLong() and 0xFF)
        }
        return value
    }

    fun ciphertextOf(payload: ByteArray): ByteArray {
        require(payload.size > SEQ_BYTES) { "message payload carries no ciphertext" }
        return payload.copyOfRange(SEQ_BYTES, payload.size)
    }
}
