package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.network.CreatedRoom
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import com.hmilyld.zchat.core.network.JoinedRoom
import com.hmilyld.zchat.core.network.RelayFailure
import com.hmilyld.zchat.core.network.RoomGateway
import com.hmilyld.zchat.core.network.RoomResult
import com.hmilyld.zchat.core.network.RoomTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 16 字节 0x00..0x0F 的 base64url（无填充），供房间码解码使用。 */
private const val ROOM_ID = "AAECAwQFBgcICQoLDA0ODw"

@OptIn(ExperimentalCoroutinesApi::class)
class RoomRepositoryTest {

    private class FakeGateway(
        private val create: RoomResult<CreatedRoom>,
        private val join: RoomResult<JoinedRoom> = RoomResult.Err(RelayFailure.ROOM_NOT_FOUND),
    ) : RoomGateway {
        override suspend fun createRoom(): RoomResult<CreatedRoom> = create
        override suspend fun joinRoom(code: String): RoomResult<JoinedRoom> = join
    }

    private class FakeTransport : RoomTransport {
        private val inbound = Channel<Frame>(Channel.UNLIMITED)
        val sent = mutableListOf<Frame>()
        var connectedTicket: String? = null
        var closed = false

        override fun connectResume(token: String): Flow<Frame> = connect(token)

        override fun connect(ticket: String): Flow<Frame> {
            connectedTicket = ticket
            closed = false
            return inbound.receiveAsFlow()
        }

        override fun send(frame: Frame) {
            sent += frame
        }

        override fun close() {
            closed = true
        }

        fun emit(frame: Frame) {
            inbound.trySend(frame)
        }

        /** 模拟服务器关闭连接：采集流结束，重连循环随之退出。 */
        fun finish() {
            inbound.close()
        }
    }

    private val created = CreatedRoom(
        code = "48213907",
        roomId = ROOM_ID,
        ticket = "ticket-a",
        expiresAt = 1_000L,
    )

    @Test
    fun `create waits for peer then hands over to the handshake`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)

        repo.createRoom()
        runCurrent()

        assertEquals(SessionState.WaitingForPeer("48213907", 1_000L), repo.state.value)
        assertEquals("ticket-a", transport.connectedTicket)

        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 0)))
        runCurrent()
        assertEquals(SessionState.WaitingForPeer("48213907", 1_000L), repo.state.value)

        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()
        assertEquals(SessionState.Handshaking, repo.state.value)

        transport.emit(Frame(FrameType.ROOM_CLOSED, byteArrayOf(3)))
        runCurrent()
        assertEquals(SessionState.Closed, repo.state.value)
    }

    @Test
    fun `peer grace and idle deadlines drive the countdown`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(
            FakeGateway(RoomResult.Ok(created.copy(graceMs = 300_000, idleMs = 600_000))),
            transport,
            backgroundScope,
        )

        repo.createRoom()
        runCurrent()
        assertNull(repo.deadline.value)

        // 对端在线：空闲计时开始。
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()
        assertEquals(RoomDeadlineKind.IDLE, repo.deadline.value?.kind)

        // 对端掉线：切换为宽限倒计时。
        transport.emit(Frame(FrameType.PEER_LEFT, byteArrayOf(1, 2)))
        runCurrent()
        assertEquals(RoomDeadlineKind.PEER_GRACE, repo.deadline.value?.kind)

        // 对端回来：宽限取消，空闲重新计时。
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()
        assertEquals(RoomDeadlineKind.IDLE, repo.deadline.value?.kind)

        transport.emit(Frame(FrameType.ROOM_CLOSED, byteArrayOf(3)))
        runCurrent()
        assertNull(repo.deadline.value)
    }

    @Test
    fun `joining a full room surfaces the reason instead of retrying`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(
            FakeGateway(RoomResult.Err(RelayFailure.ROOM_NOT_FOUND), RoomResult.Err(RelayFailure.ROOM_FULL)),
            transport,
            backgroundScope,
        )

        repo.joinRoom("12345678")
        runCurrent()

        assertEquals(SessionState.Failed(FailureReason.ROOM_FULL), repo.state.value)
        assertEquals(null, transport.connectedTicket)
    }

    @Test
    fun `session reset discards the old channel and starts a fresh handshake`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)

        repo.createRoom()
        runCurrent()
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()
        assertEquals(1, transport.sent.count { it.type == FrameType.KEY_INIT })

        transport.emit(Frame(FrameType.SESSION_RESET, ByteArray(0)))
        runCurrent()
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()

        assertEquals(2, transport.sent.count { it.type == FrameType.KEY_INIT })
    }

    @Test
    fun `peer disappears and the room keeps waiting for a reconnect`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)

        repo.createRoom()
        runCurrent()
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()
        transport.emit(Frame(FrameType.PEER_LEFT, byteArrayOf(1, 2)))
        runCurrent()

        assertEquals(SessionState.WaitingForPeer("48213907", 1_000L), repo.state.value)
    }

    @Test
    fun `protocol frames are forwarded while control frames are consumed`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)
        repo.createRoom()
        runCurrent()

        val received = mutableListOf<Frame>()
        backgroundScope.launch { repo.frames.collect { received += it } }
        runCurrent()

        val text = Frame(FrameType.TYPING, byteArrayOf(9, 9, 9))
        transport.emit(text)
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()

        assertEquals(1, received.size)
        assertEquals(text, received.single())
    }

    @Test
    fun `server error frames map back to a failure reason`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)
        repo.createRoom()
        runCurrent()

        // ERROR(ROOM_FULL, retryAfter = 7)
        transport.emit(Frame(FrameType.ERROR, byteArrayOf(0x00, 0x02, 0x00, 0x07)))
        runCurrent()

        assertEquals(SessionState.Failed(FailureReason.ROOM_FULL), repo.state.value)
    }

    @Test
    fun `a peer rejoining with the code restarts the handshake`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)

        repo.createRoom()
        runCurrent()
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()
        assertEquals(1, transport.sent.count { it.type == FrameType.KEY_INIT })

        // 对端掉线：通道被销毁，房间回到等待。
        transport.emit(Frame(FrameType.PEER_LEFT, byteArrayOf(1, 2)))
        runCurrent()
        assertEquals(SessionState.WaitingForPeer("48213907", 1_000L), repo.state.value)

        // 对端用同一个码重进：服务端只补发 PEER_JOINED，seat A 必须重新发起握手。
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()

        assertEquals(SessionState.Handshaking, repo.state.value)
        assertEquals(2, transport.sent.count { it.type == FrameType.KEY_INIT })
    }

    @Test
    fun `a duplicate peer joined notice does not restart a live handshake`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)

        repo.createRoom()
        runCurrent()
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()

        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()

        assertEquals(1, transport.sent.count { it.type == FrameType.KEY_INIT })
    }

    @Test
    fun `a lone resume discards the handshake it cannot finish`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)

        repo.createRoom()
        runCurrent()
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()
        assertEquals(1, transport.sent.count { it.type == FrameType.KEY_INIT })

        // 对端掉线后本端 resume：SESSION_RESET 立刻开了一轮只能发进空气的握手。
        transport.emit(Frame(FrameType.PEER_LEFT, byteArrayOf(1, 2)))
        runCurrent()
        transport.emit(Frame(FrameType.SESSION_RESET, ByteArray(0)))
        runCurrent()
        assertEquals(2, transport.sent.count { it.type == FrameType.KEY_INIT })

        // resume 完成时对端仍不在：这轮空握手必须被丢掉。
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 0)))
        runCurrent()
        assertEquals(SessionState.WaitingForPeer("48213907", 1_000L), repo.state.value)

        // 对端随后用码重进：必须从头发起新的握手，而不是被旧的 handshakeStarted 挡住。
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        runCurrent()

        assertEquals(SessionState.Handshaking, repo.state.value)
        assertEquals(3, transport.sent.count { it.type == FrameType.KEY_INIT })
    }

    @Test
    fun `leaving flushes the bye before tearing the connection down`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)
        repo.createRoom()
        runCurrent()

        repo.leave()
        runCurrent()

        // BYE 已交给写队列，但在服务器关闭连接之前不能 cancel，否则它会被丢掉。
        assertEquals(FrameType.BYE, transport.sent.single().type)
        assertFalse(transport.closed)
        assertEquals(SessionState.Closed, repo.state.value)

        transport.finish()
        runCurrent()

        assertTrue(transport.closed)
        assertEquals(SessionState.Closed, repo.state.value)
    }

    @Test
    fun `leaving does not hang when the server never closes the connection`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)
        repo.createRoom()
        runCurrent()

        repo.leave()
        runCurrent()
        assertFalse(transport.closed)

        advanceTimeBy(2_001)
        runCurrent()

        assertTrue(transport.closed)
        assertEquals(SessionState.Closed, repo.state.value)
    }

    @Test
    fun `frames in flight while leaving cannot revive the session`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)
        repo.createRoom()
        runCurrent()

        repo.leave()
        runCurrent()
        assertEquals(SessionState.Closed, repo.state.value)

        // 服务器销毁房间之前，对端或中继可能还有帧在路上。
        transport.emit(Frame(FrameType.PEER_JOINED, byteArrayOf(1)))
        transport.emit(Frame(FrameType.HELLO_OK, byteArrayOf(1, 0, 1)))
        runCurrent()

        assertEquals(SessionState.Closed, repo.state.value)

        transport.finish()
        runCurrent()
        assertEquals(SessionState.Closed, repo.state.value)
    }
}
