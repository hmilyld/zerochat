package com.hmilyld.zchat.feature.update.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * `update.json` —— 发布资产里的静态更新清单。
 *
 * 客户端直接 GET 这个文件（GitHub Releases 的 CDN 地址、或自建地址），
 * 不调用任何版本查询 API。清单提供接口报文里拿不到的三样东西：
 * `versionCode`、`apkUrl` 与 `apkSha256`。
 *
 * 纯逻辑、无 Android 依赖，可直接 JVM 单测。
 */
internal object UpdateManifest {
    private val json = Json { ignoreUnknownKeys = true }
    private val sha256 = Regex("^[0-9a-f]{64}$")

    fun parse(raw: String): UpdateInfo? {
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val versionName = root.string("versionName")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // 版本名是最终比较依据；解析不出来就当这份清单不可用。
        val version = SemVer.parse(versionName) ?: return null
        val tag = root.string("tag")?.trim()?.takeIf { it.isNotEmpty() } ?: "v$version"

        val apkSha = root.string("apkSha256")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        // 声明了哈希就必须是合法的 SHA-256，不能因为写错而悄悄跳过校验。
        if (apkSha != null && !sha256.matches(apkSha)) return null

        return UpdateInfo(
            versionName = version.toString(),
            versionCode = (root.long("versionCode") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            tag = tag,
            title = root.string("title")?.trim()?.takeIf { it.isNotEmpty() } ?: tag,
            notes = root.string("notes").orEmpty().trim(),
            pageUrl = root.string("pageUrl")?.trim()?.takeIf { it.startsWith("https://") }.orEmpty(),
            apkUrl = root.string("apkUrl")?.trim()?.takeIf { it.startsWith("https://") },
            apkSize = (root.long("apkSize") ?: 0L).coerceAtLeast(0L),
            apkSha256 = apkSha,
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
}
