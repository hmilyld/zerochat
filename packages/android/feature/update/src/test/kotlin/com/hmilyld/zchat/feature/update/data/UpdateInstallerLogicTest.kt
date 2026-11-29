package com.hmilyld.zchat.feature.update.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInstallerLogicTest {

    @Test
    fun `missing checksum is accepted because signing still protects the apk`() {
        assertTrue(checksumMatches(null, "abc123"))
        assertTrue(checksumMatches("", "abc123"))
        assertTrue(checksumMatches("   ", "abc123"))
    }

    @Test
    fun `checksum comparison is case insensitive and exact`() {
        assertTrue(checksumMatches("ABC123", "abc123"))
        assertTrue(checksumMatches("abc123", "ABC123"))
        assertFalse(checksumMatches("abc123", "abc124"))
        assertFalse(checksumMatches("abc123", "abc12"))
    }

    @Test
    fun `signer sets must be non empty and equal`() {
        assertTrue(signerHashesMatch(setOf("cert-a"), setOf("cert-a")))
        assertFalse("empty signatures must be rejected", signerHashesMatch(emptySet(), emptySet()))
        assertFalse("one empty side must be rejected", signerHashesMatch(setOf("cert-a"), emptySet()))
        assertFalse(signerHashesMatch(setOf("cert-a"), setOf("cert-b")))
        assertFalse(signerHashesMatch(setOf("cert-a"), setOf("cert-a", "cert-b")))
    }
}
