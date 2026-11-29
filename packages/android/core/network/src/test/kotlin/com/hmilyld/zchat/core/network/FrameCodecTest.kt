package com.hmilyld.zchat.core.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FrameCodecTest {

    @Test
    fun `round trips a frame with payload`() {
        val frame = Frame(FrameType.KEY_INIT, ByteArray(32) { it.toByte() })
        val decoded = FrameCodec.decode(FrameCodec.encode(frame))
        assertEquals(FrameType.KEY_INIT, decoded.type)
        assertArrayEquals(frame.payload, decoded.payload)
    }

    @Test
    fun `round trips an empty payload`() {
        val decoded = FrameCodec.decode(FrameCodec.encode(Frame(FrameType.TYPING, ByteArray(0))))
        assertEquals(FrameType.TYPING, decoded.type)
        assertEquals(0, decoded.payload.size)
    }

    @Test
    fun `hello advertises version 1 as both minimum and current`() {
        val hello = FrameCodec.hello()
        assertEquals(FrameType.HELLO, hello.type)
        assertArrayEquals(byteArrayOf(1, 1), hello.payload)
    }

    @Test
    fun `rejects an unknown version instead of guessing`() {
        val bytes = FrameCodec.encode(Frame(FrameType.TEXT, ByteArray(1)))
        bytes[0] = 2
        assertThrows(ProtocolViolation::class.java) { FrameCodec.decode(bytes) }
    }

    @Test
    fun `rejects an unknown frame type`() {
        assertThrows(ProtocolViolation::class.java) {
            FrameCodec.decode(byteArrayOf(1, 0x66))
        }
    }

    @Test
    fun `rejects a frame shorter than the header`() {
        assertThrows(ProtocolViolation::class.java) {
            FrameCodec.decode(byteArrayOf(1))
        }
    }

    @Test
    fun `refuses to encode beyond the wire limit`() {
        assertThrows(IllegalArgumentException::class.java) {
            FrameCodec.encode(Frame(FrameType.IMAGE, ByteArray(FrameCodec.MAX_FRAME_BYTES)))
        }
    }
}
