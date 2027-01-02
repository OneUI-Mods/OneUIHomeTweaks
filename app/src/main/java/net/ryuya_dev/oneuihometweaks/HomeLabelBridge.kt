package net.ryuya_dev.oneuihometweaks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.animation.ValueAnimator.AnimatorUpdateListener
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Resources.NotFoundException
import android.graphics.Bitmap
import android.graphics.Bitmap.Config
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.view.View
import android.view.View.OnAttachStateChangeListener
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import android.view.ViewTreeObserver.OnScrollChangedListener
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import dev.ryuya.xposedkit.snapshotKeys
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.Collections
import java.util.WeakHashMap
import kotlin.jvm.JvmField
import kotlin.math.ceil
import kotlin.math.log
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/* ライブ壁紙のレイヤーだけを取得し、ホームのラベルごとに明暗を調整する。 */
class HomeLabelBridge {
    private val main: Handler = Handler(Looper.getMainLooper())
    private val saved: MutableMap<TextView?, HomeLabelBridge.Saved?> =
        WeakHashMap<TextView?, HomeLabelBridge.Saved?>()
    private var home: WeakReference<Activity?> = WeakReference<Activity?>(null)
    private var background: Handler? = null
    private var captureSession: CaptureSession? = null
    private var attachedDecor = WeakReference<View>(null)
    private var attachedTree = WeakReference<ViewTreeObserver>(null)
    private var capturesInFlight = 0
    private var iconClass: Class<*>? = null
    private var finderClass: Class<*>? = null
    private var getColor: Method? = null
    private var setColor: Method? = null
    private var screenshot: Method? = null
    private var windowService: Any? = null
    private var gestureInProgress: () -> Boolean = { false }
    @Volatile private var launchOptionsAt = 0L
    private var enabled: Boolean = false
    private var failed: Boolean = false
    private var busy: Boolean = false
    private var retryWhenIdle = false
    private var lastSampleRequestedAt = 0L
    private var transitionRetryCount = 0
    // 旧ワーカーの撮影や解放が完了する前に再有効化しても、可変バッファを共有しない。
    private class CaptureBuffers {
        var regionPixels = IntArray(0)
        var sampledPixels = IntArray(256)
        var sampledLuminance = DoubleArray(256)
        var scaledBitmap: Bitmap? = null
        var scaledCanvas: Canvas? = null
        val scaledPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        var scaledPixels = IntArray(0)
    }

    private class CaptureSession(
        val thread: HandlerThread?,
        val handler: Handler,
        val buffers: CaptureBuffers,
    ) {
        // メインスレッドの描画から同期判定するための不変スナップショット。
        @Volatile var lastSnapshot: WallpaperSnapshot? = null
    }

    private var syncSampledPixels = IntArray(128)
    private var syncSampledLuminance = DoubleArray(128)
    // collect() で使い回す一時オブジェクト（メインスレッド専用）。
    private val collectMatrix = Matrix()
    private val collectVisible = Rect()
    private val collectVisibleF = RectF()
    private val collectScreenF = RectF()
    private val collectClipped = RectF()
    private var ownTextColor: Boolean = false
    private var geometryBlocked: Boolean = false
    private var initialReveals: Int = 0
    private var initialFallbacks: Int = 0
    @Volatile private var generation: Long = 0
    private var state: String = "unavailable"
    private var lastLog: String = ""
    private var changed: Runnable? = null
    private val sample: Runnable = Runnable { this.sample() }
    private val transitionRetry: Runnable = Runnable { this.onTransitionRetry() }
    private val expirePending: Runnable = Runnable { this.expirePending() }
    private var geometry: LabelGeometry? = null
    private val checkLayout: Runnable = Runnable { sample(layoutOnly = true) }
    private val layout: OnGlobalLayoutListener = OnGlobalLayoutListener {
        if (enabled && !failed && !main.hasCallbacks(checkLayout)) {
            main.post(checkLayout)
        }
    }

    private class WallpaperSnapshot(
        val width: Int,
        val height: Int,
        val screenWidth: Int,
        val screenHeight: Int,
        val rotation: Int,
        val ratio: Float,
        val pixels: IntArray,
        val capturedAtMs: Long,
    )

    private class LabelGeometry(
        val screen: Rect,
        val decorWidth: Int,
        val decorHeight: Int,
        val rotation: Int,
        val labels: List<Target>,
    ) {
        fun matches(decor: View) = decor.width == decorWidth && decor.height == decorHeight &&
            decor.display?.rotation == rotation

        fun sameLabels(current: List<Target>): Boolean =
            labels.size == current.size && labels.indices.all { index ->
                val old = labels[index]
                val next = current[index]
                old.view.get() === next.view.get() && old.finder == next.finder &&
                    old.regions == next.regions
            }
    }
    private val scroll: OnScrollChangedListener = OnScrollChangedListener {
        this.requestLiveSample(refreshBurst = true)
    }
    private val focus: OnWindowFocusChangeListener =
        OnWindowFocusChangeListener { focused: Boolean ->
            if (focused) {
                launchOptionsAt = 0L
                invalidate()
            } else {
                cancel()
            }
        }

    @Throws(Exception::class)
    fun install(context: Context, loader: ClassLoader?, background: Handler?, report: Runnable?) {
        if (
            context.checkSelfPermission("android.permission.READ_FRAME_BUFFER") !=
                PackageManager.PERMISSION_GRANTED
        )
            throw SecurityException("No existing wallpaper capture permission")
        val icon =
            DexSymbols.findClass("com.honeyspace.ui.common.iconview.IconViewImpl", false, loader)
        check(TextView::class.java.isAssignableFrom(icon)) { "Icon is not TextView" }
        getColor = icon.compatibleMethod("getCustomLabelColor")
        setColor = icon.compatibleMethod("setCustomLabelColor", Int::class.javaObjectType)
        check(
            !(getColor!!.getReturnType() != Int::class.javaObjectType ||
                setColor!!.getReturnType() != Void.TYPE)
        ) {
            "Custom label contract changed"
        }
        windowService =
            DexSymbols.findClass("android.view.WindowManagerGlobal")
                .compatibleMethod("getWindowManagerService")
                .invoke(null)
        screenshot =
            DexSymbols.findClass("android.view.IWindowManager")
                .compatibleMethod("screenshotWallpaper")
        check(screenshot!!.getReturnType() == Bitmap::class.java) {
            "Wallpaper capture contract changed"
        }
        iconClass = icon
        this.background = background
        changed = report
        installTransitionGuard(loader)
        try {
            finderClass =
                DexSymbols.findClass(
                    "com.honeyspace.ui.common.pageindicator.StrokeTextView",
                    false,
                    loader,
                )
            check(TextView::class.java.isAssignableFrom(finderClass)) { "Finder type changed" }
            val indicator =
                DexSymbols.findClass(
                    "com.honeyspace.ui.common.pageindicator.PageIndicatorView",
                    false,
                    loader,
                )
            val binding =
                DexSymbols.findClass(
                    "com.honeyspace.ui.common.databinding.IndicatorSearchLayoutBinding",
                    false,
                    loader,
                )
            val updateFinder = indicator.compatibleDeclaredMethod("updateFinderButton", binding)
            check(
                !(updateFinder.getReturnType() != Void.TYPE || !ModernHook.deoptimize(updateFinder))
            ) {
                "Finder color caller cannot be verified/deoptimized"
            }
            // 検索ボタンに対する純正の色変更を保存し、無効化時に復元する。
            ModernHook.aroundMethod(
                TextView::class.java.compatibleMethod("setTextColor", Int::class.javaPrimitiveType),
            ) { chain ->
                if (!enabled || ownTextColor || Looper.myLooper() != Looper.getMainLooper())
                    return@aroundMethod chain.proceed()
                val original = saved[chain.thisObject as? TextView]
                if (original == null || !original.finder || original.applied == null)
                    return@aroundMethod chain.proceed()
                val color = chain.getArg(0) as Int
                original.textColors = ColorStateList.valueOf(color)
                if (original.applied == color) return@aroundMethod chain.proceed()
                val args = chain.args.toTypedArray()
                args[0] = original.applied
                chain.proceed(args)
            }
        } catch (t: Throwable) {
            finderClass = null
            HookEntry.log("LOCAL_FINDER_UNSUPPORTED " + t)
        }
        // ネイティブのスタイル更新は customLabelColor を変えずに表示色だけ白へ戻すことがあるため、
        // 既に判定済みのラベルは同じフレーム内で即座に再適用して白チラつきを防ぎつつ再計測を予約する。
        val style =
            DexSymbols.findClass("com.honeyspace.sdk.source.entity.ItemStyle", false, loader)
        ModernHook.aroundMethod(icon.compatibleMethod("setItemStyle", style)) { chain ->
            val result = chain.proceed()
            if (!enabled || failed) return@aroundMethod result
            val view = chain.thisObject as? TextView
            if (view != null && Looper.myLooper() == Looper.getMainLooper()) {
                val original = saved[view]
                val applied = original?.applied
                if (original != null && !original.finder && !original.pending && applied != null) {
                    runCatching {
                        if (getColor!!.invoke(view) != applied) {
                            setColor!!.invoke(view, applied)
                        } else if (view.currentTextColor != applied) {
                            setTextColor(view, applied)
                        }
                    }
                }
            }
            requestLiveSample(refreshBurst = true)
            result
        }
        ModernHook.aroundMethod(icon.compatibleDeclaredMethod("onDraw", Canvas::class.java)) { chain ->
            if (!enabled || failed || geometryBlocked || Looper.myLooper() != Looper.getMainLooper())
                return@aroundMethod chain.proceed()
            prepareLabel(chain.thisObject as? TextView ?: return@aroundMethod chain.proceed())
            chain.proceed()
        }
        state = "off"
        HookEntry.log("LOCAL_LABEL_READY wallpaper-only screenshot; native per-icon color API")
    }

    private fun prepareLabel(view: TextView) {
        if (saved.containsKey(view) || view.text.isEmpty()) return
        // フォーカス中のホーム画面ラベルのみを対象とする。
        val root = visibleHomeRoot(home.get()) ?: return
        if (
            view.rootView !== root ||
                root.height <= root.width ||
                !homeIcon(view)
        )
            return
        if (!view.getGlobalVisibleRect(collectVisible)) return
        try {
            val original = remember(view)!!
            original.original = getColor!!.invoke(view) as Int?
            // 直近の壁紙スナップショットが新鮮なら、同じ描画フレーム（遅延 0ms）で同期判定して即適用する。
            val cachedColor = tryApplyFromCachedSnapshot(view, root)
            if (cachedColor != null) {
                original.pending = false
                original.applied = cachedColor
                original.candidate = cachedColor
                setColor!!.invoke(view, cachedColor)
                initialReveals++
                requestLiveSample(refreshBurst = true)
            } else {
                original.pending = true
                original.applied = Color.TRANSPARENT
                // キャッシュ未取得時のみ一時的にラベルを隠し、進行中キャプチャを潰さず即時計測を走らせる。
                setColor!!.invoke(view, Color.TRANSPARENT)
                requestLiveSample(refreshBurst = true, forceImmediate = true)
            }
        } catch (t: Throwable) {
            disable(t)
        }
    }

    private fun installTransitionGuard(loader: ClassLoader?) {
        try {
            val shell = DexSymbols.findClass("com.honeyspace.transition.ShellTransitionManager", false, loader)
            val companion = shell.compatibleField("Companion").get(null)
            val running = companion.javaClass.compatibleMethod("getTransitionRunning").invoke(companion)
            val flowType = DexSymbols.findClass("kotlinx.coroutines.flow.StateFlow", false, loader)
            check(flowType.isInstance(running))
            val getValue = flowType.compatibleMethod("getValue")
            gestureInProgress = { getValue.invoke(running) == true }

            val info = DexSymbols.findClass("com.honeyspace.sdk.transition.ShellTransition\$Info", false, loader)
            val runner = DexSymbols.findClass("com.honeyspace.transition.ShellAnimationRunner", false, loader)
            val launch = shell.compatibleDeclaredMethod("getActivityLaunchOptions", info, runner)
            ModernHook.aroundMethod(launch) { chain ->
                if (enabled) launchOptionsAt = SystemClock.uptimeMillis()
                chain.proceed()
            }
            HookEntry.log("LOCAL_LABEL_TRANSITION_GUARD_READY")
        } catch (error: Exception) {
            HookEntry.log("LOCAL_LABEL_TRANSITION_GUARD_UNAVAILABLE ${error.javaClass.simpleName}")
        }
    }

    private fun isTransitionActive(): Boolean {
        // 起動通知やフォーカス変更より早くオプションが準備されることがある。
        if (launchOptionsAt != 0L && SystemClock.uptimeMillis() - launchOptionsAt < 250L) return true
        return try {
            gestureInProgress()
        } catch (_: ReflectiveOperationException) {
            false
        }
    }

    internal fun idleForHotReload() = capturesInFlight == 0

    private fun startCapture(): CaptureSession {
        val buffers = CaptureBuffers()
        val thread = runCatching {
            HandlerThread("OneUIHomeLabels", Process.THREAD_PRIORITY_FOREGROUND).also { it.start() }
        }.getOrNull()
        val handler = try {
            thread?.let { Handler(it.looper) } ?: checkNotNull(background)
        } catch (error: Throwable) {
            thread?.quitSafely()
            throw error
        }
        return CaptureSession(thread, handler, buffers).also { captureSession = it }
    }

    private fun stopCapture() {
        val session = captureSession ?: return
        captureSession = null
        // 共有ハンドラーが既に終了している場合も、撮影中のバッファは直接解放しない。
        if (!session.handler.post { session.buffers.releaseCaptureBuffers() } && !busy)
            session.buffers.releaseCaptureBuffers()
        busy = false
        session.thread?.quitSafely()
    }

    internal fun closeForReload() {
        enabled = false
        detach()
        home.clear()
        geometry = null
        cancel()
        stopCapture()
        background = null
        restore()
        main.removeCallbacksAndMessages(null)
    }

    fun setHome(activity: Activity) {
        if ("com.sec.android.app.launcher.Launcher" != activity.javaClass.compatibleName()) return
        if (home.get() !== activity) {
            detach()
            home = WeakReference(activity)
            geometry = null
        }
        if (!enabled || failed) return
        attach(activity)
        invalidate()
    }

    fun paused(activity: Activity?) {
        if (home.get() === activity) cancel()
    }

    fun destroyed(activity: Activity) {
        if (home.get() !== activity) return
        detach()
        home.clear()
        geometry = null
        cancel()
        stopCapture()
        restore()
    }

    private fun attach(activity: Activity) {
        val decor = activity.window.decorView
        val tree = decor.viewTreeObserver
        if (attachedDecor.get() === decor && attachedTree.get() === tree) return
        detach()
        if (!tree.isAlive) return
        attachedDecor = WeakReference(decor)
        attachedTree = WeakReference(tree)
        tree.addOnGlobalLayoutListener(layout)
        tree.addOnScrollChangedListener(scroll)
        tree.addOnWindowFocusChangeListener(focus)
    }

    private fun detach() {
        // ウィンドウへの接続で監視先が統合された場合は、移動先からも解除する。
        val original = attachedTree.get()
        val current = attachedDecor.get()?.viewTreeObserver
        attachedTree.clear()
        attachedDecor.clear()
        if (original != null && original.isAlive) removeListeners(original)
        if (current != null && current !== original && current.isAlive) removeListeners(current)
    }

    private fun removeListeners(tree: ViewTreeObserver) {
        tree.removeOnGlobalLayoutListener(layout)
        tree.removeOnScrollChangedListener(scroll)
        tree.removeOnWindowFocusChangeListener(focus)
    }

    fun setEnabled(value: Boolean) {
        val next = value && iconClass != null && !failed
        if (next == enabled) return
        enabled = next
        geometry = null
        cancel()
        if (next) {
            home.get()?.let(::attach)
            update("waiting")
            invalidate()
        } else {
            detach()
            stopCapture()
            restore()
            if (!failed) update("off")
        }
    }

    fun diagnostic(): String {
        return state
    }

    /** PageBridge がライブ壁紙へページオフセットを送った直後に呼ばれ、0ms 初動で追従する。 */
    internal fun onWallpaperOffsetChanged() {
        if (!enabled || failed) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            requestLiveSample(refreshBurst = true)
        } else {
            main.post { requestLiveSample(refreshBurst = true) }
        }
    }

    /**
     * イベント発生後に有限バーストで壁紙変化を高速追従する（常駐ポーリングは行わない）。
     * 進行中のキャプチャは破棄せず、初動 0ms＋先頭高密度スケジュールで最短フレーム反映を狙う。
     */
    fun invalidate() {
        if (!enabled || failed) return
        requestLiveSample(refreshBurst = true, forceImmediate = true)
    }

    /**
     * 進行中キャプチャをキャンセルせずに次フレーム追従をスケジュールする。
     */
    private fun requestLiveSample(refreshBurst: Boolean, forceImmediate: Boolean = false) {
        if (!enabled || failed) return
        val now = SystemClock.uptimeMillis()
        if (refreshBurst) {
            main.removeCallbacks(sample)
            main.removeCallbacks(expirePending)
        }
        if (busy) {
            retryWhenIdle = true
        } else {
            val elapsed = now - lastSampleRequestedAt
            val initialDelay =
                if (forceImmediate || elapsed >= LIVE_MIN_INTERVAL_MS) 0L
                else (LIVE_MIN_INTERVAL_MS - elapsed)
            if (initialDelay == 0L) {
                main.post(sample)
            } else {
                main.postDelayed(sample, initialDelay)
            }
        }
        if (refreshBurst) {
            for (delay in BURST_DELAYS_MS) {
                main.postDelayed(sample, delay)
            }
            main.postDelayed(expirePending, EXPIRE_PENDING_MS)
        }
    }

    private fun onTransitionRetry() {
        if (!enabled || failed) return
        if (isTransitionActive()) {
            if (++transitionRetryCount < MAX_TRANSITION_RETRIES) {
                main.postDelayed(transitionRetry, TRANSITION_POLL_MS)
            }
            return
        }
        transitionRetryCount = 0
        requestLiveSample(refreshBurst = true, forceImmediate = true)
    }

    private fun cancel() {
        generation++
        retryWhenIdle = false
        transitionRetryCount = 0
        main.removeCallbacks(sample)
        main.removeCallbacks(transitionRetry)
        main.removeCallbacks(checkLayout)
        main.removeCallbacks(expirePending)
    }

    private fun remember(view: TextView): HomeLabelBridge.Saved? {
        var original = saved.get(view)
        if (original != null) return original
        original = HomeLabelBridge.Saved()
        original.attach =
            object : OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (!homeIcon(v) && !finder(v)) restore(v as TextView)
                }

                override fun onViewDetachedFromWindow(v: View) {}
            }
        saved.put(view, original)
        view.addOnAttachStateChangeListener(original.attach)
        return original
    }

    private fun expirePending() {
        if (!usable(home.get())) return
        var count: Int = 0
        try {
            for (view in saved.snapshotKeys()) {
                if (view == null) continue
                val original = saved.get(view)
                if (original == null || !original.pending) continue
                if (getColor!!.invoke(view) == original.applied)
                    setColor!!.invoke(view, original.original)
                original.applied = null
                original.pending = false
                // 画像を取得できないときに非表示と再試行を繰り返さないよう、登録は残す。
                count++
            }
            initialFallbacks += count
            if (count > 0) HookEntry.log("LOCAL_LABEL_INITIAL_FALLBACK count=" + count)
        } catch (t: Throwable) {
            disable(t)
        }
    }

    private fun reveal(view: TextView, original: HomeLabelBridge.Saved, color: Int) {
        original.pending = false
        initialReveals++
        if (original.animator != null) original!!.animator!!.cancel()
        val fade = ValueAnimator.ofInt(0, 255)
        original.animator = fade
        fade.setDuration(120)
        setTextColor(view, color and 0x00ffffff)
        val target = WeakReference(view)
        fade.addUpdateListener(
            AnimatorUpdateListener { animation: ValueAnimator? ->
                val current = target.get()
                if (current != null && enabled && saved.get(current) === original)
                    setTextColor(
                        current,
                        (animation!!.getAnimatedValue() as Int shl 24) or (color and 0x00ffffff),
                    )
            }
        )
        fade.addListener(object : AnimatorListenerAdapter() {
            private fun finish() {
                // アニメーションのコールバック経由で弱参照のキーを保持しない。
                val current = target.get()
                if (original.animator === fade) {
                    if (current != null && enabled && saved[current] === original)
                        setTextColor(current, color)
                    original.animator = null
                }
                fade.removeAllUpdateListeners()
                fade.removeAllListeners()
            }

            override fun onAnimationEnd(animation: Animator) = finish()
            override fun onAnimationCancel(animation: Animator) = finish()
        })
        fade.start()
    }

    private fun visibleHomeRoot(activity: Activity?): View? {
        if (
            !enabled ||
                failed ||
                activity == null ||
                activity.isDestroyed() ||
                !activity.hasWindowFocus() ||
                activity.isInMultiWindowMode() ||
                activity.isInPictureInPictureMode()
        )
            return null
        return activity.window.decorView.takeIf { root ->
            root.isAttachedToWindow && root.isShown && root.display?.displayId == 0
        }
    }

    private fun usable(activity: Activity?): Boolean {
        if (visibleHomeRoot(activity) == null) return false
        return activity?.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    }

    private fun sample(layoutOnly: Boolean = false) {
        if (!enabled || failed) return
        val activity = home.get()
        if (isTransitionActive()) {
            if (Trace.isEnabled()) Trace.setCounter("OneUI Home wallpaper sample deferred", 1)
            if (!main.hasCallbacks(transitionRetry)) {
                transitionRetryCount = 0
                main.postDelayed(transitionRetry, TRANSITION_POLL_MS)
            }
            return
        }
        transitionRetryCount = 0
        if (!usable(activity)) return
        if (busy && !layoutOnly) {
            retryWhenIdle = true
            return
        }
        try {
            val decor = activity!!.window.decorView
            val previous = geometry.takeIf { layoutOnly && it?.matches(decor) == true }
            val screen = previous?.screen ?: activity.windowManager.maximumWindowMetrics.bounds
            if (
                screen.left != 0 ||
                    screen.top != 0 ||
                    screen.width() <= 0 ||
                    screen.height() <= screen.width()
            ) {
                restore()
                update("geometry-skipped")
                return
            }
            val targets = ArrayList<Target?>()
            collectScreenF.set(screen)
            collect(decor, screen, targets)
            val labels = targets.filterNotNull()
            val rotation = decor.display?.rotation ?: return
            if (layoutOnly) {
                if (previous?.sameLabels(labels) == true &&
                    labels.none { it.finder || hasNativeColorChange(it) }
                ) return
                geometry = LabelGeometry(screen, decor.width, decor.height, rotation, labels)
                requestLiveSample(refreshBurst = true, forceImmediate = true)
                return
            }
            geometry = LabelGeometry(screen, decor.width, decor.height, rotation, labels.map { target ->
                Target(target.view.get(), target.regions, null).also { it.finder = target.finder }
            })
            for (target in labels) {
                if (target.finder) finderBackground(target.view.get(), target)
            }
            // ページを戻したときの白いちらつきを防ぐため、画面外では直前の色を維持する。
            // 標準色に戻すのは親が変わったときと機能を無効にしたときに限る。
            for (view in saved.snapshotKeys()) {
                if (view != null && view.parent != null && !homeIcon(view) && !finder(view)) restore(view)
            }
            if (targets.isEmpty()) {
                update("waiting")
                return
            }
            val epoch: Long = generation
            lastSampleRequestedAt = SystemClock.uptimeMillis()
            val session = captureSession ?: startCapture()
            check(session.handler.post { session.capture(targets, screen, rotation, epoch) })
            capturesInFlight++
            busy = true
        } catch (t: Throwable) {
            disable(t)
        }
    }

    private fun hasNativeColorChange(target: Target): Boolean {
        val view = target.view.get() ?: return true
        val applied = saved[view]?.applied ?: return false
        return view.currentTextColor != applied
    }

    @Throws(Exception::class)
    private fun collect(view: View, screen: Rect?, targets: MutableList<HomeLabelBridge.Target?>) {
        if (!view.isShown() || view.getAlpha() < 0.99f) return
        val finder = finder(view)
        if ((iconClass!!.isInstance(view) && homeIcon(view)) || finder) {
            val text: TextView? = view as TextView?
            val textLayout = text!!.getLayout()
            if (
                text!!.getText().length == 0 || textLayout == null || textLayout.getLineCount() == 0
            )
                return
            // 純正ラベル上のアイコンも TextView の総余白に含まれる。
            collectMatrix.reset()
            view.transformMatrixToGlobal(collectMatrix)
            val regions = ArrayList<RectF?>()
            if (!view.getGlobalVisibleRect(collectVisible)) return
            collectVisibleF.set(collectVisible)
            for (i in 0 until (if (finder) 1 else textLayout.getLineCount())) {
                val line: RectF?
                if (finder) {
                    // 描画位置は複合余白とベースラインで決まり、固定高は行の高さより小さい。
                    if (view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) return
                    val ink = Rect()
                    val title = text!!.getText().toString()
                    text!!.getPaint().getTextBounds(title, 0, title.length, ink)
                    line = RectF(ink)
                    line.offset(
                        text!!.getCompoundPaddingLeft().toFloat(),
                        text!!.getBaseline().toFloat(),
                    )
                } else {
                    line =
                        RectF(
                            textLayout.getLineLeft(i),
                            textLayout.getLineTop(i).toFloat(),
                            textLayout.getLineRight(i),
                            textLayout.getLineBottom(i).toFloat(),
                        )
                    line.offset(
                        (text!!.getTotalPaddingLeft() - text!!.getScrollX()).toFloat(),
                        (text!!.getTotalPaddingTop() - text!!.getScrollY()).toFloat(),
                    )
                }
                collectMatrix.mapRect(line)
                collectClipped.set(line)
                if (
                    !collectClipped.intersect(collectVisibleF) ||
                        !collectClipped.intersect(collectScreenF) ||
                        collectClipped.width() < line.width() * 0.95f ||
                        collectClipped.height() < line.height() * 0.95f
                )
                    return
                val margin = text!!.getResources().getDisplayMetrics().density
                line.inset(-2 * margin, -margin)
                if (line.intersect(collectScreenF) && line.width() > 1 && line.height() > 1)
                    regions.add(line)
            }
            if (!regions.isEmpty()) {
                val prior = saved.get(text)
                val target =
                    HomeLabelBridge.Target(
                        text,
                        regions,
                        // 初回の壁紙を待機中か、撮影の時間切れで純正色に戻っている場合がある。
                        prior?.applied,
                    )
                target.finder = finder
                targets.add(target)
            }
        } else if (view is ViewGroup) {
            for (i in 0 until view.getChildCount()) collect(view.getChildAt(i), screen, targets)
        }
    }

    private fun finder(view: View): Boolean {
        if (
            finderClass == null ||
                !(finderClass!!.isInstance(view) ||
                    (view is TextView &&
                        finderClass!!.compatibleName() == view.javaClass.compatibleName())) ||
                view.getId() == View.NO_ID
        )
            return false
        try {
            if ("finderTextView" != view.getResources().getResourceEntryName(view.getId()))
                return false
            var p = view.getParent()
            while (p is View) {
                var type: Class<*>? = p.javaClass
                while (type != null) {
                    if (
                        "com.honeyspace.ui.common.pageindicator.PageIndicatorView" ==
                            type.compatibleName()
                    )
                        return true
                    type = type.getSuperclass()
                }
                p = p.getParent()
            }
        } catch (ignored: NotFoundException) {}
        return false
    }

    /* 壁紙の上に検索バーの背景だけを描き、文字と子アイコンは除外する。 */
    private fun finderBackground(view: TextView?, target: HomeLabelBridge.Target) {
        val union = RectF(target.regions.get(0))
        for (rect in target.regions) union.union(rect!!)
        val bounds = Rect()
        union.roundOut(bounds)
        val overlay = Bitmap.createBitmap(bounds.width(), bounds.height(), Config.ARGB_8888)
        try {
            val chain = ArrayList<View?>()
            var v: View? = view
            while (v != null) {
                chain.add(v)
                if ("indicator_search_icon_layout" == resourceName(v)) break
                v = run {
                    val parent = v.getParent() as? View
                    if (parent != null) parent else null
                }
            }
            Collections.reverse(chain)
            val canvas = Canvas(overlay)
            for (v in chain) {
                val background = v!!.getBackground()
                if (background == null) continue
                val checkpoint = canvas.save()
                canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
                val matrix = Matrix()
                v!!.transformMatrixToGlobal(matrix)
                canvas.concat(matrix)
                background.draw(canvas)
                canvas.restoreToCount(checkpoint)
            }
            target.overlay = IntArray(bounds.width() * bounds.height())
            overlay.getPixels(
                target.overlay!!,
                0,
                bounds.width(),
                0,
                0,
                bounds.width(),
                bounds.height(),
            )
            target.overlayBounds = bounds
        } finally {
            overlay.recycle()
        }
    }

    private fun resourceName(view: View): String? {
        val rawId = view.getId()
        // 未設定ID（View.NO_ID=0xffffffff）や動的IDのJNIログ出力・NotFoundException多発を防ぐ。
        if (rawId == View.NO_ID || (rawId ushr 24) == 0 || (rawId ushr 24) == 0xff) return null
        try {
            return view.getResources().getResourceEntryName(rawId)
        } catch (ignored: NotFoundException) {
            return ""
        }
    }

    private fun setTextColor(view: TextView, color: Int) {
        ownTextColor = true
        try {
            view.setTextColor(color)
        } finally {
            ownTextColor = false
        }
    }

    private fun homeIcon(view: View): Boolean {
        var workspace: Boolean = false
        var parent = view.getParent()
        while (parent is View) {
            val name = parent.javaClass.compatibleName()
            if (
                name.contains(".applist.") ||
                    name.contains(".verticalapplist.") ||
                    name.contains(".folder.")
            )
                return false
            if (
                name.startsWith("com.honeyspace.ui.honeypots.workspace.presentation.") ||
                    name.startsWith("com.honeyspace.ui.honeypots.freegrid.presentation.") ||
                    name.startsWith("com.honeyspace.ui.honeypots.hotseat.presentation.")
            )
                workspace = true
            parent = parent.getParent()
        }
        return workspace
    }

    /**
     * 初回 onDraw 時に直近の壁紙スナップショットから同期的にコントラストを判定する（遅延 0ms）。
     * キャッシュが無い・古い・幾何条件が合わない場合は null を返す。
     */
    private fun tryApplyFromCachedSnapshot(view: TextView, root: View): Int? {
        val snap = captureSession?.lastSnapshot ?: return null
        if (SystemClock.uptimeMillis() - snap.capturedAtMs > SNAPSHOT_MAX_AGE_MS) return null
        val rotation = root.display?.rotation ?: return null
        if (rotation != snap.rotation) return null
        val textLayout = view.layout ?: return null
        val lineCount = textLayout.lineCount
        if (lineCount == 0) return null
        collectMatrix.reset()
        view.transformMatrixToGlobal(collectMatrix)
        collectScreenF.set(0f, 0f, snap.screenWidth.toFloat(), snap.screenHeight.toFloat())
        collectVisibleF.set(collectVisible)
        val margin = view.resources.displayMetrics.density
        var count = 0
        for (i in 0 until lineCount) {
            val line =
                RectF(
                    textLayout.getLineLeft(i),
                    textLayout.getLineTop(i).toFloat(),
                    textLayout.getLineRight(i),
                    textLayout.getLineBottom(i).toFloat(),
                )
            line.offset(
                (view.totalPaddingLeft - view.scrollX).toFloat(),
                (view.totalPaddingTop - view.scrollY).toFloat(),
            )
            collectMatrix.mapRect(line)
            collectClipped.set(line)
            if (
                !collectClipped.intersect(collectVisibleF) ||
                    !collectClipped.intersect(collectScreenF) ||
                    collectClipped.width() < line.width() * 0.95f ||
                    collectClipped.height() < line.height() * 0.95f
            )
                return null
            line.inset(-2 * margin, -margin)
            if (!line.intersect(collectScreenF) || line.width() <= 1f || line.height() <= 1f) continue
            val left = max(0, (line.left * snap.width / snap.screenWidth).toInt())
            val right = min(snap.width, ceil(line.right * snap.width / snap.screenWidth).toInt())
            val top = max(0, (line.top * snap.ratio).toInt())
            val bottom = min(snap.height, ceil(line.bottom * snap.ratio).toInt())
            val regionWidth = right - left
            val regionHeight = bottom - top
            if (regionWidth <= 0 || regionHeight <= 0) continue
            val stepX = max(1, regionWidth / 24)
            val stepY = max(1, regionHeight / 8)
            val columns = (regionWidth + stepX - 1) / stepX
            val rows = (regionHeight + stepY - 1) / stepY
            val required = count + columns * rows
            if (syncSampledPixels.size < required) {
                syncSampledPixels = syncSampledPixels.copyOf(max(required, syncSampledPixels.size * 2))
                syncSampledLuminance = DoubleArray(syncSampledPixels.size)
            }
            for (y in top until bottom step stepY) {
                val rowOffset = y * snap.width
                for (x in left until right step stepX) {
                    syncSampledPixels[count++] = snap.pixels[rowOffset + x]
                }
            }
        }
        if (count < 8) return null
        val samples = syncSampledPixels.copyOf(count)
        return LocalContrast.evaluate(samples, null, syncSampledLuminance)?.color
    }

    /** キャプチャ専用ワーカー上で再利用 Bitmap／配列を安全に解放する。 */
    private fun CaptureBuffers.releaseCaptureBuffers() {
        scaledBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        scaledBitmap = null
        scaledCanvas = null
        scaledPixels = IntArray(0)
        regionPixels = IntArray(0)
    }

    private fun CaptureSession.capture(
        targets: MutableList<HomeLabelBridge.Target?>,
        screen: Rect,
        rotation: Int,
        epoch: Long,
    ) {
        var raw: Bitmap? = null
        var failure: Throwable? = null
        var unavailable: String? = null
        val captureStartedAt = SystemClock.uptimeMillis()
        var captureElapsedMs = 0L
        try {
            // フォーカス喪失や無効化が起きた場合のみ中止する。スクロール等で進行中撮影は捨てない。
            if (epoch == generation && !isTransitionActive()) {
                Trace.beginSection("OneUI Home label wallpaper capture")
                try {
                    raw = screenshot!!.invoke(windowService) as Bitmap?
                } finally {
                    Trace.endSection()
                }
            }
            if (raw == null || epoch != generation) unavailable = "waiting"
            else if (raw.getWidth() != screen.width() || raw.getHeight() != screen.height())
                unavailable =
                    "geometry-skipped" // サイズ不一致のサーフェス座標は推測しない。
            else {
                // 再利用可能な軽量バッファ（高さ上限 384px）へ 1 回縮小描画し、全ラベルを配列アクセスのみで高速判定する。
                val ratio = min(1f, CAPTURE_MAX_HEIGHT / raw.getHeight())
                val scaledWidth = max(1, Math.round(raw.getWidth() * ratio))
                val scaledHeight = max(1, Math.round(raw.getHeight() * ratio))
                var buffer = buffers.scaledBitmap
                if (buffer == null || buffer.isRecycled || buffer.width != scaledWidth || buffer.height != scaledHeight) {
                    buffer?.let { if (!it.isRecycled) it.recycle() }
                    buffer = Bitmap.createBitmap(scaledWidth, scaledHeight, Config.ARGB_8888)
                    buffers.scaledBitmap = buffer
                    buffers.scaledCanvas = Canvas(buffer)
                }
                buffers.scaledCanvas!!.drawBitmap(
                    raw,
                    null,
                    Rect(0, 0, scaledWidth, scaledHeight),
                    buffers.scaledPaint,
                )
                val totalPixels = scaledWidth * scaledHeight
                if (buffers.scaledPixels.size < totalPixels) {
                    buffers.scaledPixels = IntArray(totalPixels)
                }
                buffer.getPixels(buffers.scaledPixels, 0, scaledWidth, 0, 0, scaledWidth, scaledHeight)
                val capturedAt = SystemClock.uptimeMillis()
                val prevSnap = lastSnapshot
                val snapshotPixels =
                    if (
                        prevSnap != null &&
                            prevSnap.width == scaledWidth &&
                            prevSnap.height == scaledHeight &&
                            prevSnap.pixels.size == totalPixels &&
                            sameFramePixels(prevSnap.pixels, buffers.scaledPixels, totalPixels)
                    ) {
                        prevSnap.pixels
                    } else {
                        buffers.scaledPixels.copyOf(totalPixels)
                    }
                lastSnapshot =
                    WallpaperSnapshot(
                        width = scaledWidth,
                        height = scaledHeight,
                        screenWidth = screen.width(),
                        screenHeight = screen.height(),
                        rotation = rotation,
                        ratio = ratio,
                        pixels = snapshotPixels,
                        capturedAtMs = capturedAt,
                    )
                for (entry in targets) {
                    val target = requireNotNull(entry)
                    val pixels =
                        buffers.readSamplesFromPixels(
                            buffers.scaledPixels,
                            scaledWidth,
                            scaledHeight,
                            target,
                            screen.width(),
                            ratio,
                        )
                    target.pixels = pixels
                    val decision = LocalContrast.evaluate(pixels, target.previous, buffers.sampledLuminance)
                    target.color = decision?.color
                    target.confident = decision?.confident == true
                }
            }
        } catch (t: Throwable) {
            failure = t
        } finally {
            if (raw != null) raw.recycle()
            captureElapsedMs = SystemClock.uptimeMillis() - captureStartedAt
        }
        val error: Throwable? = failure
        val skip: String? = unavailable
        val workerMs = captureElapsedMs
        main.post(
            Runnable {
                capturesInFlight--
                if (captureSession !== this@capture) return@Runnable
                busy = false
                if (retryWhenIdle) {
                    retryWhenIdle = false
                    main.post(sample)
                }
                if (epoch != generation || !usable(home.get())) return@Runnable
                if (error != null) {
                    disable(error)
                    return@Runnable
                }
                if (skip != null) {
                    geometry = null
                    // ページ遷移中の一時的な壁紙非表示は互換性エラー扱いしない。
                    if ("waiting" != skip) {
                        geometryBlocked = true
                        restore()
                    }
                    update(skip)
                    return@Runnable
                }
                try {
                    geometryBlocked = false
                    var black: Int = 0
                    var white: Int = 0
                    var updatedLabels = 0
                    var finderState: String? =
                        if (finderClass == null) "unavailable" else "not-visible"
                    for (target in targets) {
                        val view = target!!.view.get()
                        if (
                            view == null ||
                                !view.isAttachedToWindow() ||
                                !(homeIcon(view) || finder(view))
                        )
                            continue
                        if (target!!.color == null) {
                            restore(view)
                            remember(
                                view
                            ) // ピクセル取得不能時はネイティブ文字色へ戻し、透明化ループを避ける。
                            continue
                        }
                        val original = remember(view)!!
                        val settled = LocalContrast.settled(original.pixels, target.pixels)
                        original.pixels = target.pixels
                        // 初回表示・明確な明暗差（confident）・または 2 連続静止一致のいずれかで即座に適用する。
                        val initialApply = original.applied == null || original.pending
                        val shouldApply =
                            initialApply ||
                                target.confident ||
                                (settled && original.candidate == target.color)
                        if (shouldApply) {
                            original.finder = target.finder
                            if (original.animator != null) {
                                original.animator!!.cancel()
                                original.animator = null
                            }
                            if (target.finder) {
                                if (
                                    original.applied == null ||
                                        view.getCurrentTextColor() != original.applied
                                )
                                    original.textColors = view.getTextColors()
                                setTextColor(view, target.color!!)
                                tintSearchIcon(view, original, target.color!!)
                            } else {
                                val current: Int? = getColor!!.invoke(view) as Int?
                                if (original.applied == null || current != original.applied)
                                    original.original = current
                                if (current != target.color)
                                    setColor!!.invoke(view, target.color)
                                else if (view.getCurrentTextColor() != target.color)
                                    setTextColor(view, target.color!!)
                            }
                            if (original.applied != target.color || original.pending) {
                                updatedLabels++
                            }
                            original.applied = target.color
                            if (original.pending) {
                                // 120ms フェードインの遅延を無くし、色確定フレームで即座に表示する。
                                original.pending = false
                                initialReveals++
                            }
                        }
                        original.candidate = target.color
                        if (target.finder) finderState = "waiting"
                        if (original.applied != null && !original.pending) {
                            if (target.finder)
                                finderState =
                                    ((if (original.applied == LocalContrast.BLACK) "black"
                                    else "white") +
                                        (if (original.appliedSearchTint != null) "+icon" else ""))
                            else if (original.applied == LocalContrast.BLACK) black++ else white++
                        }
                    }
                    if (updatedLabels > 0) {
                        val totalMs = SystemClock.uptimeMillis() - captureStartedAt
                        HookEntry.log(
                            "LOCAL_LABEL_APPLIED updated=$updatedLabels workerMs=$workerMs totalMs=$totalMs"
                        )
                    }
                    update(
                        ((if (black + white > 0) "active" else "waiting") +
                            " black=" +
                            black +
                            " white=" +
                            white +
                            " finder=" +
                            finderState +
                            " initial=" +
                            initialReveals +
                            " fallback=" +
                            initialFallbacks)
                    )
                } catch (t: Throwable) {
                    disable(t)
                }
            }
        )
    }

    /** キャッシュ差し替え時の不要なコピーを避けるため、間引き比較で同一フレームかを高速判定する。 */
    private fun sameFramePixels(a: IntArray, b: IntArray, length: Int): Boolean {
        var i = 0
        while (i < length) {
            if (a[i] != b[i]) return false
            i += 31
        }
        return true
    }

    /**
     * 既に読み出し済みの縮小壁紙ピクセル配列からラベル領域を直接サンプリングする（JNI 呼び出しゼロ）。
     */
    private fun CaptureBuffers.readSamplesFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        target: Target,
        screenWidth: Int,
        ratio: Float,
    ): IntArray {
        val overlay = target.overlay
        val overlayBounds = target.overlayBounds
        var count = 0
        for (entry in target.regions) {
            val region = requireNotNull(entry)
            val left = max(0, (region.left * width / screenWidth).toInt())
            val right = min(width, ceil(region.right * width / screenWidth).toInt())
            val top = max(0, (region.top * ratio).toInt())
            val bottom = min(height, ceil(region.bottom * ratio).toInt())
            val regionWidth = right - left
            val regionHeight = bottom - top
            if (regionWidth <= 0 || regionHeight <= 0) continue

            val stepX = max(1, regionWidth / 24)
            val stepY = max(1, regionHeight / 8)
            val columns = (regionWidth + stepX - 1) / stepX
            val rows = (regionHeight + stepY - 1) / stepY
            val required = count + columns * rows
            if (sampledPixels.size < required) {
                sampledPixels = sampledPixels.copyOf(max(required, sampledPixels.size * 2))
                sampledLuminance = DoubleArray(sampledPixels.size)
            }
            for (y in top until bottom step stepY) {
                val rowOffset = y * width
                for (x in left until right step stepX) {
                    var color = pixels[rowOffset + x]
                    if (overlay != null && overlayBounds != null) {
                        val ox = (Math.round((x + 0.5f) * screenWidth / width) -
                            overlayBounds.left).coerceIn(0, overlayBounds.width() - 1)
                        val oy = (Math.round((y + 0.5f) / ratio) -
                            overlayBounds.top).coerceIn(0, overlayBounds.height() - 1)
                        color = ColorUtils.compositeColors(overlay[oy * overlayBounds.width() + ox], color)
                    }
                    sampledPixels[count++] = color
                }
            }
        }
        return sampledPixels.copyOf(count)
    }

    private fun tintSearchIcon(text: TextView, original: HomeLabelBridge.Saved, color: Int) {
        val parent = text.getParent() as? ViewGroup
        if (parent == null) return
        for (i in 0 until parent.getChildCount()) {
            val child = parent.getChildAt(i)
            if (child !is ImageView || "searchIcon" != resourceName(child)) continue
            val previous: ImageView? =
                if (original.search == null) null else original!!.search!!.get()
            if (previous !== child) {
                restoreSearchIcon(original)
                original.search = WeakReference<ImageView?>(child)
                original.searchTint = child.getImageTintList()
                original.appliedSearchTint = null
            } else if (child.getImageTintList() != original.appliedSearchTint) {
                original.searchTint = child.getImageTintList()
            }
            val next = ColorStateList.valueOf(color)
            if (child.getImageTintList() != next) child.setImageTintList(next)
            original.appliedSearchTint = next
            return
        }
    }

    private fun restoreSearchIcon(original: HomeLabelBridge.Saved) {
        val image: ImageView? = if (original.search == null) null else original!!.search!!.get()
        if (
            image != null &&
                original.appliedSearchTint != null &&
                image.getImageTintList() == original.appliedSearchTint
        )
            image.setImageTintList(original.searchTint)
        original.search = null
        original.appliedSearchTint = null
    }

    private fun restore(view: TextView) {
        val original = saved.remove(view)
        if (original == null) return
        if (original.animator != null) original!!.animator!!.cancel()
        restoreSearchIcon(original)
        if (original.attach != null) view.removeOnAttachStateChangeListener(original.attach)
        if (original.applied == null) return
        try {
            if (original.finder) {
                if (view.getCurrentTextColor() == original.applied && original.textColors != null)
                    view.setTextColor(original.textColors)
            } else if (getColor!!.invoke(view) == original.applied)
                setColor!!.invoke(view, original.original)
        } catch (t: Throwable) {
            HookEntry.log("LOCAL_LABEL_RESTORE_ERROR " + t.javaClass.getSimpleName())
        }
    }

    private fun restore() {
        for (view in saved.snapshotKeys()) if (view != null) restore(view)
    }

    private fun disable(t: Throwable) {
        failed = true
        enabled = false
        detach()
        cancel()
        stopCapture()
        restore()
        update("error:" + t.javaClass.getSimpleName())
        HookEntry.log("LOCAL_LABEL_DISABLED " + t)
    }

    private fun update(next: String) {
        if (next == state) return
        state = next
        if (next != lastLog) {
            HookEntry.log("LOCAL_LABEL " + next)
            lastLog = next
        }
        if (changed != null) changed!!.run()
    }

    private class Saved {
        @JvmField var original: Int? = null
        @JvmField var applied: Int? = null
        @JvmField var candidate: Int? = null
        @JvmField var textColors: ColorStateList? = null
        @JvmField var search: WeakReference<ImageView?>? = null
        @JvmField var searchTint: ColorStateList? = null
        @JvmField var appliedSearchTint: ColorStateList? = null
        @JvmField var animator: ValueAnimator? = null
        @JvmField var attach: OnAttachStateChangeListener? = null
        @JvmField var pixels: IntArray? = null
        @JvmField var finder: Boolean = false
        @JvmField var pending: Boolean = false
    }

    private class Target(view: TextView?, regions: MutableList<RectF?>, previous: Int?) {
        @JvmField val view: WeakReference<TextView?>
        @JvmField val regions: MutableList<RectF?>
        @JvmField val previous: Int?
        @JvmField var color: Int? = null
        @JvmField var confident: Boolean = false
        @JvmField var pixels: IntArray? = null
        @JvmField var overlay: IntArray? = null
        @JvmField var overlayBounds: Rect? = null
        @JvmField var finder: Boolean = false

        init {
            this.view = WeakReference<TextView?>(view)
            this.regions = regions
            this.previous = previous
        }
    }

    companion object {
        // 384px 高（約 177×384 = 6.8万 px）でラベル帯 1 行あたり約 6×28 px を確保しつつ縮小コピー負荷を 1/7 以下にする。
        private const val CAPTURE_MAX_HEIGHT = 384f
        private const val LIVE_MIN_INTERVAL_MS = 16L
        private const val TRANSITION_POLL_MS = 16L
        private const val MAX_TRANSITION_RETRIES = 40
        private const val SNAPSHOT_MAX_AGE_MS = 2000L
        private const val EXPIRE_PENDING_MS = 1500L
        private val BURST_DELAYS_MS = longArrayOf(16L, 40L, 72L, 112L, 168L, 240L, 340L, 480L, 680L, 960L, 1350L)
    }
}
