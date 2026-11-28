package com.hmilyld.zchat.core.network

/** 服务端 ERROR 帧的错误码（`docs/PROTOCOL.md` §6）。 */
object ErrorCodes {
    const val ROOM_NOT_FOUND = 0x0001
    const val ROOM_FULL = 0x0002
    const val ROOM_EXPIRED = 0x0003
    const val BAD_TICKET = 0x0004
    const val RATE_LIMITED = 0x0005
    const val PROTOCOL = 0x0006
    const val HANDSHAKE_FAILED = 0x0007
    const val HANDSHAKE_TIMEOUT = 0x0008
    const val SEQ_REPLAY = 0x0009
    const val MSG_TOO_LARGE = 0x000a
    const val UNSUPPORTED_VERSION = 0x000b
    const val SESSION_RESET = 0x000c
    const val SERVER_BUSY = 0x000d
}

/** ERROR 帧 payload: `code:2 retryAfterSec:2`（大端）。 */
fun Frame.errorCode(): Int {
    if (payload.size < 2) return ErrorCodes.PROTOCOL
    return ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
}

fun Frame.retryAfterSec(): Int {
    if (payload.size < 4) return 0
    return ((payload[2].toInt() and 0xFF) shl 8) or (payload[3].toInt() and 0xFF)
}
