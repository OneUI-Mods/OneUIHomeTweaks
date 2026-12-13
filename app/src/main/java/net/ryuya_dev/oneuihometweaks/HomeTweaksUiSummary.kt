package net.ryuya_dev.oneuihometweaks

import java.util.Locale

/** 画面で選べる項目だけを集計し、表示言語に合わせて整形する。 */
internal class HomeTweaksUiSummary(
    private val locale: Locale,
    private val stockMotion: String,
    private val motionCount: String,
    private val cacheCount: String,
    private val cacheSnapshots: String,
) {
    fun motion(visibleOptions: List<Boolean>): String {
        val enabled = visibleOptions.count { it }
        return if (enabled == 0) stockMotion else motionCount.format(locale, enabled, visibleOptions.size)
    }

    fun memory(trimGraphics: Boolean, limitThumbnails: Boolean, snapshots: Int?): String {
        val enabled = listOf(trimGraphics, limitThumbnails).count { it }
        return if (snapshots == null) cacheCount.format(locale, enabled)
        else cacheSnapshots.format(locale, enabled, snapshots)
    }
}
