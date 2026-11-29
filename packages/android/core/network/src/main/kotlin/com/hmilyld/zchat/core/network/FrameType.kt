package com.hmilyld.zchat.core.network

/**
 * ZC/1 帧类型。编号来自 `docs/PROTOCOL.md` §2.1，属于线格式的一部分，不得重排。
 */
enum class FrameType(val code: Int) {
    HELLO(0x01),
    HELLO_OK(0x02),
    UNSUPPORTED_VERSION(0x03),

    KEY_INIT(0x10),
    KEY_RESP(0x11),
    KEY_CONFIRM(0x12),
    KEY_CONFIRMED(0x13),

    TEXT(0x20),
    IMAGE(0x21),
    FILE(0x22),
    TYPING(0x30),
    ACK(0x31),

    BYE(0x40),

    PEER_JOINED(0x50),
    PEER_LEFT(0x51),
    ROOM_CLOSED(0x52),
    SESSION_RESET(0x53),

    ERROR(0x7F),
    ;

    companion object {
        fun fromCode(code: Int): FrameType? = entries.firstOrNull { it.code == code }
    }
}
