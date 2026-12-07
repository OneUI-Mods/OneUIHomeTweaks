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
    fun resumeAfterSuspendReappliesBothSuppressionAndLayer() {
        val state = RecentsLiveBlurState()
        assertTrue(state.beginPreDrawSuppression())
        state.beginApply()
        state.beginRestore()

        // 一時停止からライブ描画へ復帰した際は、ネイティブ抑制とレイヤー表示を両方やり直す。
        val resumeApply = state.beginApply()
        assertTrue(resumeApply.suppressNative)
        assertTrue(resumeApply.showLayer)
        assertTrue(state.nativeSuppressed)
        assertTrue(state.layerShown)

        state.reset()
        assertFalse(state.nativeSuppressed)
        assertFalse(state.layerShown)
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
