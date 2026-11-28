package com.hmilyld.zchat.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** RFC 5869 附录 A.1，用于证明 HKDF 实现与规范一致（与 ZC/1 无关的独立基准）。 */
class HkdfTest {

    @Test
    fun `rfc5869 test case 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = Bytes.fromHex("000102030405060708090a0b0c")
        val info = Bytes.fromHex("f0f1f2f3f4f5f6f7f8f9")

        val prk = Hkdf.extract(salt, ikm)
        assertEquals(
            "077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5",
            Bytes.toHex(prk),
        )

        val okm = Hkdf.expand(prk, info, 42)
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865",
            Bytes.toHex(okm),
        )
    }

    @Test
    fun `empty salt is treated as zero salt`() {
        val ikm = ByteArray(16) { 0x01 }
        val withEmpty = Hkdf.extract(ByteArray(0), ikm)
        val withZeros = Hkdf.extract(ByteArray(32), ikm)
        assertArrayEquals(withZeros, withEmpty)
    }
}
