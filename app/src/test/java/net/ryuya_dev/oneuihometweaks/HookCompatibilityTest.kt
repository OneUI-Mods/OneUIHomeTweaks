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
    open fun android17AndLaterAllowAnyManufacturerWithoutHardcodedBuildLock() {
        assertEquals(HookCompatibility.Platform.ANDROID_17, HookCompatibility.platform(37))
        assertEquals(HookCompatibility.Platform.ANDROID_17, HookCompatibility.platform(38))
        assertTrue(
            HookCompatibility.supports(37, "samsung", "SM-S948Q", "m3q", Android17Hooks.BUILD)
        )
        assertTrue(
            HookCompatibility.supports(37, "samsung", "SM-S948Q", "m3q", Android17Hooks.BZK6_BUILD)
        )
        assertTrue(
            HookCompatibility.supports(37, "samsung", "SM-S958B", "other", "future-ota-build")
        )
        // メーカー名縛り撤廃に伴い、非 Samsung 名でも SDK 条件を満たせば契約検証フェーズへ進める。
        assertTrue(
            HookCompatibility.supports(37, "other", "SM-S948Q", "m3q", Android17Hooks.BUILD)
        )
    }

    @Test
    open fun olderUnsupportedSdkIsRejected() {
        assertEquals(HookCompatibility.Platform.UNSUPPORTED, HookCompatibility.platform(35))
        assertFalse(
            HookCompatibility.supports(35, "samsung", "SM-S948Q", "m3q", Android16Hooks.BUILD)
        )
        assertFalse(HookCompatibility.supportsRecentsFocus(35, Android16Hooks.FINGERPRINT))
        assertFalse(HookCompatibility.matchesClockBuild(35, Android16Hooks.BUILD))
    }

    @Test
    open fun recentsFocusAndRetentionIgnoreFingerprintHardcoding() {
        assertTrue(HookCompatibility.supportsRecentsFocus(36, Android16Hooks.FINGERPRINT))
        assertTrue(HookCompatibility.supportsRecentsFocus(36, "any-other-firmware"))
        assertTrue(HookCompatibility.supportsRecentsFocus(37, Android17Hooks.FINGERPRINT))
        assertTrue(HookCompatibility.supportsRecentsFocus(37, Android17Hooks.BZJC_FINGERPRINT))
        assertTrue(HookCompatibility.supportsRecentsFocus(37, Android17Hooks.BZK6_FINGERPRINT))
        assertTrue(HookCompatibility.supportsRecentsFocus(37, "future-ota-fingerprint"))
        assertTrue(HookCompatibility.supportsRecentsFocusBackend(37, "future-ota-fingerprint"))
        assertTrue(HookCompatibility.supportsLauncherActivityRetention(37, "future-ota-fingerprint"))
        assertTrue(HookCompatibility.matchesClockBuild(36, "any-build"))
        assertTrue(HookCompatibility.matchesClockBuild(37, "any-build"))
    }

    @Test
    open fun launcherVersionAcceptsUpdatedVersionsOnSupportedPlatforms() {
        assertTrue(HookCompatibility.matchesLauncherVersion(36, 1750305027L))
        assertTrue(HookCompatibility.matchesLauncherVersion(37, 1800705053L))
        assertTrue(HookCompatibility.matchesLauncherVersion(37, 1900000000L))
        assertTrue(HookCompatibility.matchesLauncherVersion(38, 1900000000L))
        assertFalse(HookCompatibility.matchesLauncherVersion(35, 1800705053L))
        assertFalse(HookCompatibility.matchesLauncherVersion(37, 0L))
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
    open fun recentsCallsRetainAndroid16ArityAndUseAndroid17DisplayAwareLookup() {
        val old = HookCompatibility.recentsCalls(36)
        assertEquals("getTopTask", old!!.topTaskMethod)
        assertFalse(old.topTaskTakesDisplay)
        assertFalse(old.finishTakesToHome)
        val current = HookCompatibility.recentsCalls(37)
        assertEquals("runningTaskForDisplayId", current!!.topTaskMethod)
        assertTrue(current.topTaskTakesDisplay)
        assertTrue(current.finishTakesToHome)
    }
}
