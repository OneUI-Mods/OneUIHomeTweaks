package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RecentsLiveReturnGeometry] のライブタイル復帰アニメーション可否判定および補間計算を検証する単体テスト。
 */
class RecentsLiveReturnGeometryTest {
    @Test
    fun canAnimateReturnAcceptsAxisAlignedLandscapeAndPortraitMatrices() {
        // 横向き Recents の実測値に近い軸平行アフィン行列。
        val landscapeMatrix = floatArrayOf(
            0.566f, 0f, 2361f,
            0f, 0.566f, 282f,
            0f, 0f, 1f,
        )
        assertTrue(RecentsLiveReturnGeometry.canAnimateReturn(landscapeMatrix, 3120, 1440))

        // 90°回転を含む行列（スキュー成分が非ゼロ）は安全のため対象外とする。
        val rotatedMatrix = floatArrayOf(
            0f, -0.5f, 1000f,
            0.5f, 0f, 200f,
            0f, 0f, 1f,
        )
        assertFalse(RecentsLiveReturnGeometry.canAnimateReturn(rotatedMatrix, 3120, 1440))

        // NaN や極小スケールは拒否する。
        val invalidMatrix = floatArrayOf(
            Float.NaN, 0f, 0f,
            0f, 0.5f, 0f,
            0f, 0f, 1f,
        )
        assertFalse(RecentsLiveReturnGeometry.canAnimateReturn(invalidMatrix, 1440, 3120))
    }

    @Test
    fun interpolateTransitionsSmoothlyFromCardToExactFullscreen() {
        val start = RecentsLiveReturnStart(
            scaleX = 0.56f,
            scaleY = 0.56f,
            translateX = 600f,
            translateY = 280f,
            cropLeft = 100,
            cropTop = 40,
            cropRight = 3000,
            cropBottom = 1400,
            cornerRadius = 72f,
            sourceWidth = 3120,
            sourceHeight = 1440,
        )

        val f0 = RecentsLiveReturnGeometry.interpolate(start, 0f)
        assertEquals(0.56f, f0.scaleX, 1e-5f)
        assertEquals(600f, f0.translateX, 1e-4f)
        assertEquals(100, f0.cropLeft)
        assertEquals(3000, f0.cropRight)
        assertEquals(72f, f0.cornerRadius, 1e-4f)
        assertEquals(1f, f0.recentsAlpha, 1e-5f)

        val fMid = RecentsLiveReturnGeometry.interpolate(start, 0.5f)
        assertEquals(0.78f, fMid.scaleX, 1e-5f)
        assertEquals(300f, fMid.translateX, 1e-4f)
        assertEquals(50, fMid.cropLeft)
        assertEquals(3060, fMid.cropRight)
        assertEquals(36f, fMid.cornerRadius, 1e-4f)
        assertEquals(0.5f, fMid.recentsAlpha, 1e-5f)

        val fEnd = RecentsLiveReturnGeometry.interpolate(start, 1f)
        assertEquals(1f, fEnd.scaleX, 0f)
        assertEquals(1f, fEnd.scaleY, 0f)
        assertEquals(0f, fEnd.translateX, 0f)
        assertEquals(0f, fEnd.translateY, 0f)
        assertEquals(0, fEnd.cropLeft)
        assertEquals(0, fEnd.cropTop)
        assertEquals(3120, fEnd.cropRight)
        assertEquals(1440, fEnd.cropBottom)
        assertEquals(0f, fEnd.cornerRadius, 0f)
        assertEquals(0f, fEnd.recentsAlpha, 0f)
    }

    @Test
    fun computeRecentsAlphaMatchesOneUiTaskLaunchFadeWindow() {
        // 開始〜50ms (250ms の 20%) までは完全不透明 (1.0f) を維持する。
        assertEquals(1f, RecentsLiveReturnGeometry.computeRecentsAlpha(0f), 1e-5f)
        assertEquals(1f, RecentsLiveReturnGeometry.computeRecentsAlpha(50f / 350f), 1e-5f)

        // 中間点 150ms (50ms〜250ms のちょうど半分) で 0.5f になる。
        assertEquals(0.5f, RecentsLiveReturnGeometry.computeRecentsAlpha(150f / 350f), 1e-4f)

        // 250ms 以降は 0.0f に張り付く。
        assertEquals(0f, RecentsLiveReturnGeometry.computeRecentsAlpha(250f / 350f), 1e-5f)
        assertEquals(0f, RecentsLiveReturnGeometry.computeRecentsAlpha(1f), 1e-5f)
        assertEquals(0f, RecentsLiveReturnGeometry.computeRecentsAlpha(Float.NaN), 1e-5f)
    }

    @Test
    fun interpolateSupportsIndependentPositionCornerAndAlphaProgress() {
        val start = RecentsLiveReturnStart(
            scaleX = 0.5f,
            scaleY = 0.5f,
            translateX = 1000f,
            translateY = 400f,
            cropLeft = 0,
            cropTop = 0,
            cropRight = 1440,
            cropBottom = 3120,
            cornerRadius = 80f,
            sourceWidth = 1440,
            sourceHeight = 3120,
        )

        val frame = RecentsLiveReturnGeometry.interpolate(
            start = start,
            positionProgress = 0.5f,
            cornerProgress = 0.1f,
            recentsAlpha = 0.8f,
        )
        assertEquals(0.75f, frame.scaleX, 1e-5f)
        assertEquals(500f, frame.translateX, 1e-4f)
        assertEquals(72f, frame.cornerRadius, 1e-4f)
        assertEquals(0.8f, frame.recentsAlpha, 1e-5f)
    }

    @Test
    fun canAnimateReturnAcceptsMinorHomeUpTiltSkewAndInterpolatesToZeroSkew() {
        val tiltedMatrix = floatArrayOf(
            0.55f, 0.046f, 600f,
            -0.02f, 0.55f, 280f,
            0f, 0f, 1f,
        )
        assertTrue(RecentsLiveReturnGeometry.canAnimateReturn(tiltedMatrix, 3120, 1440))

        val start = RecentsLiveReturnStart(
            scaleX = 0.55f,
            scaleY = 0.55f,
            translateX = 600f,
            translateY = 280f,
            cropLeft = 0,
            cropTop = 0,
            cropRight = 3120,
            cropBottom = 1440,
            cornerRadius = 64f,
            sourceWidth = 3120,
            sourceHeight = 1440,
            skewX = 0.046f,
            skewY = -0.02f,
        )
        val mid = RecentsLiveReturnGeometry.interpolate(start, 0.5f)
        assertTrue(mid.hasSkew)
        assertEquals(0.023f, mid.skewX, 1e-5f)
        assertEquals(-0.01f, mid.skewY, 1e-5f)

        val end = RecentsLiveReturnGeometry.interpolate(start, 1f)
        assertFalse(end.hasSkew)
        assertEquals(0f, end.skewX, 0f)
        assertEquals(0f, end.skewY, 0f)
    }
}
