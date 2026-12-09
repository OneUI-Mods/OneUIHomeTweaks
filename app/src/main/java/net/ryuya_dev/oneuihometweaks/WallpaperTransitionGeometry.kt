package net.ryuya_dev.oneuihometweaks

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 壁紙アニメーションの基準領域を表す純粋な整数矩形。
 */
internal data class WallpaperBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isValid: Boolean get() = width > 0 && height > 0
}

/**
 * SurfaceControl に適用する壁紙スケールおよび平行移動パラメータ。
 *
 * Android の `Matrix.setScale(scale, scale, pivotX, pivotY)` と数学的に等価であり、
 * `SurfaceControl.Transaction.setScale` + `setPosition` へゼロアロケーションで渡せる。
 */
internal data class WallpaperTransform(
    val scale: Float,
    val translateX: Float,
    val translateY: Float,
    val isIdentity: Boolean,
)

/**
 * 固定回転時の壁紙スクリーンショット切り出し領域を表す浮動小数点矩形。
 */
internal data class WallpaperCropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * 横向きアプリのクローズや回転切替時でも壁紙が崩れないように、
 * 現在のディスプレイ座標系に基づいた壁紙変換と切り出し矩形を計算する純粋ロジック。
 */
internal object WallpaperTransitionGeometry {
    /** スケール値が 1.0 と見なせる許容誤差。完了間際のサブピクセルズレを防ぐ。 */
    internal const val IDENTITY_SCALE_EPSILON = 0.0005f

    /** クローズ終了・破棄時にメインスレッドで即時 1.0 リセットしても視覚ジャンプにならないスケール上限。 */
    internal const val FINISH_RESET_MAX_SCALE = 1.04f

    /**
     * 横向き遷移中や、壁紙リーシュ寸法と実ディスプレイ寸法の向きが食い違っている回転境界フレームで
     * 短辺基準の平行移動クランプを有効にすべきかを判定する。
     */
    fun shouldClampToShortEdge(
        activeBounds: WallpaperBounds,
        displayWidth: Int,
        displayHeight: Int,
    ): Boolean {
        if (!activeBounds.isValid || activeBounds.width == activeBounds.height) return false
        if (activeBounds.width > activeBounds.height) return true
        return displayWidth > 0 &&
            displayHeight > 0 &&
            (displayWidth != activeBounds.width || displayHeight != activeBounds.height)
    }

    /**
     * 終了・破棄ハンドラでメインスレッドから即時 `IDENTITY_TRANSFORM` を適用してよいかを判定する。
     *
     * まだ大きく拡大中のリーシュ（例: 回転切替や連続ジェスチャ割込）を `finishWallpaperAnimation` の
     * 非同期完了より先に `1.0` へスナップさせると、拡大→等倍→破棄の 1〜2 フレームポップが生じるため抑止する。
     */
    fun shouldResetToIdentityOnFinish(lastAppliedScale: Float): Boolean =
        !lastAppliedScale.isFinite() || lastAppliedScale <= FINISH_RESET_MAX_SCALE

    /**
     * `RemoteWallpaperAnim` リーシュ生成時（`onAnimationStart`）に確定した論理座標系を最優先に、
     * 壁紙スケール計算用の有効領域を解決する。
     *
     * 実機 HWC 解析により、`RemoteWallpaperAnim` リーシュの座標系はアニメーション開始時の論理画面サイズ
     * （横向きアプリから開始した場合は `3120x1440`、縦向きから開始した場合は `1440x3120`）で固定され、
     * 途中で物理画面が縦向きへ回転完了してもそのリーシュが破棄されるまで同じ座標系を維持する。
     * 開始時に捕捉した `target` 領域をリーシュ寿命の最後まで一貫して使うことで、
     * 横向き Recents および横→縦クローズ全フレームでの左端 48px→33px→16px→7px 黒帯を 0px に解消する。
     */
    fun resolveTargetLeashBounds(
        targetLeft: Int,
        targetTop: Int,
        targetRight: Int,
        targetBottom: Int,
        stockLeft: Int,
        stockTop: Int,
        stockRight: Int,
        stockBottom: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): WallpaperBounds {
        val targetWidth = targetRight - targetLeft
        val targetHeight = targetBottom - targetTop
        if (targetWidth > 0 && targetHeight > 0) {
            return WallpaperBounds(0, 0, targetWidth, targetHeight)
        }
        val stockWidth = stockRight - stockLeft
        val stockHeight = stockBottom - stockTop
        if (stockWidth > 0 && stockHeight > 0) {
            return WallpaperBounds(stockLeft, stockTop, stockRight, stockBottom)
        }
        return resolveActiveBounds(
            stockLeft = stockLeft,
            stockTop = stockTop,
            stockRight = stockRight,
            stockBottom = stockBottom,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
        )
    }

    /**
     * `RemoteWallpaperAnim` リーシュの自然物理座標系（回転前）に一致する有効領域を解決する。
     *
     * SurfaceFlinger の `RemoteWallpaperAnim` DisplayArea は `OneHanded` 配下にあり、
     * 論理ディスプレイが横向き（`ROTATION_90` / `ROTATION_270`、例: `3120x1440`）および
     * Fixed Rotation で縦向きホームへ戻る途中でも、常にディスプレイの自然物理座標系（`1440x3120`）で合成される。
     * そのため論理回転サイズ（`3120x1440`）をピボット計算に使うと左端へ最大 41px の黒帯が生じる。
     * 現在の論理実サイズから `displayRotation` による 90°/270° 回転を打ち消して自然座標系へ戻すことで、
     * 解像度設定（WQHD+ / FHD+ 等）に追従しつつ常に正確な中心ピボットを得る。
     */
    fun resolveNaturalLeashBounds(
        stockLeft: Int,
        stockTop: Int,
        stockRight: Int,
        stockBottom: Int,
        displayWidth: Int,
        displayHeight: Int,
        displayRotation: Int,
    ): WallpaperBounds {
        if (displayWidth > 0 && displayHeight > 0) {
            val rotated90 = displayRotation == ROTATION_90 || displayRotation == ROTATION_270
            val naturalWidth = if (rotated90) displayHeight else displayWidth
            val naturalHeight = if (rotated90) displayWidth else displayHeight
            return WallpaperBounds(0, 0, naturalWidth, naturalHeight)
        }
        val stockWidth = stockRight - stockLeft
        val stockHeight = stockBottom - stockTop
        if (stockWidth > 0 && stockHeight > 0) {
            return WallpaperBounds(stockLeft, stockTop, stockRight, stockBottom)
        }
        return WallpaperBounds(0, 0, 0, 0)
    }

    /**
     * 壁紙リーシュ（`RemoteWallpaperAnim` DisplayArea 配下）の現在座標系に一致する有効領域を解決する。
     *
     * 横向きアプリから縦向きホームへ戻る際、純正の `WallpaperAnimator` は開始時の横向き `bounds`
     * （例: `3120x1440`）を回転完了後も保持し続けるため、縦向き画面（`1440x3120`）に対して
     * 画面外ピボットで拡大縮小され、右端欠けや上下ズレが生じる。
     * 実ディスプレイの現在サイズ `(displayWidth, displayHeight)` が取得できる場合は常にそれを優先し、
     * 取得できない場合のみ純正の `stockBounds` へフォールバックする。
     */
    fun resolveActiveBounds(
        stockLeft: Int,
        stockTop: Int,
        stockRight: Int,
        stockBottom: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): WallpaperBounds {
        if (displayWidth > 0 && displayHeight > 0) {
            return WallpaperBounds(0, 0, displayWidth, displayHeight)
        }
        val stockWidth = stockRight - stockLeft
        val stockHeight = stockBottom - stockTop
        if (stockWidth > 0 && stockHeight > 0) {
            return WallpaperBounds(stockLeft, stockTop, stockRight, stockBottom)
        }
        return WallpaperBounds(0, 0, 0, 0)
    }

    private const val ROTATION_90 = 1
    private const val ROTATION_270 = 3

    /**
     * 指定スケールと有効領域から、中心ピボット基準のスケール・平行移動パラメータを計算する。
     *
     * スケール値が不正、領域が無効、または `1.0` に十分近い場合は完全な単位変換を返す。
     * [clampToShortEdge] が `true` の場合は平行移動を `[min(w, h) * (1 - scale), 0]` へ安全クランプし、
     * 固定縦向き壁紙や回転境界フレームでの端黒帯を数学的に 0px に保証する。
     */
    fun computeScaleTransform(
        scale: Float,
        bounds: WallpaperBounds,
        clampToShortEdge: Boolean = false,
    ): WallpaperTransform {
        if (!scale.isFinite() || scale <= 0f || !bounds.isValid) {
            return IDENTITY_TRANSFORM
        }
        if (abs(scale - 1.0f) <= IDENTITY_SCALE_EPSILON) {
            return IDENTITY_TRANSFORM
        }
        val pivotX = (bounds.left + bounds.right) * 0.5f
        val pivotY = (bounds.top + bounds.bottom) * 0.5f
        val offsetFactor = 1.0f - scale
        var tx = pivotX * offsetFactor
        var ty = pivotY * offsetFactor
        if (clampToShortEdge && scale > 1.0f) {
            val shortEdge = min(bounds.width, bounds.height).toFloat()
            val minTranslate = shortEdge * offsetFactor
            tx = tx.coerceIn(minTranslate, 0f)
            ty = ty.coerceIn(minTranslate, 0f)
        }
        return WallpaperTransform(
            scale = scale,
            translateX = tx,
            translateY = ty,
            isIdentity = false,
        )
    }

    /**
     * 固定回転時の Recents 背景キャプチャ（`takeScreenshot`）に渡す安全な `sourceCrop` 矩形を計算する。
     *
     * 純正実装は `scale > 1.0` の際に負座標やディスプレイ外へはみ出す矩形を返し、
     * さらに回転直後は縦横が反転した `bounds` を使うためスナップショットが歪む。
     * 現在の有効領域に正規化した上でディスプレイ境界内へクランプし、常に有効な非負矩形を返す。
     */
    fun computeCurrentCropRect(
        stockLeft: Int,
        stockTop: Int,
        stockRight: Int,
        stockBottom: Int,
        displayWidth: Int,
        displayHeight: Int,
        scale: Float,
    ): WallpaperCropRect {
        val bounds = resolveActiveBounds(
            stockLeft = stockLeft,
            stockTop = stockTop,
            stockRight = stockRight,
            stockBottom = stockBottom,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
        )
        if (!bounds.isValid) {
            return WallpaperCropRect(0f, 0f, 0f, 0f)
        }
        val safeScale = if (scale.isFinite() && scale > 0f) scale else 1.0f
        val centerX = (bounds.left + bounds.right) * 0.5f
        val centerY = (bounds.top + bounds.bottom) * 0.5f
        val halfWidth = bounds.width * 0.5f * safeScale
        val halfHeight = bounds.height * 0.5f * safeScale

        val minLeft = bounds.left.toFloat()
        val minTop = bounds.top.toFloat()
        val maxRight = bounds.right.toFloat()
        val maxBottom = bounds.bottom.toFloat()

        return WallpaperCropRect(
            left = max(minLeft, centerX - halfWidth),
            top = max(minTop, centerY - halfHeight),
            right = min(maxRight, centerX + halfWidth),
            bottom = min(maxBottom, centerY + halfHeight),
        )
    }

    /** 単位行列（スケール 1.0、平行移動 0.0）を表す共有定数。 */
    internal val IDENTITY_TRANSFORM = WallpaperTransform(
        scale = 1.0f,
        translateX = 0f,
        translateY = 0f,
        isIdentity = true,
    )
}
