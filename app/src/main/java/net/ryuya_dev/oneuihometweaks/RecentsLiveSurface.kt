package net.ryuya_dev.oneuihometweaks

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.SurfaceControl
import android.view.SurfaceControl.Transaction
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnPreDrawListener
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import java.lang.Boolean as JavaBoolean
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.List
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/* Session-owned live surface. Native card drawing supplies clipping and geometry. */
class RecentsLiveSurface(loader: ClassLoader?, unsupported: Runnable) {
    private val unsupported: Runnable
    private val blur: RecentsLiveBlur
    private val tiltPath: Method
    private val tilt: Method
    private val taskType: Class<*>
    private val taskId: Method
    private val taskScene: Method
    private val paints: Method
    private val sceneData: Method
    private val bitmap: Method
    private val snapshotScale: Method
    private val snapshotRotation: Method
    private val hasTaskId: Method
    private val realSnapshot: Method
    private val locked: Method
    private var expectedTaskId: Int = 0
    private val updaterTargets: Method
    private val recent: Method
    private val apps: Method
    private val mode: Method
    private val playerBasis: Method
    private val releaseCheck: Method
    private val updater: Field
    private val player: Field
    private val transaction: Constructor<*>
    private val applier: Constructor<*>
    private val forSurface: Method
    private val setMatrix: Method
    private val setCrop: Method
    private val setRadius: Method
    private val setAlpha: Method
    private val show: Method
    private val getTransaction: Method
    private val schedule: Method
    private val rawTransaction: Field
    private val relativeLayer: Method
    private val drawHook: ModernHook.Handle
    private var root: View? = null
    private var scene: View? = null
    private var appLeash: SurfaceControl? = null
    private var recentsLeash: SurfaceControl? = null
    private var source: Rect? = null
    private var viewportToLeash: Matrix? = null
    private var sourceSpace: RecentsCardSpace.Space? = null
    private var syncApplier: Any? = null

    private enum class Draw {
        LIVE,
        SNAPSHOT,
        INVALID,
    }

    // 描画フックはメインスレッド上で同期的にのみ動作するため、毎フレームの確保を避けて再利用する。
    private val shaderMatrix = Matrix()
    private val sceneMatrix = Matrix()
    private val outputMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val localToSourceMatrix = Matrix()
    private val relativeMatrix = Matrix()
    private val inverseGlobalMatrix = Matrix()
    private val leashMatrix = Matrix()
    private val sourceClipPath = Path()
    private val cropBounds = RectF()
    private val sourceRectF = RectF()
    private val sourceCropRect = Rect()
    private val shaderValues = FloatArray(9)
    private val sceneValues = FloatArray(9)
    private val outputValues = FloatArray(9)
    private val relativeValues = FloatArray(9)
    private val geometryWorkspace = RecentsLiveGeometry.Workspace()
    private val lastFrameKey = RecentsLiveFrameKey()
    private var updating: Boolean = false
    private var logged: Boolean = false
    private var visualSuspended: Boolean = false
    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0
    private var viewportRotation: Int = 0
    private var perspectiveSamples: Int = 0
    private val preDraw: OnPreDrawListener = OnPreDrawListener { this.validateScene() }

    private fun validateScene(): Boolean {
        try {
            if (root == null) return true
            if (
                !root!!.isAttachedToWindow() ||
                    root!!.getWidth() != viewportWidth ||
                    root!!.getHeight() != viewportHeight ||
                    root!!.getDisplay() == null ||
                    root!!.getDisplay().getRotation() != viewportRotation ||
                    appLeash == null ||
                    !appLeash!!.isValid() ||
                    recentsLeash == null ||
                    !recentsLeash!!.isValid()
            ) {
                unsupported.run()
                return true
            }
            if (
                scene == null ||
                    !scene!!.isAttachedToWindow() ||
                    !scene!!.isShown() ||
                    scene!!.getRootView() !== root ||
                    (JavaBoolean.TRUE != hasTaskId.invoke(scene, expectedTaskId))
            ) {
                suspendVisual("RECENTS_LIVE_OFFSCREEN app continues drawing")
                scene = find(root!!, expectedTaskId, 0)
                if (scene != null) scene!!.invalidate()
            }
        } catch (error: Throwable) {
            HookEntry.log("RECENTS_LIVE_VALIDATION_ERROR " + error)
            unsupported.run()
        }
        return true
    }

    @Throws(Exception::class)
    private fun suspendVisual(reason: String?) {
        if (visualSuspended) return
        val tx = transaction.newInstance()
        val props = forSurface.invoke(tx, appLeash)
        blur.restore(rawTransaction.get(getTransaction.invoke(tx)) as Transaction?)
        setAlpha.invoke(props, 0f)
        schedule.invoke(syncApplier, tx)
        visualSuspended = true
        lastFrameKey.reset()
        HookEntry.log(reason)
    }

    private val clear: Paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        this.unsupported = unsupported
        blur = RecentsLiveBlur(loader)
        taskType =
            DexSymbols.findClass(
                "com.honeyspace.ui.honeypots.tasklist.presentation.TaskView",
                false,
                loader,
            )
        taskId = taskType.compatibleMethod("getFirstTaskId")
        taskScene = taskType.compatibleMethod("getTaskSceneView")
        val sceneType =
            DexSymbols.findClass(
                HookCompatibility.taskSceneView(Build.VERSION.SDK_INT),
                false,
                loader,
            )
        paints = sceneType.compatibleMethod("getForegroundPaints")
        hasTaskId = sceneType.compatibleMethod("hasTaskId", Int::class.javaPrimitiveType)
        tiltPath =
            sceneType.compatibleDeclaredMethod(
                "createTiltPath",
                RectF::class.java,
                FloatArray::class.java,
                PointF::class.java,
                Double::class.javaPrimitiveType,
            )
        tiltPath.setAccessible(true)
        tilt = sceneType.compatibleMethod("getTiltRadian")
        sceneData = sceneType.compatibleMethod("getTaskSceneData")
        val dataType =
            DexSymbols.findClass(
                HookCompatibility.taskSceneData(Build.VERSION.SDK_INT),
                false,
                loader,
            )
        bitmap = dataType.compatibleMethod("getThumbnail")
        snapshotScale = dataType.compatibleMethod("getScale")
        snapshotRotation = dataType.compatibleMethod("getRotation")
        realSnapshot = dataType.compatibleMethod("isRealSnapshot")
        locked = dataType.compatibleMethod("getAppLocked")
        val manager =
            DexSymbols.findClass(
                "com.honeyspace.gesture.recentsanimation.RecentsAnimationManager",
                false,
                loader,
            )
        updater = manager.compatibleDeclaredField("leashUpdater")
        updater.setAccessible(true)
        player = manager.compatibleDeclaredField("appPlayer")
        player.setAccessible(true)
        val updaterType =
            DexSymbols.findClass(
                "com.honeyspace.gesture.recentsanimation.LeashUpdater",
                false,
                loader,
            )
        updaterTargets = updaterType.compatibleMethod("getTargets")
        val targets =
            DexSymbols.findClass("com.honeyspace.sdk.transition.TransitionTargets", false, loader)
        recent = targets.compatibleMethod("getRecentTarget")
        apps = targets.compatibleMethod("getApps")
        mode = targets.compatibleMethod("getTargetMode")
        releaseCheck =
            targets.compatibleMethod(
                "addReleaseCheck",
                DexSymbols.findClass(
                    "com.honeyspace.sdk.transition.TransitionTargets\$ReleaseCheck",
                    false,
                    loader,
                ),
            )
        playerBasis =
            DexSymbols.findClass("com.honeyspace.transition.anim.floating.Player", false, loader)
                .compatibleMethod("getHomeToWindowMatrix")
        val tx =
            DexSymbols.findClass(
                "com.honeyspace.transition.utils.SurfaceTransaction",
                false,
                loader,
            )
        val props =
            DexSymbols.findClass(
                "com.honeyspace.transition.utils.SurfaceTransaction\$SurfaceProperties",
                false,
                loader,
            )
        transaction = tx.getConstructor()
        forSurface = tx.compatibleMethod("forSurface", SurfaceControl::class.java)
        setMatrix = props.compatibleMethod("setMatrix", Matrix::class.java)
        setCrop = props.compatibleMethod("setWindowCrop", Rect::class.java)
        setRadius = props.compatibleMethod("setCornerRadius", Float::class.javaPrimitiveType)
        setAlpha = props.compatibleMethod("setAlpha", Float::class.javaPrimitiveType)
        show = props.compatibleMethod("setShow")
        getTransaction = tx.compatibleMethod("getTransaction")
        rawTransaction =
            DexSymbols.findClass(
                    "com.android.systemui.shared.launcher.ScTransactionCompat",
                    false,
                    loader,
                )
                .compatibleField("mTransaction")
        relativeLayer =
            Transaction::class
                .java
                .compatibleMethod(
                    "setRelativeLayer",
                    SurfaceControl::class.java,
                    SurfaceControl::class.java,
                    Int::class.javaPrimitiveType,
                )
        val applierType =
            DexSymbols.findClass(
                "com.honeyspace.transition.utils.SurfaceTransactionApplier",
                false,
                loader,
            )
        applier = applierType.getConstructor(View::class.java)
        schedule = applierType.compatibleMethod("scheduleApply", tx)
        clear.setBlendMode(BlendMode.CLEAR)
        val draw =
            sceneType.compatibleMethod(
                "draw",
                Canvas::class.java,
                MutableList::class.java,
                MutableList::class.java,
                MutableList::class.java,
                PointF::class.java,
            )
        drawHook =
            ModernHook.hookMethod(
                draw,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        if (scene == null || p.thisObject !== scene || updating) return
                        try {
                            if (p.args[1] !== paints.invoke(scene)) return
                            updating = true
                            val result = render(p.args)
                            if (result == RecentsLiveSurface.Draw.INVALID) {
                                unsupported.run()
                                return
                            }
                            if (result == RecentsLiveSurface.Draw.SNAPSHOT) return
                            // The original path retains Samsung's rounded corners, tilt and
                            // style-specific
                            // clipping.
                            // Clear through the Recents window to its owned live app underneath.
                            p.args[1] = List.of<Paint?>(clear)
                        } catch (error: Throwable) {
                            HookEntry.log("RECENTS_LIVE_SURFACE_ERROR " + error)
                            unsupported.run()
                        } finally {
                            updating = false
                        }
                    }
                },
            )
    }

    @Throws(Exception::class)
    fun bind(manager: Any?, target: View?, closingId: Int): Boolean {
        clear(immediate = true)
        if (
            target == null ||
                target.getDisplay() == null ||
                target.getDisplay().getDisplayId() != 0 ||
                target.getWidth() <= 0 ||
                target.getHeight() <= 0
        )
            return false
        val nativePlayer = player.get(manager)
        if (nativePlayer == null) return false
        val u = updater.get(manager)
        if (u == null) return false
        val targets = updaterTargets.invoke(u)
        val r = recent.invoke(targets)
        if (r == null) return false
        var closing: Any? = null
        val closingMode: Int = mode.invoke(targets) as Int
        for (a in (apps.invoke(targets) as Array<Any?>?)!!) {
            val c = a!!.javaClass
            if (c.compatibleField("mode").getInt(a) != closingMode) continue
            if (closing != null || c.compatibleField("taskId").getInt(a) != closingId) return false
            closing = a
        }
        if (closing == null) return false
        source =
            Rect(closing.javaClass.compatibleField("sourceContainerBounds").get(closing) as Rect?)
        viewportToLeash = Matrix(playerBasis.invoke(nativePlayer) as Matrix?)
        val basis = FloatArray(9)
        viewportToLeash!!.getValues(basis)
        sourceSpace =
            RecentsLeashSpace.resolve(
                RecentsCardSpace.Space(
                    target.getWidth(),
                    target.getHeight(),
                    target.getDisplay().getRotation(),
                ),
                source!!.width(),
                source!!.height(),
                basis,
            )
        if (source!!.left != 0 || source!!.top != 0) return false
        appLeash = closing.javaClass.compatibleField("leash").get(closing) as SurfaceControl?
        recentsLeash = r.javaClass.compatibleField("leash").get(r) as SurfaceControl?
        scene = find(target, closingId, 0)
        if (scene == null || !appLeash!!.isValid() || !recentsLeash!!.isValid()) {
            clear()
            return false
        }
        val sourceData: MutableList<*>? = sceneData.invoke(scene) as MutableList<*>?
        if (
            sourceData!!.size != 1 ||
                (JavaBoolean.TRUE != realSnapshot.invoke(sourceData!!.get(0))) ||
                JavaBoolean.TRUE == locked.invoke(sourceData!!.get(0)) ||
                (bitmap.invoke(sourceData!!.get(0)) !is Bitmap)
        ) {
            clear()
            return false
        }
        expectedTaskId = closingId
        root = target
        viewportWidth = root!!.getWidth()
        viewportHeight = root!!.getHeight()
        viewportRotation = root!!.getDisplay().getRotation()
        root!!.getViewTreeObserver().addOnPreDrawListener(preDraw)
        if (!blur.bind(root!!, appLeash)) {
            clear()
            return false
        }
        syncApplier = applier.newInstance(root)
        releaseCheck.invoke(targets, syncApplier)
        // 初回 draw() 内の blur.apply(raw) でネイティブブラーの0化と syncApplier.scheduleApply(tx) を
        // 同時に実行することで、両方とも同じ次フレーム (Frame N+1) で原子的に切り替わり、
        // 入場時の1フレーム無ブラー生壁紙フラッシュと二重ブラーを同時に防ぐ。
        // ルート全体のDisplayList再構築を避け、対象カードのみ無効化して初回描画を最短化する。
        scene!!.invalidate()
        HookEntry.log(
            ("RECENTS_LIVE_SURFACE_BOUND viewport=" +
                viewportWidth +
                "x" +
                viewportHeight +
                " rotation=" +
                viewportRotation +
                " source=" +
                source!!.width() +
                "x" +
                source!!.height() +
                " basis=" +
                viewportToLeash)
        )
        return true
    }

    @Throws(Exception::class)
    private fun find(v: View, id: Int, depth: Int): View? {
        if (depth > 32 || v.getVisibility() != View.VISIBLE) return null
        if (taskType.isInstance(v) && taskId.invoke(v) as Int? == id)
            return taskScene.invoke(v) as View?
        if (v is ViewGroup)
            for (i in 0 until v.getChildCount()) {
                val found = find(v.getChildAt(i), id, depth + 1)
                if (found != null) return found
            }
        return null
    }

    @Throws(Exception::class)
    private fun render(args: Array<Any?>): RecentsLiveSurface.Draw? {
        val values: MutableList<*>? = args[1] as MutableList<*>?
        val patternPrefix0 =
            !root!!.isAttachedToWindow() ||
                !scene!!.isShown() ||
                scene!!.getRootView() !== root ||
                !appLeash!!.isValid() ||
                !recentsLeash!!.isValid() ||
                values!!.size != 1
        val paint = if (!patternPrefix0) values!!.get(0) as? Paint else null
        if (patternPrefix0 || paint == null || paint.getShader() == null)
            return RecentsLiveSurface.Draw.INVALID
        val data: MutableList<*>? = sceneData.invoke(scene) as MutableList<*>?
        val patternPrefix1 =
            !(hasTaskId.invoke(scene, expectedTaskId) as Boolean) ||
                data!!.size != 1 ||
                JavaBoolean.TRUE != realSnapshot.invoke(data!!.get(0)) ||
                JavaBoolean.TRUE == locked.invoke(data!!.get(0))
        val image = if (!patternPrefix1) bitmap.invoke(data!!.get(0)) as? Bitmap else null
        if (patternPrefix1 || image == null) return RecentsLiveSurface.Draw.INVALID
        val scale = (snapshotScale.invoke(data!!.get(0)) as Number).toFloat()
        shaderMatrix.reset()
        paint.getShader().getLocalMatrix(shaderMatrix)
        val global = sceneMatrix
        global.reset()
        scene!!.transformMatrixToGlobal(global)
        val sh = shaderValues
        val gl = sceneValues
        shaderMatrix.getValues(sh)
        global.getValues(gl)
        val transform: RecentsAffine.Transform?
        try {
            transform =
                RecentsLiveGeometry.compose(
                    sourceSpace!!,
                    image.getWidth(),
                    image.getHeight(),
                    snapshotRotation.invoke(data!!.get(0)) as Int,
                    scale.toDouble(),
                    sh,
                    gl,
                    geometryWorkspace,
                )
        } catch (unsupportedGeometry: RecentsLiveGeometry.PerspectiveCard) {
            if (BuildConfig.RECENTS_LIVE_TRACE && perspectiveSamples++ < 48)
                HookEntry.log(
                    ("RECENTS_LIVE_PROJECTIVE_MATRIX shader=" +
                        sh.contentToString() +
                        " global=" +
                        gl.contentToString())
                )
            suspendVisual("RECENTS_LIVE_NATIVE_PERSPECTIVE app continues drawing")
            return RecentsLiveSurface.Draw.SNAPSHOT
        }
        val output = outputMatrix
        val affine = requireNotNull(transform)
        outputValues[Matrix.MSCALE_X] = affine.a.toFloat()
        outputValues[Matrix.MSKEW_X] = affine.c.toFloat()
        outputValues[Matrix.MTRANS_X] = affine.tx.toFloat()
        outputValues[Matrix.MSKEW_Y] = affine.b.toFloat()
        outputValues[Matrix.MSCALE_Y] = affine.d.toFloat()
        outputValues[Matrix.MTRANS_Y] = affine.ty.toFloat()
        outputValues[Matrix.MPERSP_2] = 1f
        output.setValues(outputValues)
        val bounds: MutableList<*>? = args[2] as MutableList<*>?
        val corners: MutableList<*>? = args[3] as MutableList<*>?
        if (bounds!!.size != 1 || corners!!.size != 1) return RecentsLiveSurface.Draw.INVALID
        val boundRect = bounds.get(0) as? RectF ?: return RecentsLiveSurface.Draw.INVALID
        val rr = corners.get(0) as? FloatArray
        if (rr == null || rr.size != 8) return RecentsLiveSurface.Draw.INVALID
        if (!blur.valid()) return RecentsLiveSurface.Draw.INVALID
        if (
            lastFrameKey.matches(
                outputValues,
                boundRect.left,
                boundRect.top,
                boundRect.right,
                boundRect.bottom,
                rr,
            )
        ) {
            return RecentsLiveSurface.Draw.LIVE
        }
        val tiltRaw =
            tiltPath.invoke(
                scene,
                boundRect,
                rr,
                args[4],
                tilt.invoke(scene),
            ) as? Path ?: return RecentsLiveSurface.Draw.INVALID
        if (!output.invert(inverseMatrix)) return RecentsLiveSurface.Draw.INVALID
        localToSourceMatrix.setConcat(inverseMatrix, global)
        sourceClipPath.set(tiltRaw)
        sourceClipPath.transform(localToSourceMatrix)
        sourceClipPath.computeBounds(cropBounds, true)
        sourceRectF.set(source!!)
        if (!cropBounds.intersect(sourceRectF)) return RecentsLiveSurface.Draw.INVALID
        sourceCropRect.set(
            max(source!!.left, (floor(cropBounds.left)).toInt()),
            max(source!!.top, (floor(cropBounds.top)).toInt()),
            min(source!!.right, (ceil(cropBounds.right)).toInt()),
            min(source!!.bottom, (ceil(cropBounds.bottom)).toInt()),
        )
        for (corner in rr) if (!java.lang.Float.isFinite(corner) || abs(corner - rr[0]) > .1)
            return RecentsLiveSurface.Draw.INVALID
        if (!global.invert(inverseGlobalMatrix)) return RecentsLiveSurface.Draw.INVALID
        relativeMatrix.setConcat(inverseGlobalMatrix, output)
        relativeMatrix.getValues(relativeValues)
        val contentScale =
            sqrt(abs(relativeValues[0] * relativeValues[4] - relativeValues[1] * relativeValues[3]))
        if (!java.lang.Double.isFinite((contentScale).toDouble()) || contentScale <= 0)
            return RecentsLiveSurface.Draw.INVALID
        val tx = transaction.newInstance()
        val props = forSurface.invoke(tx, appLeash)
        leashMatrix.setConcat(viewportToLeash, output)
        setMatrix.invoke(props, leashMatrix)
        setCrop.invoke(props, sourceCropRect)
        setRadius.invoke(props, (rr[0] / contentScale).toFloat())
        setAlpha.invoke(props, 1f)
        show.invoke(props)
        val raw: Transaction? = rawTransaction.get(getTransaction.invoke(tx)) as Transaction?
        relativeLayer.invoke(raw, appLeash, recentsLeash, -1)
        blur.apply(raw!!)
        schedule.invoke(syncApplier, tx)
        lastFrameKey.update(
            outputValues,
            boundRect.left,
            boundRect.top,
            boundRect.right,
            boundRect.bottom,
            rr,
        )
        if (visualSuspended) {
            visualSuspended = false
            HookEntry.log("RECENTS_LIVE_RESUMED native geometry available")
        }
        if (!logged) {
            logged = true
            HookEntry.log("RECENTS_LIVE_SURFACE_DRAW matrix=" + output)
        }
        return RecentsLiveSurface.Draw.LIVE
    }

    fun clear(immediate: Boolean = false) {
        val currentRoot = root
        val currentScene = scene
        val currentLeash = appLeash
        val currentApplier = syncApplier
        val needsAlphaRestore = visualSuspended && currentLeash != null && currentLeash.isValid()
        val useSyncedClear =
            RecentsLiveBlurState.shouldUseSyncedClear(
                immediate = immediate,
                rootAttached = currentRoot?.isAttachedToWindow() == true,
                rootShown = currentRoot?.isShown() == true,
                hasSyncApplier = currentApplier != null,
                hasPendingVisualWork = blur.hasActiveEffect() || needsAlphaRestore,
            )

        visualSuspended = false
        if (currentRoot != null && currentRoot.getViewTreeObserver().isAlive())
            currentRoot.getViewTreeObserver().removeOnPreDrawListener(preDraw)

        var syncedApplied = false
        if (useSyncedClear) {
            var detachedRaw: Transaction? = null
            try {
                val tx = transaction.newInstance()
                if (needsAlphaRestore) {
                    val props = forSurface.invoke(tx, currentLeash)
                    setAlpha.invoke(props, 1f)
                }
                val raw = rawTransaction.get(getTransaction.invoke(tx)) as Transaction
                blur.detachToTransaction(raw)
                detachedRaw = raw
                schedule.invoke(currentApplier, tx)
                syncedApplied = true
            } catch (error: Throwable) {
                HookEntry.log("RECENTS_LIVE_SYNC_CLEAR_FALLBACK " + error)
                // detachToTransaction 済みで schedule だけ失敗した場合は、構築済みトランザクションを即時適用してリークを防ぐ。
                if (detachedRaw != null) {
                    runCatching { detachedRaw.apply() }
                    syncedApplied = true
                }
            }
        }

        if (!syncedApplied) {
            if (needsAlphaRestore) {
                try {
                    Transaction().use { tx ->
                        tx.setAlpha(currentLeash!!, 1f).apply()
                    }
                } catch (error: Throwable) {
                    HookEntry.log("RECENTS_LIVE_ALPHA_RESTORE_ERROR " + error)
                }
            }
            blur.clear()
        }

        // クリア時は穴あきカードのみ再描画し、ルート全体のDisplayList破棄を避ける。
        // 同期トランザクションを積んだ際にカード参照が無い場合のみ、次フレーム発火を保証するためルートを無効化する。
        if (currentScene != null) {
            currentScene.invalidate()
        } else if (syncedApplied) {
            currentRoot?.invalidate()
        }
        scene = null
        root = null
        recentsLeash = null
        appLeash = null
        source = null
        viewportToLeash = null
        sourceSpace = null
        syncApplier = null
        logged = false
        lastFrameKey.reset()
    }

    fun uninstall() {
        clear(immediate = true)
        drawHook.unhook()
    }
}
