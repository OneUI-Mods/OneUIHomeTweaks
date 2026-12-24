package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUiCodeRuntimeClockOnlyTest {
    @Test
    fun sdk35AndEarlierAlwaysUseClockOnly() {
        for (sdk in listOf(34, 35)) {
            assertTrue(SystemUiCodeRuntime.resolveClockOnly(null, sdk))
            assertTrue(SystemUiCodeRuntime.resolveClockOnly(false, sdk))
            assertTrue(SystemUiCodeRuntime.resolveClockOnly(true, sdk))
        }
    }

    @Test
    fun sdk36PreservesSavedMode() {
        assertFalse(SystemUiCodeRuntime.resolveClockOnly(null, 36))
        assertFalse(SystemUiCodeRuntime.resolveClockOnly(false, 36))
        assertTrue(SystemUiCodeRuntime.resolveClockOnly(true, 36))
    }

    @Test
    fun sdk37PreservesSavedMode() {
        assertFalse(SystemUiCodeRuntime.resolveClockOnly(null, 37))
        assertFalse(SystemUiCodeRuntime.resolveClockOnly(false, 37))
        assertTrue(SystemUiCodeRuntime.resolveClockOnly(true, 37))
    }
}
