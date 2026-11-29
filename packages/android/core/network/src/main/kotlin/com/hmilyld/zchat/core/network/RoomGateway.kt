package com.hmilyld.zchat.core.network

import kotlinx.serialization.Serializable

@Serializable
data class CreatedRoom(
    val code: String,
    val roomId: String,
    val ticket: String,
    val expiresAt: Long,
    /** 掉线宽限；旧版 relay 不返回，此时保持 null，界面不显示倒计时。 */
    val graceMs: Long? = null,
    /** 空闲上限，同上。 */
    val idleMs: Long? = null,
)

@Serializable
data class JoinedRoom(
    val roomId: String,
    val ticket: String,
    val expiresAt: Long,
    val graceMs: Long? = null,
    val idleMs: Long? = null,
)

/** 与服务端错误码一一对应（`docs/BACKEND-CHANGES.md` §1）。 */
enum class RelayFailure {
    ROOM_NOT_FOUND,
    ROOM_FULL,
    ROOM_EXPIRED,
    RATE_LIMITED,
    SERVER_BUSY,
    NETWORK,
    BAD_RESPONSE,
}

sealed interface RoomResult<out T> {
    data class Ok<T>(val value: T) : RoomResult<T>
    data class Err(
        val reason: RelayFailure,
        val retryAfterSec: Int = 0,
        /** 仅用于 debug 展示的诊断信息，不参与业务判断。 */
        val detail: String? = null,
    ) : RoomResult<Nothing>
}

/**
 * 传输层抽象。v1 只有 HTTP + WebSocket；保留接口是为了 v2 换直连时
 * 不动 repository 与 UI（见 `docs/ANDROID-PLAN.md` §4.2）。
 */
interface RoomGateway {
    suspend fun createRoom(): RoomResult<CreatedRoom>
    suspend fun joinRoom(code: String): RoomResult<JoinedRoom>
}
