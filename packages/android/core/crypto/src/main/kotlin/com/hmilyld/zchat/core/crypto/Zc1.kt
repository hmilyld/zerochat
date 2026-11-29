package com.hmilyld.zchat.core.crypto

import java.util.Locale

/**
 * ZC/1 协议的固定常量。每个值都对应 `docs/PROTOCOL.md` 的一处规定，
 * 改动必须同时改文档并升协议版本，否则与 relay 端不兼容。
 */
object Zc1 {

    /** 帧首字节的协议版本。 */
    const val VERSION: Byte = 1

    /** 握手转录前缀。 */
    const val HANDSHAKE_LABEL = "ZC/1"

    /** HKDF-Expand 的 info 标签，逐字节敏感。 */
    const val INFO_KEY_A2B = "ZC/1 k a2b"
    const val INFO_KEY_B2A = "ZC/1 k b2a"
    const val INFO_CONFIRM_A = "ZC/1 confirm a"
    const val INFO_CONFIRM_B = "ZC/1 confirm b"
    const val INFO_SAS = "ZC/1 sas"

    /** key confirmation 的消息前缀（不是 HKDF info）。 */
    const val CONFIRM_LABEL_A = "confirm a"
    const val CONFIRM_LABEL_B = "confirm b"

    const val AES_KEY_LEN = 32
    const val NONCE_LEN = 12
    const val GCM_TAG_LEN = 16

    /** SAS 取值模数：6 位十进制。 */
    const val SAS_MODULUS = 1_000_000

    /**
     * AEAD 的 AAD 类型字节，与 `:core:network` 的 FrameType 编号一致
     * （`FrameType.TEXT.code` / `FrameType.IMAGE.code`）。两个模块由测试交叉校验。
     */
    const val TYPE_TEXT: Byte = 0x20
    const val TYPE_IMAGE: Byte = 0x21
    const val TYPE_FILE: Byte = 0x22

    /** 明文上限，见 `docs/PROTOCOL.md` §4。 */
    const val MAX_TEXT_BYTES = 32 * 1024
    const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    const val MAX_FILE_BYTES = 10 * 1024 * 1024

    /** 把 0..999_999 渲染成 6 位、左侧补零的字符串。 */
    fun formatSas(value: Int): String = String.format(Locale.ROOT, "%06d", value)
}
