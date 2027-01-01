package net.ryuya_dev.oneuihometweaks

import kotlin.jvm.JvmRecord
import kotlin.math.abs

/** ホームの実測表示領域に収まるかを判定するためのグリッド寸法。 */
@JvmRecord
data class DiyGridGeometry(
    val columns: Int,
    val rows: Int,
    val cellWidth: Int,
    val cellHeight: Int,
    val offsetX: Int,
    val offsetY: Int,
    val landscape: Boolean,
) {
    fun fits(viewportWidth: Int, viewportHeight: Int): Boolean {
        if (
            landscape ||
                columns < 1 ||
                rows < 1 ||
                columns > 20 ||
                rows > 20 ||
                cellWidth < 1 ||
                cellHeight < 1 ||
                viewportWidth < 1 ||
                viewportHeight <= viewportWidth
        )
            return false

        val insetX = abs((offsetX).toLong())
        val insetY = abs((offsetY).toLong())
        if (insetX > viewportWidth || insetY > viewportHeight) return false

        // 通常ホームと DIY ホームの余白差は上下・左右で非対称になるため、片側の差の
        // 2 倍と表示領域の 1/16 の大きい方を許容し、さらに各セルの丸め誤差を 1px 見込む。
        val slackX = maxOf(2L * insetX, viewportWidth / 16L)
        val slackY = maxOf(2L * insetY, viewportHeight / 16L)
        return columns.toLong() * cellWidth <= viewportWidth + slackX + columns &&
            rows.toLong() * cellHeight <= viewportHeight + slackY + rows
    }

    override fun toString(): String =
        "DiyGridGeometry[columns=$columns, rows=$rows, cellWidth=$cellWidth, cellHeight=$cellHeight, offsetX=$offsetX, offsetY=$offsetY, landscape=$landscape]"
}
