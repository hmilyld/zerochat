package com.hmilyld.zchat.core.network

import com.hmilyld.zchat.core.crypto.Zc1
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 跨模块常量护栏：`Zc1.TYPE_*` 是 AEAD 的 AAD 类型字节，`FrameType.*.code` 是
 * 帧头类型字节，两者必须永远是同一个数，否则解密会以"tag mismatch"失败，
 * 而错误信息完全指向不了这里。
 */
class FrameTypeCryptoAlignmentTest {

    @Test
    fun `aad content types are the frame type codes`() {
        assertEquals(FrameType.TEXT.code, Zc1.TYPE_TEXT.toInt())
        assertEquals(FrameType.IMAGE.code, Zc1.TYPE_IMAGE.toInt())
    }
}
