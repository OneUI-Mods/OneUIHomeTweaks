package net.ryuya_dev.oneuihometweaks

import android.app.Activity
import android.app.Application
import android.app.Application.ActivityLifecycleCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.view.DisplayCutout
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import dev.ryuya.xposedkit.snapshotElements
import dev.ryuya.xposedkit.snapshotValues
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.Boolean as JavaBoolean
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic
import kotlin.jvm.Synchronized
import kotlin.math.hypot
import kotlin.math.log
import kotlin.math.round
import org.json.JSONObject

/*
 * BZI9 のレイアウト安定化。データベースは編集せず、推測した座標の復元もしない。
 */
class HomeLayoutGuard {
    private val main: Handler = Handler(Looper.getMainLooper())
    private val pending: MutableMap<Any?, HomeLayoutGuard.Pending?> =
        WeakHashMap<Any?, HomeLayoutGuard.Pending?>()
    private val layouts: MutableSet<ViewGroup?> =
        Collections.newSetFromMap<ViewGroup?>(WeakHashMap<ViewGroup?, Boolean?>())
    private val handles: MutableList<ModernHook.Handle?> = ArrayList<ModernHook.Handle?>()
    private val journal: ArrayDeque<String?> = ArrayDeque<String?>()
    private var app: Application? = null
    private var io: Handler? = null
    private var ownerWorker: LauncherWorker? = null
    private var itemType: Class<*>? = null
    private var updateAll: Method? = null
    private var getBounds: Method? = null
    @Volatile private var enabled: Boolean = true
    @Volatile private var logging: Boolean = true
    private var replaying: Boolean = false
    private var installing: Boolean = false
    private var installed: Boolean = false
    @Volatile private var stopped: Boolean = false
    private val previousItems: MutableMap<Int?, String?> = HashMap<Int?, String?>()
    private val observed = WorkspaceGeometry()
    private val repositoryTypes: MutableSet<Class<*>?> = HashSet<Class<*>?>()
    private val getters = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Method>>()
    private var sequence: Long = 0
    private var geometryChanged: Long = 0
    private var dropped: Long = 0
    private var geometry: String = ""
    private var nativeBounds: WeakReference<Any?> = WeakReference<Any?>(null)
    private var touchDown: Boolean = false
    private var launcherResumed: Boolean = false
    private var recentsResumed: Boolean = false
    private val resumedActivities: MutableSet<Activity?>? =
        Collections.newSetFromMap<Activity?>(WeakHashMap<Activity?, Boolean?>())
    private val session: String? = UUID.randomUUID().toString()
    private val drain: Runnable = Runnable { this.flush() }
    // 書き込みが必要になるまで待機し、このインスタンスで同期する。
    private var flushScheduled = false

    fun start(application: Application?) {
        app = application
        val worker = LauncherWorker("HomeLayoutJournal", Process.THREAD_PRIORITY_BACKGROUND)
        ownerWorker = worker
        io = worker.handler
        ModernHook.onGenerationRetired {
            stopped = true
            logging = false
            main.removeCallbacksAndMessages(null)
            worker.close()
        }
        readConfig()
        val host = requireNotNull(application)
        val configuration = object : ContentObserver(io) {
            override fun onChange(selfChange: Boolean) { readConfig() }
        }
        host.contentResolver.registerContentObserver(ConfigProvider.URI!!, false, configuration)
        ModernHook.onGenerationRetired { host.contentResolver.unregisterContentObserver(configuration) }
        val lifecycle = object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) = activity(a, "resumed")
            override fun onActivityPaused(a: Activity) = activity(a, "paused")
            override fun onActivityCreated(a: Activity, b: Bundle?) = activity(a, "created")
            override fun onActivityDestroyed(a: Activity) = activity(a, "destroyed")
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
        }
        host.registerActivityLifecycleCallbacks(lifecycle)
        ModernHook.onGenerationRetired { host.unregisterActivityLifecycleCallbacks(lifecycle) }
    }

    internal fun pauseForHotReload(): Boolean = ownerWorker?.tryPause {
        !touchDown && !replaying && pending.isEmpty() && synchronized(this) { journal.isEmpty() }
    } != false

    internal fun resumeAfterRejectedReload() { ownerWorker?.resume() }

    fun observe(workspace: ViewGroup) {
        if (app == null || stopped) return
        if (!installed) {
            if (!installing) install(workspace.javaClass.getClassLoader())
            if (!installed) return
        }
        try {
            if (!observed.update(workspace)) return
            collectLayouts(workspace)

            for (layout in layouts.snapshotElements()) {
                if (layout == null) continue
                val vm = call(layout, "getViewModel") ?: continue
                if (JavaBoolean.TRUE == call(vm, "isPreview")) continue
                observeRepository(vm)
            }
        } catch (error: Throwable) {
            disableRepair(error)
        }
    }

    private fun collectLayouts(view: ViewGroup) {
        if (
            view.javaClass.compatibleName() ==
                "com.honeyspace.ui.honeypots.freegrid.presentation.FreeGridCellLayout"
        ) {
            layouts.add(view)
            return
        }
        for (i in 0 until view.getChildCount()) run {
            val group = view.getChildAt(i) as? ViewGroup
            if (group != null) collectLayouts(group)
        }
    }

    private fun install(loader: ClassLoader?) {
        installing = true
        try {
            val version =
                app!!
                    .getPackageManager()
                    .getPackageInfo(app!!.getPackageName(), 0)
                    .getLongVersionCode()
            if (
                Build.VERSION.SDK_INT != 37 ||
                    version != Android17Hooks.LAUNCHER_VERSION ||
                    (app!!
                        .getPackageManager()
                        .getPackageInfo("com.samsung.android.app.homestar", 0)
                        .getLongVersionCode() != 1800005036L)
            )
                throw UnsupportedOperationException(
                    "No reviewed layout-repair profile for this launcher",
                )
            val bounds = DexSymbols.findClass("z5.b", false, app!!.getClassLoader())
            val updateBounds =
                bounds.compatibleDeclaredMethod("j", Context::class.java, WindowInsets::class.java)
            getBounds = bounds.compatibleDeclaredMethod("b", Configuration::class.java)
            getBounds!!.setAccessible(true)
            val vm =
                DexSymbols.findClass(
                    "com.honeyspace.ui.honeypots.freegrid.viewmodel.FreeGridViewModel",
                    false,
                    loader,
                )
            val layout =
                DexSymbols.findClass(
                    "com.honeyspace.ui.honeypots.freegrid.presentation.FreeGridCellLayout",
                    false,
                    loader,
                )
            itemType =
                DexSymbols.findClass(
                    "com.honeyspace.ui.honeypots.freegrid.domain.model.FreeGridItem",
                    false,
                    loader,
                )
            val layoutUpdate = vm.compatibleDeclaredMethod("updateAllItemByLayoutChanged")
                .apply { isAccessible = true }
            updateAll = layoutUpdate
            val sanitizer = DexSymbols.findClass(
                "com.honeyspace.ui.honeypots.freegrid.domain.model.FreeGridDataSanitizer",
                false,
                loader,
            ).declaredMethods.single {
                it.compatibleName() == "sanitizeOnCellLayoutSizeChanged" && it.parameterCount == 5
            }
            val repository = DexSymbols.findClass(
                "com.honeyspace.ui.honeypots.freegrid.domain.repository.FreeGridRepository",
                false,
                loader,
            )
            val repositoryUpdates = repository.declaredMethods.filter {
                it.compatibleName() == "update" && it.parameterTypes.firstOrNull() == itemType
            }
            check(repositoryUpdates.isNotEmpty()) { "No DIY repository update found" }
            val targets = listOf(updateBounds, layoutUpdate, sanitizer) + repositoryUpdates
            vm.compatibleDeclaredField("uiContext")
            vm.compatibleDeclaredMethod("isPreview")
            // フックを開始する前に補正に必要な契約をすべて確認する。
            hookBounds(updateBounds)
            hookLayoutUpdate()
            handles.addAll(
                ModernHook.hookAllConstructors(
                    layout,
                    object : ModernHook.Callback() {
                        override fun afterHookedMethod(p: ModernHook.Param) {
                            if (!p.hasThrowable()) (p.thisObject as? ViewGroup)?.let { layouts.add(it) }
                        }
                    },
                ),
            )
            hookSanitizer(sanitizer)
            installDiagnostics(vm, loader)
            val apk =
                app!!
                    .getPackageManager()
                    .getApplicationInfo("com.samsung.android.app.homestar", 0)
                    .sourceDir
            io!!.post(
                Runnable {
                    try {
                        var count = DexEvidence.deoptimizeLayoutCalls(apk, loader, targets)
                        count +=
                            DexEvidence.deoptimizeLayoutCalls(
                                app!!.getApplicationInfo().sourceDir,
                                app!!.getClassLoader(),
                                targets,
                            )
                        if (logging) record("callsites_ready", "count", count)
                    } catch (error: Throwable) {
                        main.post(Runnable { disableRepair(error) })
                    }
                },
            )
            installed = true
            if (logging) record("ready", "profile", "android17-bzi9", "version", BuildConfig.VERSION_NAME)
        } catch (error: Throwable) {
            for (handle in handles) handle!!.unhook()
            handles.clear()
            stopped = true
            if (logging) record("unsupported", "error", error.toString())
            ModernHook.log("HOME_LAYOUT_UNSUPPORTED " + error)
        }
    }

    private fun hookBounds(method: Method?) {
        handles.add(
            ModernHook.hookMethod(
                method!!,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        try {
                            val windowName =
                                call(p.thisObject!!, "getName").toString()
                            if ((app!!.getPackageName() + ".Launcher") != windowName) {
                                if (logging) record("other_window", "name", windowName)
                                return
                            }
                            nativeBounds = WeakReference<Any?>(p.thisObject)
                            val context: Context? = p.args[0] as Context?
                            val bounds = configurationBounds(context!!)
                            val supplied: WindowInsets? = p.args[1] as WindowInsets?
                            val valid = HomeLayoutGuard.consistent(bounds!!, supplied)
                            if (!valid && enabled && !stopped) {
                                val current =
                                    checkNotNull(
                                            context!!.getSystemService<WindowManager?>(
                                                WindowManager::class.java,
                                            ),
                                        ) {
                                            "WindowManager unavailable"
                                        }
                                        .getCurrentWindowMetrics()
                                if (
                                    HomeLayoutGuard.same(bounds!!, current.getBounds()) &&
                                        HomeLayoutGuard.consistent(
                                            bounds!!,
                                            current.getWindowInsets(),
                                        )
                                ) {
                                    p.args[1] = current.getWindowInsets()
                                    if (logging) record(
                                        "insets_replaced",
                                        "bounds",
                                        bounds,
                                        "oldCutout",
                                        HomeLayoutGuard.cutout(supplied),
                                        "newCutout",
                                        HomeLayoutGuard.cutout(p.args[1] as WindowInsets?),
                                    )
                                } else {
                                    // 直前の純正の配置を維持し、遷移中の状態を保存させない。
                                    p.setResult(null)
                                    if (logging) record(
                                        "insets_rejected",
                                        "bounds",
                                        bounds,
                                        "cutout",
                                        HomeLayoutGuard.cutout(supplied),
                                        "metrics",
                                        current.getBounds(),
                                    )
                                }
                            }
                            val key: String =
                                bounds.toString() +
                                    "/" +
                                    HomeLayoutGuard.cutout(p.args[1] as WindowInsets?)
                            if (key != geometry) {
                                geometry = key
                                geometryChanged = SystemClock.uptimeMillis()
                                if (logging) record(
                                    "window",
                                    "bounds",
                                    bounds,
                                    "cutout",
                                    HomeLayoutGuard.cutout(supplied),
                                    "valid",
                                    valid,
                                )
                            }
                        } catch (error: Throwable) {
                            disableRepair(error)
                        }
                    }
                },
            ),
        )
    }

    private fun hookLayoutUpdate() {
        handles.add(
            ModernHook.hookMethod(
                updateAll!!,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        if (
                            !enabled ||
                                stopped ||
                                replaying ||
                                Looper.myLooper() != Looper.getMainLooper()
                        )
                            return
                        try {
                            if (
                                JavaBoolean.TRUE ==
                                    call(p.thisObject!!, "isPreview")
                            )
                                return
                            observeRepository(p.thisObject!!)
                            var state = pending.get(p.thisObject)
                            if (state == null) {
                                state = Pending(p.thisObject)
                                pending.put(p.thisObject, state)
                            }
                            state!!.request()
                            p.setResult(null)
                        } catch (error: Throwable) {
                            disableRepair(error)
                        }
                    }
                },
            ),
        )
    }

    private fun hookSanitizer(method: Method) {
        handles.add(
            ModernHook.hookMethod(
                method,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        try {
                            val context: Context? = p.args[0] as Context?
                            val valid =
                                !recentsResumed && SystemClock.uptimeMillis() - geometryChanged >= HomeLayoutPolicy.SETTLE_MS &&
                                    nativeGeometryValid(context!!) && metricsValid(context)
                            if (logging) {
                                record(
                                    "sanitize",
                                    "reason",
                                    p.args[4],
                                    "orientation",
                                    p.args[1],
                                    "size",
                                    p.args[2],
                                    "valid",
                                    valid,
                                    "caller",
                                    HomeLayoutGuard.stack(),
                                )
                            }
                            if (enabled && !stopped && !valid) {
                                p.setResult(PointF(1f, 1f))
                                if (logging) record("sanitize_blocked", "reason", p.args[4], "size", p.args[2])
                            }
                        } catch (error: Throwable) {
                            disableRepair(error)
                        }
                    }

                    override fun afterHookedMethod(p: ModernHook.Param) {
                        if (logging) record(
                            "sanitize_result",
                            "ratio",
                            p.getResult(),
                            "failed",
                            p.hasThrowable(),
                        )
                    }
                },
            ),
        )
    }

    private inner class Pending(vm: Any?) : Runnable {
        @JvmField val owner: WeakReference<Any?>
        @JvmField var started: Long = 0
        @JvmField var candidate: Point? = null

        init {
            owner = WeakReference<Any?>(vm)
        }

        @Throws(ReflectiveOperationException::class)
        fun request() {
            val vm = owner.get() ?: return
            val current = Point(call(vm, "getCellLayoutSize") as Point)
            if (started == 0L) {
                started = SystemClock.uptimeMillis()
                if (logging) record("layout_deferred", "size", current)
            }
            candidate = current
            main.removeCallbacks(this)
            main.postDelayed(this, HomeLayoutPolicy.SETTLE_MS)
        }

        override fun run() {
            val vm = owner.get()
            if (vm == null) return
            try {
                if (enabled && !stopped && (!launcherResumed || recentsResumed)) {
                    started = 0
                    if (logging) record(
                        "layout_wait_home",
                        "homeResumed",
                        launcherResumed,
                        "recentsResumed",
                        recentsResumed,
                    )
                    return
                }
                val current = Point(call(vm, "getCellLayoutSize") as Point)
                if (enabled && !stopped && !readyForReplay(vm, current)) {
                    if (SystemClock.uptimeMillis() - started >= HomeLayoutPolicy.MAX_WAIT_MS) {
                        if (logging) record(
                            "layout_abandoned",
                            "size",
                            current,
                            "reason",
                            "geometry did not settle; no write",
                            "homeResumed",
                            launcherResumed,
                            "recentsResumed",
                            recentsResumed,
                            "measured",
                            measuredSizes(vm),
                            "focused",
                            focusedHome(vm),
                        )
                        pending.remove(vm)
                        return
                    }
                    candidate = current
                    main.postDelayed(this, HomeLayoutPolicy.SETTLE_MS)
                    return
                }
                pending.remove(vm)
                replaying = true
                try {
                    traceLayout("OneUI DIY replay stock layout") { updateAll!!.invoke(vm) }
                    if (logging) record("layout_applied", "size", current)
                } finally {
                    replaying = false
                }
            } catch (error: Throwable) {
                disableRepair(error)
            }
        }

        private fun readyForReplay(vm: Any, current: Point): Boolean {
            if (touchDown || candidate != current ||
                SystemClock.uptimeMillis() - geometryChanged < HomeLayoutPolicy.SETTLE_MS
            ) return false
            val localStable = traceLayout("OneUI DIY measure and focus") {
                HomeLayoutPolicy.canApply(launcherResumed, recentsResumed, focusedHome(vm), measuredGeometryValid(vm, current))
            }
            if (!localStable) return false
            val context = checkNotNull(HomeLayoutGuard.uiContext(vm))
            return nativeGeometryValid(context) && metricsValid(context)
        }
    }

    @Throws(ReflectiveOperationException::class)
    private fun installDiagnostics(vm: Class<*>?, loader: ClassLoader?) {
        var downX = 0f
        var downY = 0f
        var downAt = 0L
        var slopDensity = -1
        var slop = 0f
        handles.add(
            ModernHook.aroundMethod(
                Activity::class.java.getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java),
            ) { chain ->
                val event = chain.getArg(0) as MotionEvent
                val action = event.actionMasked
                if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_UP &&
                    action != MotionEvent.ACTION_CANCEL
                ) return@aroundMethod chain.proceed()
                val activity = chain.thisObject as Activity
                if (app!!.packageName != activity.packageName) return@aroundMethod chain.proceed()
                // ログの有無にかかわらず、指を離すまではレイアウトの再適用を待つ。
                touchDown = action == MotionEvent.ACTION_DOWN
                if (logging) {
                    if (touchDown) {
                        downX = event.x
                        downY = event.y
                        downAt = event.eventTime
                    } else if (action == MotionEvent.ACTION_UP) {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        val density = activity.resources.configuration.densityDpi
                        if (density != slopDensity) {
                            slop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
                            slopDensity = density
                        }
                        record(
                            "home_input",
                            "kind", if (hypot(dx, dy) <= slop) "tap" else "swipe_or_drag",
                            "dx", Math.round(dx),
                            "dy", Math.round(dy),
                            "durationMs", event.eventTime - downAt,
                        )
                    }
                }
                chain.proceed()
            },
        )
        handles.add(
            ModernHook.aroundMethod(
                Activity::class.java.getDeclaredMethod(
                    "startActivityForResult", Intent::class.java, Int::class.javaPrimitiveType, Bundle::class.java,
                ),
            ) { chain ->
                if (!logging) return@aroundMethod chain.proceed()
                val activity = chain.thisObject as Activity
                if (app!!.packageName == activity.packageName) {
                    val intent = chain.getArg(0) as? Intent
                    if (intent != null) record("launch", "component", intent.component, "action", intent.action)
                }
                chain.proceed()
            },
        )
    }

    @Throws(ReflectiveOperationException::class)
    private fun observeRepository(vm: Any) {
        val field = vm.javaClass.compatibleDeclaredField("freeGridRepository")
        field.setAccessible(true)
        val repository = field.get(vm)
        if (logging) for (item in call(vm, "getItems") as Iterable<*>) {
            val id = number(item!!, "getId")
            if (!previousItems.containsKey(id)) {
                val state = snapshot(item)
                previousItems.put(id, state)
                if (logging) record("item_baseline", "item", state)
            }
        }
        if (!repositoryTypes.add(repository.javaClass)) return
        for (update in repository.javaClass.getDeclaredMethods()) {
            if (
                (update.compatibleName() != "update") ||
                    update.getParameterCount() == 0 ||
                    update.getParameterTypes()[0] != itemType ||
                    Modifier.isAbstract(update.getModifiers())
            )
                continue
            handles.add(
                ModernHook.aroundMethod(update) { chain ->
                    val duringReplay = Looper.myLooper() === main.looper && replaying
                    val item = chain.getArg(0)
                    if (logging && item != null) {
                        if (duringReplay) traceLayout("OneUI DIY journal item update") { recordItemWrite(item) }
                        else recordItemWrite(item)
                    }
                    try {
                        if (duringReplay) traceLayout("OneUI DIY repository update") { chain.proceed() }
                        else chain.proceed()
                    } catch (error: Throwable) {
                        if (logging) record("item_write_failed", "error", "native exception")
                        throw error
                    }
                },
            )
        }
        if (logging) record("repository_observed", "class", repository.javaClass.compatibleName())
    }

    private fun recordItemWrite(item: Any) {
        try {
            val id = number(item, "getId")
            val next = snapshot(item)
            val old = previousItems.put(id, next)
            if (logging) record("item_write", "before", old, "after", next, "caller", HomeLayoutGuard.stack())
        } catch (_: Throwable) {
            if (logging) record("item_write", "item", snapshot(item), "caller", HomeLayoutGuard.stack())
        }
    }

    private fun activity(activity: Activity, event: String?) {
        if ("resumed" == event) resumedActivities?.add(activity)
        else if ("paused" == event || "destroyed" == event) resumedActivities?.remove(activity)
        launcherResumed = false
        recentsResumed = false
        for (resumed in resumedActivities?.snapshotElements().orEmpty()) {
            if (resumed == null) continue
            val resumedName = resumed.javaClass.compatibleName()
            if ((app!!.getPackageName() + ".Launcher") == resumedName) launcherResumed = true
            if ("com.android.quickstep.RecentsActivity" == resumedName) recentsResumed = true
        }
        if (launcherResumed && !recentsResumed) {
            for (state in pending.snapshotValues()) {
                if (state == null) continue
                try {
                    state.request()
                } catch (error: Throwable) {
                    disableRepair(error)
                }
            }
        }

        if (logging) record(
            "activity",
            "phase",
            event,
            "class",
            activity.javaClass.compatibleName(),
            "orientation",
            activity.getResources().getConfiguration().orientation,
            "rotation",
            if (activity.getDisplay() == null) -1 else activity.getDisplay().getRotation(),
        )
    }

    private fun disableRepair(error: Throwable) {
        stopped = true
        if (logging) record("repair_disabled", "error", error.toString(), "caller", HomeLayoutGuard.stack())
        ModernHook.log("HOME_LAYOUT_DISABLED " + error)
    }

    private fun readConfig() {
        try {
            val config =
                app!!.getContentResolver().call(ConfigProvider.URI!!, "layout_config", null, null)
            if (config == null) return
            enabled = config.getBoolean("protect", true)
            logging = config.getBoolean("logging", true)
            if (logging) record("config", "protect", enabled, "logging", logging)
        } catch (error: Throwable) {
            ModernHook.log("HOME_LAYOUT_CONFIG " + error.javaClass.getSimpleName())
        }
    }

    @Synchronized
    private fun record(event: String?, vararg fields: Any?) {
        if (!logging) return
        try {
            val row = JSONObject()
            row.put("time", System.currentTimeMillis())
            row.put("uptime", SystemClock.uptimeMillis())
            row.put("session", session)
            row.put("pid", Process.myPid())
            row.put("seq", ++sequence)
            row.put("event", event)
            var i: Int = 0
            while (i + 1 < fields.size) {
                row.put(
                    fields[i].toString(),
                    if (fields[i + 1] == null) JSONObject.NULL else fields[i + 1].toString(),
                )
                i += 2
            }
            if (journal.size >= 256) {
                journal.removeFirst()
                dropped++
            }
            journal.addLast(row.toString() + "\n")
            scheduleFlush()
        } catch (ignored: Throwable) {
            /* 記録の失敗でホームの動作を妨げない。 */
        }
    }

    private fun flush() {
        val batch = StringBuilder()
        synchronized(this) {
            if (dropped > 0) {
                if (logging) record("records_dropped", "count", dropped)
                dropped = 0
            }
            while (!journal.isEmpty() && batch.length + journal.peekFirst()!!.length <= 44000) batch
                .append(journal.removeFirst())
            flushScheduled = false
            if (journal.isNotEmpty()) scheduleFlush()
        }
        if (batch.length > 0) {
            try {
                val data = Bundle()
                data.putString("records", batch.toString())
                app!!.getContentResolver().call(ConfigProvider.URI!!, "layout_append", null, data)
            } catch (error: Throwable) {
                ModernHook.log("HOME_LAYOUT_JOURNAL " + error.javaClass.getSimpleName())
            }
        }
    }

    /** 呼び出し元で同期し、従来の二秒の遅延を維持しながら一度の書き込み量を制限する。 */
    private fun scheduleFlush() {
        if (flushScheduled) return
        flushScheduled = io?.postDelayed(drain, 2000) == true
    }

    @Throws(ReflectiveOperationException::class)
    private fun configurationBounds(context: Context): Rect? {
        return Rect(getBounds!!.invoke(null, context.getResources().getConfiguration()) as Rect?)
    }

    @Throws(ReflectiveOperationException::class)
    private fun metricsValid(context: Context): Boolean = traceLayout("OneUI DIY window metrics") {
        val metrics =
            checkNotNull(
                    context.getSystemService<WindowManager?>(WindowManager::class.java),
                ) {
                    "WindowManager unavailable"
                }
                .getCurrentWindowMetrics()
        val bounds = configurationBounds(context)
        HomeLayoutGuard.same(bounds!!, metrics.getBounds()) &&
            HomeLayoutGuard.consistent(bounds!!, metrics.getWindowInsets())
    }

    private inline fun <T> traceLayout(name: String, action: () -> T): T {
        if (!Trace.isEnabled()) return action()
        Trace.beginSection(name)
        try {
            return action()
        } finally {
            Trace.endSection()
        }
    }

    @Throws(ReflectiveOperationException::class)
    private fun nativeGeometryValid(context: Context): Boolean {
        val bounds = nativeBounds.get()
        if (bounds == null)
            return true // 初回の境界更新を観測するまでは計測済みのレイアウトも確認する。

        val current: Rect? = call(bounds, "getBounds") as Rect?
        val safe: Rect? = call(bounds, "getCutout") as Rect?
        return HomeLayoutGuard.same(current!!, configurationBounds(context)!!) &&
            HomeLayoutPolicy.consistent(
                current!!.width(),
                current!!.height(),
                safe!!.left,
                safe!!.top,
                safe!!.right,
                safe!!.bottom,
            )
    }

    @Throws(ReflectiveOperationException::class)
    private fun focusedHome(vm: Any?): Boolean {
        for (layout in layouts.snapshotElements()) {
            if (layout == null || !layout.isAttachedToWindow) continue
            if (call(layout, "getViewModel") === vm && layout.hasWindowFocus()) return true
        }
        return false
    }

    @Throws(ReflectiveOperationException::class)
    private fun measuredSizes(vm: Any?): String? {
        val result = StringBuilder()
        for (layout in layouts.snapshotElements()) {
            if (layout == null || !layout.isAttachedToWindow || call(layout, "getViewModel") !== vm) continue
            result.append(layout.width).append('x').append(layout.height).append(';')
        }
        return result.toString()
    }

    @Throws(ReflectiveOperationException::class)
    private fun measuredGeometryValid(vm: Any?, expected: Point): Boolean {
        var found: Boolean = false
        for (layout in layouts.snapshotElements()) {
            if (layout == null || !layout.isAttachedToWindow || call(layout, "getViewModel") !== vm) continue
            if (layout.width == 0 || layout.height == 0) continue
            if (!HomeLayoutPolicy.sameBounds(expected.x, expected.y, layout.width, layout.height)) return false
            found = true
        }
        return found
    }

    private fun call(owner: Any, name: String): Any? {
        val methods = getters.computeIfAbsent(owner.javaClass) { ConcurrentHashMap() }
        val method = methods.computeIfAbsent(name) { findGetter(owner.javaClass, it) }
        return method.invoke(owner)
    }

    private fun findGetter(owner: Class<*>, name: String): Method {
        var type: Class<*>? = owner
        while (type != null) {
            try {
                return type.compatibleDeclaredMethod(name).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                type = type.superclass
            }
        }
        throw NoSuchMethodException(owner.compatibleName() + "." + name)
    }

    private fun number(item: Any, name: String): Int = (call(item, name) as Number).toInt()

    private fun snapshot(item: Any): String = try {
        "id=${number(item, "getId")},type=${item.javaClass.simpleName}," +
            "page=${number(item, "getPageId")},x=${number(item, "getX")},y=${number(item, "getY")}," +
            "span=${number(item, "getSpanX")}x${number(item, "getSpanY")},scale=${call(item, "getScale")}"
    } catch (_: Throwable) {
        item.javaClass.compatibleName() + ":snapshot unavailable"
    }

    companion object {
        @JvmStatic
        private fun same(a: Rect, b: Rect): Boolean {
            return HomeLayoutPolicy.sameBounds(a.width(), a.height(), b.width(), b.height())
        }

        @JvmStatic
        private fun consistent(bounds: Rect, insets: WindowInsets?): Boolean {
            if (insets == null) return false
            val cutout = insets.getDisplayCutout()
            return HomeLayoutPolicy.consistent(
                bounds.width(),
                bounds.height(),
                if (cutout == null) 0 else cutout.getSafeInsetLeft(),
                if (cutout == null) 0 else cutout.getSafeInsetTop(),
                if (cutout == null) 0 else cutout.getSafeInsetRight(),
                if (cutout == null) 0 else cutout.getSafeInsetBottom(),
            )
        }

        @JvmStatic
        private fun cutout(insets: WindowInsets?): String? {
            val cutout: DisplayCutout? = if (insets == null) null else insets.getDisplayCutout()
            return if (cutout == null) "none"
            else
                Rect(
                        cutout.getSafeInsetLeft(),
                        cutout.getSafeInsetTop(),
                        cutout.getSafeInsetRight(),
                        cutout.getSafeInsetBottom(),
                    )
                    .toShortString()
        }

        @JvmStatic
        @Throws(ReflectiveOperationException::class)
        private fun uiContext(vm: Any): Context? {
            val field = vm.javaClass.compatibleDeclaredField("uiContext")
            field.setAccessible(true)
            return field.get(vm) as Context?
        }

        @JvmStatic
        private fun stack(): String? {
            val trace = StringBuilder()
            for (frame in Thread.currentThread().getStackTrace()) {
                val name = frame.getClassName()
                if (
                    name.startsWith("com.honeyspace.") ||
                        name.startsWith("com.sec.android.app.launcher.")
                ) {
                    if (trace.length > 0) trace.append(" <- ")
                    trace
                        .append(name)
                        .append('.')
                        .append(frame.getMethodName())
                        .append(':')
                        .append(frame.getLineNumber())
                    if (trace.length > 1800) break
                }
            }
            return trace.toString()
        }
    }
}
