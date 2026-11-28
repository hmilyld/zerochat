package com.hmilyld.zchat.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 真端到端：启动 `packages/relay` 子进程，用**客户端自己的代码**走完
 * 建房 → 加入 → 双 HELLO → 对端加入通知 → 握手帧转发 → BYE 销毁。
 *
 * 缺少 node 依赖时退化跳过（assume）而不是失败：CI 的 Android job 不装 node，
 * 本地跑过 `pnpm install` 后会自动生效。
 */
class RelayEndToEndTest {

    private val relayDir: File = System.getProperty("zchat.relay.dir")
        ?.let(::File)
        ?: File("../../packages/relay")

    @Test
    fun `android client drives a full room lifecycle against the real relay`() {
        val entry = File(relayDir, "src/index.ts")
        val tsx = File(relayDir, "node_modules/.bin/tsx")
        assumeTrue("relay entry not found at $entry", entry.isFile)
        assumeTrue("tsx not installed, run pnpm install", tsx.canExecute())

        val process = ProcessBuilder(tsx.absolutePath, entry.absolutePath)
            .redirectErrorStream(true)
            .apply { environment()["PORT"] = "0" }
            .start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = "http://127.0.0.1:${awaitPort(process)}"
            val http = OkHttpClient()

            runBlocking {
                val api = RelayApi(http, baseUrl)

                val created = api.createRoom()
                assertTrue("createRoom failed: $created", created is RoomResult.Ok)
                val room = (created as RoomResult.Ok<CreatedRoom>).value
                assertTrue("code must be 8 digits: ${room.code}", Regex("^\\d{8}$").matches(room.code))

                val transportA = OkHttpRoomTransport(http, baseUrl)
                val framesA: SharedFlow<Frame> =
                    transportA.connect(room.ticket).shareIn(scope, SharingStarted.Eagerly, replay = 16)

                val helloA = withTimeout(5_000) { framesA.firstOf(FrameType.HELLO_OK) }
                assertEquals("creator sits in seat 0", 0, helloA.payload[1].toInt())

                val joined = api.joinRoom(room.code)
                assertTrue("joinRoom failed: $joined", joined is RoomResult.Ok)
                val seatB = (joined as RoomResult.Ok<JoinedRoom>).value

                val transportB = OkHttpRoomTransport(http, baseUrl)
                val framesB: SharedFlow<Frame> =
                    transportB.connect(seatB.ticket).shareIn(scope, SharingStarted.Eagerly, replay = 16)

                val helloB = withTimeout(5_000) { framesB.firstOf(FrameType.HELLO_OK) }
                assertEquals("joiner sits in seat 1", 1, helloB.payload[1].toInt())
                assertEquals("joiner must see the peer", 1, helloB.payload[2].toInt())

                withTimeout(5_000) { framesA.firstOf(FrameType.PEER_JOINED) }

                // 握手帧必须原样抵达对端
                val keyInit = ByteArray(32) { 0x11 }
                transportA.send(Frame(FrameType.KEY_INIT, keyInit))
                val relayed = withTimeout(5_000) { framesB.firstOf(FrameType.KEY_INIT) }
                assertTrue("payload must survive untouched", relayed.payload.contentEquals(keyInit))

                // BYE 立即销毁，房主收到 ROOM_CLOSED
                transportB.send(Frame(FrameType.BYE, ByteArray(0)))
                val closed = withTimeout(5_000) { framesA.firstOf(FrameType.ROOM_CLOSED) }
                assertEquals("destroyed by peer", 0, closed.payload[0].toInt())

                val gone = api.joinRoom(room.code)
                assertTrue(
                    "code must be released after destroy, got $gone",
                    gone is RoomResult.Err && gone.reason == RelayFailure.ROOM_NOT_FOUND,
                )
            }
        } finally {
            scope.cancel()
            process.destroy()
            process.waitFor(5, TimeUnit.SECONDS)
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun awaitPort(process: Process): Int {
        val lines = LinkedBlockingQueue<String>()
        thread(isDaemon = true) {
            process.inputStream.bufferedReader().useLines { sequence ->
                sequence.forEach { lines.offer(it) }
            }
        }
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val line = lines.poll(500, TimeUnit.MILLISECONDS) ?: continue
            val match = Regex("listening on :(\\d+)").find(line)
            if (match != null) return match.groupValues[1].toInt()
        }
        throw IllegalStateException("relay did not report its port in time")
    }

    private suspend fun SharedFlow<Frame>.firstOf(type: FrameType): Frame =
        first { it.type == type }
}
