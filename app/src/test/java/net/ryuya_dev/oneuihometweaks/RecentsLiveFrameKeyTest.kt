package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RecentsLiveFrameKey] のゼロアロケーション幾何比較キャッシュを検証する単体テスト。
 */
class RecentsLiveFrameKeyTest {
    @Test
    fun matchesOnlyWhenMatrixBoundsAndCornersAreIdentical() {
        val key = RecentsLiveFrameKey()
        val matrix = floatArrayOf(0.66f, 0f, 1237f, 0f, 0.66f, 340f, 0f, 0f, 1f)
        val corners = floatArrayOf(58.5f, 58.5f, 58.5f, 58.5f, 58.5f, 58.5f, 58.5f, 58.5f)

        assertFalse(key.matches(matrix, 0f, 0f, 909f, 1848f, corners))

        key.update(matrix, 0f, 0f, 909f, 1848f, corners)
        assertTrue(key.matches(matrix.copyOf(), 0f, 0f, 909f, 1848f, corners.copyOf()))

        // 行列の平行移動が変われば不一致になること。
        val moved = matrix.copyOf().apply { this[2] += 1f }
        assertFalse(key.matches(moved, 0f, 0f, 909f, 1848f, corners))

        // 矩形サイズが変われば不一致になること。
        assertFalse(key.matches(matrix, 0f, 0f, 910f, 1848f, corners))

        // 角丸が変われば不一致になること。
        val changedCorners = corners.copyOf().apply { this[0] = 60f }
        assertFalse(key.matches(matrix, 0f, 0f, 909f, 1848f, changedCorners))

        // リセット後は再び不一致になること。
        key.reset()
        assertFalse(key.matches(matrix, 0f, 0f, 909f, 1848f, corners))
    }
}
