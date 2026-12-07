package net.ryuya_dev.oneuihometweaks

/**
 * [RecentsLiveBlur] のネイティブ背景ブラー抑制と独自エフェクトレイヤー表示の遷移状態を管理する。
 *
 * `BackgroundBlurDrawable.Aggregator` は `OnPreDrawListener` でそのフレームのブラー領域を確定するため、
 * - 初回進入時は `onPreDraw` より前にネイティブブラーを0へ抑制し、同一フレームの `draw()` で独自レイヤーを表示する。
 * - `onPreDraw` 実行後に発生する一時退避（オフスクリーン等）や再復帰では、ネイティブブラーの変更が
 *   次フレーム（`fn+1`）で反映されるのに合わせて独自レイヤーの非表示／表示を `fn+1` へ遅延同期し、
 *   1フレームの二重ブラーと無ブラー生壁紙フラッシュを両方防ぐ。
 */
internal class RecentsLiveBlurState {
    /**
     * [RecentsLiveBlur.apply] 実行時に必要な処理を表す。
     */
    internal data class ApplyAction(
        val suppressNative: Boolean,
        val showLayer: Boolean,
        val deferShowLayer: Boolean = false,
        val reanchorToApp: Boolean = false,
    )

    /**
     * [RecentsLiveBlur.restore] 実行時に必要な処理を表す。
     */
    internal data class RestoreAction(
        val restoreNative: Boolean,
        val hideLayer: Boolean,
        val deferHideLayer: Boolean = false,
    )

    internal enum class PendingLayerOp {
        NONE,
        SHOW_NEXT_FRAME,
        HIDE_NEXT_FRAME,
    }

    var nativeSuppressed: Boolean = false
        private set

    var layerShown: Boolean = false
        private set

    var pendingLayerOp: PendingLayerOp = PendingLayerOp.NONE
        private set

    /**
     * 初回フレームの `onPreDraw` より前にネイティブブラーを0へ抑制すべきかを判定し、状態を遷移させる。
     */
    fun beginPreDrawSuppression(): Boolean {
        if (nativeSuppressed) return false
        nativeSuppressed = true
        if (pendingLayerOp == PendingLayerOp.HIDE_NEXT_FRAME) {
            pendingLayerOp = PendingLayerOp.NONE
        }
        return true
    }

    /**
     * ライブカード描画トランザクション適用時に実行すべき処理を決定し、状態を遷移させる。
     *
     * 事前に [beginPreDrawSuppression] が完了していれば同一フレームで独自ブラーレイヤーを表示する。
     * `onPreDraw` 通過後の復帰など事前抑制されていない場合は、ネイティブブラーの0化が反映される
     * 次フレーム（`fn+1`）まで独自レイヤー表示を遅延させる。
     */
    fun beginApply(): ApplyAction {
        if (layerShown) {
            val suppressNative = !nativeSuppressed
            if (suppressNative) nativeSuppressed = true
            val cancelledDeferredHide = pendingLayerOp == PendingLayerOp.HIDE_NEXT_FRAME
            if (cancelledDeferredHide) {
                pendingLayerOp = PendingLayerOp.NONE
            }
            return ApplyAction(
                suppressNative = suppressNative,
                showLayer = false,
                deferShowLayer = false,
                reanchorToApp = cancelledDeferredHide,
            )
        }
        if (nativeSuppressed) {
            if (pendingLayerOp == PendingLayerOp.SHOW_NEXT_FRAME) {
                return ApplyAction(suppressNative = false, showLayer = false, deferShowLayer = false)
            }
            layerShown = true
            pendingLayerOp = PendingLayerOp.NONE
            return ApplyAction(suppressNative = false, showLayer = true, deferShowLayer = false)
        }
        nativeSuppressed = true
        pendingLayerOp = PendingLayerOp.SHOW_NEXT_FRAME
        return ApplyAction(suppressNative = true, showLayer = false, deferShowLayer = true)
    }

    /**
     * 次フレーム（`fn+1`）の先頭で予約済みの独自レイヤー表示を確定できるか判定する。
     */
    fun commitDeferredShow(): Boolean {
        if (pendingLayerOp != PendingLayerOp.SHOW_NEXT_FRAME || !nativeSuppressed || layerShown) {
            return false
        }
        pendingLayerOp = PendingLayerOp.NONE
        layerShown = true
        return true
    }

    /**
     * フォールバック・一時停止・終了時にネイティブブラー復元とレイヤー非表示の要否を決定し、状態を遷移させる。
     *
     * [deferLayerHide] が `true` の場合は、`onPreDraw` 通過後の一時退避としてネイティブブラー復元のみ
     * 先行させ、独自レイヤーの非表示は次フレーム（`fn+1`）へ遅延させる。
     */
    fun beginRestore(deferLayerHide: Boolean = false): RestoreAction {
        val restoreNative = nativeSuppressed
        nativeSuppressed = false
        if (pendingLayerOp == PendingLayerOp.SHOW_NEXT_FRAME) {
            pendingLayerOp = PendingLayerOp.NONE
        }
        if (deferLayerHide && layerShown) {
            val shouldSchedule = pendingLayerOp != PendingLayerOp.HIDE_NEXT_FRAME
            pendingLayerOp = PendingLayerOp.HIDE_NEXT_FRAME
            return RestoreAction(
                restoreNative = restoreNative,
                hideLayer = false,
                deferHideLayer = shouldSchedule,
            )
        }
        val hideLayer = layerShown
        layerShown = false
        pendingLayerOp = PendingLayerOp.NONE
        return RestoreAction(
            restoreNative = restoreNative,
            hideLayer = hideLayer,
            deferHideLayer = false,
        )
    }

    /**
     * 次フレーム（`fn+1`）の先頭で予約済みの独自レイヤー非表示を確定できるか判定する。
     */
    fun commitDeferredHide(): Boolean {
        if (pendingLayerOp != PendingLayerOp.HIDE_NEXT_FRAME || nativeSuppressed || !layerShown) {
            return false
        }
        pendingLayerOp = PendingLayerOp.NONE
        layerShown = false
        return true
    }

    /**
     * セッション解放時に状態を初期化する。
     */
    fun reset() {
        nativeSuppressed = false
        layerShown = false
        pendingLayerOp = PendingLayerOp.NONE
    }

    companion object {
        /**
         * `BackgroundBlurDrawable.mAlpha`（One UI は進捗×765など255超を取り得る）を
         * `SurfaceControl.Transaction.setAlpha` 用の `[0f, 1f]` へ正規化する。
         */
        fun normalizeBackdropAlpha(drawableAlpha: Int): Float =
            (drawableAlpha / 255f).coerceIn(0f, 1f)

        /**
         * セッション終了時に独自ブラーレイヤーの除去を次フレームの描画トランザクションへ同期すべきか判定する。
         *
         * Recents ウィンドウが表示中のままライブカードを解除する場合、即時 `Transaction.apply()` で
         * エフェクトレイヤーを削除すると、`BackgroundBlurDrawable` のネイティブブラー復元やカード再描画より
         * 1フレーム早くブラーが消えて生壁紙がフラッシュする。ウィンドウが表示中かつ `syncApplier` が有効な
         * 場合のみ同期トランザクションを使い、デタッチ済み・非表示・強制終了時は即時解放へフォールバックする。
         */
        fun shouldUseSyncedClear(
            immediate: Boolean,
            rootAttached: Boolean,
            rootShown: Boolean,
            hasSyncApplier: Boolean,
            hasPendingVisualWork: Boolean,
        ): Boolean = !immediate && rootAttached && rootShown && hasSyncApplier && hasPendingVisualWork
    }
}
