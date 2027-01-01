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
    data class Fitted(
        val geometry: DiyGridGeometry,
        val cellWidthDelta: Int,
        val cellHeightDelta: Int,
    ) {
        val adjusted: Boolean get() = cellWidthDelta != 0 || cellHeightDelta != 0
    }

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

    /** 向きと寸法を検証した後、丸め誤差を超えて右端・下端からはみ出す軸だけを補正する。 */
    fun fitViewport(viewportWidth: Int, viewportHeight: Int): Fitted? {
        if (!fits(viewportWidth, viewportHeight)) return null
        val overflowsX =
            offsetX >= 0 && offsetX.toLong() + columns.toLong() * cellWidth > viewportWidth.toLong() + columns
        val overflowsY =
            offsetY >= 0 && offsetY.toLong() + rows.toLong() * cellHeight > viewportHeight.toLong() + rows
        val nextCellWidth = if (overflowsX) viewportWidth / columns else cellWidth
        val nextCellHeight = if (overflowsY) viewportHeight / rows else cellHeight
        if (nextCellWidth < 1 || nextCellHeight < 1) return null
        return Fitted(
            geometry = copy(
                cellWidth = nextCellWidth,
                cellHeight = nextCellHeight,
                offsetX = if (overflowsX) 0 else offsetX,
                offsetY = if (overflowsY) 0 else offsetY,
            ),
            cellWidthDelta = cellWidth - nextCellWidth,
            cellHeightDelta = cellHeight - nextCellHeight,
        )
    }

    override fun toString(): String =
        "DiyGridGeometry[columns=$columns, rows=$rows, cellWidth=$cellWidth, cellHeight=$cellHeight, offsetX=$offsetX, offsetY=$offsetY, landscape=$landscape]"
}
