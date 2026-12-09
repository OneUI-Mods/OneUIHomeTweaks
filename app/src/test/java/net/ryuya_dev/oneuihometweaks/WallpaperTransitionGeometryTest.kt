package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [WallpaperTransitionGeometry] の回転追従ピボット計算と Recents 壁紙クロップ補正を検証する単体テスト。
 */
class WallpaperTransitionGeometryTest {
    @Test
    fun portraitBoundsOnPortraitDisplayCentersPivotCleanly() {
        val bounds = WallpaperTransitionGeometry.resolveActiveBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 1440,
            stockBottom = 3120,
            displayWidth = 1440,
            displayHeight = 3120,
        )
        assertEquals(WallpaperBounds(0, 0, 1440, 3120), bounds)

        val transform = WallpaperTransitionGeometry.computeScaleTransform(1.4f, bounds)
        assertFalse(transform.isIdentity)
        assertEquals(1.4f, transform.scale, 1e-6f)
        // ピボット (720, 1560): tx = 720 * (1 - 1.4) = -288, ty = 1560 * (1 - 1.4) = -624
        assertEquals(-288f, transform.translateX, 1e-4f)
        assertEquals(-624f, transform.translateY, 1e-4f)

        // 右端・下端が画面外まで覆い、黒帯が生じないこと。
        val mappedLeft = transform.translateX
        val mappedRight = 1440f * transform.scale + transform.translateX
        val mappedTop = transform.translateY
        val mappedBottom = 3120f * transform.scale + transform.translateY
        assertTrue(mappedLeft <= 0f)
        assertTrue(mappedRight >= 1440f)
        assertTrue(mappedTop <= 0f)
        assertTrue(mappedBottom >= 3120f)
    }

    @Test
    fun staleLandscapeBoundsAfterPortraitRotationFollowsPortraitDisplay() {
        // 横向きアプリ (3120x1440) から縦向きホーム (1440x3120) へ回転完了した直後の状態を再現する。
        val bounds = WallpaperTransitionGeometry.resolveActiveBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 3120,
            stockBottom = 1440,
            displayWidth = 1440,
            displayHeight = 3120,
        )
        assertEquals(WallpaperBounds(0, 0, 1440, 3120), bounds)

        val transform = WallpaperTransitionGeometry.computeScaleTransform(1.4f, bounds)
        // 純正の古い横向きピボット (1560, 720) だと右端が 1392 < 1440 となり 48px の黒帯が出るが、
        // 補正後は縦向き中心 (720, 1560) となるため右端は 1728 >= 1440 で完全に覆われる。
        val mappedRight = 1440f * transform.scale + transform.translateX
        val mappedBottom = 3120f * transform.scale + transform.translateY
        assertEquals(1728f, mappedRight, 1e-3f)
        assertEquals(3744f, mappedBottom, 1e-3f)
        assertEquals(-288f, transform.translateX, 1e-4f)
        assertEquals(-624f, transform.translateY, 1e-4f)
    }

    @Test
    fun stalePortraitBoundsDuringLandscapeSwipeFollowsLandscapeDisplay() {
        // 横向きアプリを閉じ始めた瞬間（まだ横画面 3120x1440）に縦向き rootView 矩形が渡されたケース。
        val bounds = WallpaperTransitionGeometry.resolveActiveBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 1440,
            stockBottom = 3120,
            displayWidth = 3120,
            displayHeight = 1440,
        )
        assertEquals(WallpaperBounds(0, 0, 3120, 1440), bounds)

        val transform = WallpaperTransitionGeometry.computeScaleTransform(1.3f, bounds)
        assertEquals(-468f, transform.translateX, 1e-3f)
        assertEquals(-216f, transform.translateY, 1e-3f)
        assertTrue(3120f * transform.scale + transform.translateX >= 3120f)
        assertTrue(1440f * transform.scale + transform.translateY >= 1440f)
    }

    @Test
    fun emptyStockBoundsFallsBackToLiveDisplayBounds() {
        // rootView.getLocalVisibleRect が空 Rect(0, 0, 0, 0) を返したケース。
        val bounds = WallpaperTransitionGeometry.resolveActiveBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 0,
            stockBottom = 0,
            displayWidth = 1440,
            displayHeight = 3120,
        )
        assertEquals(WallpaperBounds(0, 0, 1440, 3120), bounds)
    }

    @Test
    fun unavailableDisplayFallsBackToValidStockBounds() {
        val bounds = WallpaperTransitionGeometry.resolveActiveBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 1080,
            stockBottom = 2340,
            displayWidth = 0,
            displayHeight = 0,
        )
        assertEquals(WallpaperBounds(0, 0, 1080, 2340), bounds)
    }

    @Test
    fun nearUnitScaleSnapsToExactIdentityTransform() {
        val bounds = WallpaperBounds(0, 0, 1440, 3120)
        val exact = WallpaperTransitionGeometry.computeScaleTransform(1.0f, bounds)
        assertTrue(exact.isIdentity)
        assertEquals(1.0f, exact.scale, 0f)
        assertEquals(0f, exact.translateX, 0f)
        assertEquals(0f, exact.translateY, 0f)

        val near = WallpaperTransitionGeometry.computeScaleTransform(1.0004f, bounds)
        assertTrue(near.isIdentity)
        assertEquals(0f, near.translateX, 0f)
        assertEquals(0f, near.translateY, 0f)

        val invalid = WallpaperTransitionGeometry.computeScaleTransform(Float.NaN, bounds)
        assertTrue(invalid.isIdentity)
    }

    @Test
    fun currentCropRectClampsToLiveDisplayAndPreventsNegativeCoordinates() {
        // 拡大中 (scale = 1.4) かつ古い横向き bounds でも、現在縦向きディスプレイ境界内に収まること。
        val crop = WallpaperTransitionGeometry.computeCurrentCropRect(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 3120,
            stockBottom = 1440,
            displayWidth = 1440,
            displayHeight = 3120,
            scale = 1.4f,
        )
        assertEquals(0f, crop.left, 1e-4f)
        assertEquals(0f, crop.top, 1e-4f)
        assertEquals(1440f, crop.right, 1e-4f)
        assertEquals(3120f, crop.bottom, 1e-4f)

        // 縮小 (scale = 0.5) の場合は中央の縮小領域をそのまま維持すること。
        val shrunk = WallpaperTransitionGeometry.computeCurrentCropRect(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 1440,
            stockBottom = 3120,
            displayWidth = 1440,
            displayHeight = 3120,
            scale = 0.5f,
        )
        assertEquals(360f, shrunk.left, 1e-4f)
        assertEquals(780f, shrunk.top, 1e-4f)
        assertEquals(1080f, shrunk.right, 1e-4f)
        assertEquals(2340f, shrunk.bottom, 1e-4f)
    }

    @Test
    fun naturalLeashBoundsUnrotatesLandscapeFixedRotationToEliminateLeftBlackGap() {
        // 横向き（ROTATION_90, 論理 3120x1440）から縦向きホームへ閉じる際、
        // RemoteWallpaperAnim リーシュ自体は自然物理座標 (1440x3120) で合成される。
        val rot90 = WallpaperTransitionGeometry.resolveNaturalLeashBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 1440,
            stockBottom = 3120,
            displayWidth = 3120,
            displayHeight = 1440,
            displayRotation = 1, // Surface.ROTATION_90
        )
        assertEquals(WallpaperBounds(0, 0, 1440, 3120), rot90)

        // ピボットが (720, 1560) となるため、scale=1.4 でも左端・右端ともに黒帯が発生しない。
        val transform = WallpaperTransitionGeometry.computeScaleTransform(1.4f, rot90)
        assertEquals(-288f, transform.translateX, 1e-4f)
        assertEquals(-624f, transform.translateY, 1e-4f)
        assertTrue(transform.translateX <= 0f)
        assertTrue(1440f * transform.scale + transform.translateX >= 1440f)

        // ROTATION_270 (FHD+ 解像度設定時) も同様に自然サイズ 1080x2340 へ正規化される。
        val rot270Fhd = WallpaperTransitionGeometry.resolveNaturalLeashBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 2340,
            stockBottom = 1080,
            displayWidth = 2340,
            displayHeight = 1080,
            displayRotation = 3, // Surface.ROTATION_270
        )
        assertEquals(WallpaperBounds(0, 0, 1080, 2340), rot270Fhd)

        // 縦向き（ROTATION_0 / ROTATION_180）はそのまま維持する。
        val rot0 = WallpaperTransitionGeometry.resolveNaturalLeashBounds(
            stockLeft = 0,
            stockTop = 0,
            stockRight = 3120,
            stockBottom = 1440,
            displayWidth = 1440,
            displayHeight = 3120,
            displayRotation = 0,
        )
        assertEquals(WallpaperBounds(0, 0, 1440, 3120), rot0)
    }

    @Test
    fun targetLeashBoundsLocksAnimationStartCoordinateSpaceAcrossRotation() {
        // onAnimationStart 時点で横向き (3120x1440) にロックされたリーシュは、
        // アニメーション途中で物理画面が縦向き (1440x3120) へ回転完了しても 3120x1440 ピボットを維持する。
        val landscapeTarget = WallpaperTransitionGeometry.resolveTargetLeashBounds(
            targetLeft = 0,
            targetTop = 0,
            targetRight = 3120,
            targetBottom = 1440,
            stockLeft = 0,
            stockTop = 0,
            stockRight = 1440,
            stockBottom = 3120,
            displayWidth = 1440,
            displayHeight = 3120,
        )
        assertEquals(WallpaperBounds(0, 0, 3120, 1440), landscapeTarget)

        // ピボットが (1560, 720) となるため、scale=1.4 でも 1440 軸側に 48px の左端黒帯が出ない。
        // 1440 * 1.4 - 288 = 1728 >= 1440, 3120 * 1.4 - 624 = 3744 >= 3120
        val transform14 = WallpaperTransitionGeometry.computeScaleTransform(1.4f, landscapeTarget)
        assertEquals(-624f, transform14.translateX, 1e-3f)
        assertEquals(-288f, transform14.translateY, 1e-3f)
        assertTrue(transform14.translateX <= 0f)
        assertTrue(3120f * transform14.scale + transform14.translateX >= 3120f)
        assertTrue(transform14.translateY <= 0f)
        assertTrue(1440f * transform14.scale + transform14.translateY >= 1440f)

        // ターゲット領域が未取得 (0x0) の場合は、横向き stockBounds (3120x1440) を優先維持する。
        val stockFallback = WallpaperTransitionGeometry.resolveTargetLeashBounds(
            targetLeft = 0,
            targetTop = 0,
            targetRight = 0,
            targetBottom = 0,
            stockLeft = 0,
            stockTop = 0,
            stockRight = 3120,
            stockBottom = 1440,
            displayWidth = 1440,
            displayHeight = 3120,
        )
        assertEquals(WallpaperBounds(0, 0, 3120, 1440), stockFallback)

        // stockBounds も空 (0x0) の場合のみ現在ディスプレイサイズへフォールバックする。
        val displayFallback = WallpaperTransitionGeometry.resolveTargetLeashBounds(
            targetLeft = 0,
            targetTop = 0,
            targetRight = 0,
            targetBottom = 0,
            stockLeft = 0,
            stockTop = 0,
            stockRight = 0,
            stockBottom = 0,
            displayWidth = 1440,
            displayHeight = 3120,
        )
        assertEquals(WallpaperBounds(0, 0, 1440, 3120), displayFallback)
    }

    @Test
    fun shortEdgeClampEliminatesBlackGapAcrossPortraitAndLandscapeOrientations() {
        val landscapeBounds = WallpaperBounds(0, 0, 3120, 1440)
        assertTrue(WallpaperTransitionGeometry.shouldClampToShortEdge(landscapeBounds, 3120, 1440))
        assertTrue(WallpaperTransitionGeometry.shouldClampToShortEdge(landscapeBounds, 1440, 3120))
        assertFalse(
            WallpaperTransitionGeometry.shouldClampToShortEdge(
                WallpaperBounds(0, 0, 1440, 3120),
                1440,
                3120,
            ),
        )
        assertTrue(
            WallpaperTransitionGeometry.shouldClampToShortEdge(
                WallpaperBounds(0, 0, 1440, 3120),
                3120,
                1440,
            ),
        )

        val clamped = WallpaperTransitionGeometry.computeScaleTransform(
            scale = 1.4f,
            bounds = landscapeBounds,
            clampToShortEdge = true,
        )
        // 短辺 1440 基準で minTranslate = 1440 * (1 - 1.4) = -576 にクランプされるため、
        // 縦向き固定壁紙 (1440x3120) 上でも横向きリーシュ (3120x1440) 上でも黒帯が 0px になる。
        assertEquals(-576f, clamped.translateX, 1e-3f)
        assertEquals(-288f, clamped.translateY, 1e-3f)
        assertTrue(clamped.translateX <= 0f)
        assertTrue(1440f * clamped.scale + clamped.translateX >= 1440f)
        assertTrue(3120f * clamped.scale + clamped.translateX >= 3120f)
        assertTrue(clamped.translateY <= 0f)
        assertTrue(1440f * clamped.scale + clamped.translateY >= 1440f)
        assertTrue(3120f * clamped.scale + clamped.translateY >= 3120f)
    }

    @Test
    fun finishIdentityResetSkipsMidZoomLeashToPreventSnapFlash() {
        assertTrue(WallpaperTransitionGeometry.shouldResetToIdentityOnFinish(1.0f))
        assertTrue(WallpaperTransitionGeometry.shouldResetToIdentityOnFinish(1.02f))
        assertFalse(WallpaperTransitionGeometry.shouldResetToIdentityOnFinish(1.25f))
        assertFalse(WallpaperTransitionGeometry.shouldResetToIdentityOnFinish(1.4f))
    }
}
