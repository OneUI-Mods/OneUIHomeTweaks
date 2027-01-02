package net.ryuya_dev.oneuihometweaks

import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.ImageView
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.function.Supplier
import kotlin.concurrent.Volatile
import kotlin.math.log

/* Samsung 標準の音量ダイアログだけに設定を適用し、共通リソースは変更しない。 */
class VolumeHooks {
    @Volatile private var mode: Int = 0
    @Volatile private var failed: Boolean = false
    @Volatile private var retired = false
    private var failureDetail: String = "Volume hook stopped"
    private var context: Context? = null
    private var main: Handler? = null
    @Volatile private var requestRefresh: (() -> Unit)? = null
    private var stopObserving: (() -> Unit)? = null
    private var panel: WeakReference<Any?> = WeakReference<Any?>(null)
    private var recreate: Method? = null
    private var lightPreset: Int = 0
    private var darkPreset: Int = 0
    private var lastBlur: String = ""
    private val volumeStar = VolumeStarHooks { requestRefresh?.invoke() }

    @Throws(Exception::class)
    fun install(app: Context, loader: ClassLoader?) {
        context = app
        main = Handler(Looper.getMainLooper())
        val dependency =
            DexSymbols.findClass("com.android.systemui.volume.VolumeDependency", false, loader)
        val panelClass =
            DexSymbols.findClass("com.android.systemui.volume.VolumePanelImpl", false, loader)
        val window =
            DexSymbols.findClass(
                "com.android.systemui.volume.view.standard.VolumePanelWindow",
                false,
                loader,
            )
        val expanded =
            DexSymbols.findClass(
                "com.android.systemui.volume.view.expand.VolumePanelExpandWindow",
                false,
                loader,
            )
        val blur =
            DexSymbols.findClass("com.android.systemui.volume.util.BlurEffect", false, loader)
        val colors =
            DexSymbols.findClass("com.android.systemui.volume.util.ColorUtils", false, loader)
        val sem = DexSymbols.findClass("android.view.SemBlurInfo")
        lightPreset = sem.compatibleField("BLUR_UI_MEDIUM_ULTRA_THIN_LIGHT").getInt(null)
        darkPreset = sem.compatibleField("BLUR_UI_MEDIUM_ULTRA_THIN_DARK").getInt(null)
        check(lightPreset != darkPreset) { "Ambiguous Samsung blur presets" }
        check(
            !(!Dialog::class.java.isAssignableFrom(window) ||
                !Dialog::class.java.isAssignableFrom(expanded))
        ) {
            "Volume window signature changed"
        }
        recreate = panelClass.compatibleDeclaredMethod("recreateVolumePanelForNewConfig")
        // 検証済みのコンストラクターで依存先の参照がインライン展開されないようにする。
        for (target in arrayOf<Class<*>?>(window, expanded)) for (constructor in
            target!!.getDeclaredConstructors()) check(ModernHook.deoptimize(constructor)) {
            "Failed to deoptimize volume constructor"
        }
        DexEvidence.deoptimizeVolumeCalls(app.applicationInfo.sourceDir, loader)
        volumeStar.install(app, loader, lightPreset, darkPreset)
        ModernHook.hookMethod(
            dependency.compatibleDeclaredMethod("get", Class::class.java),
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    val patternPrefix0 =
                        failed || mode == 0 || p.hasThrowable() || p.args[0] !== Context::class.java
                    val original = if (!patternPrefix0) p.getResult() as? Context else null
                    if (patternPrefix0 || original == null) return
                    try {
                        var target: Boolean = false
                        for (frame in Thread.currentThread().getStackTrace()) {
                            val n = frame.getClassName()
                            if (
                                (n ==
                                    "com.android.systemui.volume.view.standard.VolumePanelWindow" ||
                                    n ==
                                        "com.android.systemui.volume.view.expand.VolumePanelExpandWindow") &&
                                    frame.getMethodName() == "<init>"
                            ) {
                                target = true
                                break
                            }
                        }
                        if (!target) return
                        val cfg = Configuration(original.getResources().getConfiguration())
                        cfg.uiMode =
                            ((cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                                (if (mode == 2) Configuration.UI_MODE_NIGHT_YES
                                else Configuration.UI_MODE_NIGHT_NO))
                        val configured = original.createConfigurationContext(cfg)
                        val themed = ContextThemeWrapper(configured, 0)
                        themed.getTheme().setTo(original.getTheme())
                        themed.getTheme().rebase()
                        p.setResult(themed)
                        HookEntry.log("VOLUME_CONTEXT mode=" + mode)
                    } catch (t: Throwable) {
                        disable(t)
                    }
                }
            },
        )
        ModernHook.hookAllConstructors(
            panelClass,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (!p.hasThrowable()) p.thisObject?.let {
                        panel = WeakReference(it)
                        SystemUiLiveObjects.remember("volume-panel", it)
                    }
                }
            },
        )
        ModernHook.hookMethod(
            blur.compatibleDeclaredMethod(
                "setRealTimeBlur",
                View::class.java,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            ),
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    run {
                        val patternPrefix1 = failed || mode == 0
                        val view = if (!patternPrefix1) p.args[0] as? View else null
                        if (patternPrefix1 || view == null || !volumeView(view)) return
                    }
                    try {
                        p.args[3] = selectedPreset()
                    } catch (t: Throwable) {
                        disable(t)
                    }
                }
            },
        )
        ModernHook.hookMethod(
            blur.compatibleDeclaredMethod(
                "setCapturedBlur",
                ImageView::class.java,
                Int::class.javaPrimitiveType,
                Supplier::class.java,
            ),
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    run {
                        val patternPrefix2 = failed || mode == 0
                        val view = if (!patternPrefix2) p.args[0] as? View else null
                        if (patternPrefix2 || view == null || !volumeView(view)) return
                    }
                    try {
                        p.args[1] = selectedPreset()
                    } catch (t: Throwable) {
                        disable(t)
                    }
                }
            },
        )
        val foreground =
            java.util.Set.of<String?>(
                "volume_icon_color",
                "volume_icon_caption_color",
                "volume_icon_muted_color",
                "volume_icon_setting_color",
                "volume_detail_icon_color",
                "volume_panel_bluetooth_device_icon_color",
                "volume_panel_title_color",
                "volume_panel_status_message_color",
                "volume_panel_fg_color",
            )
        ModernHook.hookMethod(
            colors.compatibleDeclaredMethod(
                "getSingleColorStateList",
                Int::class.javaPrimitiveType,
                Context::class.java,
            ),
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    val patternPrefix3 = failed || mode == 0 || p.hasThrowable()
                    val original = if (!patternPrefix3) p.getResult() as? ColorStateList else null
                    if (patternPrefix3 || original == null) return
                    try {
                        val ctx: Context? = p.args[1] as Context?
                        val resId = p.args[0] as Int
                        if (
                            (resId ushr 24) == 0 || (resId ushr 24) == 0xff ||
                                ctx!!.getDisplay() == null ||
                                ctx!!.getDisplay().getDisplayId() != 0 ||
                                !foreground.contains(
                                    ctx!!.getResources().getResourceEntryName(resId)
                                )
                        )
                            return
                        val rgb: Int = if (mode == 1) 0x00252525 else 0x00f5f5f5
                        p.setResult(
                            ColorStateList.valueOf(
                                (original.getDefaultColor() and -0x1000000) or rgb
                            )
                        )
                    } catch (t: Throwable) {
                        disable(t)
                    }
                }
            },
        )
        val worker = BackgroundExecutors.serial("OneUiVolumeConfig")
        fun requestRead() {
            if (!retired && !failed) runCatching { worker.execute { refresh() } }
        }
        requestRefresh = ::requestRead
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) = requestRead()
        }
        val unlocked = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent) {
                if (Intent.ACTION_USER_UNLOCKED == intent.action) requestRead()
            }
        }
        stopObserving = {
            worker.shutdown()
            requestRefresh = null
            runCatching { app.contentResolver.unregisterContentObserver(observer) }
            runCatching { app.unregisterReceiver(unlocked) }
        }
        ModernHook.onGenerationRetired {
            retired = true
            stopObserving?.invoke()
            if (mode != 0) {
                mode = 0
                volumeStar.setMode(0)
                panel.get()?.let { recreate?.invoke(it) }
            }
        }
        ModernHook.afterGenerationActivation {
            if (retired || failed) {
                worker.shutdown()
                return@afterGenerationActivation
            }
            try {
                val current = SystemUiLiveObjects.find("volume-panel")
                if (panelClass.isInstance(current)) panel = WeakReference(current)
                app.contentResolver.registerContentObserver(ConfigProvider.URI!!, false, observer)
                app.registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), Context.RECEIVER_NOT_EXPORTED)
                requestRead()
            } catch (error: Throwable) {
                disable(error)
            }
        }
        HookEntry.log("VOLUME_HOOK_READY native context + native recreate")
    }

    private fun volumeView(view: View): Boolean {
        if (view.getDisplay() == null || view.getDisplay().getDisplayId() != 0) return false
        var current: View? = view
        while (current != null) {
            val name = current.javaClass.compatibleName()
            if (
                name == "com.android.systemui.volume.view.standard.VolumePanelView" ||
                    name == "com.android.systemui.volume.view.expand.VolumePanelExpandView"
            )
                return true
            val parent = current.getParent()
            current = if (parent is View) parent as View? else null
        }
        return false
    }

    private fun selectedPreset(): Int {
        val preset: Int = if (mode == 1) lightPreset else darkPreset
        val report: String = "VOLUME_BLUR mode=" + mode + " preset=" + preset
        if (report != lastBlur) {
            lastBlur = report
            HookEntry.log(report)
        }
        return preset
    }

    private fun refresh() {
        if (retired) return
        if (failed) {
            HostStatus.report(context, "ERROR", failureDetail)
            return
        }
        try {
            context!!
                .getContentResolver()
                .query(ConfigProvider.URI!!, null, null, null, null)
                .use { c ->
                    check(!(c == null || !c.moveToFirst())) { "No configuration" }
                    val enabled: Boolean =
                        c.getInt(c.getColumnIndexOrThrow("enabled")) != 0 &&
                            c.getInt(c.getColumnIndexOrThrow("systemui_enabled")) != 0
                    var next: Int = if (enabled) c.getInt(c.getColumnIndexOrThrow("volume")) else 0
                    if (next < 0 || next > 2) next = 0
                    val selected: Int = next
                    main!!.post(
                        Runnable {
                            if (retired || failed) return@Runnable
                            if (mode == selected) {
                                reportMode(enabled)
                                return@Runnable
                            }
                            mode = selected
                            volumeStar.setMode(selected)
                            try {
                                val current = panel.get()
                                if (current != null) recreate!!.invoke(current)
                                reportMode(enabled)
                            } catch (t: Throwable) {
                                disable(t)
                            }
                        }
                    )
                }
        } catch (t: Throwable) {
            main!!.post(
                Runnable {
                    if (retired || failed) return@Runnable
                    val restore: Boolean = mode != 0
                    mode = 0
                    volumeStar.setMode(0)
                    try {
                        val current = panel.get()
                        if (restore && current != null) recreate!!.invoke(current)
                    } catch (error: Throwable) {
                        disable(error)
                        return@Runnable
                    }
                    // 初回解除前はプロバイダーを利用できない場合がある。監視を継続し、解除時や設定画面を開いたときに再試行する。
                    HostStatus.report(
                        context,
                        "ERROR",
                        ("Volume configuration unavailable; native mode; retries on unlock/config" +
                            " notification: " +
                            t.javaClass.getSimpleName()),
                    )
                    HookEntry.log("VOLUME_CONFIG_UNAVAILABLE " + t)
                }
            )
        }
    }

    private fun reportMode(enabled: Boolean) {
        val failure = if (enabled) volumeStar.failure() else null
        val state = when {
            !enabled -> "OFF"
            failure != null -> "ERROR"
            else -> "ACTIVE"
        }
        HostStatus.report(context, state, failure ?: "Volume mode=$mode")
    }

    private fun disable(t: Throwable) {
        val restore: Boolean = !failed
        failed = true
        stopObserving?.invoke()
        failureDetail = "Volume: " + t.javaClass.getSimpleName()
        mode = 0
        volumeStar.setMode(0)
        HostStatus.report(context, "ERROR", failureDetail)
        HookEntry.log("VOLUME_DISABLED " + t)
        if (restore && main != null)
            main!!.post(
                Runnable {
                    try {
                        val current = panel.get()
                        if (current != null) recreate!!.invoke(current)
                    } catch (restoreError: Throwable) {
                        HookEntry.log(
                            "VOLUME_NATIVE_RESTORE_ERROR " + restoreError.javaClass.getSimpleName()
                        )
                    }
                }
            )
    }
}
