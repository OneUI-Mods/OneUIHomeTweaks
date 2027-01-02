package net.ryuya_dev.oneuihometweaks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.ArrayList
import kotlin.concurrent.Volatile
import kotlin.math.log

/* Android 16 と 17 のアダプターで設定と障害処理を共有する。 */
class QuickPanelHooks {
    interface Adapter {
        fun refresh()

        fun close()
    }

    private val handles: MutableList<ModernHook.Handle?> = ArrayList<ModernHook.Handle?>()
    private val main: Handler = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private val worker = BackgroundExecutors.serial("OneUiQuickPanelConfig")
    private var stopObserving: (() -> Unit)? = null
    private var adapter: QuickPanelHooks.Adapter? = null
    private var preview: QuickPanelNativePreview? = null
    private var iconCache: QuickPanelIconCache? = null
    private var routinesDetail: QuickPanelRoutinesDetail? = null
    @Volatile private var failed: Boolean = false
    @Volatile private var sizes: IntArray? = intArrayOf(100, 100, 100, 100)
    @Volatile private var enabled: Boolean = false
    @Volatile private var legacy: Boolean = false
    @Volatile private var legacyFailed: Boolean = false
    private val refreshState = QuickPanelPolicy.RefreshState()
    private var lastReport: String = ""

    fun size(index: Int): Int {
        return if (enabled && !failed) sizes!![index] else 100
    }

    fun legacy(): Boolean {
        return enabled && legacy && !failed && !legacyFailed
    }

    fun needsRefresh(): Boolean = refreshState.any()

    fun needsSizeRefresh(index: Int): Boolean = refreshState.size(index)

    fun needsLegacyRefresh(): Boolean = refreshState.legacyChanged

    fun add(handle: ModernHook.Handle?) {
        handles.add(handle)
    }

    fun install(app: Context?, loader: ClassLoader?) {
        context = app
        try {
            if (!HookCompatibility.matchesClockBuild(Build.VERSION.SDK_INT, Build.DISPLAY) &&
                !net.ryuya_dev.oneuihometweaks.compat.DexSymbols.provenTarget(loader))
                throw UnsupportedOperationException("Unreviewed Quick Panel firmware")
            adapter =
                when (Build.VERSION.SDK_INT) {
                    36 -> QuickPanelAndroid16(this, loader)
                    37 -> QuickPanelAndroid17(this, loader)
                    else -> throw UnsupportedOperationException("Unreviewed Quick Panel platform")
                }
            try {
                preview = QuickPanelNativePreview(context!!, loader, adapter)
            } catch (error: Throwable) {
                HookEntry.log("QUICK_PANEL_PREVIEW_UNAVAILABLE " + error.javaClass.getSimpleName())
            }
            if (Build.VERSION.SDK_INT == 37 && app != null) {
                try {
                    iconCache = QuickPanelIconCache(app, worker, loader)
                } catch (error: Exception) {
                    HookEntry.log("QUICK_PANEL_SOUND_ICONS_UNAVAILABLE ${error.javaClass.simpleName}")
                }
                try {
                    routinesDetail = QuickPanelRoutinesDetail(app, worker, loader)
                } catch (error: Exception) {
                    HookEntry.log("QUICK_PANEL_ROUTINES_DETAIL_UNAVAILABLE ${error.javaClass.simpleName}")
                }
            }
            val host = requireNotNull(context)
            fun requestRead() {
                if (!failed) runCatching { worker.execute { read() } }
            }
            val observer = object : ContentObserver(main) {
                override fun onChange(self: Boolean, uri: Uri?) = requestRead()
            }
            val unlocked = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) = requestRead()
            }
            stopObserving = {
                runCatching { host.contentResolver.unregisterContentObserver(observer) }
                runCatching { host.unregisterReceiver(unlocked) }
            }
            ModernHook.onGenerationRetired {
                failed = true
                enabled = false
                stopWorker()
                preview?.dispose()
                adapter?.close()
            }
            ModernHook.afterGenerationActivation {
                if (failed) return@afterGenerationActivation
                try {
                    host.contentResolver.registerContentObserver(ConfigProvider.URI!!, false, observer)
                    host.registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), Context.RECEIVER_NOT_EXPORTED)
                    requestRead()
                } catch (error: Throwable) {
                    fail(error)
                }
            }
            HookEntry.log("QUICK_PANEL_READY platform=" + Build.VERSION.SDK_INT)
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun stopWorker() {
        worker.shutdown()
        stopObserving?.invoke()
        runCatching { iconCache?.close() }
        runCatching { routinesDetail?.close() }
    }

    private fun read() {
        if (failed) return
        try {
            context!!
                .getContentResolver()
                .query(ConfigProvider.URI!!, null, null, null, null)
                .use { c ->
                    check(!(c == null || !c.moveToFirst())) { "No configuration" }
                    val systemUiEnabled =
                        c.getInt(c.getColumnIndexOrThrow("enabled")) != 0 &&
                            c.getInt(c.getColumnIndexOrThrow("systemui_enabled")) != 0
                    val on = systemUiEnabled && c.getInt(c.getColumnIndexOrThrow("qs_enabled")) != 0
                    val oldDesign: Boolean =
                        c.getInt(c.getColumnIndexOrThrow("qs_legacy_design")) != 0
                    val next = IntArray(4)
                    for (i in 0..3) next[i] =
                        QuickPanelPolicy.percent(
                            c.getInt(c.getColumnIndexOrThrow(QuickPanelPolicy.KEYS!![i]))
                        )
                    if (failed) return
                    iconCache?.setEnabled(systemUiEnabled)
                    routinesDetail?.setEnabled(systemUiEnabled)
                    main.post(
                        Runnable {
                            if (failed) return@Runnable
                            if (on) refreshState.record(next, oldDesign)
                            sizes = next
                            enabled = on
                            legacy = oldDesign
                            try {
                                adapter!!.refresh()
                                if (preview != null) preview!!.refresh()
                                report(
                                    if (on && oldDesign && legacyFailed) "PARTIAL"
                                    else if (on) "ACTIVE" else "OFF",
                                    if (on) next.contentToString() else "Native Quick Panel sizes",
                                )
                            } catch (error: Throwable) {
                                fail(error)
                            }
                        }
                    )
                }
        } catch (error: Throwable) {
            iconCache?.setEnabled(false)
            routinesDetail?.setEnabled(false)
            main.post(
                Runnable {
                    if (failed) return@Runnable
                    enabled = false
                    try {
                        if (adapter != null) adapter!!.refresh()
                    } catch (restore: Throwable) {
                        fail(restore)
                        return@Runnable
                    }
                    report("ERROR", "Configuration unavailable; native sizes restored")
                }
            )
        }
    }

    fun report(state: String?, detail: String?) {
        val value: String = state + ":" + detail
        if (value == lastReport) return
        lastReport = value
        HostStatus.reportFeature(context, "quick_panel", state, detail, BuildConfig.VERSION_CODE)
    }

    fun stopLegacy(error: Throwable?) {
        legacyFailed = true
        report("PARTIAL", "Legacy design unavailable; size controls remain active")
        HookEntry.log("QUICK_PANEL_LEGACY_DISABLED " + error)
    }

    fun fail(error: Throwable) {
        if (failed) return
        failed = true
        enabled = false
        for (h in handles) try {
            h!!.unhook()
        } catch (ignored: Throwable) {}
        stopWorker()
        main.post(
            Runnable {
                try {
                    preview?.dispose()
                    if (adapter != null) adapter!!.close()
                } catch (ignored: Throwable) {}
                report(
                    if (
                        error is ReflectiveOperationException ||
                            error is UnsupportedOperationException
                    )
                        "UNSUPPORTED"
                    else "ERROR",
                    "Quick Panel stopped: ${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                )
            }
        )
        HookEntry.log("QUICK_PANEL_DISABLED " + error)
    }
}
