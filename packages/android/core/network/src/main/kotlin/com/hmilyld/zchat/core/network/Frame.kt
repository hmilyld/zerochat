package com.hmilyld.zchat.core.network

/** 收到的字节不构成合法 ZC/1 帧。 */
class ProtocolViolation(message: String) : Exception(message)

data class Frame(
    val type: FrameType,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is Frame && type == other.type && payload.contentEquals(other.payload)

    override fun hashCode(): Int = 31 * type.hashCode() + payload.contentHashCode()
}

/**
 * ZC/1 帧编解码（`docs/PROTOCOL.md` §2）。
 *
 * 只做 `[version][type][payload]` 这一层，不解释 payload；
 * 加密语义在 `:core:crypto`，服务端控制帧由调用方按 type 分派。
 */
object FrameCodec {

    const val VERSION: Byte = 1

    /** 与服务端 `maxPayload` 保持一致。 */
    const val MAX_FRAME_BYTES = 12 shl 20

    private const val HEADER_BYTES = 2

    fun encode(frame: Frame): ByteArray {
        val total = HEADER_BYTES + frame.payload.size
        require(total <= MAX_FRAME_BYTES) { "frame too large: $total bytes" }
        val out = ByteArray(total)
        out[0] = VERSION
        out[1] = frame.type.code.toByte()
        frame.payload.copyInto(out, HEADER_BYTES)
        return out
    }

    fun decode(bytes: ByteArray): Frame {
        if (bytes.size < HEADER_BYTES) throw ProtocolViolation("frame shorter than header")
        if (bytes.size > MAX_FRAME_BYTES) throw ProtocolViolation("frame too large: ${bytes.size}")
        if (bytes[0] != VERSION) {
            throw ProtocolViolation("unsupported frame version ${bytes[0]}")
        }
        val type = FrameType.fromCode(bytes[1].toInt() and 0xFF)
            ?: throw ProtocolViolation("unknown frame type ${bytes[1]}")
        return Frame(type, bytes.copyOfRange(HEADER_BYTES, bytes.size))
    }

    /** `HELLO(minVersion=1, version=1)` */
    fun hello(): Frame = Frame(FrameType.HELLO, byteArrayOf(VERSION, VERSION))
}
