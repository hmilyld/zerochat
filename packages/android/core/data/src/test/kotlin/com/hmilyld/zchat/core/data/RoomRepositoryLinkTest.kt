package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.network.CreatedRoom
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import com.hmilyld.zchat.core.network.JoinedRoom
import com.hmilyld.zchat.core.network.RoomGateway
import com.hmilyld.zchat.core.network.RoomResult
import com.hmilyld.zchat.core.network.RoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 两个仓库实例通过"直连"传输对接，走完整的房间 + 握手 + 消息链路。
 * relay 的真实行为已由 `RelayEndToEndTest` 覆盖，这里只验证客户端的编排。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomRepositoryLinkTest {

    private class LinkedTransport : RoomTransport {
        private val inbound = MutableSharedFlow<Frame>(extraBufferCapacity = 64)
        var peer: LinkedTransport? = null
        var closed = false

        override fun connectResume(token: String): Flow<Frame> = connect(token)

        override fun connect(ticket: String): Flow<Frame> = inbound.asSharedFlow()

        override fun send(frame: Frame) {
            peer?.inbound?.tryEmit(frame)
        }

        override fun close() {
            closed = true
        }

        fun emit(frame: Frame) = inbound.tryEmit(frame)
    }

    private class StaticGateway : RoomGateway {
        override suspend fun createRoom(): RoomResult<CreatedRoom> = RoomResult.Ok(
            CreatedRoom(code = CODE, roomId = ROOM_ID, ticket = "ticket-a", expiresAt = Long.MAX_VALUE),
        )

        override suspend fun joinRoom(code: String): RoomResult<JoinedRoom> = RoomResult.Ok(
            JoinedRoom(roomId = ROOM_ID, ticket = "ticket-b", expiresAt = Long.MAX_VALUE),
        )
    }

    @Test
    fun `both sides reach ready with the same safety code and exchange text`() = runTest {
        val transportA = LinkedTransport()
        val transportB = LinkedTransport()
        transportA.peer = transportB
        transportB.peer = transportA

        val gateway = StaticGateway()
        val a = RoomRepository(gateway, transportA, backgroundScope)
        val b = RoomRepository(gateway, transportB, backgroundScope)

        a.createRoom()
        runCurrent()
        transportA.emit(helloOk(seat = 0, peerPresent = false))
        runCurrent()

        b.joinRoom(CODE)
        runCurrent()
        transportB.emit(helloOk(seat = 1, peerPresent = true))
        runCurrent()

        transportA.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        repeat(20) { runCurrent() }

        val readyA = a.state.value
        val readyB = b.state.value
        assertTrue("A should be ready, was $readyA", readyA is SessionState.Ready)
        assertTrue("B should be ready, was $readyB", readyB is SessionState.Ready)
        assertEquals(
            "safety codes must match",
            (readyA as SessionState.Ready).sas,
            (readyB as SessionState.Ready).sas,
        )

        a.sendText("hello from A")
        repeat(4) { runCurrent() }

        val received = b.messages.value
        assertEquals(1, received.size)
        assertEquals("hello from A", received.single().text)
        assertTrue(!received.single().fromMe)

        b.sendText("hello from B")
        repeat(4) { runCurrent() }
        assertEquals("hello from B", a.messages.value.last().text)
        assertTrue(!a.messages.value.last().fromMe)

        // 发送方本地也要有一条
        assertEquals(2, a.messages.value.size)
        assertTrue(a.messages.value.first().fromMe)

        val picture = ByteArray(128) { (it * 2).toByte() }
        a.sendImage(picture, "image/webp", 200, 100)
        repeat(4) { runCurrent() }

        val receivedImage = b.messages.value.last()
        assertEquals("image/webp", receivedImage.imageMime)
        assertTrue(picture.contentEquals(receivedImage.image))

        // 超过 32 KiB 的文本只应该被丢掉，不能把会话打成 Failed。
        val beforeOversize = a.messages.value.size
        a.sendText("x".repeat(40_000))
        repeat(2) { runCurrent() }
        assertTrue(
            "session must survive an oversized message, was ${a.state.value}",
            a.state.value is SessionState.Ready,
        )
        assertEquals(beforeOversize, a.messages.value.size)
    }

    @Test
    fun `both sides re-handshake after the peer rejoins with the code`() = runTest {
        val transportA = LinkedTransport()
        val transportB = LinkedTransport()
        transportA.peer = transportB
        transportB.peer = transportA

        val gateway = StaticGateway()
        val a = RoomRepository(gateway, transportA, backgroundScope)
        val b = RoomRepository(gateway, transportB, backgroundScope)

        // 先完成一次正常握手。
        a.createRoom()
        runCurrent()
        transportA.emit(helloOk(seat = 0, peerPresent = false))
        runCurrent()
        b.joinRoom(CODE)
        runCurrent()
        transportB.emit(helloOk(seat = 1, peerPresent = true))
        runCurrent()
        transportA.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        repeat(20) { runCurrent() }
        assertTrue("A should be ready, was ${a.state.value}", a.state.value is SessionState.Ready)
        assertTrue("B should be ready, was ${b.state.value}", b.state.value is SessionState.Ready)

        // B 掉线，A 看到 PEER_LEFT；B 用同一个码重进。
        transportA.emit(Frame(FrameType.PEER_LEFT, byteArrayOf(1, 2)))
        runCurrent()
        assertTrue("A should be waiting, was ${a.state.value}", a.state.value is SessionState.WaitingForPeer)

        b.joinRoom(CODE)
        runCurrent()
        transportB.emit(helloOk(seat = 1, peerPresent = true))
        runCurrent()
        transportA.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        repeat(20) { runCurrent() }

        assertTrue("A should be ready again, was ${a.state.value}", a.state.value is SessionState.Ready)
        assertTrue("B should be ready again, was ${b.state.value}", b.state.value is SessionState.Ready)
        assertEquals(
            "safety codes must match after the rejoin",
            (a.state.value as SessionState.Ready).sas,
            (b.state.value as SessionState.Ready).sas,
        )

        a.sendText("after rejoin")
        repeat(4) { runCurrent() }
        assertEquals("after rejoin", b.messages.value.last().text)
    }

    private fun helloOk(seat: Int, peerPresent: Boolean): Frame =
        Frame(FrameType.HELLO_OK, byteArrayOf(1, seat.toByte(), if (peerPresent) 1 else 0))

    private companion object {
        const val CODE = "48213907"
        const val ROOM_ID = "AAECAwQFBgcICQoLDA0ODw"
    }
}
