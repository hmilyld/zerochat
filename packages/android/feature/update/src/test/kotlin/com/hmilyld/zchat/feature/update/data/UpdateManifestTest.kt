package com.hmilyld.zchat.feature.update.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateManifestTest {

    @Test
    fun `parses the published manifest`() {
        val info = UpdateManifest.parse(
            """
            {
              "versionName": "0.5.5",
              "versionCode": 25,
              "tag": "v0.5.5",
              "title": "ZeroChat 0.5.5",
              "notes": "## 修复\n- 退出语义",
              "pageUrl": "https://github.com/hmilyld/zerochat/releases/tag/v0.5.5",
              "apkUrl": "https://github.com/hmilyld/zerochat/releases/download/v0.5.5/zchat-0.5.5.apk",
              "apkSize": 17693214,
              "apkSha256": "3F8A0000000000000000000000000000000000000000000000000000000000FF"
            }
            """.trimIndent(),
        )

        requireNotNull(info)
        assertEquals("0.5.5", info.versionName)
        assertEquals(25, info.versionCode)
        assertEquals("v0.5.5", info.tag)
        assertEquals("ZeroChat 0.5.5", info.title)
        assertEquals("## 修复\n- 退出语义", info.notes)
        assertEquals("https://github.com/hmilyld/zerochat/releases/download/v0.5.5/zchat-0.5.5.apk", info.apkUrl)
        assertEquals(17693214L, info.apkSize)
        // 统一小写，下载后直接按 hex 比较
        assertEquals("3f8a0000000000000000000000000000000000000000000000000000000000ff", info.apkSha256)
    }

    @Test
    fun `numeric fields may be strings and missing values fall back`() {
        val info = UpdateManifest.parse(
            """
            {
              "versionName": "v0.5.5",
              "versionCode": "25",
              "apkSize": "1234"
            }
            """.trimIndent(),
        )

        requireNotNull(info)
        assertEquals("0.5.5", info.versionName)
        assertEquals(25, info.versionCode)
        assertEquals(1234L, info.apkSize)
        assertEquals("v0.5.5", info.tag)
        assertNull(info.apkUrl)
        assertNull(info.apkSha256)
        assertEquals("", info.pageUrl)
    }

    @Test
    fun `unusable manifests are rejected`() {
        assertNull(UpdateManifest.parse("not json"))
        assertNull(UpdateManifest.parse("""{"versionCode":25}"""))
        // 版本名必须能解析，否则无法判断新旧
        assertNull(UpdateManifest.parse("""{"versionName":"latest"}"""))
        // 声明了哈希就必须是合法 SHA-256
        assertNull(
            UpdateManifest.parse(
                """{"versionName":"0.5.5","apkSha256":"deadbeef"}""",
            ),
        )
    }

    @Test
    fun `only https download and page urls are accepted`() {
        val info = UpdateManifest.parse(
            """
            {
              "versionName": "0.5.5",
              "apkUrl": "http://example.com/zchat.apk",
              "pageUrl": "javascript:alert(1)"
            }
            """.trimIndent(),
        )

        requireNotNull(info)
        assertNull(info.apkUrl)
        assertEquals("", info.pageUrl)
    }
}
