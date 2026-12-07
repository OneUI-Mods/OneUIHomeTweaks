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
    private var effectLayer: SurfaceControl? = null
    private var appLeash: SurfaceControl? = null
    private var viewport: Rect? = null
    private var blurRadius: Int = 0
    private var blurColorCurve: Any? = null
    private var blurAlpha: Int = DEFAULT_DRAWABLE_ALPHA

    @JvmRecord
    private data class Backdrop(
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
    fun bind(root: View, app: SurfaceControl?): Boolean {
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
        viewport = Rect(0, 0, root.getWidth(), root.getHeight())
        appLeash = app
        if (blurRadius > 0) {
            val builder = builderType.getConstructor().newInstance()
            setName.invoke(builder, "OneUiRecentsWallpaperBlur")
            setEffect.invoke(builder)
            val owner = viewRoot.invoke(root)
            if (owner == null) return false
            val parent: SurfaceControl? = rootSurface.invoke(owner) as SurfaceControl?
            if (rootView.invoke(owner) !== root || parent == null || !parent.isValid()) return false
            setParent.invoke(builder, parent)
            effectLayer = build.invoke(builder) as SurfaceControl?
            if (!effectLayer!!.isValid()) return false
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

    @Throws(Exception::class)
    fun apply(tx: Transaction) {
        check(valid()) { "Native backdrop changed" }
        val action = state.beginApply()
        if (!action.suppressNative && !action.showLayer) return
        if (action.suppressNative) {
            for (b in backdrops) setRadius.invoke(b!!.drawable, 0)
        }
        if (action.showLayer && effectLayer != null) {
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
            HookEntry.log(
                "RECENTS_LIVE_BLUR_SEPARATED radius=$blurRadius alpha=$blurAlpha colorCurve=$appliedColorCurve",
            )
        } else if (action.showLayer) {
            HookEntry.log("RECENTS_LIVE_BLUR_SEPARATED radius=$blurRadius")
        }
    }

    @Throws(Exception::class)
    fun restore(tx: Transaction?) {
        val action = state.beginRestore()
        if (!action.restoreNative && !action.hideLayer) return
        if (action.restoreNative) {
            for (b in backdrops) if (b!!.view!!.getBackground() === b!!.drawable)
                setRadius.invoke(b!!.drawable, b!!.radius)
        }
        if (action.hideLayer && tx != null && effectLayer != null && effectLayer!!.isValid()) {
            hideLayer.invoke(tx, effectLayer)
        }
    }

    fun clear() {
        try {
            Transaction().use { tx ->
                try {
                    restore(tx)
                } catch (error: Throwable) {
                    HookEntry.log("RECENTS_LIVE_BLUR_RESTORE_ERROR " + error)
                }
                if (effectLayer != null && effectLayer!!.isValid())
                    removeLayer.invoke(tx, effectLayer)
                tx.apply()
            }
        } catch (error: Throwable) {
            HookEntry.log("RECENTS_LIVE_BLUR_REMOVE_ERROR " + error)
        }
        if (effectLayer != null) effectLayer!!.release()
        appLeash = null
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
