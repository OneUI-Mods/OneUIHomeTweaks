package net.ryuya_dev.oneuihometweaks

import net.ryuya_dev.oneuihometweaks.RecentsTransitionStatePolicy.shouldForceResetOnInvalidate
import net.ryuya_dev.oneuihometweaks.RecentsTransitionStatePolicy.shouldRecoverStuckTransitionOnOpen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsTransitionStatePolicyTest {
    @Test
    fun restoresRecentsStartOverwrittenByContinueCatch() {
        assertTrue(shouldForceResetOnInvalidate(true, false))
    }

    @Test
    fun leavesNormalRecentsStartToNativeReset() {
        assertFalse(shouldForceResetOnInvalidate(true, true))
    }

    @Test
    fun skipsResetWhenRecentsNeverStartedInSession() {
        assertFalse(shouldForceResetOnInvalidate(false, false))
        assertFalse(shouldForceResetOnInvalidate(false, true))
    }

    @Test
    fun recoversStuckTransitionWhenOpeningFromHome() {
        assertTrue(
            shouldRecoverStuckTransitionOnOpen(
                "com.honeyspace.sdk.RecentScreen\$Transition",
                hasActiveLiveGesture = false,
            )
        )
    }

    @Test
    fun preservesTransitionDuringLiveGesture() {
        assertFalse(
            shouldRecoverStuckTransitionOnOpen(
                "com.honeyspace.sdk.RecentScreen\$Transition",
                hasActiveLiveGesture = true,
            )
        )
    }

    @Test
    fun ignoresNormalAndUnknownScreenStates() {
        val states = listOf(
            "com.honeyspace.sdk.RecentScreen\$Normal",
            "com.honeyspace.sdk.RecentScreen\$NormalLand",
            null,
            "",
        )
        for (state in states) {
            assertFalse(shouldRecoverStuckTransitionOnOpen(state, hasActiveLiveGesture = false))
            assertFalse(shouldRecoverStuckTransitionOnOpen(state, hasActiveLiveGesture = true))
        }
    }
}
