package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.crypto.Seat
import com.hmilyld.zchat.core.network.ErrorCodes
import com.hmilyld.zchat.core.network.MessagePayload
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import com.hmilyld.zchat.core.network.RelayFailure
import com.hmilyld.zchat.core.network.RoomGateway
import com.hmilyld.zchat.core.network.RoomResult
import com.hmilyld.zchat.core.network.RoomTransport
import com.hmilyld.zchat.core.network.SessionRejectedException
import com.hmilyld.zchat.core.network.errorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Base64
import java.util.UUID

/**
 * 房间生命周期 + 加密会话（ZC/1 握手与消息，见 `docs/ANDROID.md`）。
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

    /** 服务端计时器的本地截止点；UI 只在最后 30 秒读它。 */
    private val _deadline = MutableStateFlow<RoomDeadline?>(null)
    val deadline: StateFlow<RoomDeadline?> = _deadline.asStateFlow()

    private var collectJob: Job? = null
    private var roomCode: String? = null
    private var roomExpiresAt: Long = 0L
    private var graceMs: Long? = null
    private var idleMs: Long? = null
    private var roomIdBytes: ByteArray? = null
    private var seat: Seat? = null
    private var channel: SecureChannel? = null
    private var handshakeStarted = false
    private var resumeToken: String? = null
    private var resumeAttempted = false
    private var resumeAttempts = 0
    private var userLeft = false

    fun createRoom() {
        collectJob?.cancel()
        runCatching { transport.close() }
        resetSession()
        userLeft = false
        resumeAttempted = false
        resumeAttempts = 0
        resumeToken = null
        _state.value = SessionState.Creating
        scope.launch {
            val result = gateway.createRoom()
            // 建房请求还没回来时用户已经取消：不要再连上去，否则 Home 上会
            // 挂着一个没人看的房间。
            if (userLeft) return@launch
            when (result) {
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
                    graceMs = room.graceMs
                    idleMs = room.idleMs
                    _state.value = SessionState.WaitingForPeer(room.code, room.expiresAt)
                    listen(room.ticket)
                }
                is RoomResult.Err -> _state.value = SessionState.Failed(result.reason.toFailureReason(), result.detail)
            }
        }
    }

    fun joinRoom(code: String) {
        collectJob?.cancel()
        runCatching { transport.close() }
        resetSession()
        userLeft = false
        resumeAttempted = false
        resumeAttempts = 0
        resumeToken = null
        _state.value = SessionState.Joining
        scope.launch {
            val result = gateway.joinRoom(code)
            if (userLeft) return@launch
            when (result) {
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
                    graceMs = room.graceMs
                    idleMs = room.idleMs
                    listen(room.ticket)
                }
                is RoomResult.Err -> _state.value = SessionState.Failed(result.reason.toFailureReason(), result.detail)
            }
        }
    }

    /** 发送一条文本。未建立安全通道时静默丢弃（UI 已禁用输入）。 */
    fun sendText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val active = channel ?: return
        if (!active.isReady) return

        val frame = sealOrNull { active.sealText(trimmed) } ?: return
        val seq = runCatching { MessagePayload.seqOf(frame.payload) }.getOrNull() ?: return
        if (runCatching { transport.send(frame) }.isFailure) {
            _state.value = SessionState.Failed(FailureReason.NETWORK)
            return
        }
        armIdleAfterActivity()
        appendMessage(fromMe = true, text = trimmed, seq = seq)
    }

    /** 发送一张图片。UI 层负责压缩到协议上限（512 KiB 明文）。 */
    fun sendImage(bytes: ByteArray, mime: String, width: Int, height: Int) {
        val active = channel ?: return
        if (!active.isReady) return

        val frame = sealOrNull { active.sealImage(mime, width, height, bytes) } ?: return
        val seq = runCatching { MessagePayload.seqOf(frame.payload) }.getOrNull() ?: return
        if (runCatching { transport.send(frame) }.isFailure) {
            _state.value = SessionState.Failed(FailureReason.NETWORK)
            return
        }
        armIdleAfterActivity()
        _messages.update { current ->
            current + ChatMessage(
                id = UUID.randomUUID().toString(),
                fromMe = true,
                text = "",
                timestamp = System.currentTimeMillis(),
                image = bytes,
                imageMime = mime,
                seq = seq,
            )
        }
    }

    /** 发送一个文件。UI 层负责限制到协议上限（3 MiB 明文）。 */
    fun sendFile(name: String, mime: String, bytes: ByteArray) {
        val active = channel ?: return
        if (!active.isReady) return

        val frame = sealOrNull { active.sealFile(name, mime, bytes) } ?: return
        val seq = runCatching { MessagePayload.seqOf(frame.payload) }.getOrNull() ?: return
        if (runCatching { transport.send(frame) }.isFailure) {
            _state.value = SessionState.Failed(FailureReason.NETWORK)
            return
        }
        armIdleAfterActivity()
        _messages.update { current ->
            current + ChatMessage(
                id = UUID.randomUUID().toString(),
                fromMe = true,
                text = "",
                timestamp = System.currentTimeMillis(),
                file = bytes,
                fileName = name,
                fileMime = mime,
                seq = seq,
            )
        }
    }

    /**
     * 发送 BYE 并断开。服务端收到后立即销毁房间并通知对端。
     *
     * 不能发完 BYE 就 `cancel()`：OkHttp 的 `send()` 只是把帧放进写队列，
     * 立刻取消连接会把还没写出去的 BYE 一起丢掉，服务端就会把“手动退出”
     * 当成掉线，留下一个等待重连的房间。这里等服务器关闭连接（ROOM_CLOSED
     * 之后 close），最多等 [LEAVE_FLUSH_MS] 再硬关。
     */
    fun leave() {
        userLeft = true
        val byeSent = runCatching {
            transport.send(Frame(FrameType.BYE, ByteArray(0)))
        }.isSuccess
        _state.value = SessionState.Closed
        scope.launch {
            if (byeSent) {
                withTimeoutOrNull(LEAVE_FLUSH_MS) { collectJob?.join() }
            }
            transport.close()
            collectJob?.cancel()
            collectJob = null
            resetSession()
            roomCode = null
            _code.value = null
        }
    }

    /**
     * 内容超限（文本 > 32 KiB、图片/文件超出上限）只是这一条发不出去，
     * 不该被当成握手失败而结束整个会话——UI 会就近提示。
     */
    private fun sealOrNull(block: () -> Frame): Frame? = try {
        block()
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: Exception) {
        _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
        null
    }

    private fun listen(ticket: String) = connectWithRecovery { transport.connect(ticket) }

    /**
     * 连接 + 断线恢复。
     *
     * 切后台、锁屏、短暂断网都会关掉 WebSocket；这里按退避反复用 resume token
     * 重连，直到成功或次数用完。显式离开（userLeft）与房间已关闭一律不重试。
     */
    private fun connectWithRecovery(initial: () -> Flow<Frame>) {
        collectJob?.cancel()
        collectJob = scope.launch {
            var source = initial

            while (true) {
                var failed = false
                try {
                    source().collect(::onFrame)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SessionRejectedException) {
                    // 房间已销毁或凭证失效：立刻结束，不要退避重试。
                    if (!userLeft) _state.value = SessionState.Closed
                    return@launch
                } catch (e: Exception) {
                    failed = true
                }

                if (userLeft) return@launch
                // 连接断了：在重新握手之前，任何倒计时都不再可信。
                clearDeadline()
                if (_state.value is SessionState.Closed || _state.value is SessionState.Failed) return@launch

                val token = resumeToken
                if (token == null) {
                    // 还没握手成功就断了：没有 resume token 可用。
                    _state.value = if (failed) SessionState.Failed(FailureReason.NETWORK) else SessionState.Closed
                    return@launch
                }

                resumeAttempts += 1
                if (resumeAttempts > MAX_RESUME_ATTEMPTS) {
                    _state.value = SessionState.Closed
                    return@launch
                }

                delay(RESUME_BACKOFF_MS * resumeAttempts)
                _state.value = SessionState.Handshaking
                source = { transport.connectResume(token) }
            }
        }
    }

    private fun onFrame(frame: Frame) {
        // 用户已经明确退出：收尾期间还在路上的帧不能再把状态改回去
        // （例如 PEER_JOINED / SESSION_RESET 会把 Closed 变回 Handshaking，
        // 而收尾协程结束时不会再置回 Closed）。
        if (userLeft) return

        // 收到任何一帧都说明连接是健康的：把重连预算还回去，
        // 否则一次长会话里反复抖动会把 10 次额度用光。
        resumeAttempts = 0

        when (frame.type) {
            FrameType.HELLO_OK -> onHelloOk(frame)

            FrameType.PEER_JOINED -> {
                armIdleAfterActivity()
                // PEER_LEFT 已经把通道销毁并置空，而对端用码重进时服务端只补发
                // PEER_JOINED（只有 resume 才有 SESSION_RESET）。这里必须重建，
                // 否则 seat A 再也不会发 KEY_INIT，双方一起卡在“等待安全通道”。
                if (channel == null) {
                    channel = seat?.let(::createChannel)
                    handshakeStarted = false
                }
                // 已经 Ready 时收到的是重复通知（例如 resume 时的 SESSION_RESET
                // 之后又补了一条 PEER_JOINED），不能打断现有会话。
                if (channel?.isReady != true) {
                    _state.value = SessionState.Handshaking
                    startHandshakeIfNeeded()
                }
            }

            FrameType.KEY_INIT, FrameType.KEY_RESP, FrameType.KEY_CONFIRM, FrameType.KEY_CONFIRMED ->
                onHandshakeFrame(frame)

            FrameType.TEXT -> {
                onTextFrame(frame)
                armIdleAfterActivity()
            }

            FrameType.IMAGE -> {
                onImageFrame(frame)
                armIdleAfterActivity()
            }

            FrameType.FILE -> {
                onFileFrame(frame)
                armIdleAfterActivity()
            }

            FrameType.ACK -> {
                onAck(frame)
                armIdleAfterActivity()
            }

            FrameType.TYPING -> {
                armIdleAfterActivity()
                _frames.tryEmit(frame)
            }

            // 服务端在 resume 后要求重新握手。这里立刻重建通道，而不是等 HELLO_OK：
            // 对端的 KEY_INIT 可能先于本端的 HELLO_OK 到达。
            FrameType.SESSION_RESET -> {
                // 对端恢复连接时，服务端会把空闲计时重新拉满；这里把宽限倒计时换回空闲。
                // 本端自己 resume 时也会收到它，此时对端是否在线由 HELLO_OK 决定，先不动。
                if (_deadline.value?.kind == RoomDeadlineKind.PEER_GRACE) {
                    armIdleAfterActivity()
                }
                channel?.destroy()
                channel = seat?.let(::createChannel)
                handshakeStarted = false
                _state.value = SessionState.Handshaking
                startHandshakeIfNeeded()
            }

            FrameType.PEER_LEFT -> {
                armGraceIfKnown()
                channel?.destroy()
                channel = null
                handshakeStarted = false
                val code = roomCode
                if (code != null) {
                    _state.value = SessionState.WaitingForPeer(code, roomExpiresAt)
                }
            }

            FrameType.ROOM_CLOSED -> {
                clearDeadline()
                channel?.destroy()
                channel = null
                _state.value = SessionState.Closed
            }

            FrameType.ERROR -> {
                clearDeadline()
                _state.value = SessionState.Failed(frame.errorCode().toFailureReason())
            }

            // 其余帧（图片等）原样交给上层，避免静默丢弃。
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
        val resolved = if (seatValue == 0) Seat.A else Seat.B
        val seatChanged = seat != resolved
        seat = resolved

        if (frame.payload.size >= 3 + RESUME_TOKEN_BYTES) {
            resumeToken = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(frame.payload.copyOfRange(3, 3 + RESUME_TOKEN_BYTES))
        }

        if (peerPresent) {
            if (channel == null || seatChanged) {
                channel?.destroy()
                channel = createChannel(resolved)
                handshakeStarted = false
            }
            armIdleAfterActivity()
            _state.value = SessionState.Handshaking
            startHandshakeIfNeeded()
        } else {
            // 对端不在：旧通道和已经发出的 KEY_INIT 都不可能完成握手。resume 时
            // SESSION_RESET 会在这里留下一个 handshakeStarted=true 的空握手；
            // 不丢掉它，对端随后用码重进就会卡在“等待安全通道”。
            channel?.destroy()
            channel = null
            handshakeStarted = false
            if (_state.value is SessionState.Handshaking) {
                clearDeadline()
                val code = roomCode
                if (code != null) _state.value = SessionState.WaitingForPeer(code, roomExpiresAt)
            }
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
        acknowledge(frame)
    }

    private fun onImageFrame(frame: Frame) {
        val active = channel ?: return
        val image = runCatching { active.openImage(frame.payload) }.getOrElse {
            _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
            return
        }
        _messages.update { current ->
            current + ChatMessage(
                id = UUID.randomUUID().toString(),
                fromMe = false,
                text = "",
                timestamp = System.currentTimeMillis(),
                image = image.bytes,
                imageMime = image.mime,
            )
        }
        acknowledge(frame)
    }

    private fun onFileFrame(frame: Frame) {
        val active = channel ?: return
        val file = runCatching { active.openFile(frame.payload) }.getOrElse {
            _state.value = SessionState.Failed(FailureReason.HANDSHAKE_FAILED)
            return
        }
        _messages.update { current ->
            current + ChatMessage(
                id = UUID.randomUUID().toString(),
                fromMe = false,
                text = "",
                timestamp = System.currentTimeMillis(),
                file = file.bytes,
                fileName = file.name,
                fileMime = file.mime,
            )
        }
        acknowledge(frame)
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

    /**
     * 收到/发出任何数据帧都等于服务端 `touch()`，把空闲截止点整体后移。
     * 旧版 relay 不返回 idleMs，此时不显示倒计时，而不是猜一个值。
     */
    private fun armIdleAfterActivity() {
        val ms = idleMs ?: return
        _deadline.value = RoomDeadline(
            kind = RoomDeadlineKind.IDLE,
            atNanos = System.nanoTime() + ms * 1_000_000L,
        )
    }

    private fun armGraceIfKnown() {
        val ms = graceMs ?: return
        _deadline.value = RoomDeadline(
            kind = RoomDeadlineKind.PEER_GRACE,
            atNanos = System.nanoTime() + ms * 1_000_000L,
        )
    }

    private fun clearDeadline() {
        _deadline.value = null
    }

    private fun appendMessage(fromMe: Boolean, text: String, seq: Long? = null) {
        _messages.update { current ->
            current + ChatMessage(
                id = UUID.randomUUID().toString(),
                fromMe = fromMe,
                text = text,
                timestamp = System.currentTimeMillis(),
                seq = seq,
            )
        }
    }

    /** 告诉对端"这条我收到了"。ACK 不加密，只暴露一个计数器值。 */
    private fun acknowledge(frame: Frame) {
        val seq = runCatching { MessagePayload.seqOf(frame.payload) }.getOrNull() ?: return
        runCatching {
            transport.send(Frame(FrameType.ACK, MessagePayload.encode(seq, ByteArray(0))))
        }
    }

    private fun onAck(frame: Frame) {
        val seq = runCatching { MessagePayload.seqOf(frame.payload) }.getOrNull() ?: return
        _messages.update { current ->
            current.map { message ->
                if (message.fromMe && message.seq == seq) message.copy(read = true) else message
            }
        }
    }

    private fun resetSession() {
        clearDeadline()
        graceMs = null
        idleMs = null
        channel?.destroy()
        channel = null
        seat = null
        handshakeStarted = false
        _messages.value = emptyList()
    }

    private companion object {
        const val RESUME_TOKEN_BYTES = 32
        const val MAX_RESUME_ATTEMPTS = 10
        const val RESUME_BACKOFF_MS = 2_000L
        /** 退出时等 BYE 写完、服务器关闭连接的最长时间。 */
        const val LEAVE_FLUSH_MS = 2_000L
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
