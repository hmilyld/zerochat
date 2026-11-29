package com.hmilyld.zchat.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 这些断言是"文档与实现没有漂移"的最小护栏：
 * 标签改一个字，HKDF 输出就完全不同，双端会静默连不上。
 */
class Zc1Test {

    @Test
    fun `handshake labels match protocol spec`() {
        assertEquals("ZC/1", Zc1.HANDSHAKE_LABEL)
        assertEquals("ZC/1 k a2b", Zc1.INFO_KEY_A2B)
        assertEquals("ZC/1 k b2a", Zc1.INFO_KEY_B2A)
        assertEquals("ZC/1 confirm a", Zc1.INFO_CONFIRM_A)
        assertEquals("ZC/1 confirm b", Zc1.INFO_CONFIRM_B)
        assertEquals("ZC/1 sas", Zc1.INFO_SAS)
    }

    @Test
    fun `sas is always six digits`() {
        assertEquals("000000", Zc1.formatSas(0))
        assertEquals("000042", Zc1.formatSas(42))
        assertEquals("999999", Zc1.formatSas(999_999))
    }

    @Test
    fun `wire sizes are the ones the protocol requires`() {
        assertEquals(32, Zc1.AES_KEY_LEN)
        assertEquals(12, Zc1.NONCE_LEN)
        assertEquals(16, Zc1.GCM_TAG_LEN)
        assertEquals(1, Zc1.VERSION.toInt())
    }
}
