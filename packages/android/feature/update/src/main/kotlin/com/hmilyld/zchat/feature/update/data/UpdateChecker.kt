package com.hmilyld.zchat.feature.update.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * 只接受可解析的 `https://` 地址。仅检查字符串前缀会让 `https://` 这类
 * 无法解析的地址通过，等到 OkHttp 构建请求时才抛异常。
 */
internal fun parseUpdateFeed(raw: String): HttpUrl? =
    raw.trim().toHttpUrlOrNull()?.takeIf { it.isHttps }

/**
 * 读取固定地址的 `update.json` 并判断是否有新版本。
 *
 * 只有静态清单这一个来源：不调用 GitHub 之类的版本 API，也不做 API 回退。
 * 清单地址在构建期写进 `UPDATE_FEED_URL`，换源只需改配置重新打包。
 */
class UpdateChecker(
    feedUrl: String,
    private val installedVersionName: String,
    private val installedVersionCode: Int,
    private val preferences: UpdatePreferences,
    private val client: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val feed = parseUpdateFeed(feedUrl)

    private val userAgent = "ZeroChat-Android/$installedVersionName"

    /** 没有配置可解析的 https 更新源时整条链路不可用，界面据此解释原因而不是请求坏地址。 */
    val configured: Boolean get() = feed != null

    suspend fun check(force: Boolean = false): UpdateCheckResult {
        if (!configured) return UpdateCheckResult.NotConfigured

        if (!UpdateGate.shouldCheck(force, preferences.lastCheckAt(), now())) {
            return UpdateCheckResult.Skipped
        }

        val info = when (val fetched = fetchManifest()) {
            is ManifestFetch.Ok -> {
                // 已经拿到服务端答复，这次尝试要计入间隔，避免限流/坏清单时反复请求。
                preferences.setLastCheckAt(now())
                fetched.info
            }
            ManifestFetch.Bad -> {
                preferences.setLastCheckAt(now())
                return UpdateCheckResult.Failed(UpdateFailure.BAD_MANIFEST)
            }
            ManifestFetch.HttpError -> {
                preferences.setLastCheckAt(now())
                return UpdateCheckResult.Failed(UpdateFailure.HTTP)
            }
            ManifestFetch.Network -> {
                // 网络根本没通。记录下来的话，地铁里的一次失败会让用户一整天看不到新版本。
                return UpdateCheckResult.Failed(UpdateFailure.NETWORK)
            }
            ManifestFetch.Unknown -> {
                preferences.setLastCheckAt(now())
                return UpdateCheckResult.Failed(UpdateFailure.UNKNOWN)
            }
        }

        if (!UpdateGate.shouldOffer(
                force = force,
                published = info.versionName,
                installed = installedVersionName,
                skipped = preferences.skippedVersion(),
                publishedCode = info.versionCode,
                installedCode = installedVersionCode,
            )
        ) {
            return UpdateCheckResult.UpToDate
        }
        return UpdateCheckResult.Available(info)
    }

    /** 记住用户推迟的版本，之后不再自动提示。 */
    fun markSkipped(version: String) {
        preferences.setSkippedVersion(version)
    }

    private suspend fun fetchManifest(): ManifestFetch =
        withContext(Dispatchers.IO) {
            val url = feed ?: return@withContext ManifestFetch.Unknown
            val request =
                try {
                    Request.Builder()
                        .url(url)
                        .header("User-Agent", userAgent)
                        .header("Accept", "application/json")
                        .build()
                } catch (_: IllegalArgumentException) {
                    return@withContext ManifestFetch.Unknown
                }
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext ManifestFetch.HttpError
                    val info = UpdateManifest.parse(response.body.string())
                    if (info == null) ManifestFetch.Bad else ManifestFetch.Ok(info)
                }
            } catch (_: IOException) {
                ManifestFetch.Network
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // URL 解析之外的意外情况也不能把更新检查带崩。
                ManifestFetch.Unknown
            }
        }

    private sealed interface ManifestFetch {
        data class Ok(val info: UpdateInfo) : ManifestFetch

        data object Bad : ManifestFetch

        data object HttpError : ManifestFetch

        data object Network : ManifestFetch

        data object Unknown : ManifestFetch
    }
}

sealed interface UpdateCheckResult {
    /** 已是最新，或这个版本用户已推迟。 */
    data object UpToDate : UpdateCheckResult

    /** 没检查：自动检查距上次不足一天。 */
    data object Skipped : UpdateCheckResult

    /** 没有配置更新源。 */
    data object NotConfigured : UpdateCheckResult

    data class Available(val info: UpdateInfo) : UpdateCheckResult

    data class Failed(val reason: UpdateFailure) : UpdateCheckResult
}

enum class UpdateFailure {
    NETWORK,
    HTTP,
    BAD_MANIFEST,
    UNKNOWN,
}
