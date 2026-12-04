package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.*
import org.junit.Test

open class HookCompatibilityTest {
    @Test
    open fun knownAndroid16StillUsesItsOriginalProfile() {
        assertEquals(HookCompatibility.Platform.ANDROID_16, HookCompatibility.platform(36))
        assertTrue(
            HookCompatibility.supports(36, "samsung", "SM-S948Q", "m3q", Android16Hooks.BUILD)
        )
    }

    @Test
    open fun android17DoesNotReuseTheAndroid16Allowlist() {
        assertEquals(HookCompatibility.Platform.ANDROID_17, HookCompatibility.platform(37))
        assertFalse(
            HookCompatibility.supports(37, "samsung", "SM-S948Q", "m3q", Android16Hooks.BUILD)
        )
        assertFalse(
            HookCompatibility.supports(
                37,
                "samsung",
                "SM-S948Q",
                "m3q",
                Android17Hooks.CANDIDATE_FIRMWARE,
            )
        )
        assertTrue(
            HookCompatibility.supports(37, "samsung", "SM-S948Q", "m3q", Android17Hooks.BUILD)
        )
    }

    @Test
    open fun android17AdmissionRejectsOtherHardwareAndBuilds() {
        assertFalse(
            HookCompatibility.supports(37, "other", "SM-S948Q", "m3q", Android17Hooks.BUILD)
        )
        assertFalse(HookCompatibility.supports(37, "samsung", "other", "m3q", Android17Hooks.BUILD))
        assertFalse(
            HookCompatibility.supports(37, "samsung", "SM-S948Q", "other", Android17Hooks.BUILD)
        )
        assertFalse(HookCompatibility.supports(37, "samsung", "SM-S948Q", "m3q", "other-firmware"))
        // Android 16 deliberately retains its original SDK-only admission rule.
        assertTrue(
            HookCompatibility.supports(36, "samsung", "SM-S948Q", "m3q", Android17Hooks.BUILD)
        )
    }

    @Test
    open fun futureAndOlderVersionsAreNotImplicitlyEnabled() {
        for (sdk in intArrayOf(35, 38, 100)) {
            assertEquals(HookCompatibility.Platform.UNSUPPORTED, HookCompatibility.platform(sdk))
            assertFalse(
                HookCompatibility.supports(sdk, "samsung", "SM-S948Q", "m3q", Android16Hooks.BUILD)
            )
        }
    }

    @Test
    open fun recentsFocusRetainsItsExactAndroid16Fingerprint() {
        assertTrue(HookCompatibility.supportsRecentsFocus(36, Android16Hooks.FINGERPRINT))
        assertFalse(HookCompatibility.supportsRecentsFocus(36, "other-firmware"))
        assertFalse(HookCompatibility.supportsRecentsFocus(37, Android16Hooks.FINGERPRINT))
        assertTrue(HookCompatibility.supportsRecentsFocus(37, Android17Hooks.FINGERPRINT))
        assertTrue(HookCompatibility.supportsRecentsFocus(37, Android17Hooks.BZJC_FINGERPRINT))
        assertTrue(HookCompatibility.matchesClockBuild(37, Android17Hooks.BZJC_BUILD))
        assertFalse(HookCompatibility.supportsRecentsFocus(36, Android17Hooks.FINGERPRINT))
        assertFalse(HookCompatibility.supportsRecentsFocus(37, "other-firmware"))
    }

    @Test
    open fun bzk6EnablesOnlyTheReviewedClockAndRecentsContracts() {
        val build = Android17Hooks.BZK6_BUILD
        val fingerprint = Android17Hooks.BZK6_FINGERPRINT
        assertTrue(HookCompatibility.matchesClockDateBuild(37, build))
        assertTrue(HookCompatibility.supportsLiveRecents(37, "samsung", "SM-S948Q", "m3q", build))
        assertTrue(HookCompatibility.supportsRecentsFocusBackend(37, fingerprint))
        assertFalse(HookCompatibility.matchesClockDateBuild(36, build))
        assertFalse(HookCompatibility.supportsLiveRecents(37, "samsung", "SM-S948Q", "other", build))
        assertFalse(HookCompatibility.supportsRecentsFocusBackend(37, fingerprint.replace("SJP", "DCM")))
        assertFalse(HookCompatibility.matchesClockBuild(37, build))
        assertFalse(HookCompatibility.supportsRecentsFocus(37, fingerprint))
    }

    @Test
    open fun launcherArtifactsNeverCrossMatchVersions() {
        assertTrue(HookCompatibility.matchesLauncherVersion(36, 1750305027L))
        assertTrue(HookCompatibility.matchesLauncherVersion(37, 1800705053L))
        assertFalse(HookCompatibility.matchesLauncherVersion(36, 1800705053L))
        assertFalse(HookCompatibility.matchesLauncherVersion(37, 1750305027L))
        assertFalse(HookCompatibility.matchesLauncherVersion(38, 1800705053L))
    }

    @Test
    open fun taskSceneRelocationIsVersionSpecific() {
        assertEquals(
            "com.honeyspace.ui.common.taskScene.TaskSceneView",
            HookCompatibility.taskSceneView(36),
        )
        assertEquals(
            "com.honeyspace.common.taskscene.TaskSceneView",
            HookCompatibility.taskSceneView(37),
        )
        assertEquals(
            "com.honeyspace.common.taskscene.TaskSceneData",
            HookCompatibility.taskSceneData(37),
        )
    }

    @Test
    open fun clockBuildsRemainSeparated() {
        assertTrue(HookCompatibility.matchesClockBuild(36, Android16Hooks.BUILD))
        assertTrue(HookCompatibility.matchesClockBuild(37, Android17Hooks.BUILD))
        assertFalse(HookCompatibility.matchesClockBuild(37, Android16Hooks.BUILD))
    }

    @Test
    open fun recentsCallsRetainAndroid16ArityAndUseAndroid17DisplayAwareLookup() {
        val old = HookCompatibility.recentsCalls(36)
        assertEquals("getTopTask", old!!.topTaskMethod)
        assertFalse(old!!.topTaskTakesDisplay)
        assertFalse(old!!.finishTakesToHome)
        val current = HookCompatibility.recentsCalls(37)
        assertEquals("runningTaskForDisplayId", current!!.topTaskMethod)
        assertTrue(current!!.topTaskTakesDisplay)
        assertTrue(current!!.finishTakesToHome)
    }
}
