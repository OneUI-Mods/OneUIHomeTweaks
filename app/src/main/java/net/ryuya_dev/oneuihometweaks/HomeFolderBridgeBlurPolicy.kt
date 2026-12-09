package net.ryuya_dev.oneuihometweaks

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * フォルダ表示中のランチャー背景ブラーを、横向き／縦向きアプリからのホーム復帰時に
 * `RemoteWallpaperAnim` リーシュ直上で一時橋渡しするための純粋ポリシー。
 */
internal object HomeFolderBridgeBlurPolicy {
    const val MIN_CROP_EXTENT_PX: Int = 3200
    const val MAX_BLUR_RADIUS_PX: Int = 1000
    const val DEFAULT_ALPHA_255: Int = 255
    const val BRIDGE_LAYER_Z: Int = 100
    private const val FULL_SCREEN_REGION_RATIO: Float = 0.9f

    /**
     * `BlurRegion` の矩形がルート画面全体（90% 以上）を覆う全画面ブラーかを判定する。
     *
     * ホーム画面上のブラー付きウィジェットや検索バー等の部分ブラーをフォルダ全画面ブラーと誤認しないために使用する。
     */
    fun isFullScreenBlurRegion(
        regionWidth: Int,
        regionHeight: Int,
        rootWidth: Int,
        rootHeight: Int,
    ): Boolean {
        if (rootWidth <= 0 || rootHeight <= 0 || regionWidth <= 0 || regionHeight <= 0) return false
        return regionWidth >= rootWidth * FULL_SCREEN_REGION_RATIO &&
            regionHeight >= rootHeight * FULL_SCREEN_REGION_RATIO
    }

    /**
     * ランチャー背景ブラーの再現に必要な最小パラメータ群。
     */
    data class BlurSpec(
        val radius: Int,
        val alpha255: Int,
        val colorCurve: Any?,
    ) {
        val isEffective: Boolean
            get() = radius in 1..MAX_BLUR_RADIUS_PX && alpha255 > 0
    }

    /**
     * `BlurRegion.alpha` (0.0..1.0) を `0..255` の整数透過率へ正規化する。
     */
    fun normalizeRegionAlphaTo255(alphaFloat: Float): Int {
        if (!alphaFloat.isFinite()) return DEFAULT_ALPHA_255
        return (alphaFloat.coerceIn(0f, 1f) * 255f).roundToInt()
    }

    /**
     * `BackgroundBlurDrawable.mAlpha` (0..255) と半径から有効な [BlurSpec] を組み立てる。
     */
    fun buildSpec(radius: Int, alpha255: Int, colorCurve: Any?): BlurSpec? {
        if (radius !in 1..MAX_BLUR_RADIUS_PX) return null
        val clampedAlpha = alpha255.coerceIn(0, DEFAULT_ALPHA_255)
        if (clampedAlpha <= 0) return null
        return BlurSpec(
            radius = radius,
            alpha255 = clampedAlpha,
            colorCurve = colorCurve,
        )
    }

    /**
     * 縦横回転・ズーム (`scale=1.4` 等の負平行移動) 中でも画面全域を 1px の隙間なく覆う
     * ウィンドウクロップ基準幅を算出する。
     */
    fun resolveBridgeCropExtent(boundsWidth: Int, boundsHeight: Int): Int {
        val longestEdge = max(boundsWidth, boundsHeight)
        return max(longestEdge, MIN_CROP_EXTENT_PX)
    }

    /**
     * 橋渡しブラーが表示中かつ Recents 未ホールドの期間に、`RecentsActivity` 側の
     * 中途半端なブラー領域による二重ブラーを抑制すべきか判定する。
     */
    fun shouldSuppressRecentsBlur(
        preserveLauncherBlur: Boolean,
        sessionHeld: Boolean,
        bridgeShowing: Boolean,
        incomingRegionCount: Int,
    ): Boolean = preserveLauncherBlur && !sessionHeld && bridgeShowing && incomingRegionCount > 0
}
