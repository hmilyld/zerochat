package com.hmilyld.zchat.core.data

/**
 * 会话状态机（`docs/ANDROID.md` §3.3 的实现形态）。
 * UI 只观察这一个类型，不接触传输层细节。
 */
sealed interface SessionState {

    data object Idle : SessionState

    /** 正在向 relay 建房。 */
    data object Creating : SessionState

    /** 已建房，等待对方输码。倒计时以服务端 expiresAt 为准。 */
    data class WaitingForPeer(
        val code: String,
        val expiresAtEpochMillis: Long,
    ) : SessionState

    data object Joining : SessionState

    /** 双方都在房间里，等待密钥握手完成（见 `docs/ANDROID.md` §3.3）。 */
    data object Handshaking : SessionState

    /** 握手完成，可以收发。 [sas] 供口头核对。 */
    data class Ready(val sas: String) : SessionState

    data class Failed(val reason: FailureReason, val detail: String? = null) : SessionState

    data object Closed : SessionState
}

enum class FailureReason {
    ROOM_NOT_FOUND,
    ROOM_FULL,
    ROOM_EXPIRED,
    RATE_LIMITED,
    HANDSHAKE_FAILED,
    NETWORK,
    UNKNOWN,
}
