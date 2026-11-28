package com.hmilyld.zchat.core.network

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

class TransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 服务端明确拒绝（房间已销毁 / 凭证失效 / 限流）：重试没有意义。 */
class SessionRejectedException(val status: Int) : Exception("session rejected: $status")

interface RoomTransport {
    /** 连接后立即发送 HELLO，随后把收到的帧逐条发射出去。 */
    fun connect(ticket: String): Flow<Frame>

    /** 断线后 60 秒内用 HELLO_OK 下发的 resume token 恢复座位。 */
    fun connectResume(token: String): Flow<Frame>

    /** 未连接或发送缓冲满时抛 [TransportException]，由调用方视为断开。 */
    fun send(frame: Frame)

    fun close()
}

/**
 * OkHttp WebSocket 实现。只做分帧与 HELLO，不碰密钥。
 *
 * 重连与 `SESSION_RESET` 的处理在 repository，因为那属于会话语义，
 * 不属于传输。
 */
class OkHttpRoomTransport(
    private val client: OkHttpClient,
    baseUrl: String,
) : RoomTransport {

    private val wsBase: String = baseUrl.trimEnd('/')
        .replaceFirst("https://", "wss://")
        .replaceFirst("http://", "ws://") + "/v1/ws"

    @Volatile
    private var socket: WebSocket? = null

    override fun connect(ticket: String): Flow<Frame> = open("ticket=$ticket")

    override fun connectResume(token: String): Flow<Frame> = open("resume=$token")

    private fun open(query: String): Flow<Frame> = callbackFlow {
        val request = Request.Builder()
            .url("$wsBase?$query")
            .build()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                webSocket.send(FrameCodec.encode(FrameCodec.hello()).toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val frame = try {
                    FrameCodec.decode(bytes.toByteArray())
                } catch (violation: ProtocolViolation) {
                    close(violation)
                    webSocket.close(1002, "protocol violation")
                    return
                }
                trySend(frame)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socket = null
                close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                socket = null
                val status = response?.code ?: 0
                if (status == 401 || status == 403 || status == 404 || status == 429) {
                    close(SessionRejectedException(status))
                } else {
                    close(TransportException("websocket failed", t))
                }
            }
        }

        val webSocket = client.newWebSocket(request, listener)
        awaitClose {
            webSocket.cancel()
            socket = null
        }
    }

    override fun send(frame: Frame) {
        val webSocket = socket ?: throw TransportException("websocket is not connected")
        if (!webSocket.send(FrameCodec.encode(frame).toByteString())) {
            throw TransportException("websocket send buffer is full")
        }
    }

    override fun close() {
        socket?.close(1000, "bye")
        socket = null
    }
}
