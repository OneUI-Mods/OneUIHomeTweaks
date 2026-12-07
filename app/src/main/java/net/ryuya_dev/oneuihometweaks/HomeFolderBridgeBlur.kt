package net.ryuya_dev.oneuihometweaks

import android.graphics.Rect
import android.view.SurfaceControl
import android.view.SurfaceControl.Transaction
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import java.lang.reflect.Method

/**
 * 開いたフォルダ等から起動したアプリをホームへスワイプ復帰する間、`RemoteWallpaperAnim` の
 * リーシュ直上に一時的な `EffectLayer` ブラーを配置し、生壁紙フラッシュを 0 フレームに抑える。
 *
 * `RecentsActivity` が `hideRecentTarget` で非表示になった後も壁紙リーシュは生存し続けるため、
 * `Task=1` (`LauncherActivity`) が実際に表示される同一 `SurfaceControl.Transaction` で
 * アトミックに除去することで、ブラー抜けも二重ブラーも発生させずに引き継ぐ。
 */
internal object HomeFolderBridgeBlur {
    private val lock = Any()
    private var api: SurfaceApi? = null
    private var apiInitAttempted: Boolean = false

    private var activeSpec: HomeFolderBridgeBlurPolicy.BlurSpec? = null
    private var activeWallpaperLeash: SurfaceControl? = null
    private var activeBoundsWidth: Int = 0
    private var activeBoundsHeight: Int = 0
    private var effectLayer: SurfaceControl? = null
    private var attachedParent: SurfaceControl? = null

    private class SurfaceApi(
        val builderType: Class<*>,
        val setParent: Method,
        val setName: Method,
        val setEffect: Method,
        val build: Method,
        val setLayer: Method,
        val cropLayer: Method,
        val showLayer: Method,
        val hideLayer: Method,
        val removeLayer: Method,
        val setBackgroundBlur: Method,
        val setBackgroundBlurColorCurve: Method?,
    )

    private fun ensureApi(loader: ClassLoader?): SurfaceApi? {
        if (api != null) return api
        if (apiInitAttempted) return null
        apiInitAttempted = true
        api = runCatching {
            val builderType = DexSymbols.findClass("android.view.SurfaceControl\$Builder", false, loader)
            builderType.getConstructor()
            val colorCurveSetter = runCatching {
                val colorCurveType =
                    DexSymbols.findClass("android.view.SemBlurInfo\$ColorCurve", false, loader)
                Transaction::class.java.getMethod(
                    "setBackgroundBlurColorCurve",
                    SurfaceControl::class.java,
                    colorCurveType,
                )
            }.getOrNull()
            SurfaceApi(
                builderType = builderType,
                setParent = builderType.compatibleMethod("setParent", SurfaceControl::class.java),
                setName = builderType.compatibleMethod("setName", String::class.java),
                setEffect = builderType.compatibleMethod("setEffectLayer"),
                build = builderType.compatibleMethod("build"),
                setLayer = Transaction::class.java.compatibleMethod(
                    "setLayer",
                    SurfaceControl::class.java,
                    Int::class.javaPrimitiveType,
                ),
                cropLayer = Transaction::class.java.compatibleMethod(
                    "setWindowCrop",
                    SurfaceControl::class.java,
                    Rect::class.java,
                ),
                showLayer = Transaction::class.java.compatibleMethod("show", SurfaceControl::class.java),
                hideLayer = Transaction::class.java.compatibleMethod("hide", SurfaceControl::class.java),
                removeLayer = Transaction::class.java.compatibleMethod("remove", SurfaceControl::class.java),
                setBackgroundBlur = Transaction::class.java.compatibleMethod(
                    "setBackgroundBlurRadius",
                    SurfaceControl::class.java,
                    Int::class.javaPrimitiveType,
                ),
                setBackgroundBlurColorCurve = colorCurveSetter,
            )
        }.onFailure { error ->
            HookEntry.log(
                "RECENTS_LIVE_BRIDGE_BLUR_API_WARN ${error.javaClass.simpleName}: ${error.message}",
            )
        }.getOrNull()
        return api
    }

    /**
     * 橋渡しブラーが現在壁紙リーシュ上で表示中かを返す。
     */
    fun isShowing(): Boolean = synchronized(lock) {
        effectLayer?.isValid == true && activeSpec != null
    }

    /**
     * フォルダ等からのホーム復帰セッション開始時に橋渡しモードを有効化する。
     * すでに壁紙リーシュが到着していれば即座にアタッチし、未到着なら到着時に自動アタッチする。
     */
    fun activate(spec: HomeFolderBridgeBlurPolicy.BlurSpec, loader: ClassLoader?) {
        synchronized(lock) {
            if (!spec.isEffective) return
            removeLayerLocked(externalTx = null, reason = null)
            activeSpec = spec
            val leash = activeWallpaperLeash
            if (leash != null && leash.isValid) {
                attachLocked(leash, activeBoundsWidth, activeBoundsHeight, spec, loader)
            }
        }
    }

    /**
     * `WallpaperAnimator.onAnimationStart` で捕捉された壁紙リーシュを登録し、
     * 橋渡しモードが有効なら即座に直上へブラーエフェクトレイヤーを配置する。
     */
    fun onWallpaperLeashStarted(
        leash: SurfaceControl,
        boundsWidth: Int,
        boundsHeight: Int,
        loader: ClassLoader?,
    ) {
        synchronized(lock) {
            activeWallpaperLeash = leash
            activeBoundsWidth = boundsWidth
            activeBoundsHeight = boundsHeight
            val spec = activeSpec ?: return
            if (!leash.isValid) return
            if (attachedParent === leash && effectLayer?.isValid == true) return
            removeLayerLocked(externalTx = null, reason = null)
            attachLocked(leash, boundsWidth, boundsHeight, spec, loader)
        }
    }

    /**
     * `WallpaperAnimator` の終了・破棄で壁紙リーシュが解放される直前に子レイヤーを確実に除去する。
     */
    fun onWallpaperLeashEnded(leash: SurfaceControl?) {
        synchronized(lock) {
            if (leash != null && activeWallpaperLeash === leash) {
                activeWallpaperLeash = null
                activeBoundsWidth = 0
                activeBoundsHeight = 0
            }
            if (leash == null || attachedParent === leash) {
                removeLayerLocked(externalTx = null, reason = "wallpaper_ended")
            }
        }
    }

    /**
     * 呼び出し元トランザクションへ橋渡しブラーの非表示・除去をアトミックに積み込む。
     * `Task=1` (`LauncherActivity`) の表示や `OneUiRecentsWallpaperBlur` の表示と
     * 同一フレームで切り替えるために使用する。
     */
    fun detachInTransaction(tx: Transaction, reason: String): Boolean = synchronized(lock) {
        activeSpec = null
        removeLayerLocked(externalTx = tx, reason = reason)
    }

    /**
     * 橋渡しモードを解除し、表示中のエフェクトレイヤーを即時除去する。
     */
    fun clear(reason: String) {
        synchronized(lock) {
            activeSpec = null
            removeLayerLocked(externalTx = null, reason = reason)
        }
    }

    /**
     * ホットリロード世代交代時にすべての状態とレイヤーを解放する。
     */
    fun resetForRetirement() {
        synchronized(lock) {
            activeSpec = null
            activeWallpaperLeash = null
            activeBoundsWidth = 0
            activeBoundsHeight = 0
            removeLayerLocked(externalTx = null, reason = "generation_retired")
            api = null
            apiInitAttempted = false
        }
    }

    private fun attachLocked(
        leash: SurfaceControl,
        boundsWidth: Int,
        boundsHeight: Int,
        spec: HomeFolderBridgeBlurPolicy.BlurSpec,
        loader: ClassLoader?,
    ) {
        val surfaceApi = ensureApi(loader) ?: return
        runCatching {
            val builder = surfaceApi.builderType.getConstructor().newInstance()
            surfaceApi.setName.invoke(builder, "OneUiHomeFolderBridgeBlur")
            surfaceApi.setEffect.invoke(builder)
            surfaceApi.setParent.invoke(builder, leash)
            val created = surfaceApi.build.invoke(builder) as? SurfaceControl ?: return
            if (!created.isValid) {
                created.release()
                return
            }
            val extent = HomeFolderBridgeBlurPolicy.resolveBridgeCropExtent(boundsWidth, boundsHeight)
            val crop = Rect(-extent, -extent, extent * 2, extent * 2)
            var appliedCurve = false
            Transaction().use { tx ->
                surfaceApi.setLayer.invoke(tx, created, HomeFolderBridgeBlurPolicy.BRIDGE_LAYER_Z)
                surfaceApi.cropLayer.invoke(tx, created, crop)
                surfaceApi.setBackgroundBlur.invoke(tx, created, spec.radius)
                val curve = spec.colorCurve
                val curveSetter = surfaceApi.setBackgroundBlurColorCurve
                if (curve != null && curveSetter != null) {
                    curveSetter.invoke(tx, created, curve)
                    appliedCurve = true
                }
                tx.setAlpha(created, RecentsLiveBlurState.normalizeBackdropAlpha(spec.alpha255))
                surfaceApi.showLayer.invoke(tx, created)
                tx.apply()
            }
            effectLayer = created
            attachedParent = leash
            HookEntry.log(
                "RECENTS_LIVE_BRIDGE_BLUR_SHOWN radius=${spec.radius} alpha=${spec.alpha255} " +
                    "colorCurve=$appliedCurve extent=$extent",
            )
        }.onFailure { error ->
            HookEntry.log(
                "RECENTS_LIVE_BRIDGE_BLUR_ATTACH_ERR ${error.javaClass.simpleName}: ${error.message}",
            )
        }
    }

    private fun removeLayerLocked(externalTx: Transaction?, reason: String?): Boolean {
        val sc = effectLayer
        effectLayer = null
        attachedParent = null
        if (sc == null) return false
        val surfaceApi = api
        var detached = false
        if (sc.isValid) {
            if (externalTx != null && surfaceApi != null) {
                runCatching {
                    surfaceApi.hideLayer.invoke(externalTx, sc)
                    surfaceApi.removeLayer.invoke(externalTx, sc)
                    detached = true
                }.onFailure {
                    runCatching { sc.release() }
                }
            } else {
                runCatching {
                    Transaction().use { tx ->
                        if (surfaceApi != null) {
                            surfaceApi.hideLayer.invoke(tx, sc)
                            surfaceApi.removeLayer.invoke(tx, sc)
                        } else {
                            tx.reparent(sc, null)
                        }
                        tx.apply()
                    }
                    detached = true
                }.onFailure {
                    runCatching { sc.release() }
                }
            }
        } else {
            runCatching { sc.release() }
        }
        if (reason != null) {
            HookEntry.log("RECENTS_LIVE_BRIDGE_BLUR_DETACHED reason=$reason atomic=${externalTx != null}")
        }
        return detached
    }
}
