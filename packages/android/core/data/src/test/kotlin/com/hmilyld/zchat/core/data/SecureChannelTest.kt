package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.crypto.Seat
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureChannelTest {

    private val roomId = ByteArray(16) { it.toByte() }

    @Test
    fun `handshake completes with matching sas and messages round trip`() {
        val toB = ArrayDeque<Frame>()
        val toA = ArrayDeque<Frame>()
        val a = SecureChannel(Seat.A, roomId) { toB.addLast(it) }
        val b = SecureChannel(Seat.B, roomId) { toA.addLast(it) }

        a.start()
        pump(a, b, toA, toB)

        assertTrue("A must be ready", a.isReady)
        assertTrue("B must be ready", b.isReady)
        assertEquals("both sides must show the same safety code", a.sas, b.sas)
        assertEquals(6, a.sas?.length)

        val fromA = a.sealText("hello 零聊")
        assertEquals("hello 零聊", b.openText(fromA.payload))

        val fromB = b.sealText("收到")
        assertEquals("收到", a.openText(fromB.payload))
    }

    @Test
    fun `images round trip with their typed header`() {
        val (a, b) = handshake()
        val bytes = ByteArray(96) { (it * 3).toByte() }

        val frame = a.sealImage("image/webp", 320, 240, bytes)
        val decoded = b.openImage(frame.payload)

        assertEquals("image/webp", decoded.mime)
        assertEquals(320, decoded.width)
        assertEquals(240, decoded.height)
        assertTrue(bytes.contentEquals(decoded.bytes))
    }

    @Test
    fun `each direction uses its own sequence, starting at zero`() {
        val (a, b) = handshake()
        val first = a.sealText("one")
        val second = a.sealText("two")
        assertEquals(0L, com.hmilyld.zchat.core.network.MessagePayload.seqOf(first.payload))
        assertEquals(1L, com.hmilyld.zchat.core.network.MessagePayload.seqOf(second.payload))
        // B 的方向独立计数
        assertEquals(0L, com.hmilyld.zchat.core.network.MessagePayload.seqOf(b.sealText("reply").payload))
    }

    @Test(expected = HandshakeFailure::class)
    fun `tampered confirmation tag aborts the handshake`() {
        val toB = ArrayDeque<Frame>()
        val toA = ArrayDeque<Frame>()
        val a = SecureChannel(Seat.A, roomId) { toB.addLast(it) }
        val b = SecureChannel(Seat.B, roomId) { toA.addLast(it) }

        a.start()
        b.onFrame(toB.removeFirst())
        a.onFrame(toA.removeFirst())

        val confirm = toB.removeFirst()
        assertEquals(FrameType.KEY_CONFIRM, confirm.type)
        confirm.payload[0] = (confirm.payload[0].toInt() xor 0x01).toByte()
        b.onFrame(confirm)
    }

    @Test(expected = HandshakeFailure::class)
    fun `messages are rejected before the handshake finishes`() {
        val a = SecureChannel(Seat.A, roomId) { }
        a.sealText("too early")
    }

    private fun handshake(): Pair<SecureChannel, SecureChannel> {
        val toB = ArrayDeque<Frame>()
        val toA = ArrayDeque<Frame>()
        val a = SecureChannel(Seat.A, roomId) { toB.addLast(it) }
        val b = SecureChannel(Seat.B, roomId) { toA.addLast(it) }
        a.start()
        pump(a, b, toA, toB)
        return a to b
    }

    private fun pump(
        a: SecureChannel,
        b: SecureChannel,
        toA: ArrayDeque<Frame>,
        toB: ArrayDeque<Frame>,
    ) {
        repeat(8) {
            while (toB.isNotEmpty()) b.onFrame(toB.removeFirst())
            while (toA.isNotEmpty()) a.onFrame(toA.removeFirst())
        }
    }
}
