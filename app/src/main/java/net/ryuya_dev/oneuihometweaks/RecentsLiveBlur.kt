package net.ryuya_dev.oneuihometweaks

import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.SurfaceControl
import android.view.SurfaceControl.Transaction
import android.view.View
import android.view.ViewGroup
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.ArrayList
import kotlin.jvm.JvmRecord

/**
 * 背景ブラーをライブアプリリーシュの下に分離配置し、カード外への色漏れを防ぐ。
 *
 * One UI の `WallpaperBlurView` が設定する `SemBlurInfo.ColorCurve` と透過率をそのまま引き継ぎ、
 * さらに初回描画フレームの `onPreDraw` より前にネイティブブラーを0へ抑制することで、
 * 1フレームの二重ブラーや明るさジャンプ無しにシームレスへ切り替える。
 */
class RecentsLiveBlur(loader: ClassLoader?) {
    private val blurType: Class<*>
    private val builderType: Class<*>
    private val setRadius: Method
    private val setBackgroundBlur: Method
    private val setBackgroundBlurColorCurve: Method?
    private val setParent: Method
    private val setName: Method
    private val setEffect: Method
    private val build: Method
    private val cropLayer: Method
    private val relativeLayer: Method
    private val showLayer: Method
    private val hideLayer: Method
    private val removeLayer: Method
    private val viewRoot: Method
    private val rootSurface: Method
    private val rootView: Method
    private val radius: Field
    private val colorCurveField: Field?
    private val alphaField: Field?
    private val viewPath: Field
    private val backdrops: MutableList<Backdrop?> = ArrayList()
    private val state = RecentsLiveBlurState()
    private val layerLock = Any()
    private var effectLayer: SurfaceControl? = null
    private var parentSurface: SurfaceControl? = null
    private var appLeash: SurfaceControl? = null
    private var recentsLeash: SurfaceControl? = null
    private var viewport: Rect? = null
    private var blurRadius: Int = 0
    private var blurColorCurve: Any? = null
    private var blurAlpha: Int = DEFAULT_DRAWABLE_ALPHA
    @Volatile private var suppressIncomingNativeRegions: Boolean = false

    /**
     * ライブカード拡大復帰の完了直後に `RecentsActivity` がまだ画面上で閉じる前の 1 フレームで
     * ネイティブ `BackgroundBlurDrawable` が復元されて全画面ブラーフラッシュするのを防ぐため、
     * 復元処理を `RecentsActivity` 退避後へ遅延実行するためのハンドル。
     */
    internal class DeferredNativeRestore(
        private val backdrops: List<Backdrop>,
        private val setRadius: Method,
    ) {
        private var restored = false

        fun restoreNow() {
            if (restored) return
            restored = true
            for (b in backdrops) {
                runCatching {
                    val view = b.view
                    val drawable = b.drawable
                    if (view != null && drawable != null && view.background === drawable) {
                        setRadius.invoke(drawable, b.radius)
                    }
                }
            }
        }
    }

    @JvmRecord
    internal data class Backdrop(
        val view: View?,
        val drawable: Drawable?,
        val radius: Int,
        val colorCurve: Any?,
        val alpha: Int,
    ) {
        override fun toString(): String =
            "Backdrop[view=$view, drawable=$drawable, radius=$radius, hasCurve=${colorCurve != null}, alpha=$alpha]"
    }

    init {
        blurType =
            DexSymbols.findClass(
                "com.android.internal.graphics.drawable.BackgroundBlurDrawable",
                false,
                loader,
            )
        setRadius = blurType.compatibleMethod("setBlurRadius", Int::class.javaPrimitiveType)
        radius = blurType.compatibleDeclaredField("mBlurRadius")
        radius.setAccessible(true)
        colorCurveField = resolveOptionalDeclaredField(blurType, "mColorCurve")
        alphaField = resolveOptionalDeclaredField(blurType, "mAlpha")
        viewPath = View::class.java.compatibleDeclaredField("mClipPath")
        viewPath.setAccessible(true)
        viewRoot = View::class.java.compatibleDeclaredMethod("getViewRootImpl")
        viewRoot.setAccessible(true)
        rootSurface = viewRoot.getReturnType().compatibleMethod("getSurfaceControl")
        rootView = viewRoot.getReturnType().compatibleMethod("getView")
        builderType = DexSymbols.findClass("android.view.SurfaceControl\$Builder", false, loader)
        builderType.getConstructor()
        setParent = builderType.compatibleMethod("setParent", SurfaceControl::class.java)
        setName = builderType.compatibleMethod("setName", String::class.java)
        setEffect = builderType.compatibleMethod("setEffectLayer")
        build = builderType.compatibleMethod("build")
        cropLayer =
            Transaction::class
                .java
                .compatibleMethod(
                    "setWindowCrop",
                    SurfaceControl::class.java,
                    Rect::class.java,
                )
        relativeLayer =
            Transaction::class
                .java
                .compatibleMethod(
                    "setRelativeLayer",
                    SurfaceControl::class.java,
                    SurfaceControl::class.java,
                    Int::class.javaPrimitiveType,
                )
        showLayer = Transaction::class.java.compatibleMethod("show", SurfaceControl::class.java)
        hideLayer = Transaction::class.java.compatibleMethod("hide", SurfaceControl::class.java)
        removeLayer = Transaction::class.java.compatibleMethod("remove", SurfaceControl::class.java)
        setBackgroundBlur =
            Transaction::class
                .java
                .compatibleMethod(
                    "setBackgroundBlurRadius",
                    SurfaceControl::class.java,
                    Int::class.javaPrimitiveType,
                )
        setBackgroundBlurColorCurve = resolveOptionalColorCurveSetter(loader)
    }

    @Throws(Exception::class)
    fun bind(root: View, app: SurfaceControl?, recents: SurfaceControl? = null): Boolean {
        clear()
        collect(root, root, 0)
        if (backdrops.isEmpty()) return false
        var hasResolvedParams = false
        for (b in backdrops) {
            val backdrop = b!!
            if (viewPath.get(backdrop.view) as Path? != null || backdrop.radius < 0 || backdrop.radius > 1000)
                return false
            if (blurRadius != 0 && backdrop.radius != blurRadius) return false
            blurRadius = backdrop.radius
            if (!hasResolvedParams) {
                blurColorCurve = backdrop.colorCurve
                blurAlpha = backdrop.alpha
                hasResolvedParams = true
            }
        }
        synchronized(layerLock) {
            viewport = Rect(0, 0, root.getWidth(), root.getHeight())
            appLeash = app
            recentsLeash = recents
            if (blurRadius > 0) {
                val builder = builderType.getConstructor().newInstance()
                setName.invoke(builder, "OneUiRecentsWallpaperBlur")
                setEffect.invoke(builder)
                val owner = viewRoot.invoke(root)
                if (owner == null) return false
                val parent: SurfaceControl? = rootSurface.invoke(owner) as SurfaceControl?
                if (rootView.invoke(owner) !== root || parent == null || !parent.isValid()) return false
                setParent.invoke(builder, parent)
                parentSurface = parent
                effectLayer = build.invoke(builder) as SurfaceControl?
                if (!effectLayer!!.isValid()) return false
            }
        }
        return true
    }

    /**
     * 初回フレームの `BackgroundBlurDrawable.Aggregator.onPreDraw()` より前にネイティブブラーを0へ抑制する。
     *
     * これにより、ライブサーフェスの初回描画と完全に同一のフレーム番号で `dispatchBlurRegionsEx 0` が
     * 発行され、エフェクトレイヤーとの1フレーム二重ブラーを防ぐ。
     */
    @Throws(Exception::class)
    fun suppressNativeBlur() {
        if (blurRadius <= 0 || !valid()) return
        if (!state.beginPreDrawSuppression()) return
        suppressIncomingNativeRegions = true
        for (b in backdrops) setRadius.invoke(b!!.drawable, 0)
    }

    @Throws(Exception::class)
    private fun collect(root: View, view: View, depth: Int) {
        if (depth > 32) return
        val drawable = view.getBackground()
        if (
            blurType.isInstance(drawable) &&
                view.getWidth() >= root.getWidth() * .9f &&
                view.getHeight() >= root.getHeight() * .9f
        ) {
            val curve = colorCurveField?.get(drawable)
            val drawableAlpha = alphaField?.getInt(drawable) ?: DEFAULT_DRAWABLE_ALPHA
            backdrops.add(
                Backdrop(
                    view = view,
                    drawable = drawable,
                    radius = radius.getInt(drawable),
                    colorCurve = curve,
                    alpha = drawableAlpha,
                ),
            )
        }
        if (view is ViewGroup)
            for (i in 0 until view.getChildCount()) collect(root, view.getChildAt(i), depth + 1)
    }

    fun valid(): Boolean {
        for (b in backdrops) if (b!!.view!!.getBackground() !== b!!.drawable) return false
        return !backdrops.isEmpty() && (effectLayer == null || effectLayer!!.isValid())
    }

    /**
     * ライブカード描画フレームへ背景ブラー分離を適用する。
     *
     * 事前に [suppressNativeBlur] が済んでいれば同一フレームで独自ブラーレイヤーを表示する。
     * `onPreDraw` 通過後の復帰で今フレームからネイティブブラーを0化した場合は、
     * 次フレーム（`fn+1`）で [applyDeferredShow] を実行する必要があるため `true` を返す。
     */
    @Throws(Exception::class)
    fun apply(tx: Transaction): Boolean {
        check(valid()) { "Native backdrop changed" }
        val action = state.beginApply()
        if (!action.suppressNative && !action.showLayer && !action.deferShowLayer && !action.reanchorToApp) {
            return false
        }
        if (action.suppressNative) {
            suppressIncomingNativeRegions = true
            for (b in backdrops) setRadius.invoke(b!!.drawable, 0)
        }
        if (action.showLayer) {
            suppressIncomingNativeRegions = true
            writeShowLayer(tx)
        } else if (action.reanchorToApp) {
            val sc = effectLayer
            val app = appLeash
            if (sc != null && sc.isValid() && app != null && app.isValid()) {
                relativeLayer.invoke(tx, sc, app, -1)
            }
        }
        return action.deferShowLayer
    }

    /**
     * [apply] で次フレームへ遅延した独自ブラーレイヤー表示を `fn+1` の先頭で適用する。
     */
    @Throws(Exception::class)
    fun applyDeferredShow(tx: Transaction): Boolean {
        if (!valid() || !state.commitDeferredShow()) return false
        suppressIncomingNativeRegions = true
        writeShowLayer(tx)
        return true
    }

    /**
     * 独自エフェクトレイヤー（`OneUiRecentsWallpaperBlur`）がネイティブブラーを代替中かを返す。
     *
     * RenderThread からも参照されるためロックフリーの揮発フラグで高速判定する。
     */
    fun isSuppressingNativeBlur(): Boolean = suppressIncomingNativeRegions

    /**
     * `VRI[RecentsActivity].dispatchBlurRegionsEx` がライブ表示中に新しいブラー値（半径・透過率・
     * `ColorCurve`）を通知してきた際、ネイティブ側を抑止したまま独自エフェクトレイヤーへ動的反映する。
     *
     * これにより、One UI の `WallpaperBlurView` が再設定されても二重ブラー・二重 ColorCurve にならず、
     * かつスワイプキャンセル等でブラー強度が変化した際も滑らかに追従する。
     */
    fun syncLiveBlurFromRegions(radius: Int, alpha255: Int, colorCurve: Any?) {
        val clampedRadius = radius.coerceIn(0, 1000)
        val clampedAlpha = alpha255.coerceIn(0, DEFAULT_DRAWABLE_ALPHA)
        synchronized(layerLock) {
            val sc = effectLayer ?: return
            if (!sc.isValid || !state.layerShown) return
            val nextCurve = colorCurve ?: blurColorCurve
            if (
                clampedRadius == blurRadius &&
                    clampedAlpha == blurAlpha &&
                    nextCurve === blurColorCurve
            ) {
                return
            }
            blurRadius = clampedRadius
            blurAlpha = clampedAlpha
            blurColorCurve = nextCurve
            runCatching {
                Transaction().use { tx ->
                    setBackgroundBlur.invoke(tx, sc, clampedRadius)
                    val curveSetter = setBackgroundBlurColorCurve
                    if (nextCurve != null && curveSetter != null) {
                        curveSetter.invoke(tx, sc, nextCurve)
                    }
                    tx.setAlpha(sc, RecentsLiveBlurState.normalizeBackdropAlpha(clampedAlpha))
                    if (clampedRadius > 0 && clampedAlpha > 0) {
                        showLayer.invoke(tx, sc)
                    } else {
                        hideLayer.invoke(tx, sc)
                    }
                    tx.apply()
                }
            }
        }
    }

    @Throws(Exception::class)
    private fun writeShowLayer(tx: Transaction) {
        synchronized(layerLock) {
            if (effectLayer != null) {
                cropLayer.invoke(tx, effectLayer, viewport)
                setBackgroundBlur.invoke(tx, effectLayer, blurRadius)
                val curve = blurColorCurve
                val curveSetter = setBackgroundBlurColorCurve
                val appliedColorCurve =
                    if (curve != null && curveSetter != null) {
                        curveSetter.invoke(tx, effectLayer, curve)
                        true
                    } else {
                        false
                    }
                relativeLayer.invoke(tx, effectLayer, appLeash, -1)
                tx.setAlpha(effectLayer!!, RecentsLiveBlurState.normalizeBackdropAlpha(blurAlpha))
                showLayer.invoke(tx, effectLayer)
                // フォルダ復帰用の橋渡しブラーが壁紙直上に残っていれば、Recents 専用ブラー表示と
                // 同一トランザクションで除去し、二重ブラーと1フレーム抜けを防ぐ。
                HomeFolderBridgeBlur.detachInTransaction(tx, "recents_live_blur_shown")
                HookEntry.log(
                    "RECENTS_LIVE_BLUR_SEPARATED radius=$blurRadius alpha=$blurAlpha colorCurve=$appliedColorCurve",
                )
            } else {
                HookEntry.log("RECENTS_LIVE_BLUR_SEPARATED radius=$blurRadius")
            }
        }
    }

    @Throws(Exception::class)
    fun restore(tx: Transaction?) {
        val action = state.beginRestore(deferLayerHide = false)
        if (!action.restoreNative && !action.hideLayer) return
        suppressIncomingNativeRegions = false
        if (action.restoreNative) {
            for (b in backdrops) if (b!!.view!!.getBackground() === b!!.drawable)
                setRadius.invoke(b!!.drawable, b!!.radius)
        }
        if (action.hideLayer && tx != null && effectLayer != null && effectLayer!!.isValid()) {
            hideLayer.invoke(tx, effectLayer)
        }
    }

    /**
     * `onPreDraw` 通過後の一時退避（オフスクリーン等）でネイティブブラーを先行復元し、
     * 独自レイヤーの非表示をネイティブ復元が効く次フレーム（`fn+1`）へ遅延させる。
     *
     * 次フレームで [applyDeferredHide] の実行が必要な場合は `true` を返す。
     */
    @Throws(Exception::class)
    fun restoreDeferred(tx: Transaction?): Boolean {
        val action = state.beginRestore(deferLayerHide = true)
        suppressIncomingNativeRegions = false
        if (action.restoreNative) {
            for (b in backdrops) if (b!!.view!!.getBackground() === b!!.drawable)
                setRadius.invoke(b!!.drawable, b!!.radius)
        }
        // suspendVisual では appLeash は alpha=0 のまま有効 (shown) に保たれるため、
        // 相対レイヤーの Z 参照（appLeash, z=-1）を維持したまま fn+1 の hideLayer を待つ。
        return action.deferHideLayer
    }

    /**
     * [restoreDeferred] で次フレームへ遅延した独自ブラーレイヤー非表示を `fn+1` の先頭で適用する。
     */
    @Throws(Exception::class)
    fun applyDeferredHide(tx: Transaction): Boolean {
        if (!state.commitDeferredHide()) return false
        if (effectLayer != null && effectLayer!!.isValid()) {
            hideLayer.invoke(tx, effectLayer)
        }
        return true
    }

    /**
     * 背景ブラーを保持するネイティブビュー一覧を返す（拡大復帰時のフェード対象から除外するため）。
     */
    fun backdropViews(): List<View> = backdrops.mapNotNull { it?.view }

    /**
     * `BackgroundBlurDrawable.Aggregator.onPreDraw()` が次フレームで確実に走るよう背景ビューを無効化する。
     */
    fun invalidateBackdrops() {
        for (b in backdrops) {
            b?.view?.invalidate()
        }
    }

    /**
     * ライブカード拡大復帰で `appLeash` を `recentsLeash` の手前 (`z=+1`) へ持ち上げる直前に、
     * 独自ブラーレイヤーの基準を [anchor]（`recentsLeash`）の奥 (`z=-1`) へ移す。
     *
     * これにより、独自ブラーが `appLeash` に引きずられて他カードやボタンを覆い隠すのを防ぐ。
     */
    fun reanchorBehind(tx: Transaction, anchor: SurfaceControl?) {
        val sc = effectLayer
        if (sc != null && sc.isValid() && state.layerShown && anchor != null && anchor.isValid()) {
            runCatching { relativeLayer.invoke(tx, sc, anchor, -1) }
        }
    }

    fun hasActiveEffect(): Boolean =
        state.nativeSuppressed ||
            state.layerShown ||
            state.pendingLayerOp != RecentsLiveBlurState.PendingLayerOp.NONE ||
            (effectLayer != null && effectLayer!!.isValid())

    /**
     * ネイティブブラーの復元と独自エフェクトレイヤーの非表示・除去を、呼び出し元のフレーム同期
     * トランザクションへ積み込む。
     *
     * これにより、次フレームの `dispatchBlurRegionsEx` 復帰とカード再描画の瞬間と完全に同一のフレームで
     * `OneUiRecentsWallpaperBlur` が消滅し、1フレームの無ブラー生壁紙フラッシュを防ぐ。
     */
    @Throws(Exception::class)
    fun detachToTransaction(tx: Transaction) {
        val sc = effectLayer
        val recentsAnchor = recentsLeash
        val fallbackAnchor = parentSurface
        if (sc != null && sc.isValid() && state.layerShown) {
            // 直後の finish(manager) により appLeash が次フレームより先に非表示・破棄されても
            // OneUiRecentsWallpaperBlur が relativeParent 喪失で1フレーム消滅せず、かつ
            // appLeash (recentsLeash, z=-1) の手前へ飛び出してライブカードを覆い隠さないよう、
            // recentsLeash 基準の z=-2 へ即時再アンカーする。
            runCatching {
                Transaction().use { reanchor ->
                    when {
                        recentsAnchor != null && recentsAnchor.isValid() ->
                            relativeLayer.invoke(reanchor, sc, recentsAnchor, -2)
                        fallbackAnchor != null && fallbackAnchor.isValid() ->
                            relativeLayer.invoke(reanchor, sc, fallbackAnchor, -1)
                        else -> reanchor.setLayer(sc, -2)
                    }
                    reanchor.apply()
                }
            }
        }
        restore(tx)
        if (sc != null && sc.isValid()) {
            // Transaction.remove() は内部で reparent(sc, null) と sc.release() を実行する。
            removeLayer.invoke(tx, sc)
        } else if (sc != null) {
            sc.release()
        }
        resetFields()
    }

    /**
     * ライブカード拡大復帰の最終フレーム用: ネイティブ `BackgroundBlurDrawable` の半径を
     * まだ復元せずに、独自ブラーレイヤーのみを [tx] 内でアトミックに非表示・除去する。
     *
     * 戻り値の [DeferredNativeRestore] は `RecentsActivity` が完全にバックグラウンドへ退いた後に
     * 実行し、`finishController(false, false)` 直後の 1 フレーム全画面ブラーフラッシュを防ぐ。
     */
    internal fun removeLayerWithoutNativeRestore(tx: Transaction): DeferredNativeRestore? {
        val deferred = synchronized(layerLock) {
            val sc = effectLayer
            if (sc != null && sc.isValid()) {
                runCatching {
                    hideLayer.invoke(tx, sc)
                    removeLayer.invoke(tx, sc)
                }.onFailure {
                    runCatching { sc.release() }
                }
            } else if (sc != null) {
                runCatching { sc.release() }
            }
            val snapshot =
                if (state.nativeSuppressed && backdrops.isNotEmpty()) {
                    DeferredNativeRestore(backdrops.filterNotNull(), setRadius)
                } else {
                    null
                }
            resetFieldsLocked()
            snapshot
        }
        return deferred
    }

    fun clear() {
        var removedByTx = false
        try {
            Transaction().use { tx ->
                try {
                    restore(tx)
                } catch (error: Throwable) {
                    HookEntry.log("RECENTS_LIVE_BLUR_RESTORE_ERROR " + error)
                }
                if (effectLayer != null && effectLayer!!.isValid()) {
                    removeLayer.invoke(tx, effectLayer)
                    removedByTx = true
                }
                tx.apply()
            }
        } catch (error: Throwable) {
            HookEntry.log("RECENTS_LIVE_BLUR_REMOVE_ERROR " + error)
        }
        if (!removedByTx && effectLayer != null) effectLayer!!.release()
        resetFields()
    }

    private fun resetFields() {
        synchronized(layerLock) {
            resetFieldsLocked()
        }
    }

    private fun resetFieldsLocked() {
        suppressIncomingNativeRegions = false
        appLeash = null
        recentsLeash = null
        parentSurface = null
        effectLayer = null
        viewport = null
        backdrops.clear()
        blurRadius = 0
        blurColorCurve = null
        blurAlpha = DEFAULT_DRAWABLE_ALPHA
        state.reset()
    }

    companion object {
        private const val DEFAULT_DRAWABLE_ALPHA = 255

        private fun resolveOptionalDeclaredField(type: Class<*>, name: String): Field? =
            try {
                type.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: Throwable) {
                null
            }

        private fun resolveOptionalColorCurveSetter(loader: ClassLoader?): Method? =
            try {
                val colorCurveType =
                    DexSymbols.findClass(
                        "android.view.SemBlurInfo\$ColorCurve",
                        false,
                        loader,
                    )
                Transaction::class
                    .java
                    .getMethod(
                        "setBackgroundBlurColorCurve",
                        SurfaceControl::class.java,
                        colorCurveType,
                    )
            } catch (_: Throwable) {
                null
            }
    }
}
