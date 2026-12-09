package net.ryuya_dev.oneuihometweaks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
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
import android.os.Handler
import android.os.Looper
import android.view.SurfaceControl
import android.view.SurfaceControl.Transaction
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnPreDrawListener
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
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
import java.util.concurrent.atomic.AtomicBoolean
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
    private val onSafeToRelease: Method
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
    private val rawCornerRadius: Method
    private val rawSetMatrix: Method?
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastLeashValues = FloatArray(9)
    private val lastCropRect = Rect()
    private var lastCornerRadius: Float = 0f
    private var lastDrawnValid: Boolean = false
    private var returningToApp: Boolean = false
    private var returnAnimator: ValueAnimator? = null
    private var returnFadeTargets: kotlin.collections.List<Pair<View, Float>> = emptyList()
    private var pendingReturnRestore: PendingReturnRestore? = null
    private var pendingReturnRestoreTask: Runnable? = null
    private val returnMatrix = Matrix()
    private val returnMatrixValues = FloatArray(9)

    /**
     * ライブカード拡大復帰後、`RecentsActivity` が完全にバックグラウンドへ退避してから
     * フェード済み UI・ネイティブブラー半径・穴あきカード表示を安全に復元するための退避状態。
     */
    private class PendingReturnRestore(
        val fadeTargets: kotlin.collections.List<Pair<View, Float>>,
        val nativeBlur: RecentsLiveBlur.DeferredNativeRestore?,
        val scene: View?,
    )
    private var updating: Boolean = false
    private var logged: Boolean = false
    private var visualSuspended: Boolean = false
    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0
    private var viewportRotation: Int = 0
    private var perspectiveSamples: Int = 0
    private var blurScheduleGeneration: Int = 0
    private val preDraw: OnPreDrawListener = OnPreDrawListener { this.validateScene() }

    private fun validateScene(): Boolean {
        if (returningToApp) return true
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
        val raw = rawTransaction.get(getTransaction.invoke(tx)) as Transaction?
        val deferHide = blur.restoreDeferred(raw)
        setAlpha.invoke(props, 0f)
        schedule.invoke(syncApplier, tx)
        if (deferHide) {
            blur.invalidateBackdrops()
            scheduleNextFrameBlurOp(show = false)
        }
        visualSuspended = true
        lastDrawnValid = false
        lastFrameKey.reset()
        HookEntry.log(reason)
    }

    /**
     * `BackgroundBlurDrawable.Aggregator.onPreDraw()` が次フレーム（`fn+1`）で新しいブラー半径を
     * 確定させるタイミングに合わせて、独自ブラーレイヤーの表示／非表示トランザクションを同期適用する。
     */
    private fun scheduleNextFrameBlurOp(show: Boolean) {
        val targetRoot = root ?: return
        val generation = ++blurScheduleGeneration
        targetRoot.postOnAnimation {
            if (generation != blurScheduleGeneration || returningToApp) return@postOnAnimation
            val currentRoot = root ?: return@postOnAnimation
            val currentApplier = syncApplier ?: return@postOnAnimation
            if (!currentRoot.isAttachedToWindow() || !currentRoot.isShown()) return@postOnAnimation
            try {
                val tx = transaction.newInstance()
                val raw = rawTransaction.get(getTransaction.invoke(tx)) as Transaction
                val applied = if (show) blur.applyDeferredShow(raw) else blur.applyDeferredHide(raw)
                if (applied) {
                    schedule.invoke(currentApplier, tx)
                    blur.invalidateBackdrops()
                    currentRoot.invalidate()
                }
            } catch (error: Throwable) {
                HookEntry.log("RECENTS_LIVE_BLUR_DEFERRED_ERROR $error")
            }
        }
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
        val releaseCheckType =
            DexSymbols.findClass(
                "com.honeyspace.sdk.transition.TransitionTargets\$ReleaseCheck",
                false,
                loader,
            )
        releaseCheck = targets.compatibleMethod("addReleaseCheck", releaseCheckType)
        onSafeToRelease = releaseCheckType.compatibleMethod("addOnSafeToReleaseCallback", Runnable::class.java)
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
        rawCornerRadius =
            Transaction::class
                .java
                .compatibleMethod(
                    "setCornerRadius",
                    SurfaceControl::class.java,
                    Float::class.javaPrimitiveType,
                )
        rawSetMatrix =
            runCatching {
                Transaction::class
                    .java
                    .compatibleMethod(
                        "setMatrix",
                        SurfaceControl::class.java,
                        Matrix::class.java,
                        FloatArray::class.java,
                    )
            }.getOrNull()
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
                        if (returningToApp) {
                            // 拡大復帰中は appLeash が Recents の手前 (z=+1) で独自アニメ中。
                            // 残留スプリングスクロールやフェードに伴う再描画で render() が実行され、
                            // relativeLayer(appLeash, recentsLeash, -1) でブラーの奥へ押し戻される競合を防ぐ。
                            runCatching {
                                if (p.args[1] === paints.invoke(scene)) {
                                    p.args[1] = List.of<Paint?>(clear)
                                }
                            }
                            return
                        }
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
        flushPendingReturnRestore()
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
        if (!blur.bind(root!!, appLeash, recentsLeash)) {
            clear()
            return false
        }
        syncApplier = applier.newInstance(root)
        releaseCheck.invoke(targets, syncApplier)
        // 初回フレームの BackgroundBlurDrawable.Aggregator.onPreDraw() より前にネイティブブラーを0化しておき、
        // 同一フレーム (Frame N) の draw() で OneUiRecentsWallpaperBlur を表示することで、
        // 入場時の1フレーム二重ブラーと無ブラー生壁紙フラッシュを両方ゼロにする。
        if (scene!!.isShown()) {
            blur.suppressNativeBlur()
        }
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
        if (!cropBounds.intersect(sourceRectF)) {
            suspendVisual("RECENTS_LIVE_OFFSCREEN_CROP app continues drawing")
            return RecentsLiveSurface.Draw.SNAPSHOT
        }
        sourceCropRect.set(
            max(source!!.left, (floor(cropBounds.left)).toInt()),
            max(source!!.top, (floor(cropBounds.top)).toInt()),
            min(source!!.right, (ceil(cropBounds.right)).toInt()),
            min(source!!.bottom, (ceil(cropBounds.bottom)).toInt()),
        )
        if (sourceCropRect.isEmpty) {
            suspendVisual("RECENTS_LIVE_OFFSCREEN_CROP app continues drawing")
            return RecentsLiveSurface.Draw.SNAPSHOT
        }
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
        val radiusPx = (rr[0] / contentScale).toFloat()
        setMatrix.invoke(props, leashMatrix)
        setCrop.invoke(props, sourceCropRect)
        setRadius.invoke(props, radiusPx)
        setAlpha.invoke(props, 1f)
        show.invoke(props)
        val raw: Transaction? = rawTransaction.get(getTransaction.invoke(tx)) as Transaction?
        relativeLayer.invoke(raw, appLeash, recentsLeash, -1)
        val deferShow = blur.apply(raw!!)
        schedule.invoke(syncApplier, tx)
        if (deferShow) {
            blur.invalidateBackdrops()
            scheduleNextFrameBlurOp(show = true)
        }
        leashMatrix.getValues(lastLeashValues)
        lastCropRect.set(sourceCropRect)
        lastCornerRadius = radiusPx
        lastDrawnValid = true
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

    /**
     * 指定ビューが現在ライブバインド中の `TaskSceneView` 自身であるかを返す。
     *
     * Android 17 等で `TaskView.getTasks()` が存在しない環境でも単一ライブカード判定を可能にする。
     */
    fun matchesBoundScene(candidate: View?): Boolean = candidate != null && scene != null && candidate === scene

    /**
     * 独自エフェクトレイヤー（`OneUiRecentsWallpaperBlur`）でネイティブブラーを代替中かを返す。
     */
    fun isSuppressingNativeBlur(): Boolean = blur.isSuppressingNativeBlur()

    /**
     * `VRI[RecentsActivity].dispatchBlurRegionsEx` からの動的ブラー変化を独自レイヤーへ反映する。
     */
    fun syncLiveBlurFromRegions(radius: Int, alpha255: Int, colorCurve: Any?) {
        if (returningToApp) return
        blur.syncLiveBlurFromRegions(radius, alpha255, colorCurve)
    }

    /**
     * ライブカード拡大復帰時に退避しておいた UI 透過率・ネイティブブラー半径・カード再描画を
     * `RecentsActivity` 退避完了後に安全に復元する。
     */
    fun flushPendingReturnRestore() {
        val task = pendingReturnRestoreTask
        if (task != null) {
            pendingReturnRestoreTask = null
            mainHandler.removeCallbacks(task)
        }
        val pending = pendingReturnRestore ?: return
        pendingReturnRestore = null
        for ((view, initialAlpha) in pending.fadeTargets) {
            runCatching { view.alpha = initialAlpha }
        }
        pending.nativeBlur?.restoreNow()
        runCatching { pending.scene?.invalidate() }
    }

    /**
     * 現在ライブ表示中のアプリリーシュを、再起動を挟まずそのままフルスクリーンへ拡大復帰可能かを判定する。
     */
    fun canAnimateReturnToApp(): Boolean {
        if (returningToApp || visualSuspended || !lastDrawnValid) return false
        val appSc = appLeash ?: return false
        val recentsSc = recentsLeash ?: return false
        val src = source ?: return false
        if (!appSc.isValid || !recentsSc.isValid) return false
        return RecentsLiveReturnGeometry.canAnimateReturn(lastLeashValues, src.width(), src.height())
    }

    /**
     * ライブ表示中のアプリリーシュを Recents の上へ持ち上げ、カード位置からフルスクリーンへ
     * 滑らかに拡大復帰させた後に [onFinished] を実行する。
     *
     * アプリを一度も `hidden=1`（停止）にしないため、Unity 等の `SurfaceView` 再生成による黒カードや、
     * Recents の穴あき再描画とのレースによる1フレーム消失を根本から防ぐ。
     */
    fun animateReturnToApp(onFinished: Runnable): Boolean {
        if (!canAnimateReturnToApp()) return false
        val appSc = appLeash ?: return false
        val recentsSc = recentsLeash ?: return false
        val src = source ?: return false
        val start = RecentsLiveReturnStart(
            scaleX = lastLeashValues[Matrix.MSCALE_X],
            scaleY = lastLeashValues[Matrix.MSCALE_Y],
            translateX = lastLeashValues[Matrix.MTRANS_X],
            translateY = lastLeashValues[Matrix.MTRANS_Y],
            cropLeft = lastCropRect.left,
            cropTop = lastCropRect.top,
            cropRight = lastCropRect.right,
            cropBottom = lastCropRect.bottom,
            cornerRadius = lastCornerRadius,
            sourceWidth = src.width(),
            sourceHeight = src.height(),
            skewX = lastLeashValues[Matrix.MSKEW_X],
            skewY = lastLeashValues[Matrix.MSKEW_Y],
        )

        val currentRoot = root
        val currentScene = scene
        val fadeTargets =
            if (currentRoot != null) collectReturnFadeTargets(currentRoot, blur.backdropViews())
            else emptyList()
        returnFadeTargets = fadeTargets
        returningToApp = true
        stopParentRecentsScroll(currentScene)
        val animTx = Transaction()
        val animCrop = Rect()

        fun applyReturnFrame(
            linearFraction: Float,
            finalizeForAppReturn: Boolean = false,
        ): RecentsLiveBlur.DeferredNativeRestore? {
            if (!appSc.isValid) return null
            val clamped = linearFraction.coerceIn(0f, 1f)
            val positionProgress =
                when {
                    clamped <= 0f -> 0f
                    clamped >= 1f -> 1f
                    else -> RETURN_POSITION_INTERPOLATOR.getInterpolation(clamped)
                }
            val cornerProgress =
                when {
                    clamped <= 0f -> 0f
                    clamped >= 1f -> 1f
                    else -> RETURN_CORNER_INTERPOLATOR.getInterpolation(positionProgress)
                }
            val recentsAlpha =
                when {
                    clamped <= 0f -> 1f
                    clamped >= 1f -> 0f
                    else -> RecentsLiveReturnGeometry.computeRecentsAlpha(clamped)
                }
            val frame =
                RecentsLiveReturnGeometry.interpolate(
                    start = start,
                    positionProgress = positionProgress,
                    cornerProgress = cornerProgress,
                    recentsAlpha = recentsAlpha,
                )
            animCrop.set(frame.cropLeft, frame.cropTop, frame.cropRight, frame.cropBottom)
            if (frame.hasSkew && rawSetMatrix != null) {
                returnMatrixValues[Matrix.MSCALE_X] = frame.scaleX
                returnMatrixValues[Matrix.MSKEW_X] = frame.skewX
                returnMatrixValues[Matrix.MTRANS_X] = frame.translateX
                returnMatrixValues[Matrix.MSKEW_Y] = frame.skewY
                returnMatrixValues[Matrix.MSCALE_Y] = frame.scaleY
                returnMatrixValues[Matrix.MTRANS_Y] = frame.translateY
                returnMatrixValues[Matrix.MPERSP_0] = 0f
                returnMatrixValues[Matrix.MPERSP_1] = 0f
                returnMatrixValues[Matrix.MPERSP_2] = 1f
                returnMatrix.setValues(returnMatrixValues)
                rawSetMatrix.invoke(animTx, appSc, returnMatrix, returnMatrixValues)
            } else {
                animTx.setScale(appSc, frame.scaleX, frame.scaleY)
                    .setPosition(appSc, frame.translateX, frame.translateY)
            }
            animTx.setCrop(appSc, animCrop)
                .setAlpha(appSc, 1f)
                .setVisibility(appSc, true)
            runCatching { rawCornerRadius.invoke(animTx, appSc, frame.cornerRadius) }
            var deferredBlurRestore: RecentsLiveBlur.DeferredNativeRestore? = null
            if (finalizeForAppReturn) {
                // 最終フレームと同一トランザクションで Recents リーシュを完全に非表示化し、
                // 独自ブラーのみ除去（ネイティブブラーは未復元）とすることで、
                // finishController(false, false) の 1〜3 フレーム後に発生する全画面ブラーフラッシュを根絶する。
                if (recentsSc.isValid) {
                    animTx.setAlpha(recentsSc, 0f).setVisibility(recentsSc, false)
                }
                deferredBlurRestore = blur.removeLayerWithoutNativeRestore(animTx)
            } else if (recentsSc.isValid) {
                runCatching { relativeLayer.invoke(animTx, appSc, recentsSc, 1) }
                // recentsSc 自体の alpha を落とすと子である背景ブラーまで 250ms で消えて四隅に生壁紙が透けるため、
                // recentsSc は不透明に保ち、背景ブラー以外の UI ビューだけをフェードする。
                animTx.setAlpha(recentsSc, 1f)
            }
            for ((view, initialAlpha) in fadeTargets) {
                view.alpha = initialAlpha * frame.recentsAlpha
            }
            animTx.apply()
            return deferredBlurRestore
        }

        // タップ直後の同一フレームで独自ブラーを recentsLeash の奥 (z=-1) に留めたまま
        // appLeash のみを Recents の手前 (z=+1) へ持ち上げ、他カード消失と穴露出を両方防ぐ。
        runCatching {
            blur.reanchorBehind(animTx, recentsSc)
            applyReturnFrame(0f)
        }.onFailure { error ->
            returningToApp = false
            restoreReturnFadeTargets()
            animTx.close()
            HookEntry.log("RECENTS_LIVE_RETURN_START_ERROR $error")
            return false
        }

        var canceled = false
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = RecentsLiveReturnGeometry.RETURN_ANIMATION_DURATION_MS
            interpolator = RETURN_LINEAR_INTERPOLATOR
            addUpdateListener { anim ->
                if (!canceled) {
                    runCatching { applyReturnFrame(anim.animatedValue as Float) }
                }
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        canceled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (returnAnimator === animation) {
                            returnAnimator = null
                        }
                        if (canceled) {
                            returningToApp = false
                            try {
                                restoreReturnFadeTargets()
                            } finally {
                                animTx.close()
                            }
                            return
                        }
                        var deferredBlur: RecentsLiveBlur.DeferredNativeRestore? = null
                        try {
                            deferredBlur = runCatching {
                                applyReturnFrame(1f, finalizeForAppReturn = true)
                            }.getOrNull()
                        } finally {
                            animTx.close()
                        }
                        val deferredTargets = returnFadeTargets
                        returnFadeTargets = emptyList()
                        schedulePendingReturnRestore(
                            PendingReturnRestore(
                                fadeTargets = deferredTargets,
                                nativeBlur = deferredBlur,
                                scene = currentScene,
                            ),
                        )
                        clearSessionReferencesAfterAppReturn()
                        onFinished.run()
                    }
                },
            )
        }
        returnAnimator = animator
        animator.start()
        return true
    }

    private fun stopParentRecentsScroll(startView: View?) {
        var current = startView?.parent as? View
        var depth = 0
        while (current != null && depth++ < 8) {
            val stopMethod =
                runCatching { current.javaClass.getMethod("stopScroll") }.getOrNull()
            if (stopMethod != null) {
                runCatching { stopMethod.invoke(current) }
                return
            }
            current = current.parent as? View
        }
    }

    private fun schedulePendingReturnRestore(pending: PendingReturnRestore) {
        flushPendingReturnRestore()
        pendingReturnRestore = pending
        val task = Runnable { flushPendingReturnRestore() }
        pendingReturnRestoreTask = task
        mainHandler.postDelayed(task, DEFERRED_RETURN_RESTORE_TIMEOUT_MS)
    }

    /**
     * ライブカード拡大復帰完了後に、ネイティブブラー復元や `scene.invalidate()` を発火させず
     * セッション参照のみをクリーンアップする。
     */
    private fun clearSessionReferencesAfterAppReturn() {
        blurScheduleGeneration++
        returningToApp = false
        lastDrawnValid = false
        visualSuspended = false
        val currentRoot = root
        if (currentRoot != null && currentRoot.getViewTreeObserver().isAlive()) {
            currentRoot.getViewTreeObserver().removeOnPreDrawListener(preDraw)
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

    /**
     * 穴あきカードをサムネイル再描画へ戻し、そのフレームが RenderThread にコミットされた直後に
     * [afterCommitted] を1回だけ実行する。
     *
     * 別タスクタップ・Back/Home 離脱時に、Recents ウィンドウの再描画より先に下層のライブアプリが
     * 非表示化されてカードが1フレーム消失する現象を防ぐ。
     */
    fun clearAndRunOnCommitted(afterCommitted: Runnable) {
        val currentApplier = syncApplier
        val currentRoot = root
        val currentScene = scene
        val canWait =
            !returningToApp &&
                currentApplier != null &&
                currentRoot != null &&
                currentRoot.isAttachedToWindow() &&
                currentRoot.isShown() &&
                currentScene != null
        clear(immediate = false, ensureFrameSync = canWait)
        if (!canWait) {
            afterCommitted.run()
            return
        }
        val fired = AtomicBoolean(false)
        val finishOnce = Runnable {
            if (fired.compareAndSet(false, true)) {
                afterCommitted.run()
            }
        }
        runCatching {
            onSafeToRelease.invoke(currentApplier, finishOnce)
            mainHandler.postDelayed(finishOnce, COMMIT_WAIT_TIMEOUT_MS)
        }.onFailure {
            finishOnce.run()
        }
    }

    fun clear(immediate: Boolean = false, ensureFrameSync: Boolean = false) {
        blurScheduleGeneration++
        val activeReturnAnim = returnAnimator
        if (activeReturnAnim != null) {
            returnAnimator = null
            returningToApp = false
            activeReturnAnim.cancel()
            restoreReturnFadeTargets()
            // 拡大復帰アニメの途中でホーム等へ割り込まれた場合も recentsLeash を確実に不透明へ保つ。
            val currentRecents = recentsLeash
            if (currentRecents != null && currentRecents.isValid()) {
                runCatching {
                    Transaction().use { tx ->
                        tx.setAlpha(currentRecents, 1f).apply()
                    }
                }
            }
        } else if (returnFadeTargets.isNotEmpty()) {
            restoreReturnFadeTargets()
        }
        lastDrawnValid = false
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
                hasPendingVisualWork = blur.hasActiveEffect() || needsAlphaRestore || ensureFrameSync,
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

    private fun collectReturnFadeTargets(
        rootView: View,
        backdropViews: kotlin.collections.List<View>,
    ): kotlin.collections.List<Pair<View, Float>> {
        if (backdropViews.isEmpty()) return emptyList()
        val protectedAncestors = HashSet<View>()
        for (backdrop in backdropViews) {
            var current: View? = backdrop
            var guard = 0
            while (current != null && guard++ < 64) {
                protectedAncestors.add(current)
                if (current === rootView) break
                current = current.parent as? View
            }
        }
        val targets = ArrayList<Pair<View, Float>>()
        for (ancestor in protectedAncestors) {
            if (ancestor !is ViewGroup) continue
            for (i in 0 until ancestor.childCount) {
                val child = ancestor.getChildAt(i)
                if (child !in protectedAncestors && child.visibility == View.VISIBLE) {
                    targets.add(child to child.alpha)
                }
            }
        }
        return targets
    }

    private fun restoreReturnFadeTargets() {
        val targets = returnFadeTargets
        returnFadeTargets = emptyList()
        for ((view, initialAlpha) in targets) {
            runCatching { view.alpha = initialAlpha }
        }
    }

    fun uninstall() {
        flushPendingReturnRestore()
        clear(immediate = true)
        drawHook.unhook()
    }

    companion object {
        private const val COMMIT_WAIT_TIMEOUT_MS = 50L
        private const val DEFERRED_RETURN_RESTORE_TIMEOUT_MS = 450L
        private val RETURN_LINEAR_INTERPOLATOR = LinearInterpolator()
        // One UI Home (HighEndOpenParams / TaskValueCalculator) 標準のタスク起動カーブ。
        private val RETURN_POSITION_INTERPOLATOR = PathInterpolator(0.33f, 0.0f, 0.2f, 1.0f)
        // One UI Home (HighEndOpenParams / ValueBaseCalculator) 標準の角丸補間カーブ。
        private val RETURN_CORNER_INTERPOLATOR = PathInterpolator(0.94f, 0.0f, 0.78f, 0.62f)
    }
}
