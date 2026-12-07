package net.ryuya_dev.oneuihometweaks

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * ライブタイルから元アプリへシームレス復帰するアニメーションの開始状態を表す不変データ。
 */
internal data class RecentsLiveReturnStart(
    val scaleX: Float,
    val scaleY: Float,
    val translateX: Float,
    val translateY: Float,
    val cropLeft: Int,
    val cropTop: Int,
    val cropRight: Int,
    val cropBottom: Int,
    val cornerRadius: Float,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

/**
 * ライブタイル復帰アニメーションの任意フレーム (`fraction ∈ [0, 1]`) における変換結果。
 */
internal data class RecentsLiveReturnFrame(
    val scaleX: Float,
    val scaleY: Float,
    val translateX: Float,
    val translateY: Float,
    val cropLeft: Int,
    val cropTop: Int,
    val cropRight: Int,
    val cropBottom: Int,
    val cornerRadius: Float,
    val recentsAlpha: Float,
)

/**
 * ライブ表示中のタスクカードをタップした際、アプリを一度停止・再起動することなく
 * `appLeash` をカード位置からフルスクリーンへ滑らかに拡大復帰させるための純粋幾何計算。
 */
internal object RecentsLiveReturnGeometry {
    /** 回転・スキュー無しとみなす行列スキュー成分の許容誤差。 */
    private const val MAX_SKEW_EPSILON = 1e-3f

    /** 最小許容スケール（極端な潰れや異常値を除外）。 */
    private const val MIN_VALID_SCALE = 0.05f

    /**
     * 現在のリーシュ行列とソース領域から、回転を伴わない安全な拡大復帰アニメーションが実行可能か判定する。
     */
    fun canAnimateReturn(
        leashMatrixValues: FloatArray,
        sourceWidth: Int,
        sourceHeight: Int,
    ): Boolean {
        if (leashMatrixValues.size < 9) return false
        if (sourceWidth <= 1 || sourceHeight <= 1) return false
        for (i in 0 until 6) {
            if (!leashMatrixValues[i].isFinite()) return false
        }
        val scaleX = leashMatrixValues[0]
        val skewX = leashMatrixValues[1]
        val skewY = leashMatrixValues[3]
        val scaleY = leashMatrixValues[4]
        if (scaleX < MIN_VALID_SCALE || scaleY < MIN_VALID_SCALE) return false
        if (abs(skewX) > MAX_SKEW_EPSILON || abs(skewY) > MAX_SKEW_EPSILON) return false
        return true
    }

    /**
     * 開始状態からフルスクリーン（単位行列・ソース全面クロップ・角丸 0・Recents 透過 0）へ
     * 指定進捗 `fraction` で線形補間したフレーム状態を計算する。
     */
    fun interpolate(start: RecentsLiveReturnStart, fraction: Float): RecentsLiveReturnFrame {
        val t = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 1f
        if (t >= 1f) {
            return RecentsLiveReturnFrame(
                scaleX = 1f,
                scaleY = 1f,
                translateX = 0f,
                translateY = 0f,
                cropLeft = 0,
                cropTop = 0,
                cropRight = start.sourceWidth,
                cropBottom = start.sourceHeight,
                cornerRadius = 0f,
                recentsAlpha = 0f,
            )
        }
        val inv = 1f - t
        val left = (start.cropLeft * inv).roundToInt().coerceIn(0, start.sourceWidth)
        val top = (start.cropTop * inv).roundToInt().coerceIn(0, start.sourceHeight)
        val right = (start.cropRight + (start.sourceWidth - start.cropRight) * t)
            .roundToInt()
            .coerceIn(left, start.sourceWidth)
        val bottom = (start.cropBottom + (start.sourceHeight - start.cropBottom) * t)
            .roundToInt()
            .coerceIn(top, start.sourceHeight)
        return RecentsLiveReturnFrame(
            scaleX = start.scaleX + (1f - start.scaleX) * t,
            scaleY = start.scaleY + (1f - start.scaleY) * t,
            translateX = start.translateX * inv,
            translateY = start.translateY * inv,
            cropLeft = left,
            cropTop = top,
            cropRight = right,
            cropBottom = bottom,
            cornerRadius = (start.cornerRadius * inv).coerceAtLeast(0f),
            recentsAlpha = inv.coerceIn(0f, 1f),
        )
    }
}
