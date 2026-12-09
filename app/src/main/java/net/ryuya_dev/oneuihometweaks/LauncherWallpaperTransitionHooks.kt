package net.ryuya_dev.oneuihometweaks

import android.animation.Animator
import android.animation.ValueAnimator
import android.app.Application
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.Trace
import android.view.Choreographer
import android.view.Display
import android.view.Surface
import android.view.SurfaceControl
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * One UI Home の `WallpaperAnimator` を最適化し、横向きアプリを閉じた際の壁紙崩れと
 * 毎フレームの非同期コルーチン競合・アロケーションを解消するフック。
 *
 * 主な改善点:
 * 1. 実ディスプレイの現在回転サイズを毎フレーム参照し、横向きから縦向きホームへ回転した直後も
 *    ピボットずれ・右端黒帯・座標シフトが発生しないように補正する。
 * 2. `setWallpaperScale` の毎フレーム非同期コルーチン起動・`Matrix` 生成・共有 `SurfaceTransaction` 競合を廃し、
 *    再利用 `SurfaceControl.Transaction` と VSync 同期（`setFrameTimelineVsync`）で同期適用する。
 * 3. `calculateCurrentRectF` を現在ディスプレイ基準の安全なクランプ矩形に正規化し、
 *    固定回転時の Recents 壁紙キャプチャ崩れを防ぐ。
 * 4. クローズ終了時・破棄時に単位行列へ確実にリセットし、非同期破棄による新規サーフェス誤消去レースを防ぐ。
 */
internal object LauncherWallpaperTransitionHooks {
    private const val WALLPAPER_ANIMATOR = "com.honeyspace.transition.anim.WallpaperAnimator"
    private const val WALLPAPER_ANIMATOR_RUNNER =
        "com.honeyspace.transition.anim.WallpaperAnimator\$startWallpaperAnimationIfNeeded\$1"
    private const val SURFACE_TRANSACTION = "com.honeyspace.transition.utils.SurfaceTransaction"
    private const val WINDOW_MANAGER_WRAPPER = "com.android.systemui.shared.launcher.WindowManagerWrapper"
    private const val REMOTE_RUNNER = "android.view.IRemoteAnimationRunner"
    private const val REMOTE_ANIMATION_TARGET = "android.view.RemoteAnimationTarget"
    private const val REMOTE_ANIMATION_CALLBACK = "android.view.IRemoteAnimationFinishedCallback"
    private const val COMPLETABLE_DEFERRED = "kotlinx.coroutines.CompletableDeferred"

    fun install(app: Application, loader: ClassLoader) {
        if (Build.VERSION.SDK_INT < 35) return
        val displayManager = app.getSystemService(DisplayManager::class.java)
        if (displayManager == null) {
            HookEntry.log("LAUNCHER_WALLPAPER_TRANSITION_UNAVAILABLE DisplayManager")
            return
        }
        try {
            installHooks(displayManager, loader)
            HookEntry.log("LAUNCHER_WALLPAPER_TRANSITION_READY")
        } catch (error: Exception) {
            HookEntry.log("LAUNCHER_WALLPAPER_TRANSITION_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        } catch (error: LinkageError) {
            HookEntry.log("LAUNCHER_WALLPAPER_TRANSITION_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun installHooks(displayManager: DisplayManager, loader: ClassLoader) {
        val animatorClass = DexSymbols.findClass(WALLPAPER_ANIMATOR, loader)
        val surfaceTxClass = DexSymbols.findClass(SURFACE_TRANSACTION, loader)
        val floatType = Float::class.javaPrimitiveType!!

        val surfaceField = animatorClass.compatibleDeclaredField("wallpaperSurface").apply {
            check(type == SurfaceControl::class.java)
            isAccessible = true
        }
        val isOpenField = animatorClass.compatibleDeclaredField("isOpen").apply {
            check(type == Boolean::class.javaPrimitiveType)
            isAccessible = true
        }
        val setWallpaperScale = animatorClass.compatibleDeclaredMethod(
            "setWallpaperScale",
            surfaceTxClass,
            floatType,
            Rect::class.java,
        ).apply {
            check(returnType == Void.TYPE)
            isAccessible = true
        }
        val calculateCurrentRectF = animatorClass.compatibleDeclaredMethod(
            "calculateCurrentRectF",
            Rect::class.java,
            floatType,
        ).apply {
            check(returnType == RectF::class.java)
            isAccessible = true
        }
        val endMethod = animatorClass.compatibleDeclaredMethod("end").apply {
            check(returnType == Void.TYPE)
        }

        // private メソッドのインライン化を防ぎ、確実にフックを経由させる。
        val updateLambda = animatorClass.compatibleDeclaredMethod(
            "startWallpaperAnimation\$lambda\$0\$0",
            animatorClass,
            surfaceTxClass,
            ValueAnimator::class.java,
            ValueAnimator::class.java,
        )
        check(ModernHook.deoptimize(updateLambda)) { "startWallpaperAnimation update lambda may inline setWallpaperScale" }
        runCatching {
            val pauseLambda = animatorClass.compatibleDeclaredMethod(
                "startWallpaperAnimation\$lambda\$0\$3",
                animatorClass,
                Animator::class.java,
            )
            ModernHook.deoptimize(pauseLambda)
        }

        val vsyncBridge = resolveVsyncBridge()
        val destroyContract = resolveDestroyContract(animatorClass, loader)
        val frames = StockFrameTransactions()
        val destroyThread = if (destroyContract != null) {
            HandlerThread("OneUIWallpaperCleanup", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        } else {
            null
        }
        val destroyHandler = destroyThread?.let { Handler(it.looper) }
        val mainLooper = Looper.getMainLooper()
        val mainScratchPoint = Point()
        val installed = mutableListOf<ModernHook.Handle>()
        val targetBoundsLock = Any()
        val targetBoundsByLeash = WeakHashMap<SurfaceControl, WallpaperBounds>()
        val lastScaleByLeash = WeakHashMap<SurfaceControl, Float>()
        val loggedScaleLeashes = WeakHashMap<SurfaceControl, Boolean>()
        val hookedRunnerClasses = HashSet<Class<*>>()
        val targetAccess = resolveRemoteTargetAccess(loader)

        fun readCurrentDisplayMetrics(out: Point): Int? {
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val rotation = display.rotation
            @Suppress("DEPRECATION")
            display.getRealSize(out)
            if (out.x > 0 && out.y > 0) return rotation
            val mode = display.mode
            val physicalW = mode.physicalWidth
            val physicalH = mode.physicalHeight
            if (physicalW <= 0 || physicalH <= 0) return null
            if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
                out.set(physicalH, physicalW)
            } else {
                out.set(physicalW, physicalH)
            }
            return rotation
        }

        fun hookRunnerOnAnimationStart(runnerClass: Class<*>) {
            val access = targetAccess ?: return
            synchronized(targetBoundsLock) {
                if (!hookedRunnerClasses.add(runnerClass)) return
            }
            val onAnimationStart = runnerClass.declaredMethods.firstOrNull { method ->
                method.name == "onAnimationStart" && method.parameterTypes.size >= 4
            }
            if (onAnimationStart == null) {
                HookEntry.log("LAUNCHER_WALLPAPER_RUNNER_WARN missing onAnimationStart in ${runnerClass.name}")
                return
            }
            onAnimationStart.isAccessible = true
            val handle = ModernHook.aroundMethod(onAnimationStart) { chain ->
                runCatching {
                    val wallpapers = chain.args.getOrNull(2) as? Array<*>
                    val target = wallpapers?.firstOrNull()
                    if (target != null) {
                        val leash = runCatching { access.leashField.get(target) as? SurfaceControl }.getOrNull()
                        val screen = runCatching { access.screenSpaceBoundsField?.get(target) as? Rect }.getOrNull()
                        val local = runCatching { access.localBoundsField?.get(target) as? Rect }.getOrNull()
                        val source = runCatching { access.sourceContainerBoundsField?.get(target) as? Rect }.getOrNull()
                        val startBounds = runCatching { access.startBoundsField?.get(target) as? Rect }.getOrNull()
                        val chosen = listOfNotNull(screen, local, source, startBounds)
                            .firstOrNull { it.width() > 0 && it.height() > 0 }
                        val startDisplay = Point()
                        val startRotation = readCurrentDisplayMetrics(startDisplay)
                        val resolvedBounds = when {
                            chosen != null -> WallpaperBounds(0, 0, chosen.width(), chosen.height())
                            startRotation != null && startDisplay.x > 0 && startDisplay.y > 0 ->
                                WallpaperBounds(0, 0, startDisplay.x, startDisplay.y)
                            else -> null
                        }
                        if (leash != null && leash.isValid && resolvedBounds != null) {
                            synchronized(targetBoundsLock) {
                                targetBoundsByLeash[leash] = resolvedBounds
                            }
                            HomeFolderBridgeBlur.onWallpaperLeashStarted(
                                leash = leash,
                                boundsWidth = resolvedBounds.width,
                                boundsHeight = resolvedBounds.height,
                                loader = loader,
                            )
                        }
                        HookEntry.log(
                            "LAUNCHER_WALLPAPER_TARGET_BOUNDS leashValid=${leash?.isValid == true} " +
                                "resolved=${resolvedBounds?.width}x${resolvedBounds?.height} " +
                                "display=${startDisplay.x}x${startDisplay.y} rot=$startRotation",
                        )
                    } else {
                        HookEntry.log("LAUNCHER_WALLPAPER_TARGET_BOUNDS empty wallpapers=${wallpapers?.size}")
                    }
                }.onFailure { error ->
                    HookEntry.log("LAUNCHER_WALLPAPER_TARGET_BOUNDS_ERR ${error.javaClass.simpleName}: ${error.message}")
                }
                chain.proceed()
            }
            synchronized(targetBoundsLock) {
                installed += handle
            }
            HookEntry.log(
                "LAUNCHER_WALLPAPER_RUNNER_HOOKED class=${runnerClass.name} params=${onAnimationStart.parameterTypes.size}",
            )
        }

        fun applyTransform(surface: SurfaceControl, transform: WallpaperTransform, useVsync: Boolean) {
            if (!surface.isValid) return
            val vsyncId = if (useVsync && vsyncBridge != null) {
                vsyncBridge.currentVsyncId()
            } else {
                null
            }
            frames.apply { tx ->
                if (vsyncId != null) {
                    vsyncBridge?.applyVsync(tx, vsyncId)
                }
                tx.setScale(surface, transform.scale, transform.scale)
                    .setPosition(surface, transform.translateX, transform.translateY)
            }
        }

        try {
            // WindowManagerService から届く RemoteAnimationTarget の真の座標系（screenSpaceBounds）を捕捉する。
            runCatching {
                val stockRunnerClass = DexSymbols.findClass(WALLPAPER_ANIMATOR_RUNNER, false, loader)
                hookRunnerOnAnimationStart(stockRunnerClass)
            }.onFailure { error ->
                HookEntry.log("LAUNCHER_WALLPAPER_RUNNER_DIRECT_WARN ${error.javaClass.simpleName}: ${error.message}")
            }
            runCatching {
                val wrapperClass = DexSymbols.findClass(WINDOW_MANAGER_WRAPPER, false, loader)
                val startWallpaperAnim = wrapperClass.declaredMethods.firstOrNull { method ->
                    method.name == "startWallpaperAnimation" && method.parameterTypes.isNotEmpty()
                }
                if (startWallpaperAnim != null) {
                    startWallpaperAnim.isAccessible = true
                    val handle = ModernHook.hookMethod(
                        startWallpaperAnim,
                        object : ModernHook.Callback() {
                            override fun beforeHookedMethod(param: ModernHook.Param) {
                                val runner = param.args.getOrNull(0) ?: return
                                hookRunnerOnAnimationStart(runner.javaClass)
                            }
                        },
                    )
                    synchronized(targetBoundsLock) {
                        installed += handle
                    }
                } else {
                    HookEntry.log("LAUNCHER_WALLPAPER_WRAPPER_WARN startWallpaperAnimation not found")
                }
            }.onFailure { error ->
                HookEntry.log("LAUNCHER_WALLPAPER_WRAPPER_WARN ${error.javaClass.simpleName}: ${error.message}")
            }

            // 毎フレームの壁紙スケール適用を同期化・ゼロアロケーション化し、回転後のピボットを補正する。
            installed += ModernHook.aroundMethod(setWallpaperScale) { chain ->
                val owner = chain.thisObject ?: return@aroundMethod chain.proceed()
                val scale = chain.args[1] as? Float ?: return@aroundMethod chain.proceed()
                val stockBounds = chain.args[2] as? Rect ?: return@aroundMethod chain.proceed()
                val surface = surfaceField.get(owner) as? SurfaceControl ?: return@aroundMethod null
                if (!surface.isValid) return@aroundMethod null

                val onMain = Looper.myLooper() === mainLooper
                val sizeScratch = if (onMain) mainScratchPoint else Point()
                val rotation = readCurrentDisplayMetrics(sizeScratch)
                val targetBounds = synchronized(targetBoundsLock) { targetBoundsByLeash[surface] }
                // onAnimationStart 時点で捕捉したリーシュ座標系（横向きなら 3120x1440）を
                // そのリーシュが破棄されるまで一貫して使用し、回転中・回転後の左端黒帯を 0px に保つ。
                val activeBounds = WallpaperTransitionGeometry.resolveTargetLeashBounds(
                    targetLeft = targetBounds?.left ?: 0,
                    targetTop = targetBounds?.top ?: 0,
                    targetRight = targetBounds?.right ?: 0,
                    targetBottom = targetBounds?.bottom ?: 0,
                    stockLeft = stockBounds.left,
                    stockTop = stockBounds.top,
                    stockRight = stockBounds.right,
                    stockBottom = stockBounds.bottom,
                    displayWidth = if (rotation != null) sizeScratch.x else 0,
                    displayHeight = if (rotation != null) sizeScratch.y else 0,
                )
                val firstForLeash = synchronized(targetBoundsLock) {
                    loggedScaleLeashes.put(surface, true) == null
                }
                if (firstForLeash) {
                    HookEntry.log(
                        "LAUNCHER_WALLPAPER_SCALE_BOUNDS target=$targetBounds stock=$stockBounds " +
                            "display=${sizeScratch.x}x${sizeScratch.y} rot=$rotation active=${activeBounds.width}x${activeBounds.height}",
                    )
                }
                val clampToShortEdge = WallpaperTransitionGeometry.shouldClampToShortEdge(
                    activeBounds = activeBounds,
                    displayWidth = if (rotation != null) sizeScratch.x else 0,
                    displayHeight = if (rotation != null) sizeScratch.y else 0,
                )
                val transform = WallpaperTransitionGeometry.computeScaleTransform(
                    scale = scale,
                    bounds = activeBounds,
                    clampToShortEdge = clampToShortEdge,
                )
                synchronized(targetBoundsLock) {
                    lastScaleByLeash[surface] = transform.scale
                }
                val tracing = Trace.isEnabled()
                if (tracing) Trace.beginSection("OneUI wallpaper sync scale")
                try {
                    applyTransform(surface, transform, useVsync = onMain)
                } finally {
                    if (tracing) Trace.endSection()
                }
                null
            }

            // 固定回転 Recents スナップショット用の切り出し矩形を現在リーシュ／ディスプレイ座標系に正規化する。
            installed += ModernHook.aroundMethod(calculateCurrentRectF) { chain ->
                val owner = chain.thisObject
                val stockBounds = chain.args[0] as? Rect ?: return@aroundMethod chain.proceed()
                val scale = chain.args[1] as? Float ?: return@aroundMethod chain.proceed()
                val surface = if (owner != null) {
                    runCatching { surfaceField.get(owner) as? SurfaceControl }.getOrNull()
                } else {
                    null
                }
                val targetBounds = if (surface != null) {
                    synchronized(targetBoundsLock) { targetBoundsByLeash[surface] }
                } else {
                    null
                }
                val onMain = Looper.myLooper() === mainLooper
                val sizeScratch = if (onMain) mainScratchPoint else Point()
                val hasDisplaySize = readCurrentDisplayMetrics(sizeScratch) != null
                val effectiveW = targetBounds?.width ?: if (hasDisplaySize) sizeScratch.x else 0
                val effectiveH = targetBounds?.height ?: if (hasDisplaySize) sizeScratch.y else 0
                val crop = WallpaperTransitionGeometry.computeCurrentCropRect(
                    stockLeft = stockBounds.left,
                    stockTop = stockBounds.top,
                    stockRight = stockBounds.right,
                    stockBottom = stockBounds.bottom,
                    displayWidth = effectiveW,
                    displayHeight = effectiveH,
                    scale = scale,
                )
                RectF(crop.left, crop.top, crop.right, crop.bottom)
            }

            // クローズ遷移終了時に壁紙サーフェスが拡大・ズレたまま残らないよう単位行列へ同期リセットする。
            // ただし拡大途中の中断（回転切替・連続ジェスチャ等）では 1.0 へ急スナップさせずフラッシュを防ぐ。
            installed += ModernHook.aroundMethod(endMethod) { chain ->
                val owner = chain.thisObject
                if (owner != null) {
                    val surface = surfaceField.get(owner) as? SurfaceControl
                    if (surface != null) {
                        HomeFolderBridgeBlur.onWallpaperLeashEnded(surface)
                        val lastScale = synchronized(targetBoundsLock) { lastScaleByLeash[surface] } ?: 1.0f
                        if (
                            !isOpenField.getBoolean(owner) &&
                            surface.isValid &&
                            WallpaperTransitionGeometry.shouldResetToIdentityOnFinish(lastScale)
                        ) {
                            applyTransform(
                                surface = surface,
                                transform = WallpaperTransitionGeometry.IDENTITY_TRANSFORM,
                                useVsync = Looper.myLooper() === mainLooper,
                            )
                        }
                    }
                }
                chain.proceed()
            }

            // 非同期破棄で後続遷移の新規 runner / wallpaperSurface を誤消去するレースを解消する。
            if (destroyContract != null && destroyHandler != null) {
                installed += ModernHook.aroundMethod(destroyContract.destroyMethod) { chain ->
                    val owner = chain.thisObject ?: return@aroundMethod chain.proceed()
                    val lock = destroyContract.lockField.get(owner) ?: return@aroundMethod chain.proceed()
                    val capturedRunner: Any?
                    val capturedSurface: SurfaceControl?
                    val capturedDeferred: Any?
                    synchronized(lock) {
                        capturedRunner = destroyContract.runnerField.get(owner)
                        destroyContract.runnerField.set(owner, null)
                        capturedDeferred = destroyContract.resultField.get(owner)
                        destroyContract.resultField.set(owner, null)
                        capturedSurface = surfaceField.get(owner) as? SurfaceControl
                        surfaceField.set(owner, null)
                    }
                    var lastScale = 1.0f
                    if (capturedSurface != null) {
                        HomeFolderBridgeBlur.onWallpaperLeashEnded(capturedSurface)
                        synchronized(targetBoundsLock) {
                            targetBoundsByLeash.remove(capturedSurface)
                            lastScale = lastScaleByLeash.remove(capturedSurface) ?: 1.0f
                        }
                    }
                    if (
                        capturedSurface != null &&
                        capturedSurface.isValid &&
                        !isOpenField.getBoolean(owner) &&
                        WallpaperTransitionGeometry.shouldResetToIdentityOnFinish(lastScale)
                    ) {
                        applyTransform(
                            surface = capturedSurface,
                            transform = WallpaperTransitionGeometry.IDENTITY_TRANSFORM,
                            useVsync = Looper.myLooper() === mainLooper,
                        )
                    }
                    if (capturedDeferred != null) {
                        runCatching { destroyContract.completeMethod.invoke(capturedDeferred, null) }
                    }
                    if (capturedRunner != null || capturedSurface != null) {
                        val releaseTask = Runnable {
                            try {
                                if (capturedRunner != null) {
                                    val wrapper = destroyContract.getWrapperInstance.invoke(null)
                                    if (wrapper != null) {
                                        destroyContract.finishWallpaperAnimation.invoke(wrapper, capturedRunner)
                                    }
                                }
                            } catch (error: Exception) {
                                HookEntry.log("LAUNCHER_WALLPAPER_FINISH_WARN ${error.javaClass.simpleName}")
                            } finally {
                                runCatching { capturedSurface?.release() }
                            }
                        }
                        if (Looper.myLooper() === mainLooper) {
                            if (!destroyHandler.post(releaseTask)) {
                                releaseTask.run()
                            }
                        } else {
                            releaseTask.run()
                        }
                    }
                    null
                }
            }
        } catch (error: Exception) {
            installed.asReversed().forEach { it.unhook() }
            frames.close()
            destroyThread?.quitSafely()
            throw error
        }

        // ホットリロード世代交代時に未処理の解放タスクを完了させたうえで安全にクリーンアップする。
        ModernHook.onGenerationRetired {
            HomeFolderBridgeBlur.resetForRetirement()
            synchronized(targetBoundsLock) {
                targetBoundsByLeash.clear()
                lastScaleByLeash.clear()
                loggedScaleLeashes.clear()
                hookedRunnerClasses.clear()
            }
            frames.close()
            destroyThread?.quitSafely()
        }
    }

    private class RemoteTargetAccess(
        val leashField: Field,
        val screenSpaceBoundsField: Field?,
        val localBoundsField: Field?,
        val sourceContainerBoundsField: Field?,
        val startBoundsField: Field?,
    )

    private fun resolveRemoteTargetAccess(loader: ClassLoader): RemoteTargetAccess? = runCatching {
        val targetClass = DexSymbols.findClass(REMOTE_ANIMATION_TARGET, false, loader)
        val leashField = targetClass.compatibleField("leash").apply { isAccessible = true }
        val screenSpaceBoundsField = runCatching {
            targetClass.compatibleField("screenSpaceBounds").apply { isAccessible = true }
        }.getOrNull()
        val localBoundsField = runCatching {
            targetClass.compatibleField("localBounds").apply { isAccessible = true }
        }.getOrNull()
        val sourceContainerBoundsField = runCatching {
            targetClass.compatibleField("sourceContainerBounds").apply { isAccessible = true }
        }.getOrNull()
        val startBoundsField = runCatching {
            targetClass.compatibleField("startBounds").apply { isAccessible = true }
        }.getOrNull()
        RemoteTargetAccess(
            leashField = leashField,
            screenSpaceBoundsField = screenSpaceBoundsField,
            localBoundsField = localBoundsField,
            sourceContainerBoundsField = sourceContainerBoundsField,
            startBoundsField = startBoundsField,
        )
    }.onFailure { error ->
        HookEntry.log("LAUNCHER_WALLPAPER_TARGET_ACCESS_WARN ${error.javaClass.simpleName}: ${error.message}")
    }.getOrNull()

    private class VsyncBridge(
        private val readVsyncId: Method,
        private val setFrameTimelineVsync: Method,
    ) {
        fun currentVsyncId(): Long? = runCatching {
            readVsyncId.invoke(Choreographer.getInstance()) as? Long
        }.getOrNull()

        fun applyVsync(transaction: SurfaceControl.Transaction, vsyncId: Long) {
            runCatching { setFrameTimelineVsync.invoke(transaction, vsyncId) }
        }
    }

    private class DestroyContract(
        val destroyMethod: Method,
        val runnerField: java.lang.reflect.Field,
        val lockField: java.lang.reflect.Field,
        val resultField: java.lang.reflect.Field,
        val completeMethod: Method,
        val getWrapperInstance: Method,
        val finishWallpaperAnimation: Method,
    )

    private fun resolveVsyncBridge(): VsyncBridge? = runCatching {
        val readVsyncId = Choreographer::class.java.compatibleDeclaredMethod("getVsyncId").apply {
            check(returnType == Long::class.javaPrimitiveType)
            isAccessible = true
        }
        val setVsync = SurfaceControl.Transaction::class.java.compatibleDeclaredMethod(
            "setFrameTimelineVsync",
            Long::class.javaPrimitiveType!!,
        ).apply {
            check(returnType == SurfaceControl.Transaction::class.java)
            isAccessible = true
        }
        VsyncBridge(readVsyncId, setVsync)
    }.getOrNull()

    private fun resolveDestroyContract(animatorClass: Class<*>, loader: ClassLoader): DestroyContract? = runCatching {
        val destroyMethod = animatorClass.compatibleDeclaredMethod("destroyWallpaperSurface").apply {
            check(returnType == Void.TYPE)
            isAccessible = true
        }
        val runnerClass = DexSymbols.findClass(REMOTE_RUNNER, loader)
        val deferredClass = DexSymbols.findClass(COMPLETABLE_DEFERRED, loader)
        val wrapperClass = DexSymbols.findClass(WINDOW_MANAGER_WRAPPER, loader)

        val runnerField = animatorClass.compatibleDeclaredField("runner").apply {
            check(type == runnerClass)
            isAccessible = true
        }
        val lockField = animatorClass.compatibleDeclaredField("wallpaperSurfaceResultLock").apply {
            isAccessible = true
        }
        val resultField = animatorClass.compatibleDeclaredField("wallpaperSurfaceResult").apply {
            check(type == deferredClass)
            isAccessible = true
        }
        val completeMethod = deferredClass.compatibleMethod("complete", Any::class.java).apply {
            isAccessible = true
        }
        val getWrapperInstance = wrapperClass.compatibleMethod("getInstance").apply {
            isAccessible = true
        }
        val finishWallpaperAnimation = wrapperClass.compatibleMethod("finishWallpaperAnimation", runnerClass).apply {
            isAccessible = true
        }

        // 呼び出し元のインライン化を可能な範囲で解除する。
        runCatching {
            val startAnim = animatorClass.compatibleDeclaredMethod("startWallpaperAnimation", Boolean::class.javaPrimitiveType!!)
            ModernHook.deoptimize(startAnim)
        }
        runCatching {
            val continuationClass = DexSymbols.findClass("kotlin.coroutines.Continuation", loader)
            val waitMethod = animatorClass.compatibleDeclaredMethod("waitForWallpaperSurfaceIfNeeded", continuationClass)
            ModernHook.deoptimize(waitMethod)
        }
        runCatching {
            val startRequestClass = DexSymbols.findClass("${WALLPAPER_ANIMATOR}\$StartRequest", loader)
            val function0Class = DexSymbols.findClass("kotlin.jvm.functions.Function0", loader)
            val closeLambda = animatorClass.compatibleDeclaredMethod(
                "closeStart\$lambda\$2",
                startRequestClass,
                animatorClass,
                function0Class,
                Boolean::class.javaPrimitiveType!!,
            )
            ModernHook.deoptimize(closeLambda)
        }
        runCatching {
            val doOnEnd = DexSymbols.findClass(
                "${WALLPAPER_ANIMATOR}\$startWallpaperAnimation\$lambda\$0\$\$inlined\$doOnEnd\$1",
                loader,
            )
            val onEnd = doOnEnd.compatibleDeclaredMethod("onAnimationEnd", Animator::class.java)
            ModernHook.deoptimize(onEnd)
        }

        DestroyContract(
            destroyMethod = destroyMethod,
            runnerField = runnerField,
            lockField = lockField,
            resultField = resultField,
            completeMethod = completeMethod,
            getWrapperInstance = getWrapperInstance,
            finishWallpaperAnimation = finishWallpaperAnimation,
        )
    }.getOrNull()
}
