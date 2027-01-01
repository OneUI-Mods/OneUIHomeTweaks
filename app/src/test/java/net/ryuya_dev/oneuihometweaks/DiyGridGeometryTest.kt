package net.ryuya_dev.oneuihometweaks

import java.util.List
import java.util.Map
import org.junit.Assert.*
import org.junit.Test

class DiyGridGeometryTest {
    @Test
    fun s26UltraFitsOnlyTheOverflowingHeightAndCentersTheLastRow() {
        val native = DiyGridGeometry(7, 7, 190, 353, 0, 40, false)
        val fitted = requireNotNull(native.fitViewport(1330, 2375))
        assertEquals(DiyGridGeometry(7, 7, 190, 339, 0, 0, false), fitted.geometry)
        assertEquals(0, fitted.cellWidthDelta)
        assertEquals(14, fitted.cellHeightDelta)
        assertTrue(fitted.adjusted)
        val top = fitted.geometry.offsetY + 6 * fitted.geometry.cellHeight + 68 - fitted.cellHeightDelta / 2
        assertEquals(2095, top)
        assertEquals(2313, top + 218)
    }

    @Test
    fun fittingPreservesNativeMarginsNegativeOffsetsAndRounding() {
        for (native in listOf(
            DiyGridGeometry(7, 7, 190, 339, 0, 0, false),
            DiyGridGeometry(7, 7, 200, 339, -35, 0, false),
            DiyGridGeometry(7, 7, 190, 353, 0, -40, false),
            DiyGridGeometry(7, 7, 191, 340, 0, 0, false),
            DiyGridGeometry(7, 7, 190, 339, 7, 9, false),
            DiyGridGeometry(5, 8, 250, 280, 20, 40, false),
        )) {
            val fitted = requireNotNull(native.fitViewport(1330, 2375))
            assertEquals(DiyGridGeometry.Fitted(native, 0, 0), fitted)
            assertFalse(fitted.adjusted)
        }
    }

    @Test
    fun horizontalOverflowLeavesTheVerticalOriginAndSizeIntact() {
        val native = DiyGridGeometry(7, 7, 200, 330, 12, 30, false)
        val fitted = requireNotNull(native.fitViewport(1330, 2375))
        assertEquals(native.copy(cellWidth = 190, offsetX = 0), fitted.geometry)
        assertEquals(10, fitted.cellWidthDelta)
        assertEquals(0, fitted.cellHeightDelta)
        assertTrue(fitted.adjusted)
    }

    @Test
    fun fittingBothAxesUsesTheActualColumnAndRowCounts() {
        val native = DiyGridGeometry(5, 8, 280, 310, 8, 10, false)
        val fitted = requireNotNull(native.fitViewport(1330, 2375))
        assertEquals(DiyGridGeometry(5, 8, 266, 296, 0, 0, false), fitted.geometry)
        assertEquals(14, fitted.cellWidthDelta)
        assertEquals(14, fitted.cellHeightDelta)
        assertFalse(requireNotNull(fitted.geometry.fitViewport(1330, 2375)).adjusted)
    }

    @Test
    fun offsetAloneCanExceedTheRoundingAllowance() {
        val native = DiyGridGeometry(7, 7, 190, 339, 8, 10, false)
        val fitted = requireNotNull(native.fitViewport(1330, 2375))
        assertEquals(native.copy(offsetX = 0, offsetY = 0), fitted.geometry)
        assertFalse(fitted.adjusted)
    }

    @Test
    fun fittingDoesNotRescueInvalidOrientationDimensionsOrEmptyCells() {
        val native = DiyGridGeometry(7, 7, 190, 339, 0, 0, false)
        assertNull(native.copy(cellWidth = 394, cellHeight = 117).fitViewport(1330, 2375))
        assertNull(native.copy(cellHeight = 400, offsetY = 40).fitViewport(1330, 2375))
        assertNull(native.copy(landscape = true).fitViewport(1330, 2375))
        assertNull(native.fitViewport(2375, 1330))
        assertNull(native.fitViewport(0, 0))
        assertNull(DiyGridGeometry(7, 7, 2, 1, 4, 0, false).fitViewport(4, 9))
    }

    @Test
    fun fittingUsesLongArithmeticAtTheViewportLimit() {
        val native = DiyGridGeometry(1, 2, 100, 1_073_741_824, 0, 10, false)
        val fitted = requireNotNull(native.fitViewport(100, Int.MAX_VALUE))
        assertEquals(Int.MAX_VALUE / 2, fitted.geometry.cellHeight)
        assertEquals(1, fitted.cellHeightDelta)
    }

    @Test
    fun portraitHomeAcceptsItsMeasuredNativeGrid() {
        assertTrue(DiyGridGeometry(7, 7, 190, 339, 0, 0, false).fits(1330, 2375))
    }

    @Test
    fun asymmetricVerticalMarginsAllowMeasuredS26UltraGridButRejectExcessHeight() {
        assertTrue(DiyGridGeometry(7, 7, 190, 353, 0, 40, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 190, 400, 0, 40, false).fits(1330, 2375))
    }

    @Test
    fun marginAllowanceUsesTheLargerOfDoubleInsetAndOneSixteenthOfViewport() {
        assertTrue(DiyGridGeometry(7, 7, 202, 361, 0, 40, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 203, 361, 0, 40, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 202, 362, 0, 40, false).fits(1330, 2375))
        assertTrue(DiyGridGeometry(7, 7, 210, 339, -70, 0, false).fits(1330, 2375))
    }

    @Test
    fun observedWideCellsCannotRearrangePortraitIcons() {
        val source =
            List.of<GridSnapPlan.Item?>(
                GridSnapPlan.Item(1, 1149, 2077, 1, 1, 221, -71),
                GridSnapPlan.Item(2, 1149, 2077, 1, 1, 221, -71),
                GridSnapPlan.Item(3, 1149, 2077, 1, 1, 221, -71),
            )
        val unchecked =
            GridSnapPlan.build(7, 7, 394, 117, source, Map.of<Int?, GridSnapPlan.Slot?>())
        assertTrue(
            unchecked!!.values.stream().anyMatch { slot: GridSnapPlan.Slot? -> slot!!.x > 1330 }
        )
        assertFalse(DiyGridGeometry(7, 7, 394, 117, 0, 0, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 394, 117, 110, -21, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 394, 117, 58, -77, false).fits(1330, 2375))
    }

    @Test
    fun geometryFromLandscapeIsNeverUsedForPortraitProjection() {
        assertFalse(DiyGridGeometry(7, 7, 190, 339, 0, 0, true).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 394, 117, 0, 0, false).fits(2758, 819))
    }

    @Test
    fun nativeMarginDifferencesAndRoundingAreAllowed() {
        assertTrue(DiyGridGeometry(7, 7, 200, 339, -35, 0, false).fits(1330, 2375))
        assertTrue(DiyGridGeometry(7, 7, 191, 340, 0, 0, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, 300, 339, -35, 0, false).fits(1330, 2375))
    }

    @Test
    fun viewportChangesAreCheckedAgainWithoutCachingTheOldAcceptance() {
        val grid = DiyGridGeometry(7, 7, 190, 339, 0, 0, false)
        assertTrue(grid.fits(1330, 2375))
        assertFalse(grid.fits(1000, 2375))
        assertFalse(grid.fits(1330, 900))
        assertTrue(grid.fits(1330, 2375))
    }

    @Test
    fun customGridCountsUseTheirOwnDimensions() {
        assertTrue(DiyGridGeometry(5, 8, 288, 280, 0, 0, false).fits(1440, 2240))
    }

    @Test
    fun unmeasuredOrInvalidGeometryIsNotProjected() {
        assertFalse(DiyGridGeometry(7, 7, 190, 339, 0, 0, false).fits(0, 2375))
        assertFalse(DiyGridGeometry(7, 7, 190, 339, 0, 0, false).fits(1330, 0))
        assertFalse(DiyGridGeometry(0, 7, 190, 339, 0, 0, false).fits(1330, 2375))
        assertFalse(DiyGridGeometry(7, 7, -1, 339, 0, 0, false).fits(1330, 2375))
    }

    @Test
    fun extremeDimensionsAndOffsetsCannotOverflowIntoAcceptance() {
        assertFalse(
            DiyGridGeometry(20, 20, Int.MAX_VALUE, Int.MAX_VALUE, 0, 0, false).fits(1330, 2375)
        )
        assertFalse(
            DiyGridGeometry(7, 7, 190, 339, Int.MIN_VALUE, Int.MIN_VALUE, false).fits(1330, 2375)
        )
    }
}
