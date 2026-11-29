package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.network.CreatedRoom
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import com.hmilyld.zchat.core.network.JoinedRoom
import com.hmilyld.zchat.core.network.RelayFailure
import com.hmilyld.zchat.core.network.RoomGateway
import com.hmilyld.zchat.core.network.RoomResult
import com.hmilyld.zchat.core.network.RoomTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
        private val inbound = MutableSharedFlow<Frame>(extraBufferCapacity = 16)
        val sent = mutableListOf<Frame>()
        var connectedTicket: String? = null
        var closed = false

        override fun connectResume(token: String): Flow<Frame> = connect(token)

        override fun connect(ticket: String): Flow<Frame> {
            connectedTicket = ticket
            return inbound.asSharedFlow()
        }

        override fun send(frame: Frame) {
            sent += frame
        }

        override fun close() {
            closed = true
        }

        fun emit(frame: Frame) {
            inbound.tryEmit(frame)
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
    fun `leaving sends a bye and closes`() = runTest {
        val transport = FakeTransport()
        val repo = RoomRepository(FakeGateway(RoomResult.Ok(created)), transport, backgroundScope)
        repo.createRoom()
        runCurrent()

        repo.leave()
        runCurrent()

        val frame = transport.sent.single()
        assertEquals(FrameType.BYE, frame.type)
        assertTrue(transport.closed)
        assertEquals(SessionState.Closed, repo.state.value)
    }
}
