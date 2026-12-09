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
    val skewX: Float = 0f,
    val skewY: Float = 0f,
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
    val skewX: Float = 0f,
    val skewY: Float = 0f,
) {
    /** スキュー成分を含む変換かどうか（`setMatrix` 適用判定に使用）。 */
    val hasSkew: Boolean
        get() = abs(skewX) > 1e-5f || abs(skewY) > 1e-5f
}

/**
 * ライブ表示中のタスクカードをタップした際、アプリを一度停止・再起動することなく
 * `appLeash` をカード位置からフルスクリーンへ滑らかに拡大復帰させるための純粋幾何計算。
 */
internal object RecentsLiveReturnGeometry {
    /**
     * One UI Home (`HighEndOpenParams` / `TaskValueCalculator`) 標準の Recents タスク起動時間。
     * `ValueAnimator` がシステム設定の `animator_duration_scale` を自動反映する。
     */
    const val RETURN_ANIMATION_DURATION_MS: Long = 350L

    /** One UI Home (`HighEndOpenParams` / `TaskLaunchAnimationDelegate`) 標準の Recents フェード時間。 */
    const val RECENTS_ALPHA_DURATION_MS: Long = 250L

    /** `TaskLaunchAnimationDelegate` の `clampToProgress(LINEAR, 0.2f, 1.0f)` 下限進捗。 */
    const val RECENTS_ALPHA_START_BOUND: Float = 0.2f

    /** Home Up の軽微な傾き（シア）を許容しつつ 90°/180° 回転や極端な歪みを除外するスキュー上限。 */
    private const val MAX_ALLOWED_SKEW = 0.15f

    /** 最小許容スケール（極端な潰れや異常値を除外）。 */
    private const val MIN_VALID_SCALE = 0.05f

    /**
     * 現在のリーシュ行列とソース領域から、安全な拡大復帰アニメーションが実行可能か判定する。
     *
     * Home Up の傾きスタイル等に伴う微少シア（`|skew| <= 0.15` かつ正の行列式）も許容し、
     * 90°/180° 反転や潰れた異常行列のみ除外する。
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
        if (abs(skewX) > MAX_ALLOWED_SKEW || abs(skewY) > MAX_ALLOWED_SKEW) return false
        val det = scaleX * scaleY - skewX * skewY
        if (!det.isFinite() || det <= MIN_VALID_SCALE * MIN_VALID_SCALE) return false
        return true
    }

    /**
     * `TaskLaunchAnimationDelegate` と同じタイミング（`alphaDuration=250ms`・下限 `0.2f` からの線形減衰）で
     * 線形経過進捗 `linearFraction ∈ [0, 1]` に対応する Recents 背景の透過率を計算する。
     */
    fun computeRecentsAlpha(linearFraction: Float): Float {
        if (!linearFraction.isFinite()) return 0f
        val elapsedMs = linearFraction.coerceIn(0f, 1f) * RETURN_ANIMATION_DURATION_MS
        val alphaProgress = (elapsedMs / RECENTS_ALPHA_DURATION_MS).coerceIn(0f, 1f)
        if (alphaProgress <= RECENTS_ALPHA_START_BOUND) return 1f
        if (alphaProgress >= 1f) return 0f
        val clamped = (alphaProgress - RECENTS_ALPHA_START_BOUND) / (1f - RECENTS_ALPHA_START_BOUND)
        return (1f - clamped).coerceIn(0f, 1f)
    }

    /**
     * 開始状態からフルスクリーン（単位行列・ソース全面クロップ・角丸 0・Recents 透過 0）へ
     * 単一の進捗 `fraction` で線形補間したフレーム状態を計算する。
     */
    fun interpolate(start: RecentsLiveReturnStart, fraction: Float): RecentsLiveReturnFrame {
        val t = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 1f
        return interpolate(
            start = start,
            positionProgress = t,
            cornerProgress = t,
            recentsAlpha = (1f - t).coerceIn(0f, 1f),
        )
    }

    /**
     * 位置・スケール進捗 [positionProgress]、角丸進捗 [cornerProgress]、および
     * Recents 背景透過率 [recentsAlpha] を個別に指定してフレーム状態を計算する。
     */
    fun interpolate(
        start: RecentsLiveReturnStart,
        positionProgress: Float,
        cornerProgress: Float,
        recentsAlpha: Float,
    ): RecentsLiveReturnFrame {
        val pos = if (positionProgress.isFinite()) positionProgress.coerceIn(0f, 1f) else 1f
        val corner = if (cornerProgress.isFinite()) cornerProgress.coerceIn(0f, 1f) else 1f
        val alpha = if (recentsAlpha.isFinite()) recentsAlpha.coerceIn(0f, 1f) else 0f
        if (pos >= 1f && corner >= 1f && alpha <= 0f) {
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
        val invPos = 1f - pos
        val left = (start.cropLeft * invPos).roundToInt().coerceIn(0, start.sourceWidth)
        val top = (start.cropTop * invPos).roundToInt().coerceIn(0, start.sourceHeight)
        val right = (start.cropRight + (start.sourceWidth - start.cropRight) * pos)
            .roundToInt()
            .coerceIn(left, start.sourceWidth)
        val bottom = (start.cropBottom + (start.sourceHeight - start.cropBottom) * pos)
            .roundToInt()
            .coerceIn(top, start.sourceHeight)
        return RecentsLiveReturnFrame(
            scaleX = start.scaleX + (1f - start.scaleX) * pos,
            scaleY = start.scaleY + (1f - start.scaleY) * pos,
            translateX = start.translateX * invPos,
            translateY = start.translateY * invPos,
            cropLeft = left,
            cropTop = top,
            cropRight = right,
            cropBottom = bottom,
            cornerRadius = (start.cornerRadius * (1f - corner)).coerceAtLeast(0f),
            recentsAlpha = alpha,
            skewX = start.skewX * invPos,
            skewY = start.skewY * invPos,
        )
    }
}
