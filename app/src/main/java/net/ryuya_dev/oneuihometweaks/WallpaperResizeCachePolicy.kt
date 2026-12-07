package net.ryuya_dev.oneuihometweaks

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 壁紙サーフェスの向き分類。
 */
internal enum class WallpaperSurfaceOrientation {
    PORTRAIT,
    LANDSCAPE,
    SQUARE,
}

/**
 * CenterCrop 描画時の元画像切り出し矩形を表す純粋な整数矩形。
 */
internal data class WallpaperCropSourceRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * キャッシュ済み壁紙の識別メタデータ。
 */
internal data class WallpaperBitmapKey(
    val identityHash: Int,
    val generationId: Int,
    val width: Int,
    val height: Int,
)

/**
 * ライブ壁紙のサーフェスサイズ変更（横向き↔縦向き回転など）に伴う一時的な黒塗りフレームを
 * キャッシュ壁紙で代替するタイミングと幾何計算を管理する純粋ロジック。
 *
 * `MultiplePictureWallpaper` は `onSurfaceChanged` によるサイズ変化を検知した瞬間に
 * ページキャッシュを破棄し、非同期再デコードが完了するまでの 400〜600ms の間
 * `canvas.drawColor(Color.BLACK)` を描画し続ける。
 * 本ポリシーはサイズ変更直後の猶予時間内かつ実ビットマップ未描画の単色フレームのみを
 * フォールバック対象とすることで、意図的な単色壁紙や通常描画には一切干渉しない。
 */
internal class WallpaperResizeCachePolicy(
    private val fallbackWindowMs: Long = DEFAULT_FALLBACK_WINDOW_MS,
) {
    private var lastSurfaceWidth: Int = 0
    private var lastSurfaceHeight: Int = 0
    private var lastRealBitmapWidth: Int = 0
    private var lastRealBitmapHeight: Int = 0
    private var fallbackDeadlineMs: Long = 0L

    /**
     * `WallpaperService.Engine.onSurfaceChanged` でサーフェス寸法が変化した際に呼び出す。
     *
     * 直前の寸法から変化していた場合、再デコード完了までの猶予ウィンドウを開く。
     */
    fun onSurfaceChanged(width: Int, height: Int, nowMs: Long) {
        if (width <= 1 || height <= 1) return
        val changed =
            (lastSurfaceWidth > 0 && lastSurfaceHeight > 0 && (lastSurfaceWidth != width || lastSurfaceHeight != height)) ||
                (lastRealBitmapWidth > 0 && lastRealBitmapHeight > 0 && (lastRealBitmapWidth != width || lastRealBitmapHeight != height))
        lastSurfaceWidth = width
        lastSurfaceHeight = height
        if (changed) {
            fallbackDeadlineMs = nowMs + fallbackWindowMs
        }
    }

    /**
     * フレーム描画開始時にキャンバス寸法を確認し、前回実描画サイズと異なっていれば猶予ウィンドウを開く。
     */
    fun onFrameStarted(canvasWidth: Int, canvasHeight: Int, nowMs: Long) {
        if (canvasWidth <= 1 || canvasHeight <= 1) return
        val sizeChangedFromSurface =
            lastSurfaceWidth > 0 && lastSurfaceHeight > 0 && (lastSurfaceWidth != canvasWidth || lastSurfaceHeight != canvasHeight)
        val sizeChangedFromLastDraw =
            lastRealBitmapWidth > 0 && lastRealBitmapHeight > 0 && (lastRealBitmapWidth != canvasWidth || lastRealBitmapHeight != canvasHeight)
        lastSurfaceWidth = canvasWidth
        lastSurfaceHeight = canvasHeight
        if (sizeChangedFromSurface || sizeChangedFromLastDraw) {
            fallbackDeadlineMs = nowMs + fallbackWindowMs
        }
    }

    /**
     * 実ビットマップが描画されたことを記録し、現在サイズに対するフォールバック猶予を終了する。
     */
    fun onRealBitmapDrawn(canvasWidth: Int, canvasHeight: Int) {
        if (canvasWidth <= 1 || canvasHeight <= 1) return
        lastSurfaceWidth = canvasWidth
        lastSurfaceHeight = canvasHeight
        lastRealBitmapWidth = canvasWidth
        lastRealBitmapHeight = canvasHeight
        fallbackDeadlineMs = 0L
    }

    /**
     * `drawBitmap` が呼ばれず `drawColor` のみで終了したフレームに対して、
     * キャッシュ壁紙によるフォールバック描画を行うべきかを判定する。
     */
    fun shouldUseFallback(canvasWidth: Int, canvasHeight: Int, nowMs: Long): Boolean {
        if (canvasWidth <= 1 || canvasHeight <= 1) return false
        if (lastRealBitmapWidth <= 0 || lastRealBitmapHeight <= 0) return false
        if (fallbackDeadlineMs <= 0L) return false
        return nowMs <= fallbackDeadlineMs
    }

    /**
     * サーフェス破棄時に内部状態を初期化する。
     */
    fun reset() {
        lastSurfaceWidth = 0
        lastSurfaceHeight = 0
        lastRealBitmapWidth = 0
        lastRealBitmapHeight = 0
        fallbackDeadlineMs = 0L
    }

    companion object {
        /** サイズ変更後の非同期再デコードをカバーするフォールバック有効時間（ミリ秒）。 */
        internal const val DEFAULT_FALLBACK_WINDOW_MS: Long = 2_500L

        /** 画面全体壁紙としてキャッシュ対象とみなす最小カバー率。 */
        private const val MIN_COVERAGE_RATIO: Float = 0.85f

        /** フル画面描画とみなす端オフセット許容割合。 */
        private const val MAX_EDGE_OFFSET_RATIO: Float = 0.08f

        /** フェード途中画像を除外するための最小不透明度。 */
        private const val MIN_OPAQUE_ALPHA: Int = 230

        /**
         * 幅と高さからサーフェスの向き分類を返す。
         */
        fun classifyOrientation(width: Int, height: Int): WallpaperSurfaceOrientation = when {
            width < height -> WallpaperSurfaceOrientation.PORTRAIT
            width > height -> WallpaperSurfaceOrientation.LANDSCAPE
            else -> WallpaperSurfaceOrientation.SQUARE
        }

        /**
         * `drawBitmap` の描画先矩形と不透明度から、キャッシュに保存すべきフル画面壁紙か判定する。
         *
         * ページスワイプ途中のオフセット画像や半透明フェード途中の画像を除外し、
         * 安定した壁紙フレームのみをキャッシュする。
         */
        fun isFullScreenWallpaperCandidate(
            canvasWidth: Int,
            canvasHeight: Int,
            dstLeft: Float,
            dstTop: Float,
            dstRight: Float,
            dstBottom: Float,
            paintAlpha: Int,
        ): Boolean {
            if (canvasWidth <= 1 || canvasHeight <= 1) return false
            if (paintAlpha < MIN_OPAQUE_ALPHA) return false
            val dstWidth = dstRight - dstLeft
            val dstHeight = dstBottom - dstTop
            if (dstWidth < canvasWidth * MIN_COVERAGE_RATIO || dstHeight < canvasHeight * MIN_COVERAGE_RATIO) {
                return false
            }
            val maxOffsetX = canvasWidth * MAX_EDGE_OFFSET_RATIO
            val maxOffsetY = canvasHeight * MAX_EDGE_OFFSET_RATIO
            return abs(dstLeft) <= maxOffsetX && abs(dstTop) <= maxOffsetY
        }

        /**
         * ターゲット寸法に対して最適なフォールバック候補スロットを選択する。
         *
         * 優先順位:
         * 1. 寸法が完全一致するスロット（縦向き復帰時はピクセル完全一致で復元できる）
         * 2. ターゲットと同じ向きのスロット
         * 3. 直前に正常描画されたスロット（異向きの場合は CenterCrop で描画する）
         * 4. 残存する任意の有効スロット
         */
        fun <T> selectFallbackCandidate(
            targetWidth: Int,
            targetHeight: Int,
            portrait: Pair<T, Pair<Int, Int>>?,
            landscape: Pair<T, Pair<Int, Int>>?,
            square: Pair<T, Pair<Int, Int>>?,
            latestOrientation: WallpaperSurfaceOrientation?,
        ): T? {
            if (targetWidth <= 1 || targetHeight <= 1) return null
            val slots = listOfNotNull(portrait, landscape, square)
            if (slots.isEmpty()) return null

            // 1. 寸法完全一致を最優先する。
            for ((candidate, size) in slots) {
                if (size.first == targetWidth && size.second == targetHeight) {
                    return candidate
                }
            }

            // 2. 同じ向きのスロットを優先する。
            val targetOrientation = classifyOrientation(targetWidth, targetHeight)
            val sameOrientation = when (targetOrientation) {
                WallpaperSurfaceOrientation.PORTRAIT -> portrait?.first
                WallpaperSurfaceOrientation.LANDSCAPE -> landscape?.first
                WallpaperSurfaceOrientation.SQUARE -> square?.first
            }
            if (sameOrientation != null) return sameOrientation

            // 3. 最後に正常描画された向きのスロットを使う。
            val latest = when (latestOrientation) {
                WallpaperSurfaceOrientation.PORTRAIT -> portrait?.first
                WallpaperSurfaceOrientation.LANDSCAPE -> landscape?.first
                WallpaperSurfaceOrientation.SQUARE -> square?.first
                null -> null
            }
            if (latest != null) return latest

            // 4. 残存する最初の有効スロットへフォールバックする。
            return slots.first().first
        }

        /**
         * アスペクト比を維持したままターゲット全面を覆う CenterCrop 用の元画像切り出し矩形を計算する。
         */
        fun computeCenterCropSrcRect(
            srcWidth: Int,
            srcHeight: Int,
            dstWidth: Int,
            dstHeight: Int,
        ): WallpaperCropSourceRect {
            if (srcWidth <= 0 || srcHeight <= 0) {
                return WallpaperCropSourceRect(0, 0, 0, 0)
            }
            if (dstWidth <= 0 || dstHeight <= 0 || (srcWidth == dstWidth && srcHeight == dstHeight)) {
                return WallpaperCropSourceRect(0, 0, srcWidth, srcHeight)
            }
            val srcAspect = srcWidth.toDouble() / srcHeight.toDouble()
            val dstAspect = dstWidth.toDouble() / dstHeight.toDouble()
            return if (srcAspect > dstAspect) {
                // 元画像の方が横長のため、左右を均等にトリミングする。
                val cropWidth = (srcHeight * dstAspect).roundToInt().coerceIn(1, srcWidth)
                val left = ((srcWidth - cropWidth) / 2).coerceIn(0, srcWidth - cropWidth)
                WallpaperCropSourceRect(left, 0, left + cropWidth, srcHeight)
            } else {
                // 元画像の方が縦長のため、上下を均等にトリミングする。
                val cropHeight = (srcWidth / dstAspect).roundToInt().coerceIn(1, srcHeight)
                val top = ((srcHeight - cropHeight) / 2).coerceIn(0, srcHeight - cropHeight)
                WallpaperCropSourceRect(0, top, srcWidth, top + cropHeight)
            }
        }
    }
}
