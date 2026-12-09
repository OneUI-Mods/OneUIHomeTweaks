package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [HomeFolderBridgeBlurPolicy] のパラメータ正規化・クロップ範囲・二重ブラー抑制条件を検証する。
 */
class HomeFolderBridgeBlurPolicyTest {
    @Test
    fun normalizeRegionAlphaTo255ClampsInvalidAndEdgeValues() {
        assertEquals(0, HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(-0.5f))
        assertEquals(0, HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(0f))
        assertEquals(128, HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(0.5f))
        assertEquals(255, HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(1f))
        assertEquals(255, HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(1.8f))
        assertEquals(
            HomeFolderBridgeBlurPolicy.DEFAULT_ALPHA_255,
            HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(Float.NaN),
        )
    }

    @Test
    fun buildSpecRejectsZeroOrOutOfRangeParameters() {
        assertNull(HomeFolderBridgeBlurPolicy.buildSpec(radius = 0, alpha255 = 255, colorCurve = null))
        assertNull(HomeFolderBridgeBlurPolicy.buildSpec(radius = -10, alpha255 = 255, colorCurve = null))
        assertNull(HomeFolderBridgeBlurPolicy.buildSpec(radius = 1001, alpha255 = 255, colorCurve = null))
        assertNull(HomeFolderBridgeBlurPolicy.buildSpec(radius = 250, alpha255 = 0, colorCurve = null))

        val curveMarker = Any()
        val spec = HomeFolderBridgeBlurPolicy.buildSpec(radius = 250, alpha255 = 300, colorCurve = curveMarker)
        assertNotNull(spec)
        assertTrue(spec!!.isEffective)
        assertEquals(250, spec.radius)
        assertEquals(255, spec.alpha255)
        assertEquals(curveMarker, spec.colorCurve)
    }

    @Test
    fun resolveBridgeCropExtentCoversPortraitLandscapeAndOversizedDisplays() {
        assertEquals(
            HomeFolderBridgeBlurPolicy.MIN_CROP_EXTENT_PX,
            HomeFolderBridgeBlurPolicy.resolveBridgeCropExtent(1440, 3120),
        )
        assertEquals(
            HomeFolderBridgeBlurPolicy.MIN_CROP_EXTENT_PX,
            HomeFolderBridgeBlurPolicy.resolveBridgeCropExtent(3120, 1440),
        )
        assertEquals(
            3840,
            HomeFolderBridgeBlurPolicy.resolveBridgeCropExtent(3840, 2160),
        )
    }

    @Test
    fun shouldSuppressRecentsBlurOnlyWhenBridgeIsActiveBeforeHold() {
        assertTrue(
            HomeFolderBridgeBlurPolicy.shouldSuppressRecentsBlur(
                preserveLauncherBlur = true,
                sessionHeld = false,
                bridgeShowing = true,
                incomingRegionCount = 1,
            ),
        )
        assertFalse(
            HomeFolderBridgeBlurPolicy.shouldSuppressRecentsBlur(
                preserveLauncherBlur = false,
                sessionHeld = false,
                bridgeShowing = true,
                incomingRegionCount = 1,
            ),
        )
        assertFalse(
            HomeFolderBridgeBlurPolicy.shouldSuppressRecentsBlur(
                preserveLauncherBlur = true,
                sessionHeld = true,
                bridgeShowing = true,
                incomingRegionCount = 1,
            ),
        )
        assertFalse(
            HomeFolderBridgeBlurPolicy.shouldSuppressRecentsBlur(
                preserveLauncherBlur = true,
                sessionHeld = false,
                bridgeShowing = false,
                incomingRegionCount = 1,
            ),
        )
        assertFalse(
            HomeFolderBridgeBlurPolicy.shouldSuppressRecentsBlur(
                preserveLauncherBlur = true,
                sessionHeld = false,
                bridgeShowing = true,
                incomingRegionCount = 0,
            ),
        )
    }

    @Test
    fun isFullScreenBlurRegionRejectsHomeWidgetsAndAcceptsFullScreenFolderBlur() {
        // 通常ホーム画面のバッテリー・ストレージウィジェットや検索バーは全画面ブラーではない。
        assertFalse(
            HomeFolderBridgeBlurPolicy.isFullScreenBlurRegion(
                regionWidth = 640,
                regionHeight = 320,
                rootWidth = 1440,
                rootHeight = 3120,
            ),
        )
        assertFalse(
            HomeFolderBridgeBlurPolicy.isFullScreenBlurRegion(
                regionWidth = 1320,
                regionHeight = 160,
                rootWidth = 1440,
                rootHeight = 3120,
            ),
        )
        // フォルダ開状態等の全画面背景ブラーのみを許可する。
        assertTrue(
            HomeFolderBridgeBlurPolicy.isFullScreenBlurRegion(
                regionWidth = 1440,
                regionHeight = 3120,
                rootWidth = 1440,
                rootHeight = 3120,
            ),
        )
        assertTrue(
            HomeFolderBridgeBlurPolicy.isFullScreenBlurRegion(
                regionWidth = 1300,
                regionHeight = 2820,
                rootWidth = 1440,
                rootHeight = 3120,
            ),
        )
    }
}
