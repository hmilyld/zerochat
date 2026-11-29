package com.hmilyld.zchat.feature.update.data

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateFeedUrlTest {

    @Test
    fun `valid https feed urls parse`() {
        assertNotNull(parseUpdateFeed("https://example.com/update.json"))
        assertNotNull(parseUpdateFeed("https://github.com/hmilyld/zerochat/releases/latest/download/update.json"))
        // 前后空白由配置文件带入时不影响解析
        assertNotNull(parseUpdateFeed("  https://example.com/update.json  "))
    }

    @Test
    fun `malformed and non https urls are rejected`() {
        // 只通过 startsWith("https://") 的坏地址不能进入请求阶段
        assertNull(parseUpdateFeed("https://"))
        assertNull(parseUpdateFeed("http://example.com/update.json"))
        assertNull(parseUpdateFeed("javascript:alert(1)"))
        assertNull(parseUpdateFeed("not a url"))
        assertNull(parseUpdateFeed(""))
        assertNull(parseUpdateFeed("   "))
    }
}
