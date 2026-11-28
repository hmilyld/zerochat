package com.hmilyld.zchat.core.data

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
import kotlinx.coroutines.launch

/**
 * 房间生命周期（`docs/ANDROID-PLAN.md` M2）。
 *
 * 职责边界：
 * - 只做"建房 / 加入 / 状态迁移 / 退出销毁"，加密握手在 M3 接进来；
 * - 倒计时不本地计时，一切以服务端 `expiresAt` 与 `ROOM_CLOSED` 为准；
 * - 非加密帧（HELLO_OK / PEER_* / ROOM_CLOSED / ERROR）自己消费，
 *   其余帧原样抛给 `frames`，由上层会话处理。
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

    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 64)
    val frames: SharedFlow<Frame> = _frames.asSharedFlow()

    private var collectJob: Job? = null
    private var roomCode: String? = null
    private var roomExpiresAt: Long = 0L

    fun createRoom() {
        collectJob?.cancel()
        _state.value = SessionState.Creating
        scope.launch {
            when (val result = gateway.createRoom()) {
                is RoomResult.Ok -> {
                    roomCode = result.value.code
                    _code.value = result.value.code
                    roomExpiresAt = result.value.expiresAt
                    _state.value = SessionState.WaitingForPeer(result.value.code, result.value.expiresAt)
                    listen(result.value.ticket)
                }
                is RoomResult.Err -> _state.value = SessionState.Failed(result.reason.toFailureReason())
            }
        }
    }

    fun joinRoom(code: String) {
        collectJob?.cancel()
        _state.value = SessionState.Joining
        scope.launch {
            when (val result = gateway.joinRoom(code)) {
                is RoomResult.Ok -> {
                    roomCode = code
                    _code.value = code
                    roomExpiresAt = result.value.expiresAt
                    listen(result.value.ticket)
                }
                is RoomResult.Err -> _state.value = SessionState.Failed(result.reason.toFailureReason())
            }
        }
    }

    /** 发送 BYE 并断开。服务端收到后立即销毁房间并通知对端。 */
    fun leave() {
        scope.launch {
            runCatching { transport.send(Frame(FrameType.BYE, ByteArray(0))) }
            transport.close()
            collectJob?.cancel()
            roomCode = null
            _code.value = null
            _state.value = SessionState.Closed
        }
    }

    fun dispose() {
        collectJob?.cancel()
        transport.close()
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
            FrameType.HELLO_OK -> {
                val peerPresent = frame.payload.getOrNull(2) == 1.toByte()
                if (peerPresent) _state.value = SessionState.Handshaking
            }

            FrameType.PEER_JOINED -> _state.value = SessionState.Handshaking

            FrameType.PEER_LEFT -> {
                val code = roomCode
                if (code != null) {
                    _state.value = SessionState.WaitingForPeer(code, roomExpiresAt)
                }
            }

            FrameType.ROOM_CLOSED -> _state.value = SessionState.Closed

            FrameType.ERROR -> _state.value = SessionState.Failed(frame.errorCode().toFailureReason())

            else -> _frames.tryEmit(frame)
        }
    }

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
