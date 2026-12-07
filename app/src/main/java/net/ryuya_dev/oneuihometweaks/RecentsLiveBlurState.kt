package net.ryuya_dev.oneuihometweaks

/**
 * [RecentsLiveBlur] のネイティブ背景ブラー抑制と独自エフェクトレイヤー表示の遷移状態を管理する。
 *
 * `BackgroundBlurDrawable.Aggregator` は `OnPreDrawListener` でそのフレームのブラー領域を確定するため、
 * 初回描画フレームの `onPreDraw` より前にネイティブブラーを0へ抑制し、同一フレームの描画トランザクションで
 * 独自エフェクトレイヤーを表示することで、二重ブラー（1フレームの黒いもや）とブラー欠落を防ぐ。
 */
internal class RecentsLiveBlurState {
    /**
     * [RecentsLiveBlur.apply] 実行時に必要な処理を表す。
     */
    internal data class ApplyAction(
        val suppressNative: Boolean,
        val showLayer: Boolean,
    )

    /**
     * [RecentsLiveBlur.restore] 実行時に必要な処理を表す。
     */
    internal data class RestoreAction(
        val restoreNative: Boolean,
        val hideLayer: Boolean,
    )

    var nativeSuppressed: Boolean = false
        private set

    var layerShown: Boolean = false
        private set

    /**
     * 初回フレームの `onPreDraw` より前にネイティブブラーを0へ抑制すべきかを判定し、状態を遷移させる。
     */
    fun beginPreDrawSuppression(): Boolean {
        if (nativeSuppressed) return false
        nativeSuppressed = true
        return true
    }

    /**
     * ライブカード描画トランザクション適用時に実行すべき処理を決定し、状態を遷移させる。
     */
    fun beginApply(): ApplyAction {
        val suppressNative = !nativeSuppressed
        val showLayer = !layerShown
        if (suppressNative) nativeSuppressed = true
        if (showLayer) layerShown = true
        return ApplyAction(suppressNative = suppressNative, showLayer = showLayer)
    }

    /**
     * フォールバック・一時停止・終了時にネイティブブラー復元とレイヤー非表示の要否を決定し、状態を遷移させる。
     */
    fun beginRestore(): RestoreAction {
        val restoreNative = nativeSuppressed
        val hideLayer = layerShown
        nativeSuppressed = false
        layerShown = false
        return RestoreAction(restoreNative = restoreNative, hideLayer = hideLayer)
    }

    /**
     * セッション解放時に状態を初期化する。
     */
    fun reset() {
        nativeSuppressed = false
        layerShown = false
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
