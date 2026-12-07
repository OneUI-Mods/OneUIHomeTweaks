package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [StockLauncherActivityRetention.resolveRetainedScreen] が One UI Home の
 * activity-alias（`LauncherActivity` -> `Launcher`）および Recents 画面を正しく判定できることを検証する。
 */
class StockLauncherActivityRetentionTest {
    @Test
    fun retainsHomeWhenLaunchedViaLauncherActivityAliasToLauncher() {
        val policy = StockLauncherActivityRetention.Policy(home = true, recents = true)
        val screen = StockLauncherActivityRetention.resolveRetainedScreen(
            policy = policy,
            packageName = HookEntry.LAUNCHER,
            activityName = "com.sec.android.app.launcher.activities.LauncherActivity",
            targetActivity = "com.sec.android.app.launcher.Launcher",
            isHome = true,
            isRecents = false,
        )
        assertEquals("home", screen)
    }

    @Test
    fun retainsHomeWhenTargetActivityIsNull() {
        val policy = StockLauncherActivityRetention.Policy(home = true, recents = false)
        assertEquals(
            "home",
            StockLauncherActivityRetention.resolveRetainedScreen(
                policy = policy,
                packageName = HookEntry.LAUNCHER,
                activityName = "com.sec.android.app.launcher.Launcher",
                targetActivity = null,
                isHome = true,
                isRecents = false,
            ),
        )
        assertEquals(
            "home",
            StockLauncherActivityRetention.resolveRetainedScreen(
                policy = policy,
                packageName = HookEntry.LAUNCHER,
                activityName = "com.sec.android.app.launcher.activities.LauncherActivity",
                targetActivity = null,
                isHome = true,
                isRecents = false,
            ),
        )
    }

    @Test
    fun retainsRecentsAndSkipsOtherLauncherActivities() {
        val policy = StockLauncherActivityRetention.Policy(home = true, recents = true)
        assertEquals(
            "recents",
            StockLauncherActivityRetention.resolveRetainedScreen(
                policy = policy,
                packageName = HookEntry.LAUNCHER,
                activityName = "com.android.quickstep.RecentsActivity",
                targetActivity = null,
                isHome = false,
                isRecents = true,
            ),
        )
        // ランチャー内の設定画面などホーム本体以外の Activity は従来どおり回収対象とする。
        assertNull(
            StockLauncherActivityRetention.resolveRetainedScreen(
                policy = policy,
                packageName = HookEntry.LAUNCHER,
                activityName = "com.sec.android.app.launcher.settings.SettingsActivity",
                targetActivity = null,
                isHome = true,
                isRecents = false,
            ),
        )
    }

    @Test
    fun respectsDisabledPolicyAndPackageBoundary() {
        val homeOff = StockLauncherActivityRetention.Policy(home = false, recents = true)
        assertNull(
            StockLauncherActivityRetention.resolveRetainedScreen(
                policy = homeOff,
                packageName = HookEntry.LAUNCHER,
                activityName = "com.sec.android.app.launcher.activities.LauncherActivity",
                targetActivity = "com.sec.android.app.launcher.Launcher",
                isHome = true,
                isRecents = false,
            ),
        )
        val bothOn = StockLauncherActivityRetention.Policy(home = true, recents = true)
        assertNull(
            StockLauncherActivityRetention.resolveRetainedScreen(
                policy = bothOn,
                packageName = "com.example.otherlauncher",
                activityName = "com.sec.android.app.launcher.Launcher",
                targetActivity = null,
                isHome = true,
                isRecents = false,
            ),
        )
    }
}
