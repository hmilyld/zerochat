package com.hmilyld.zchat.feature.update.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateGateTest {

    private val day = UpdateGate.CHECK_INTERVAL_MS

    @Test
    fun `manual checks always run`() {
        assertTrue(UpdateGate.shouldCheck(force = true, lastCheckAt = 1_000L, now = 1_001L))
    }

    @Test
    fun `automatic checks are throttled to one per day`() {
        assertTrue(UpdateGate.shouldCheck(force = false, lastCheckAt = 0L, now = 1_000L))
        assertFalse(UpdateGate.shouldCheck(force = false, lastCheckAt = 1_000L, now = 1_000L + day - 1))
        assertTrue(UpdateGate.shouldCheck(force = false, lastCheckAt = 1_000L, now = 1_000L + day))
    }

    @Test
    fun `clock moving backwards does not silence updates forever`() {
        assertTrue(UpdateGate.shouldCheck(force = false, lastCheckAt = 5_000L, now = 1_000L))
    }

    @Test
    fun `newer semantic version is offered`() {
        assertTrue(
            UpdateGate.shouldOffer(
                force = false,
                published = "0.5.5",
                installed = "0.5.4",
                skipped = null,
            ),
        )
        assertFalse(
            UpdateGate.shouldOffer(
                force = false,
                published = "0.5.4",
                installed = "0.5.4",
                skipped = null,
            ),
        )
        assertFalse(
            UpdateGate.shouldOffer(
                force = false,
                published = "0.5.3",
                installed = "0.5.4",
                skipped = null,
            ),
        )
    }

    @Test
    fun `version code breaks ties but never overrides a lower version name`() {
        assertTrue(
            UpdateGate.shouldOffer(
                force = false,
                published = "0.5.4",
                installed = "0.5.4",
                skipped = null,
                publishedCode = 30,
                installedCode = 24,
            ),
        )
        assertFalse(
            UpdateGate.shouldOffer(
                force = false,
                published = "0.5.4",
                installed = "0.5.5",
                skipped = null,
                publishedCode = 99,
                installedCode = 25,
            ),
        )
    }

    @Test
    fun `postponed version is silent for automatic checks but visible manually`() {
        assertFalse(
            UpdateGate.shouldOffer(
                force = false,
                published = "0.5.5",
                installed = "0.5.4",
                skipped = "0.5.5",
            ),
        )
        assertTrue(
            UpdateGate.shouldOffer(
                force = true,
                published = "0.5.5",
                installed = "0.5.4",
                skipped = "0.5.5",
            ),
        )
    }
}
