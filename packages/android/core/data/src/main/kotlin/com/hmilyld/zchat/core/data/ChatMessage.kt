package com.hmilyld.zchat.core.data

/** 一条已解密的消息。图片在 M4 加入（协议层已支持）。 */
data class ChatMessage(
    val id: String,
    val fromMe: Boolean,
    val text: String,
    val timestamp: Long,
)
