package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLayoutRetryTest {
    @Test
    fun onlyTemporaryLayoutReasonsScheduleRetries() {
        val retry = PageLayoutRetry()
        val otherReasons = listOf(
            "no home activity",
            "home does not have focus",
            "different window",
            "DIY workspace is visible",
            "desktop or multiple visible pages",
            "workspace is outside normal home mode",
            "window token unavailable",
            "unknown",
        )
        for (reason in otherReasons) {
            assertFalse(reason, retry.schedule(reason))
            assertFalse(retry.pending)
        }
        assertFalse(retry.hasAttempts)
        assertTrue(retry.schedule("no distinct page positions"))
        retry.clear(resetAttempts = false)
        assertTrue(retry.schedule("workspace is hidden or on another display"))
    }

    @Test
    fun repeatedRequestsShareOneListenerAndThreeAttemptsAcrossReasons() {
        val retry = PageLayoutRetry()
        val reasons = listOf(PageLayoutRetry.HIDDEN, PageLayoutRetry.NO_POSITIONS, PageLayoutRetry.HIDDEN)
        for (reason in reasons) {
            assertTrue(retry.schedule(reason))
            assertTrue(retry.pending)
            assertFalse(retry.schedule(PageLayoutRetry.NO_POSITIONS))
            assertFalse(retry.schedule(PageLayoutRetry.HIDDEN))
            retry.clear(resetAttempts = false)
            assertFalse(retry.pending)
            assertTrue(retry.hasAttempts)
        }
        assertFalse(retry.schedule(PageLayoutRetry.NO_POSITIONS))
        assertFalse(retry.schedule(PageLayoutRetry.HIDDEN))
        assertFalse(retry.pending)
    }

    @Test
    fun successOrReplacementCancelsPendingRetryAndRestoresAllAttempts() {
        val retry = PageLayoutRetry()
        assertTrue(retry.schedule(PageLayoutRetry.NO_POSITIONS))
        retry.clear(resetAttempts = true)
        assertFalse(retry.pending)
        assertFalse(retry.hasAttempts)
        repeat(3) {
            assertTrue(retry.schedule(PageLayoutRetry.HIDDEN))
            retry.clear(resetAttempts = false)
        }
        assertFalse(retry.schedule(PageLayoutRetry.HIDDEN))
        retry.clear(resetAttempts = true)
        assertTrue(retry.schedule(PageLayoutRetry.NO_POSITIONS))
    }

    @Test
    fun standardAndFreeGridWorkspacesHaveIndependentRetries() {
        val standard = PageLayoutRetry()
        val freeGrid = PageLayoutRetry()
        assertTrue(standard.schedule(PageLayoutRetry.HIDDEN))
        assertTrue(freeGrid.schedule(PageLayoutRetry.NO_POSITIONS))
        standard.clear(resetAttempts = true)
        assertTrue(freeGrid.pending)
        assertFalse(freeGrid.schedule(PageLayoutRetry.NO_POSITIONS))
    }
}
