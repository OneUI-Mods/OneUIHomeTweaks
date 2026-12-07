package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RecentsLiveBlurState] の事前抑制・レイヤー表示・フォールバック復元・透過率正規化を検証する単体テスト。
 */
class RecentsLiveBlurStateTest {
    @Test
    fun preDrawSuppressionDefersOnlyLayerShowToFirstApply() {
        val state = RecentsLiveBlurState()

        // 初回フレームの onPreDraw より前にネイティブブラーを1回だけ抑制する。
        assertTrue(state.beginPreDrawSuppression())
        assertFalse(state.beginPreDrawSuppression())
        assertTrue(state.nativeSuppressed)
        assertFalse(state.layerShown)

        // 同一フレームの draw() ではネイティブ抑制を再実行せず、独自ブラーレイヤーのみ表示する。
        val firstApply = state.beginApply()
        assertFalse(firstApply.suppressNative)
        assertTrue(firstApply.showLayer)
        assertTrue(state.nativeSuppressed)
        assertTrue(state.layerShown)

        // 2フレーム目以降の apply() は何もしない。
        val secondApply = state.beginApply()
        assertFalse(secondApply.suppressNative)
        assertFalse(secondApply.showLayer)

        // セッション終了時の restore() はネイティブ復元とレイヤー非表示の両方を指示する。
        val restore = state.beginRestore()
        assertTrue(restore.restoreNative)
        assertTrue(restore.hideLayer)
        assertFalse(state.nativeSuppressed)
        assertFalse(state.layerShown)
    }

    @Test
    fun fallbackBeforeFirstApplyStillRestoresSuppressedNativeBlur() {
        val state = RecentsLiveBlurState()
        assertTrue(state.beginPreDrawSuppression())

        // 初回フレームで SNAPSHOT/INVALID へフォールバックした場合でも、ネイティブブラーを必ず復元する。
        val restore = state.beginRestore()
        assertTrue(restore.restoreNative)
        assertFalse(restore.hideLayer)
        assertFalse(state.nativeSuppressed)
        assertFalse(state.layerShown)

        // 二重の restore() は何もしない。
        val secondRestore = state.beginRestore()
        assertFalse(secondRestore.restoreNative)
        assertFalse(secondRestore.hideLayer)
    }

    @Test
    fun resumeAfterSuspendDefersLayerShowAndOffscreenDefersLayerHideToNextFrame() {
        val state = RecentsLiveBlurState()
        assertTrue(state.beginPreDrawSuppression())
        val firstApply = state.beginApply()
        assertFalse(firstApply.suppressNative)
        assertTrue(firstApply.showLayer)
        assertFalse(firstApply.deferShowLayer)

        // onPreDraw 通過後の画面外退避では、ネイティブブラーを先に復元し独自レイヤー非表示を fn+1 へ遅延する。
        val deferredRestore = state.beginRestore(deferLayerHide = true)
        assertTrue(deferredRestore.restoreNative)
        assertFalse(deferredRestore.hideLayer)
        assertTrue(deferredRestore.deferHideLayer)
        assertFalse(state.nativeSuppressed)
        assertTrue(state.layerShown)
        assertEquals(RecentsLiveBlurState.PendingLayerOp.HIDE_NEXT_FRAME, state.pendingLayerOp)

        // fn+1 の先頭で遅延非表示を確定すると、ネイティブブラーと原子的に切り替わる。
        assertTrue(state.commitDeferredHide())
        assertFalse(state.commitDeferredHide())
        assertFalse(state.layerShown)
        assertEquals(RecentsLiveBlurState.PendingLayerOp.NONE, state.pendingLayerOp)

        // 画面内へ再復帰したフレームの draw() ではネイティブ抑制のみ先行し、独自レイヤー表示を fn+1 へ遅延する。
        val resumeApply = state.beginApply()
        assertTrue(resumeApply.suppressNative)
        assertFalse(resumeApply.showLayer)
        assertTrue(resumeApply.deferShowLayer)
        assertTrue(state.nativeSuppressed)
        assertFalse(state.layerShown)
        assertEquals(RecentsLiveBlurState.PendingLayerOp.SHOW_NEXT_FRAME, state.pendingLayerOp)

        // 同一フレーム内で再度 apply されても二重スケジュールしない。
        val dupApply = state.beginApply()
        assertFalse(dupApply.suppressNative)
        assertFalse(dupApply.showLayer)
        assertFalse(dupApply.deferShowLayer)

        // fn+1 の先頭で遅延表示を確定する。
        assertTrue(state.commitDeferredShow())
        assertFalse(state.commitDeferredShow())
        assertTrue(state.layerShown)
        assertEquals(RecentsLiveBlurState.PendingLayerOp.NONE, state.pendingLayerOp)

        state.reset()
        assertFalse(state.nativeSuppressed)
        assertFalse(state.layerShown)
        assertEquals(RecentsLiveBlurState.PendingLayerOp.NONE, state.pendingLayerOp)
    }

    @Test
    fun immediateResumeCancelsPendingDeferredHideWithoutDoubleBlur() {
        val state = RecentsLiveBlurState()
        assertTrue(state.beginPreDrawSuppression())
        state.beginApply()

        // 画面外退避で fn+1 の非表示を予約した直後、fn+1 到来前にライブ描画へ復帰したケース。
        val deferredRestore = state.beginRestore(deferLayerHide = true)
        assertTrue(deferredRestore.deferHideLayer)
        assertTrue(state.layerShown)

        val quickResume = state.beginApply()
        assertTrue(quickResume.suppressNative)
        assertFalse(quickResume.showLayer)
        assertFalse(quickResume.deferShowLayer)
        assertTrue(state.layerShown)
        assertEquals(RecentsLiveBlurState.PendingLayerOp.NONE, state.pendingLayerOp)
        // 古い遅延非表示はキャンセル済みなので発火しない。
        assertFalse(state.commitDeferredHide())
    }

    @Test
    fun normalizeBackdropAlphaClampsOneUiScaledAlpha() {
        assertEquals(0f, RecentsLiveBlurState.normalizeBackdropAlpha(-10), 1e-6f)
        assertEquals(0f, RecentsLiveBlurState.normalizeBackdropAlpha(0), 1e-6f)
        assertEquals(128f / 255f, RecentsLiveBlurState.normalizeBackdropAlpha(128), 1e-6f)
        assertEquals(1f, RecentsLiveBlurState.normalizeBackdropAlpha(255), 1e-6f)
        // One UI の WallpaperBlurView は ALPHA_SCALE = 765 を渡すため 1.0 へクランプされること。
        assertEquals(1f, RecentsLiveBlurState.normalizeBackdropAlpha(765), 1e-6f)
    }

    @Test
    fun syncedClearRequiresVisibleAttachedWindowAndNonImmediateRelease() {
        // 表示中の Recents からライブカードをタップ解除する通常ケースでは次フレーム同期クリアを使う。
        assertTrue(
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = false,
                rootAttached = true,
                rootShown = true,
                hasSyncApplier = true,
                hasPendingVisualWork = true,
            ),
        )

        // uninstall/再バインド時の即時解放やデタッチ済み・非表示時は即時クリアへフォールバックする。
        assertFalse(
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = true,
                rootAttached = true,
                rootShown = true,
                hasSyncApplier = true,
                hasPendingVisualWork = true,
            ),
        )
        assertFalse(
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = false,
                rootAttached = false,
                rootShown = true,
                hasSyncApplier = true,
                hasPendingVisualWork = true,
            ),
        )
        assertFalse(
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = false,
                rootAttached = true,
                rootShown = false,
                hasSyncApplier = true,
                hasPendingVisualWork = true,
            ),
        )
        assertFalse(
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = false,
                rootAttached = true,
                rootShown = true,
                hasSyncApplier = false,
                hasPendingVisualWork = true,
            ),
        )
        assertFalse(
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = false,
                rootAttached = true,
                rootShown = true,
                hasSyncApplier = true,
                hasPendingVisualWork = false,
            ),
        )
    }
}
