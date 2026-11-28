package com.hmilyld.zchat.core.data

/** 一条已解密的消息。文本、图片、文件共用同一个序号空间（协议要求）。 */
data class ChatMessage(
    val id: String,
    val fromMe: Boolean,
    val text: String,
    val timestamp: Long,
    val image: ByteArray? = null,
    val imageMime: String? = null,
    val file: ByteArray? = null,
    val fileName: String? = null,
    val fileMime: String? = null,
    /** 出站消息的方向内序号，用于匹配对端的 ACK。 */
    val seq: Long? = null,
    /** 仅对出站消息有意义：对端已确认收到。 */
    val read: Boolean = false,
)
