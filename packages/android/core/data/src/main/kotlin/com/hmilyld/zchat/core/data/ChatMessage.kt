package com.hmilyld.zchat.core.data

/** 一条已解密的消息。文本与图片共用同一个序号空间（协议要求）。 */
data class ChatMessage(
    val id: String,
    val fromMe: Boolean,
    val text: String,
    val timestamp: Long,
    val image: ByteArray? = null,
    val imageMime: String? = null,
)
