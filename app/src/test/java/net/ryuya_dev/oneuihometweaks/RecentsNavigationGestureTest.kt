package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.*
import org.junit.Test

open class RecentsNavigationGestureTest {
    private fun navigation(): RecentsNavigationGesture? {
        return RecentsNavigationGesture(1440, 3120, 80, 80, 94, 24)
    }

    @Test
    open fun homeOnlyFromBottomAndBeyondNativeCancelArea() {
        val n = navigation()
        assertFalse(n!!.event(10, 0, 1, 720f, 3114f)!!.consume)
        assertEquals(0, n!!.event(10, 1, 1, 720f, 3000f)!!.command)
        n!!.event(20, 0, 1, 720f, 3114f)
        val home = n!!.event(20, 1, 1, 720f, 1800f)!!
        assertEquals(3, home.command)
        assertTrue(home.cancelChild)
        assertEquals(0, n!!.event(20, 1, 1, 720f, 1800f)!!.command)
    }

    @Test
    open fun edgeStationaryAndSlightJitterTapsPassThroughToRightEdgeLiveCard() {
        // 縦 Recents で右端ライブカードがシステムバック領域 (edges.right=175) に重なる実機条件を再現する。
        val n = RecentsNavigationGesture(1440, 3120, 175, 175, 94, 24)

        // 静止タップは DOWN/UP ともに消費・キャンセルされず TaskView.performClick へ到達する。
        val down = n.event(10, 0, 1, 1320f, 1400f)!!
        assertFalse(down.consume)
        assertFalse(down.cancelChild)
        assertEquals(0, down.command)
        val up = n.event(10, 1, 1, 1320f, 1400f)!!
        assertFalse(up.consume)
        assertFalse(up.cancelChild)
        assertEquals(0, up.command)

        // しきい値未満のわずかな指ブレ付きタップもそのまま通過する。
        assertEquals(RecentsNavigationGesture.NONE, n.event(20, 0, 1, 1320f, 1400f))
        assertEquals(RecentsNavigationGesture.NONE, n.event(20, 2, 1, 1312f, 1404f))
        assertEquals(RecentsNavigationGesture.NONE, n.event(20, 1, 1, 1312f, 1404f))
    }

    @Test
    open fun bothBackEdgesCancelChildBeforeScrollAndReturnOneCommand() {
        for (x in intArrayOf(6, 1434)) {
            val n = navigation()
            val down = n!!.event(10, 0, 1, x.toFloat(), 1550f)!!
            assertFalse(down.consume)
            assertFalse(down.cancelChild)

            // 内側移動がしきい値を超えた初回 MOVE で子へ ACTION_CANCEL を送り、以降の移動を完全遮断する。
            val engage = n.event(10, 2, 1, 720f, 1550f)!!
            assertFalse(engage.consume)
            assertTrue(engage.cancelChild)
            assertEquals(0, engage.command)

            val move = n.event(10, 2, 1, 680f, 1550f)!!
            assertTrue(move.consume)
            assertFalse(move.cancelChild)

            val up = n.event(10, 1, 1, 720f, 1550f)!!
            assertTrue(up.consume)
            assertFalse(up.cancelChild)
            assertEquals(4, up.command)
            assertEquals(0, n.event(10, 1, 1, 720f, 1550f)!!.command)
        }
    }

    @Test
    open fun verticalSwipeFromRightEdgeReleasesBackCandidateForTaskDismiss() {
        val n = RecentsNavigationGesture(1440, 3120, 175, 175, 94, 24)
        assertEquals(RecentsNavigationGesture.NONE, n.event(10, 0, 1, 1320f, 1500f))
        assertEquals(RecentsNavigationGesture.NONE, n.event(10, 2, 1, 1318f, 1420f))
        // 縦スワイプ確定後は途中から内側へ動いても戻る誤発火にならない。
        assertEquals(RecentsNavigationGesture.NONE, n.event(10, 2, 1, 1100f, 1400f))
        assertEquals(RecentsNavigationGesture.NONE, n.event(10, 1, 1, 1100f, 1400f))
    }

    @Test
    open fun cancelledAndReversedEdgesDoNotNavigate() {
        val n = navigation()
        n!!.event(10, 0, 1, 6f, 1550f)
        assertTrue(n.event(10, 2, 1, 50f, 1550f)!!.cancelChild)
        assertTrue(n.event(10, 3, 1, 500f, 1550f)!!.consume)
        assertEquals(0, n.event(10, 1, 1, 720f, 1550f)!!.command)

        n.event(20, 0, 1, 6f, 1550f)
        assertTrue(n.event(20, 2, 1, 600f, 1550f)!!.cancelChild)
        val reversedUp = n.event(20, 1, 1, 7f, 1550f)!!
        assertTrue(reversedUp.consume)
        assertEquals(0, reversedUp.command)
    }

    @Test
    open fun multitouchAfterEngageCannotBecomeBackAndRemainsBlockedUntilUp() {
        val n = navigation()
        n!!.event(10, 0, 1, 6f, 1550f)
        assertTrue(n.event(10, 2, 1, 40f, 1550f)!!.cancelChild)
        assertTrue(n.event(10, 5, 2, 500f, 1550f)!!.consume)
        val up = n.event(10, 1, 1, 720f, 1550f)!!
        assertTrue(up.consume)
        assertEquals(0, up.command)
        assertFalse(n.event(20, 0, 1, 720f, 1550f)!!.consume)
    }

    @Test
    open fun cardSwipesAndStaleStreamsAreNotNavigation() {
        val n = navigation()
        n!!.event(10, 0, 1, 1200f, 1550f)
        assertEquals(RecentsNavigationGesture.NONE, n.event(10, 1, 1, 400f, 1550f))
        n.event(20, 0, 1, 720f, 3114f)
        assertEquals(0, n.event(19, 1, 1, 720f, 1800f)!!.command)
        n.event(30, 0, 1, 6f, 1550f)
        assertEquals(0, n.event(30, 1, 1, 300f, 2200f)!!.command)
    }

    @Test
    open fun landscapeUsesItsOwnBottomAndBothBackEdges() {
        val n = RecentsNavigationGesture(3120, 1440, 80, 80, 60, 24)
        n.event(10, 0, 1, 1560f, 1434f)
        assertEquals(3, n.event(10, 1, 1, 1560f, 800f)!!.command)
        n.event(20, 0, 1, 6f, 720f)
        val left = n.event(20, 1, 1, 500f, 720f)!!
        assertTrue(left.cancelChild)
        assertEquals(4, left.command)
        n.event(30, 0, 1, 3114f, 720f)
        val right = n.event(30, 1, 1, 2600f, 720f)!!
        assertTrue(right.cancelChild)
        assertEquals(4, right.command)
        assertEquals(RecentsNavigationGesture.NONE, n.event(40, 0, 1, 1560f, 720f))
    }

    @Test(expected = IllegalArgumentException::class)
    open fun missingEdgeRegionsAreRejected() {
        RecentsNavigationGesture(1440, 3120, 0, 0, 94, 24)
    }
}
