package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LauncherLaunchMergePolicy] の仮想ディスプレイ由来マージ吸収判定を検証する単体テスト。
 */
class LauncherLaunchMergePolicyTest {
    @Test
    fun absorbsPureSecondaryDisplayTransitions() {
        // 仮想ディスプレイ (例: displayId=119) のみのウィンドウ追加トランジションは吸収する。
        assertTrue(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(119, 119),
                rootDisplayIds = intArrayOf(119),
            ),
        )
        assertTrue(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(),
                rootDisplayIds = intArrayOf(125),
            ),
        )
        assertTrue(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(-1, 119),
                rootDisplayIds = intArrayOf(119),
            ),
        )
    }

    @Test
    fun neverAbsorbsMainDisplayOrMixedOrEmptyTransitions() {
        // メイン画面 (displayId=0) を含む遷移は絶対に吸収せず純正処理へ委ねる。
        assertFalse(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(0, 0),
                rootDisplayIds = intArrayOf(0),
            ),
        )
        assertFalse(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(119, 0),
                rootDisplayIds = intArrayOf(119),
            ),
        )
        assertFalse(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(119),
                rootDisplayIds = intArrayOf(0, 119),
            ),
        )
        // 空または不明ディスプレイのみの遷移も安全側で吸収しない。
        assertFalse(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(),
                rootDisplayIds = intArrayOf(),
            ),
        )
        assertFalse(
            LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                changeDisplayIds = intArrayOf(-1, -1),
                rootDisplayIds = intArrayOf(-1),
            ),
        )
    }
}
