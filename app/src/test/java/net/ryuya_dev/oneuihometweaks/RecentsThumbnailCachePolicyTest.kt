package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Test

/** 履歴サムネイルキャッシュ上限ポリシーの単体テスト。 */
class RecentsThumbnailCachePolicyTest {
    @Test
    fun capsOversizedStockLimitsWhenEnabled() {
        assertEquals(
            10,
            RecentsThumbnailCachePolicy.targetSize(
                stockSize = 40,
                enabled = true,
                dietLimit = RecentsThumbnailCachePolicy.DIET_MAIN_MAX,
            ),
        )
        assertEquals(
            6,
            RecentsThumbnailCachePolicy.targetSize(
                stockSize = 20,
                enabled = true,
                dietLimit = RecentsThumbnailCachePolicy.DIET_CAROUSEL_MAX,
            ),
        )
    }

    @Test
    fun preservesStockLimitsWhenDisabledOrAlreadySmaller() {
        assertEquals(
            40,
            RecentsThumbnailCachePolicy.targetSize(
                stockSize = 40,
                enabled = false,
                dietLimit = RecentsThumbnailCachePolicy.DIET_MAIN_MAX,
            ),
        )
        assertEquals(
            4,
            RecentsThumbnailCachePolicy.targetSize(
                stockSize = 4,
                enabled = true,
                dietLimit = RecentsThumbnailCachePolicy.DIET_CAROUSEL_MAX,
            ),
        )
    }
}
