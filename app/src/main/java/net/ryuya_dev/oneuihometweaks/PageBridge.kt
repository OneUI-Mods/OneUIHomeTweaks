package net.ryuya_dev.oneuihometweaks

import android.app.Activity
import android.app.WallpaperManager
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings.System
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.ArrayList
import java.util.function.Consumer
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max

/** 同じワークスペースのレイアウト待ちを一度に一件、連続で三回までに制限する。 */
internal class PageLayoutRetry {
    companion object {
        const val NO_POSITIONS = "no distinct page positions"
        const val HIDDEN = "workspace is hidden or on another display"
        private const val MAX_RETRIES = 3
    }

    private var attempts = 0
    val hasAttempts: Boolean get() = attempts > 0
    var pending = false
        private set

    fun schedule(reason: String): Boolean {
        if (pending || attempts >= MAX_RETRIES) return false
        if (reason != NO_POSITIONS && reason != HIDDEN) return false
        attempts++
        pending = true
        return true
    }

    fun clear(resetAttempts: Boolean) {
        pending = false
        if (resetAttempts) attempts = 0
    }
}

/* ホーム標準のオフセットを送り、壁紙への疑似スワイプは行わない。 */
class PageBridge {
    companion object {
        internal const val WORKSPACE = "com.honeyspace.ui.honeypots.workspace.presentation.WorkspaceFastRecyclerView"
        private const val FREE_GRID = "com.honeyspace.ui.honeypots.freegrid.presentation.FreeGridFastRecyclerView"
        private const val HOME_UP = "com.samsung.android.app.homestar"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var enabled: Boolean = false
    private var last: WeakReference<ViewGroup?> = WeakReference<ViewGroup?>(null)
    private val layoutRetry = PageLayoutRetry()
    private val retryOnLayout = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        val workspace = last.get()
        if (layoutRetry.pending && workspace != null && workspace === view) {
            removeLayoutRetry(resetAttempts = false)
            if (workspace.isAttachedToWindow) request(workspace)
        }
    }
    private val cancelOnDetach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            if (last.get() === view) removeLayoutRetry(resetAttempts = false)
        }
    }
    private var pendingView: WeakReference<ViewGroup?>? = null
    private var frameScheduled = false
    private val sendWallpaperOffset = Choreographer.FrameCallback {
        frameScheduled = false
        val view = pendingView?.get()
        pendingView = null
        if (view != null && enabled && !failed) send(view)
    }
    private var pagePositions = IntArray(0)
    private var failed: Boolean = false
    @Volatile private var workspaceClass: Class<*>? = null
    private var scrollForPage: Method? = null
    private var cellType: Method? = null
    private var spaceInfo: Method? = null
    private var spaceType: Class<*>? = null
    private var spaceGeneration = -1L
    private var isDexSpace: Method? = null
    private var currentState: Method? = null
    private var visibleCount: Method? = null
    private var cells: Class<*>? = null
    private var indexedCellType: Method? = null
    @Volatile private var freeGrid: PageBridge? = null
    private var isFreeGrid: Boolean = false
    @Volatile private var discovering: Boolean = false
    @Volatile private var discoveryFailed: Boolean = false
    @Volatile private var homeActivity: WeakReference<Activity?> = WeakReference<Activity?>(null)
    private var focusObserver = WeakReference<ViewTreeObserver>(null)
    private var focusDecor = WeakReference<View>(null)
    private val homeFocus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused) refreshWorkspaces()
    }
    private var lastReport: String = ""
    @Volatile private var onOffsetSent: (() -> Unit)? = null

    /** 壁紙オフセットを送信した直後に呼び出すリスナーを登録する。 */
    internal fun setOnOffsetSent(listener: (() -> Unit)?) {
        onOffsetSent = listener
        freeGrid?.setOnOffsetSent(listener)
    }
    private var lastSkipped: String? = null
    private val ownWallpaperWrite = ThreadLocal.withInitial { false }
    private var correctedNativeWrites = 0L
    private var nativeWriterFailed = false
    private var freeGridObserver: Consumer<ViewGroup?>? = null
    private var freeGridClassObserver: ((Class<*>) -> Unit)? = null
    private var freeGridClass: Class<*>? = null

    fun setFreeGridObserver(observer: Consumer<ViewGroup?>?) {
        freeGridObserver = observer
    }

    internal fun setFreeGridClassObserver(observer: (Class<*>) -> Unit) {
        freeGridClassObserver = observer
        // 監視登録前に Home Up が検出されている場合もある。
        freeGrid?.let { bridge ->
            bridge.freeGridClassObserver = observer
            bridge.freeGridClass?.let(observer)
        }
    }

    internal fun installForApk(apk: String?, loader: ClassLoader?) {
        if (!DexEvidence.workspaceVerified) {
            val workspace = DexSymbols.findClass(WORKSPACE, false, loader)
            DexEvidence.verifyScrollContract(apk, workspace.name)
            DexEvidence.workspaceVerified = true
        }
        install(loader)
    }

    @Throws(Exception::class)
    fun install(loader: ClassLoader?) {
        check(DexEvidence.workspaceVerified) { "Workspace scroll DEX evidence absent" }
        val workspace =
            DexSymbols.findClass(
                WORKSPACE,
                false,
                loader,
            )
        cells =
            DexSymbols.findClass(
                "com.honeyspace.ui.honeypots.workspace.presentation.WorkspaceCellLayoutContainer",
                false,
                loader,
            )
        scrollForPage = workspace.compatibleMethod("getScrollForPage", Int::class.javaPrimitiveType)
        cellType = cells!!.compatibleMethod("getCellType")
        spaceInfo = workspace.compatibleMethod("getHoneySpaceInfo")
        visibleCount = workspace.compatibleMethod("getVisibleCount")
        currentState = workspace.compatibleDeclaredMethod("getCurrentState")
        currentState!!.setAccessible(true)
        val base = DexSymbols.findClass("com.honeyspace.ui.common.FastRecyclerView", false, loader)
        // スクロールの仮想呼び出しを含むことが確認できた呼び出し元の最適化を解除する。
        val scrollCaller = base.compatibleDeclaredMethod("swipeScrollToWithOverScroll", Int::class.javaPrimitiveType)
        check(scrollCaller.returnType == Void.TYPE && !Modifier.isStatic(scrollCaller.modifiers)) {
            "Workspace scroll caller signature changed"
        }
        check(ModernHook.deoptimize(scrollCaller)) { "Failed to deoptimize workspace scroll caller" }
        val events: ModernHook.Callback =
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    if (!param.hasThrowable()) request(param.thisObject as ViewGroup)
                }
            }
        val installed = ArrayList<ModernHook.Handle?>()
        try {
            installed.add(
                ModernHook.hookMethod(
                    WallpaperManager::class
                        .java
                        .getDeclaredMethod(
                            "setWallpaperOffsets",
                            IBinder::class.java,
                            Float::class.javaPrimitiveType,
                            Float::class.javaPrimitiveType,
                        ),
                    object : ModernHook.Callback() {
                        override fun beforeHookedMethod(param: ModernHook.Param) {
                            if (
                                !enabled ||
                                    failed ||
                                    ownWallpaperWrite.get() == true ||
                                    nativeWriterFailed ||
                                    Looper.myLooper() != Looper.getMainLooper()
                            )
                                return
                            val bridge = freeGrid?.takeIf { it.visible() } ?: this@PageBridge
                            if (
                                !bridge.enabled ||
                                    bridge.failed ||
                                    bridge.ownWallpaperWrite.get() == true
                            )
                                return
                            val view = bridge.last.get() ?: return
                            try {
                                val position = bridge.position(view) ?: return
                                if (param.args[0] !== position.token) return
                                val incoming = param.args[1] as? Float ?: return
                                // 送信元固有のステップ幅を、両方の値が標準の IPC で送られる前に同じインスタンスで補正する。
                                (param.thisObject as WallpaperManager).setWallpaperOffsetSteps(
                                    position.step,
                                    0f,
                                )
                                param.args[1] = position.offset
                                param.args[2] = 0.5f
                                if (bridge.layoutRetry.hasAttempts) {
                                    param.setObjectExtra("pageLayoutRetry", bridge)
                                }
                                if (abs(incoming - position.offset) > 0.001f) {
                                    correctedNativeWrites++
                                    if (correctedNativeWrites <= 4)
                                        HookEntry.log(
                                            "PAGE_NATIVE_WRITE_CORRECTED x=$incoming -> ${position.offset} step=${position.step}"
                                        )
                                }
                            } catch (error: Throwable) {
                                // 失敗後は補正を中止して標準の書き込みを続ける。
                                nativeWriterFailed = true
                                HookEntry.log(
                                    "PAGE_NATIVE_WRITE_UNAVAILABLE ${error.javaClass.simpleName}"
                                )
                            }
                        }

                        override fun afterHookedMethod(param: ModernHook.Param) {
                            // ホーム側の補正済み送信が先に成功した場合も、レイアウト待ちを終える。
                            if (!param.hasThrowable()) {
                                (param.getObjectExtra("pageLayoutRetry") as? PageBridge)?.removeLayoutRetry()
                            }
                        }
                    },
                )
            )
            installed.add(
                ModernHook.hookMethod(
                    workspace.compatibleDeclaredMethod(
                        "notifyScrollX",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    ),
                    events,
                )
            )
            installed.add(
                ModernHook.hookMethod(
                    workspace.compatibleDeclaredMethod("onAttachedToWindow"),
                    events,
                )
            )
            installed.add(
                ModernHook.hookMethod(
                    workspace.compatibleDeclaredMethod("onEndPageScrolling"),
                    events,
                )
            )
        } catch (t: Throwable) {
            for (h in installed) h!!.unhook()
            throw t
        }
        workspaceClass = workspace
        try {
            installHomeUp(loader)
        } catch (error: Exception) {
            HookEntry.log("PAGE_HOME_UP_UNAVAILABLE $error")
        } catch (error: LinkageError) {
            HookEntry.log("PAGE_HOME_UP_UNAVAILABLE $error")
        }
        if (homeActivity.get() != null) mainHandler.post { attachExistingWorkspaces() }
        HookEntry.log("PAGE_HOOK_READY standard offsets")
    }

    private fun installHomeUp(loader: ClassLoader?) {
        val plugin =
            DexSymbols.findClass("com.honeyspace.common.plugin.PluginContextWrapper", false, loader)
        ModernHook.hookAllConstructors(
            plugin,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    if (param.hasThrowable() || !canDiscoverFreeGrid() || param.args.size != 3) return
                    val context = param.args[0] as? Context ?: return
                    val pluginLoader = param.args[2] as? ClassLoader ?: return
                    if (context.packageName == HOME_UP) discoverFreeGrid(context, pluginLoader)
                }
            },
        )
        ModernHook.hookMethod(
            plugin.compatibleDeclaredMethod("getClassLoader"),
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    if (param.hasThrowable() || !canDiscoverFreeGrid()) return
                    val context = param.thisObject as? Context ?: return
                    val pluginLoader = param.getResult() as? ClassLoader ?: return
                    if (context.packageName == HOME_UP) discoverFreeGrid(context, pluginLoader)
                }
            },
        )
        HookEntry.log("PAGE_HOME_UP_READY")
    }

    private fun canDiscoverFreeGrid(): Boolean =
        workspaceClass != null && freeGrid == null && !discovering && !discoveryFailed

    private fun discoverFreeGrid(context: Context, loader: ClassLoader) {
        // プラグインの生成とホームの探索が別スレッドで重なっても一度だけ検証する。
        synchronized(this) {
            if (!canDiscoverFreeGrid()) return
            discovering = true
        }
        // ビューのコンテキストがランチャー側でも、検証対象は必ず Home Up の APK にする。
        val apk = runCatching {
            if (context.packageName == HOME_UP) context.applicationInfo.sourceDir
            else context.packageManager.getApplicationInfo(HOME_UP, 0).sourceDir
        }.getOrNull()
        if (apk.isNullOrBlank()) {
            discovering = false
            return
        }
        DiscoveryRetryRunner.feature(
            "FREEGRID_PAGE",
            onComplete = {
                discoveryFailed = !it
                discovering = false
            },
            post = { retry -> if (workspaceClass != null) mainHandler.post(retry) },
        ) {
            if (workspaceClass != null && freeGrid == null) {
                DexEvidence.verifyScrollContract(apk, FREE_GRID)
                attachFreeGrid(DexSymbols.findClass(FREE_GRID, false, loader))
            }
            true
        }
    }

    @Synchronized
    private fun attachFreeGrid(workspace: Class<*>): PageBridge {
        freeGrid?.let { return it }
        val bridge = PageBridge()
        bridge.isFreeGrid = true
        bridge.homeActivity = homeActivity
        bridge.freeGridObserver = freeGridObserver
        bridge.freeGridClassObserver = freeGridClassObserver
        bridge.installFreeGrid(workspace)
        freeGrid = bridge
        // フックの登録中に接続が済んだビューも、最新のホーム画面から拾い直す。
        mainHandler.post {
            if (freeGrid !== bridge) return@post
            bridge.homeActivity = homeActivity
            bridge.enabled = enabled
            bridge.setOnOffsetSent(onOffsetSent)
            refreshWorkspaces()
        }
        return bridge
    }

    @Throws(Exception::class)
    private fun installFreeGrid(workspace: Class<*>) {
        freeGridClass = workspace
        freeGridClassObserver?.invoke(workspace)
        scrollForPage = workspace.compatibleMethod("getScrollForPage", Int::class.javaPrimitiveType)
        spaceInfo = workspace.compatibleMethod("getHoneySpaceInfo")
        visibleCount = workspace.compatibleMethod("getVisibleCount")
        currentState = workspace.compatibleDeclaredMethod("getCurrentState")
        currentState!!.setAccessible(true)
        indexedCellType =
            workspace.compatibleDeclaredMethod("getCellType", Int::class.javaPrimitiveType)
        indexedCellType!!.setAccessible(true)
        val installed = ArrayList<ModernHook.Handle?>()
        val events: ModernHook.Callback =
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    if (!param.hasThrowable()) request(param.thisObject as ViewGroup)
                }
            }
        try {
            installed.add(
                ModernHook.hookMethod(
                    workspace.compatibleDeclaredMethod(
                        "notifyScrollX",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    ),
                    events,
                )
            )
            installed.add(
                ModernHook.hookMethod(
                    workspace.compatibleDeclaredMethod("onAttachedToWindow"),
                    events,
                )
            )
            installed.add(
                ModernHook.hookMethod(
                    workspace.compatibleDeclaredMethod("onEndPageScrolling"),
                    events,
                )
            )
        } catch (t: Throwable) {
            for (h in installed) h!!.unhook()
            throw t
        }
        HookEntry.log("FREEGRID_PAGE_HOOK_READY runtime class + DEX verified")
    }

    fun setEnabled(value: Boolean) {
        val before: Boolean = enabled
        enabled = value
        if (!isFreeGrid && before && !value) restoreNativePosition()
        freeGrid?.enabled = value
        if (value) {
            refreshWorkspaces()
        } else {
            removeLayoutRetry()
            freeGrid?.removeLayoutRetry()
        }
    }

    private fun restoreNativePosition() {
        val owner = homeActivity.get()
        if (owner == null || owner.isDestroyed()) return
        try {
            val token = owner.getWindow().getDecorView().getWindowToken()
            if (token == null) return
            val wm = WallpaperManager.getInstance(owner)
            if (wm.getWallpaperInfo() == null) return
            val x =
                System.getFloat(
                    owner.getContentResolver(),
                    "wallpaper_x_offset",
                    0.5f,
                )
            val y =
                System.getFloat(
                    owner.getContentResolver(),
                    "wallpaper_y_offset",
                    0.5f,
                )
            wm.setWallpaperOffsetSteps(-1f, -1f)
            wm.setWallpaperOffsets(token, x, y)
            HookEntry.log("PAGE_NATIVE_POSITION_RESTORED")
        } catch (t: Throwable) {
            HookEntry.log("PAGE_RESTORE_ERROR " + t.javaClass.getSimpleName())
        }
    }

    internal fun stateForReload(): Array<WeakReference<ViewGroup?>> =
        arrayOf(last, freeGrid?.last ?: WeakReference(null))

    internal fun restoreObservations(saved: Any?) {
        if (workspaceClass == null) return
        val state = saved as? Array<*> ?: return
        fun view(index: Int) = (state.getOrNull(index) as? WeakReference<*>)?.get() as? ViewGroup
        view(0)?.takeIf(ViewGroup::isAttachedToWindow)?.let(::request)
        view(1)?.takeIf(ViewGroup::isAttachedToWindow)?.let { live ->
            val bridge = freeGrid ?: attachFreeGrid(live.javaClass)
            bridge.request(live)
        }
    }

    internal fun closeForReload() {
        enabled = false
        workspaceClass = null
        mainHandler.removeCallbacksAndMessages(null)
        removeLayoutRetry()
        onOffsetSent = null
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(sendWallpaperOffset)
            frameScheduled = false
        }
        pendingView = null
        freeGrid?.closeForReload()
        freeGrid = null
        homeActivity.clear()
        spaceType = null
        isDexSpace = null
        freeGridObserver = null
        freeGridClassObserver = null
        freeGridClass = null
        removeFocusListener()
    }

    fun setHomeWindow(activity: Activity) {
        if ("com.sec.android.app.launcher.Launcher" != activity.javaClass.compatibleName()) return
        val observer = activity.window.decorView.viewTreeObserver
        if (focusObserver.get() !== observer && observer.isAlive) {
            removeFocusListener()
            observer.addOnWindowFocusChangeListener(homeFocus)
            focusObserver = WeakReference(observer)
            focusDecor = WeakReference(activity.window.decorView)
        }
        homeActivity = WeakReference(activity)
        freeGrid?.homeActivity = homeActivity
        refreshWorkspaces()
    }

    fun clearHomeWindow(activity: Activity) {
        if (homeActivity.get() !== activity) return
        homeActivity.clear()
        forgetWorkspace()
        freeGrid?.forgetWorkspace()
        removeFocusListener()
    }

    private fun removeFocusListener() {
        focusObserver.get()?.takeIf(ViewTreeObserver::isAlive)
            ?.removeOnWindowFocusChangeListener(homeFocus)
        // 接続時に監視先がウィンドウへ統合されるため、そちらからも旧世代のリスナーを外す。
        focusDecor.get()?.viewTreeObserver?.takeIf(ViewTreeObserver::isAlive)
            ?.removeOnWindowFocusChangeListener(homeFocus)
        focusObserver.clear()
        focusDecor.clear()
    }

    private fun forgetWorkspace() {
        removeLayoutRetry()
        pendingView = null
        last = WeakReference(null)
    }

    /** 接続時のフックを取り逃した場合だけ、ホームの既存ビューを探す。 */
    private fun attachExistingWorkspaces() {
        val workspace = workspaceClass ?: return
        val activity = homeActivity.get()?.takeUnless { it.isDestroyed } ?: return
        val decor = activity.window.decorView as? ViewGroup ?: return
        if (!decor.isAttachedToWindow) return
        val token = decor.windowToken
        fun needsView(bridge: PageBridge): Boolean {
            val view = bridge.last.get() ?: return true
            if (view.isAttachedToWindow && view.windowToken === token) return false
            bridge.forgetWorkspace()
            return true
        }

        var findWorkspace = needsView(this)
        var findFreeGrid = freeGrid?.let(::needsView) ?: canDiscoverFreeGrid()
        if (!findWorkspace && !findFreeGrid) return

        fun visit(view: ViewGroup) {
            if (!view.isAttachedToWindow || view is AppWidgetHostView) return
            val type = view.javaClass
            val name = type.name
            if (name.endsWith("WidgetHostViewContainer") || name.endsWith("StackedWidgetContainer")) return
            // ページ配下のアイコンやウィジェットは探索しない。
            if (name == FREE_GRID || freeGrid?.freeGridClass?.isInstance(view) == true) {
                if (findFreeGrid) {
                    findFreeGrid = false
                    val bridge = freeGrid
                    if (bridge != null) bridge.request(view)
                    else type.classLoader?.let { discoverFreeGrid(view.context, it) }
                }
                return
            }
            if (name == WORKSPACE || workspace.isInstance(view)) {
                if (findWorkspace) {
                    findWorkspace = false
                    request(view)
                }
                return
            }
            for (index in 0 until view.childCount) {
                if (!findWorkspace && !findFreeGrid) return
                visit(view.getChildAt(index) as? ViewGroup ?: continue)
            }
        }
        visit(decor)
    }

    private fun refreshWorkspaces() {
        if (Looper.myLooper() !== Looper.getMainLooper()) return
        val current = last.get()
        val currentGrid = freeGrid?.last?.get()
        attachExistingWorkspaces()
        requestCurrentWorkspace(current)
        freeGrid?.requestCurrentWorkspace(currentGrid)
    }

    private fun requestCurrentWorkspace(previous: ViewGroup?) {
        // 新たに見つけたビューには探索時に通知済みなので、以前からの接続だけ再送する。
        if (previous != null && previous === last.get()) request(previous)
    }

    private fun visible(): Boolean {
        val view = last.get()
        return view != null && view.isAttachedToWindow() && view.isShown()
    }

    private fun request(view: ViewGroup) {
        if (Looper.myLooper() !== Looper.getMainLooper()) return
        val owner = homeActivity.get()
        if (owner != null && !owner.isDestroyed()) {
            val expected = owner.getWindow().getDecorView().getWindowToken()
            if (expected != null && view.getWindowToken() !== expected) return
        }
        if (last.get() !== view) {
            removeLayoutRetry()
            last = WeakReference(view)
        }
        if (isFreeGrid) freeGridObserver?.accept(view)
        if (!enabled || failed) return
        pendingView = last
        // ビュー交換でコールバックが失われないよう、ホームのルーパーで予約し最新のワークスペースを使う。
        if (!frameScheduled) {
            frameScheduled = true
            Choreographer.getInstance().postFrameCallback(sendWallpaperOffset)
        }
    }

    private fun removeLayoutRetry(resetAttempts: Boolean = true) {
        if (layoutRetry.pending) {
            last.get()?.let { view ->
                view.removeOnLayoutChangeListener(retryOnLayout)
                view.removeOnAttachStateChangeListener(cancelOnDetach)
            }
        }
        layoutRetry.clear(resetAttempts)
    }

    private fun skip(reason: String): Position? {
        val view = last.get()
        if (view != null && view.isAttachedToWindow && layoutRetry.schedule(reason)) {
            view.addOnLayoutChangeListener(retryOnLayout)
            view.addOnAttachStateChangeListener(cancelOnDetach)
        }
        if (lastSkipped != reason) {
            lastSkipped = reason
            HookEntry.log("PAGE_POSITION_WAIT freeGrid=$isFreeGrid reason=$reason")
        }
        return null
    }

    private data class Position(
        val token: IBinder,
        val offset: Float,
        val step: Float,
        val count: Int,
    )

    private fun position(view: ViewGroup): Position? {
        val owner = homeActivity.get()
        // プレビュー専用のワークスペースから実際のホームへオフセットを送らない。
        if (owner == null || owner.isDestroyed()) return skip("no home activity")
        if (!owner.hasWindowFocus()) return skip("home does not have focus")
        if (view.windowToken !== owner.window.decorView.windowToken) return skip("different window")
        if (!isFreeGrid && freeGrid?.visible() == true) return skip("DIY workspace is visible")
        if (
            !view.isAttachedToWindow() ||
                !view.isShown() ||
                view.getDisplay() == null ||
                view.getDisplay().getDisplayId() != 0
        )
            return skip(PageLayoutRetry.HIDDEN)
        val info = spaceInfo!!.invoke(view)
        val generation = DexSymbols.generation
        if (spaceType !== info.javaClass || spaceGeneration != generation) {
            isDexSpace = info.javaClass.compatibleMethod("isDexSpace")
            spaceType = info.javaClass
            spaceGeneration = generation
        }
        if (
            isDexSpace!!.invoke(info) as Boolean ||
                visibleCount!!.invoke(view) as Int != 1
        )
            return skip("desktop or multiple visible pages")
        if (
            "com.honeyspace.sdk.HomeScreen\$Normal" !=
                currentState!!.invoke(view).javaClass.compatibleName()
        )
            return skip("workspace is outside normal home mode")
        if (pagePositions.size < view.childCount) pagePositions = IntArray(view.childCount)
        var count = 0
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i)
            if (
                if (indexedCellType != null)
                    ("CELL_LAYOUT" == (indexedCellType!!.invoke(view, i) as Enum<*>).name)
                else
                    cells!!.isInstance(child) &&
                        "CELL_LAYOUT" == (cellType!!.invoke(child) as Enum<*>).name
            )
                pagePositions[count++] = scrollForPage!!.invoke(view, i) as Int
        }
        if (count == 0 || (count > 1 && pagePositions[0] == pagePositions[count - 1]))
            return skip(PageLayoutRetry.NO_POSITIONS)

        val offset = PagePolicy.offset(view.scrollX, pagePositions, count)
        val step = if (count > 1) 1f / (count - 1) else 0f
        val token = view.windowToken ?: return skip("window token unavailable")
        return Position(token, offset, step, count)
    }

    private fun send(view: ViewGroup) {
        try {
            val position = position(view) ?: return
            val wm = WallpaperManager.getInstance(view.context)
            val previous = ownWallpaperWrite.get()
            ownWallpaperWrite.set(true)
            try {
                wm.setWallpaperOffsetSteps(position.step, 0f)
                wm.setWallpaperOffsets(position.token, position.offset, 0.5f)
            } finally {
                ownWallpaperWrite.set(previous)
            }
            removeLayoutRetry()
            onOffsetSent?.invoke()
            val offset = position.offset
            val step = position.step
            val rank = offset * max(0, position.count - 1)
            if (abs(rank - Math.round(rank)) < 0.001f) {
                val report =
                    (if (isFreeGrid) "FREEGRID_PAGE_OFFSET pages=" else "PAGE_OFFSET pages=") +
                        position.count +
                        " rank=" +
                        Math.round(rank) +
                        " x=" +
                        offset +
                        " xStep=" +
                        step
                if (report != lastReport) {
                    HookEntry.log(report)
                    lastReport = report
                }
            }
        } catch (t: Throwable) {
            failed = true
            removeLayoutRetry()
            HookEntry.log("PAGE_DISABLED " + t.javaClass.simpleName + ": " + t.message)
        }
    }
}
