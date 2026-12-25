package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeRegressionTest {
    @Test
    fun limitedHomeNeedsAllThreeUnlockConditions() {
        for (ready in listOf(false, true)) {
            for (home in listOf(false, true)) {
                for (motion in listOf(false, true)) {
                    assertEquals(ready && home && motion, HomeUnlockMotion.shouldEnable(ready, home, motion))
                }
            }
        }
    }

    @Test
    fun resetNeedsBothDurableRoutesUnlessRootSucceeded() {
        assertFalse(GuardResetResult(false, false, false).complete(false))
        assertFalse(GuardResetResult(false, true, false).complete(false))
        assertFalse(GuardResetResult(true, false, false).complete(false))
        assertTrue(GuardResetResult(true, false, false).pending(false))
        assertFalse(GuardResetResult(false, false, false).pending(false))
        assertFalse(GuardResetResult(true, false, true).pending(false))
        assertTrue(GuardResetResult(true, true, false).complete(false))
        assertTrue(GuardResetResult(false, false, true).complete(false))
        assertTrue(GuardResetResult(true, false, false).complete(true))
    }

    @Test
    fun snapshotPolicySurvivesReloadAndRestoresTheActualStockLimit() {
        val previous = arrayOf<Any?>(null, null, 0, false, "ready", true, false, 13, true)
        val active = StockSnapshotCacheTrim.restored(previous)
        assertEquals(13, active.keep)
        assertEquals(13, active.limit(18))
        previous[8] = false
        val disabled = StockSnapshotCacheTrim.restored(previous)
        assertEquals(13, disabled.keep)
        assertEquals(18, disabled.limit(18))
        assertEquals(13, disabled.copy(enabled = true).limit(18))
        val legacy = StockSnapshotCacheTrim.restored(previous.copyOf(7))
        assertEquals(StockSnapshotCacheTrim.AOSP, legacy.keep)
        assertEquals(18, legacy.limit(18))
        previous[7] = 999
        assertEquals(StockSnapshotCacheTrim.MAX, StockSnapshotCacheTrim.restored(previous).keep)
    }

    @Test
    fun surfaceIsReleasedOnlyBeforeOwnershipTransfer() {
        val item = Any()
        var releases = 0
        var attached = 0
        val release: (Any) -> Unit = { assertSame(item, it); releases++ }
        transferPreview(item, true, release) { assertSame(item, it); attached++ }
        assertEquals(0, releases)
        transferPreview(item, false, release) { attached++ }
        assertEquals(1, attached)
        assertEquals(1, releases)
        assertThrows(IllegalStateException::class.java) {
            transferPreview(item, true, release) { error("描画先が破棄された") }
        }
        assertEquals(2, releases)
    }

    @Test
    fun retiringBackendCannotEraseItsReplacementEvenIfEqual() {
        data class Backend(val id: Int)
        val slot = PreviewBackend<Backend>()
        val old = Backend(1)
        val replacement = Backend(1)
        slot.register(old)
        slot.register(replacement)
        assertFalse(slot.unregister(old))
        assertSame(replacement, slot.get())
        assertTrue(slot.unregister(replacement))
        assertFalse(slot.unregister(replacement))
        assertNull(slot.get())
    }
}
