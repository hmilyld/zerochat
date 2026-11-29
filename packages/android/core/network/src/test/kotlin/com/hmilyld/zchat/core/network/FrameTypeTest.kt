package com.hmilyld.zchat.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTypeTest {

    @Test
    fun `wire codes match protocol spec`() {
        assertEquals(0x01, FrameType.HELLO.code)
        assertEquals(0x10, FrameType.KEY_INIT.code)
        assertEquals(0x20, FrameType.TEXT.code)
        assertEquals(0x21, FrameType.IMAGE.code)
        assertEquals(0x40, FrameType.BYE.code)
        assertEquals(0x52, FrameType.ROOM_CLOSED.code)
        assertEquals(0x7F, FrameType.ERROR.code)
    }

    @Test
    fun `codes are unique`() {
        val codes = FrameType.entries.map { it.code }
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun `unknown code is rejected instead of guessed`() {
        assertNull(FrameType.fromCode(0x00))
        assertNull(FrameType.fromCode(0x99))
        assertTrue(FrameType.entries.all { FrameType.fromCode(it.code) == it })
    }
}
