package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.*
import org.junit.Test

open class StartupPolicyTest {
    @Test
    open fun threeConfirmedEarlyCrashesBlockNextStart() {
        var n: Int = 0
        n = StartupPolicy.nextCount(n, false, 500, 1000, StartupPolicy.Exit.CRASH)
        assertEquals(1, n)
        n = StartupPolicy.nextCount(n, false, 1000, 2000, StartupPolicy.Exit.CRASH)
        assertEquals(2, n)
        assertEquals(3, StartupPolicy.nextCount(n, false, 2000, 3000, StartupPolicy.Exit.CRASH))
    }

    @Test
    open fun intentionalRestartsDoNotAccumulate() {
        assertEquals(
            0,
            StartupPolicy.nextCount(2, false, 1000, 2000, StartupPolicy.Exit.INTENTIONAL),
        )
    }

    @Test
    open fun stableAndWidelySpacedRunsReset() {
        assertEquals(0, StartupPolicy.nextCount(2, true, 1000, 2000, StartupPolicy.Exit.UNKNOWN))
        assertEquals(0, StartupPolicy.nextCount(2, false, 1000, 602000, StartupPolicy.Exit.CRASH))
    }

    @Test
    open fun NewBootResetsMonotonicHistory() {
        assertEquals(
            0,
            StartupPolicy.nextCount(2, false, 1000000, 2000, StartupPolicy.Exit.UNKNOWN),
        )
    }

    @Test
    open fun unknownExitDoesNotCreateFalseCrashLoop() {
        assertEquals(0, StartupPolicy.nextCount(2, false, 1000, 2000, StartupPolicy.Exit.UNKNOWN))
        assertEquals(
            3,
            StartupPolicy.nextCount(Int.MAX_VALUE, false, 1000, 2000, StartupPolicy.Exit.CRASH),
        )
    }

    @Test
    open fun backgroundAnrIsExcludedFromCrashClassification() {
        assertEquals(
            StartupPolicy.Exit.INTENTIONAL,
            StartupPolicy.classifyExit(StartupPolicy.REASON_ANR, 125, "bg anr: Broadcast of Intent"),
        )
        assertEquals(
            StartupPolicy.Exit.INTENTIONAL,
            StartupPolicy.classifyExit(StartupPolicy.REASON_ANR, 230, "Broadcast of Intent"),
        )
        assertEquals(
            StartupPolicy.Exit.CRASH,
            StartupPolicy.classifyExit(StartupPolicy.REASON_ANR, 100, "Input dispatching timed out"),
        )
        assertEquals(
            StartupPolicy.Exit.CRASH,
            StartupPolicy.classifyExit(StartupPolicy.REASON_CRASH, 230, "java.lang.RuntimeException"),
        )
        assertEquals(
            StartupPolicy.Exit.CRASH,
            StartupPolicy.classifyExit(StartupPolicy.REASON_CRASH_NATIVE, 230, null),
        )
    }

    @Test
    open fun resetEpochResetsBlockOnlyWhenUpdated() {
        assertFalse(StartupPolicy.shouldResetBlockForEpoch(0L, 0L))
        assertFalse(StartupPolicy.shouldResetBlockForEpoch(100L, 0L))
        assertFalse(StartupPolicy.shouldResetBlockForEpoch(100L, 100L))
        assertTrue(StartupPolicy.shouldResetBlockForEpoch(0L, 100L))
        assertTrue(StartupPolicy.shouldResetBlockForEpoch(100L, 101L))
    }
}
