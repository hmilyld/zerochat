package com.hmilyld.zchat.core.data

/** 服务端会在截止前 30 秒展示的倒计时类型。 */
enum class RoomDeadlineKind {
    /** 对端掉线，房间在宽限期结束后销毁。 */
    PEER_GRACE,

    /** 双方都在，但一直没有数据帧，空闲超时后房间销毁。 */
    IDLE,
}

/**
 * 一个即将到期的服务端计时器。
 *
 * [atNanos] 是 `System.nanoTime()` 基，只用于本进程内的倒计时，
 * 不参与任何持久化或跨进程比较。
 */
data class RoomDeadline(
    val kind: RoomDeadlineKind,
    val atNanos: Long,
)
