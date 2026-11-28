package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.crypto.Seat
import com.hmilyld.zchat.core.network.ErrorCodes
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import com.hmilyld.zchat.core.network.RelayFailure
import com.hmilyld.zchat.core.network.RoomGateway
import com.hmilyld.zchat.core.network.RoomResult
import com.hmilyld.zchat.core.network.RoomTransport
import com.hmilyld.zchat.core.network.errorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Base64
import java.util.UUID

/**
 * 房间生命周期 + 加密会话（M2 的房间状态机，M3 接入 ZC/1 握手与消息）。
 *
 * 职责边界：
 * - 房间层：建房 / 加入 / 状态迁移 / 退出销毁，一律以服务端为准；
 * - 会话层：`HELLO_OK` 拿到 seat 后建立 [SecureChannel]，驱动 X25519 握手；
 * - 消息层：`TEXT` 解密进 [messages]，发送时加密并带上单调序号；
 * - 其余帧原样抛给 [frames]，留给后续能力（图片、typing）。
 */
class RoomRepository(
    private val gateway: RoomGateway,
    private val transport: RoomTransport,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** 当前房间码，供 UI 展示；离开房间后清空。 */
    private val _code = MutableStateFlow<String?>(null)
    val code: StateFlow<String?> = _code.asStateFlow()

    /** 已解密的消息，按到达顺序。 */
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 64)
    val frames: SharedFlow<Frame> = _frames.asSharedFlow()

    private var collectJob: Job? = null
    private var roomCode: String? = null
    private var roomExpiresAt: Long = 0L
    private var roomIdBytes: ByteArray? = null
    private var seat: Seat? = null
    private var channel: SecureChannel? = null
    private var handshakeStarted = false

    fun createRoom() {
        collectJob?.cancel()
        resetSession()
        _state.value = SessionState.Creating
        scope.launch {
            when (val result = gateway.createRoom()) {
                is RoomResult.Ok -> {
                    val room = result.value
                    val roomId = decodeRoomId(room.roomId)
                    if (roomId == null) {
                        _state.value = SessionState.Failed(FailureReason.UNKNOWN)
                        return@launch
                    }
                    roomIdBytes = roomId
                    roomCode = room.code
                    _code.value = room.code
                    roomExpiresAt = room.expiresAt
                    _state.value = SessionState.WaitingForPeer(room.code, room.expiresAt)
                    listen(room.ticket)
                }
                is RoomResult.Err -> _state.value = SessionState.Failed(result.reason.toFailureReason())
            }
        }
    }

    fun joinRoom(code: String) {
        collectJob?.cancel()
        resetSession()
        _state.value = SessionState.Joining
        scope.launch {
            when (val result = gateway.joinRoom(code)) {
                is RoomResult.Ok -> {
                    val room = result.value
                    val roomId = decodeRoomId(room.roomId)
                    if (roomId == null) {
                        _state.value = SessionState.Failed(FailureReason.UNKNOWN)
                        return@launch
                    }
                    roomIdBytes = roomId
                    roomCode = code
                    _code.value = code
                    roomExpiresAt = room.expiresAt
                    listen(room.ticket)
                }
                is RoomResult.Err -> _state.value = SessionState.Failed(result.reason.toFailureReason())
            }
        }
    }

    /** 发送一条文本。未建立安全通道时静默丢弃（UI 已禁用输入）。 */
    fun sendText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val active = channel ?: return
        if (!active.isReady) return

        val frame = runCatching { active.sealText(trimmed) }.getOrElse {
            _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
            return
        }
        val sent = runCatching { transport.send(frame) }.isSuccess
        if (!sent) {
            _state.value = SessionState.Failed(FailureReason.NETWORK)
            return
        }
        appendMessage(fromMe = true, text = trimmed)
    }

    /** 发送 BYE 并断开。服务端收到后立即销毁房间并通知对端。 */
    fun leave() {
        scope.launch {
            runCatching { transport.send(Frame(FrameType.BYE, ByteArray(0))) }
            transport.close()
            collectJob?.cancel()
            resetSession()
            roomCode = null
            _code.value = null
            _state.value = SessionState.Closed
        }
    }

    fun dispose() {
        collectJob?.cancel()
        transport.close()
        resetSession()
    }

    private fun listen(ticket: String) {
        collectJob?.cancel()
        collectJob = scope.launch {
            try {
                transport.connect(ticket).collect(::onFrame)
                if (_state.value !is SessionState.Closed && _state.value !is SessionState.Failed) {
                    _state.value = SessionState.Closed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = SessionState.Failed(FailureReason.NETWORK)
            }
        }
    }

    private fun onFrame(frame: Frame) {
        when (frame.type) {
            FrameType.HELLO_OK -> onHelloOk(frame)

            FrameType.PEER_JOINED -> {
                _state.value = SessionState.Handshaking
                startHandshakeIfNeeded()
            }

            FrameType.KEY_INIT, FrameType.KEY_RESP, FrameType.KEY_CONFIRM, FrameType.KEY_CONFIRMED ->
                onHandshakeFrame(frame)

            FrameType.TEXT -> onTextFrame(frame)

            FrameType.PEER_LEFT -> {
                channel?.destroy()
                channel = null
                handshakeStarted = false
                val code = roomCode
                if (code != null) {
                    _state.value = SessionState.WaitingForPeer(code, roomExpiresAt)
                }
            }

            FrameType.ROOM_CLOSED -> {
                channel?.destroy()
                channel = null
                _state.value = SessionState.Closed
            }

            FrameType.ERROR -> _state.value = SessionState.Failed(frame.errorCode().toFailureReason())

            // IMAGE 在 M4 接入；先原样交给上层，避免静默丢弃。
            else -> _frames.tryEmit(frame)
        }
    }

    private fun onHelloOk(frame: Frame) {
        val seatValue = frame.payload.getOrNull(1)?.toInt()
        val peerPresent = frame.payload.getOrNull(2) == 1.toByte()
        if (seatValue != 0 && seatValue != 1) {
            _state.value = SessionState.Failed(FailureReason.UNKNOWN)
            return
        }
        seat = if (seatValue == 0) Seat.A else Seat.B
        handshakeStarted = false
        channel?.destroy()
        channel = createChannel(seat!!)

        if (peerPresent) {
            _state.value = SessionState.Handshaking
            startHandshakeIfNeeded()
        }
    }

    private fun onHandshakeFrame(frame: Frame) {
        val active = channel ?: return
        try {
            active.onFrame(frame)
        } catch (e: Exception) {
            active.destroy()
            channel = null
            _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
            return
        }
        if (active.isReady) {
            _state.value = SessionState.Ready(active.sas.orEmpty())
        }
    }

    private fun onTextFrame(frame: Frame) {
        val active = channel ?: return
        val text = runCatching { active.openText(frame.payload) }.getOrElse {
            _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
            return
        }
        appendMessage(fromMe = false, text = text)
    }

    private fun startHandshakeIfNeeded() {
        if (seat != Seat.A) return
        if (handshakeStarted) return
        val active = channel ?: return
        handshakeStarted = true
        runCatching { active.start() }.onFailure {
            _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
        }
    }

    private fun createChannel(seat: Seat): SecureChannel {
        val roomId = roomIdBytes ?: ByteArray(16)
        return SecureChannel(seat, roomId) { outgoing ->
            runCatching { transport.send(outgoing) }
        }
    }

    private fun appendMessage(fromMe: Boolean, text: String) {
        _messages.update { current ->
            current + ChatMessage(
                id = UUID.randomUUID().toString(),
                fromMe = fromMe,
                text = text,
                timestamp = System.currentTimeMillis(),
            )
        }
    }

    private fun resetSession() {
        channel?.destroy()
        channel = null
        seat = null
        handshakeStarted = false
        _messages.value = emptyList()
    }

    private fun decodeRoomId(value: String): ByteArray? = runCatching {
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        val bytes = Base64.getUrlDecoder().decode(padded)
        require(bytes.size == 16) { "roomId must be 16 bytes" }
        bytes
    }.getOrNull()

    private fun RelayFailure.toFailureReason(): FailureReason = when (this) {
        RelayFailure.ROOM_NOT_FOUND -> FailureReason.ROOM_NOT_FOUND
        RelayFailure.ROOM_FULL -> FailureReason.ROOM_FULL
        RelayFailure.ROOM_EXPIRED -> FailureReason.ROOM_EXPIRED
        RelayFailure.RATE_LIMITED -> FailureReason.RATE_LIMITED
        RelayFailure.SERVER_BUSY -> FailureReason.UNKNOWN
        RelayFailure.NETWORK -> FailureReason.NETWORK
        RelayFailure.BAD_RESPONSE -> FailureReason.UNKNOWN
    }

    private fun Int.toFailureReason(): FailureReason = when (this) {
        ErrorCodes.ROOM_NOT_FOUND -> FailureReason.ROOM_NOT_FOUND
        ErrorCodes.ROOM_FULL -> FailureReason.ROOM_FULL
        ErrorCodes.ROOM_EXPIRED -> FailureReason.ROOM_EXPIRED
        ErrorCodes.RATE_LIMITED -> FailureReason.RATE_LIMITED
        ErrorCodes.HANDSHAKE_FAILED, ErrorCodes.HANDSHAKE_TIMEOUT -> FailureReason.HANDSHAKE_FAILED
        else -> FailureReason.UNKNOWN
    }
}
