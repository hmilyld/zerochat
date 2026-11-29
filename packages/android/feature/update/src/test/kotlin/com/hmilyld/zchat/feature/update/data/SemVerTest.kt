package com.hmilyld.zchat.feature.update.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SemVerTest {

    @Test
    fun `numeric parts compare as numbers not strings`() {
        val older = SemVer.parse("0.9.0")
        val newer = SemVer.parse("0.10.0")
        assertTrue("0.10.0 must be newer than 0.9.0", (newer as SemVer.Version) > (older as SemVer.Version))
    }

    @Test
    fun `prefix prerelease and build metadata are ignored`() {
        assertEquals("1.2.3", SemVer.parse("v1.2.3-debug")?.toString())
        assertEquals("1.2.3", SemVer.parse("V1.2.3+4")?.toString())
        assertEquals("1.0.0", SemVer.parse("1")?.toString())
        assertEquals("1.2.0", SemVer.parse("1.2")?.toString())
    }

    @Test
    fun `unparseable versions return null`() {
        assertNull(SemVer.parse(null))
        assertNull(SemVer.parse(""))
        assertNull(SemVer.parse("latest"))
        assertNull(SemVer.parse("1.2.3.4"))
        assertNull(SemVer.parse("1.x.0"))
    }
}
