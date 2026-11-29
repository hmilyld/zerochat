package com.hmilyld.zchat.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * ZC/1 relay 的 HTTP 端点（`docs/BACKEND-CHANGES.md` §1）。
 * 只有三个调用：建房、加入、健康检查（后者由运维使用，不在 App 里）。
 */
class RelayApi(
    private val client: OkHttpClient,
    baseUrl: String,
) : RoomGateway {

    private val base = baseUrl.trimEnd('/')

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun createRoom(): RoomResult<CreatedRoom> = try {
        val response = post("$base/v1/rooms")
        when (response.status) {
            201 -> RoomResult.Ok(json.decodeFromString(CreatedRoom.serializer(), response.body))
            429 -> RoomResult.Err(RelayFailure.RATE_LIMITED, response.retryAfterSec)
            503 -> RoomResult.Err(RelayFailure.SERVER_BUSY)
            else -> RoomResult.Err(RelayFailure.BAD_RESPONSE)
        }
    } catch (e: IOException) {
        RoomResult.Err(RelayFailure.NETWORK, detail = e.toString())
    } catch (e: SerializationException) {
        RoomResult.Err(RelayFailure.BAD_RESPONSE, detail = "unexpected response")
    }

    override suspend fun joinRoom(code: String): RoomResult<JoinedRoom> = try {
        val response = post("$base/v1/rooms/$code/join")
        when (response.status) {
            200 -> RoomResult.Ok(json.decodeFromString(JoinedRoom.serializer(), response.body))
            404 -> RoomResult.Err(RelayFailure.ROOM_NOT_FOUND)
            409 -> RoomResult.Err(RelayFailure.ROOM_FULL)
            410 -> RoomResult.Err(RelayFailure.ROOM_EXPIRED)
            429 -> RoomResult.Err(RelayFailure.RATE_LIMITED, response.retryAfterSec)
            else -> RoomResult.Err(RelayFailure.BAD_RESPONSE)
        }
    } catch (e: IOException) {
        RoomResult.Err(RelayFailure.NETWORK, detail = e.toString())
    } catch (e: SerializationException) {
        RoomResult.Err(RelayFailure.BAD_RESPONSE, detail = "unexpected response")
    }

    private suspend fun post(path: String): HttpResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(path)
            .post(ByteArray(0).toRequestBody(null))
            .build()

        client.newCall(request).execute().use { response ->
            HttpResponse(
                status = response.code,
                body = response.body.string(),
                retryAfterSec = response.header("retry-after")?.toIntOrNull() ?: 0,
            )
        }
    }

    private data class HttpResponse(
        val status: Int,
        val body: String,
        val retryAfterSec: Int,
    )
}
