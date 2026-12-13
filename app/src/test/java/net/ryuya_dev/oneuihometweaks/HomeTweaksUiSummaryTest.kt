package net.ryuya_dev.oneuihometweaks

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTweaksUiSummaryTest {
    private val summary = HomeTweaksUiSummary(
        Locale.JAPANESE, "純正", "%1\$d / %2\$d", "最適化 %1\$d件", "最適化 %1\$d件 · 保持 %2\$d枚",
    )

    @Test
    fun countsEveryMotionCombinationWithAndWithoutUnlock() {
        for (size in 3..4) {
            for (mask in 0 until (1 shl size)) {
                val options = List(size) { mask and (1 shl it) != 0 }
                val expected = if (mask == 0) "純正" else "${mask.countOneBits()} / $size"
                assertEquals(expected, summary.motion(options))
            }
        }
    }

    @Test
    fun countsBothCachesIndependentlyWithEverySupportedSnapshotLimit() {
        for (mask in 0..3) {
            val graphics = mask and 1 != 0
            val thumbnails = mask and 2 != 0
            val count = "最適化 ${mask.countOneBits()}件"
            assertEquals(count, summary.memory(graphics, thumbnails, null))
            for (limit in 2..20) {
                assertEquals("$count · 保持 ${limit}枚", summary.memory(graphics, thumbnails, limit))
            }
        }
    }

    @Test
    fun respectsTranslatedArgumentOrder() {
        val korean = HomeTweaksUiSummary(Locale.KOREAN, "기본", "%2\$d개 중 %1\$d개", "%1\$d", "%2\$d / %1\$d")
        assertEquals("3개 중 1개", korean.motion(listOf(false, true, false)))
        assertEquals("5 / 2", korean.memory(true, true, 5))
    }
}
