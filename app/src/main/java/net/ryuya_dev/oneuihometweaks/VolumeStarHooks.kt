package net.ryuya_dev.oneuihometweaks

import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.view.View
import net.ryuya_dev.oneuihometweaks.compat.DexKitConfig
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache
import java.lang.Boolean as JavaBoolean
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.Arrays
import java.util.HashSet
import java.util.function.Supplier
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmStatic
import kotlin.math.log
import kotlin.math.max

/** 元の設定のコピーとアセットの同一性を検証し、テーマ別に一件ずつ保持する。 */
internal class VolumeThemeCache<C : Any, T : Any> {
    private class Entry<C, T>(val assets: Any, val configuration: C, val value: T)

    @Volatile private var light: Entry<C, T>? = null
    @Volatile private var dark: Entry<C, T>? = null

    fun get(mode: Int, assets: Any, configuration: C): T? {
        val entry = if (mode == 1) light else if (mode == 2) dark else null
        return if (entry != null && entry.assets === assets && entry.configuration == configuration)
            entry.value else null
    }

    fun clear() {
        light = null
        dark = null
    }

    fun put(mode: Int, assets: Any, configuration: C, value: T) {
        val entry = Entry(assets, configuration, value)
        if (mode == 1) light = entry else if (mode == 2) dark = entry
    }
}

/* SystemUI 内で動的に読み込まれる Sound Assistant のパネルだけを扱う。 */
class VolumeStarHooks(private val onReady: () -> Unit) {
    @Volatile private var pluginLoader: ClassLoader? = null
    private val blurDepth: ThreadLocal<Int?>? = ThreadLocal.withInitial<Int?>(Supplier { 0 })
    private val installed: MutableList<ModernHook.Handle?> = ArrayList<ModernHook.Handle?>()
    @Volatile private var mode: Int = 0
    private var lightPreset: Int = 0
    private var darkPreset: Int = 0
    @Volatile private var failureDetail: String? = null
    private val failed: Boolean get() = failureDetail != null
    private var hostContext: Context? = null
    @Volatile private var plugin: WeakReference<Any?> = WeakReference<Any?>(null)
    @Volatile private var reconfigure: Method? = null
    @Volatile private var themes: VolumeThemeCache<Configuration, Context>? = null
    private var lastColor: String = ""
    private var lastBlur: String = ""

    @Throws(Exception::class)
    fun install(host: Context?, hostLoader: ClassLoader?, light: Int, dark: Int) {
        hostContext = host
        lightPreset = light
        darkPreset = dark
        val wrapper =
            Class.forName(
                "com.samsung.systemui.splugins.SPluginInstanceManager\$PluginContextWrapper",
                false,
                hostLoader,
            )
        val constructor =
            wrapper.getDeclaredConstructor(Context::class.java, ClassLoader::class.java)
        val handler =
            Class.forName(
                "com.samsung.systemui.splugins.SPluginInstanceManager\$PluginHandler",
                false,
                hostLoader,
            )
        val load = handler.getDeclaredMethod("handleLoadPlugin", ComponentName::class.java)
        check(ModernHook.deoptimize(load)) { "Failed to deoptimize plugin loader" }
        ModernHook.hookMethod(
            constructor,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (p.hasThrowable()) return
                    val ctx = p.args[0] as? Context ?: return
                    if (ctx.packageName != PACKAGE) return
                    val loader = p.args[1] as? ClassLoader ?: return
                    if (loader !== pluginLoader) {
                        SystemUiLiveObjects.remember("volumestar-context", ctx)
                        SystemUiLiveObjects.remember("volumestar-loader", loader)
                    }
                    bindPlugin(ctx, loader)
                }
            },
        )
        val existing = SystemUiLiveObjects.find("volumestar-context") as? Context
        val existingLoader = SystemUiLiveObjects.find("volumestar-loader") as? ClassLoader
        if (existing != null && existingLoader != null) {
            bindPlugin(existing, existingLoader)
            val current = SystemUiLiveObjects.find("volumestar-panel")
            if (current != null && current.javaClass.classLoader === pluginLoader) {
                plugin = WeakReference(current)
            }
        }
    }

    @Synchronized
    private fun bindPlugin(ctx: Context, loader: ClassLoader) {
        themes?.clear()
        if (loader === pluginLoader) return
        // SystemUI の再起動なしにプラグインが入れ替わる場合がある。
        pluginLoader = loader
        themes = null
        installed.forEach { it?.unhook() }
        installed.clear()
        plugin = WeakReference(null)
        reconfigure = null
        failureDetail = null
        DiscoveryRetryRunner.feature("VOLUMESTAR", onFailure = { fail(it, loader) }) {
            synchronized(this) {
                if (loader !== pluginLoader) return@feature false
                attach(ctx, loader)
                true
            }
        }
    }

    @Throws(Exception::class)
    private fun attach(ctx: Context, loader: ClassLoader?) {
        val impl = Class.forName("com.samsung.systemui.volumestar.VolumeStarImpl", false, loader)
        val dependency =
            Class.forName(
                "com.samsung.systemui.splugins.volume.VolumeStarDependency",
                false,
                loader,
            )
        val init =
            impl.getDeclaredMethod("init", Context::class.java, Context::class.java, dependency)
        reconfigure = impl.getDeclaredMethod("onConfigurationChanged")
        reconfigure!!.setAccessible(true)
        val proof =
            DexRuntimeCache.query(ctx.applicationInfo.sourceDir, DexKitConfig.VOLUMESTAR_RULE) { bridge ->
                val palettes =
                    bridge
                        .findClass { matcher { usingStrings("ColorThemeWrapper") } }
                        .filter { c -> c.methods.any { "ColorThemeWrapper" in it.usingStrings } }
                val bars =
                    bridge
                        .findClass { matcher { usingStrings("BarColorModel(progressColor=") } }
                        .filter { c ->
                            c.methods.any { "BarColorModel(progressColor=" in it.usingStrings }
                        }
                val blurMethods =
                    bridge
                        .findMethod {
                            matcher {
                                invokeMethods {
                                    add {
                                        declaredClass("android.view.SemBlurInfo\$Builder")
                                        name("setColorCurvePreset")
                                    }
                                }
                            }
                        }
                        .filter { method ->
                            method.invokes.any { ref ->
                                VolumeStarDexContract.isBlurCall(
                                    "L" + ref.className.replace('.', '/') + ";",
                                    ref.name,
                                ) {
                                    method.paramTypeNames.map { "L" + it.replace('.', '/') + ";" }
                                }
                            }
                        }
                val blurTypes = blurMethods.map { it.className }.toSet()
                check(palettes.size == 1 && blurTypes.isNotEmpty() && blurTypes.size <= 3) {
                    "VolumeStar palette/blur DEX contract changed"
                }
                check(bars.size <= 1) { "Ambiguous VolumeStar bar model" }
                val targets = blurTypes + palettes.map { it.name } + bars.map { it.name }
                val callers =
                    targets
                        .flatMap { target ->
                            bridge.findMethod {
                                matcher { invokeMethods { add { declaredClass(target) } } }
                            }
                        }
                        .filter { ".subscreen." !in it.className }
                linkedMapOf<String, String?>().apply {
                    put("palette", palettes.single().name)
                    put("bar", bars.singleOrNull()?.name)
                    DexRuntimeCache.putList(this, "blur", blurTypes.sorted())
                    DexRuntimeCache.putList(
                        this,
                        "callers",
                        callers.map { it.className + "#" + it.name }.distinct().sorted(),
                    )
                }
            }
        val palette = Class.forName(requireNotNull(proof["palette"]), false, loader)
        val blurTypes =
            DexRuntimeCache.list(proof, "blur").map { "L" + it.replace('.', '/') + ";" }.toSet()
        val ownerField =
            Arrays.stream<Field?>(impl.getDeclaredFields()).anyMatch { f: Field? ->
                f!!.getType() == palette
            }
        val colorMethods = ArrayList<Method?>()
        for (m in palette!!.getDeclaredMethods()) if (
            m.getReturnType() == Int::class.javaPrimitiveType &&
                m.getParameterCount() == 1 &&
                m.getParameterTypes()[0].isEnum()
        )
            colorMethods.add(m)
        check(!(!ownerField || colorMethods.size != 1)) { "VolumeStar color signature changed" }
        val color = colorMethods.get(0)
        val keys = HashSet<String?>()
        for (e in color!!.getParameterTypes()[0].getEnumConstants()) keys.add((e as Enum<*>).name)
        check(
            keys.containsAll(
                java.util.Set.of<String?>(
                    "PRIMARY",
                    "SECONDARY",
                    "BACKGROUND",
                    "ON_PRIMARY",
                    "ON_BACKGROUND",
                    "WARNING",
                )
            )
        ) {
            "VolumeStar color keys changed"
        }
        val colorIds = (COLORS.values + listOf(ON_PRIMARY_LIGHT, ON_PRIMARY_DARK)).associateWith { name ->
            ctx.resources.getIdentifier(name, "color", PACKAGE).also {
                check(it != 0) { "VolumeStar resource missing: $name" }
            }
        }
        val cache = VolumeThemeCache<Configuration, Context>()
        themes = cache

        // カバー画面を除き、難読化されたものを含む実際の呼び出し元の最適化を解除する。
        var barConstructor: Constructor<*>? = null
        val barName = proof["bar"]
        if (barName != null) {
            val bar = Class.forName(barName, false, loader)
            check(Parcelable::class.java.isAssignableFrom(bar)) {
                "VolumeStar bar model signature changed"
            }
            barConstructor =
                bar.getDeclaredConstructor(
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                )
        }
        val callers = DexEvidence.members(proof, loader)
        check(callers.isNotEmpty() && callers.size <= 192) { "VolumeStar deoptimization budget" }
        for (method in callers) check(ModernHook.deoptimize(method)) {
            "Failed to deoptimize VolumeStar caller"
        }

        if (barConstructor != null)
            installed.add(
                ModernHook.hookMethod(
                    barConstructor,
                    object : ModernHook.Callback() {
                        override fun beforeHookedMethod(p: ModernHook.Param) {
                            if (!failed && mode != 0) p.args[1] = mode == 2
                        }
                    },
                )
            )
        installed.add(
            ModernHook.aroundMethod(color) { chain ->
                val selected = mode
                if (failed || selected == 0 || themes !== cache) return@aroundMethod chain.proceed()
                val result = chain.proceed()
                if (failed || themes !== cache || mode != selected) return@aroundMethod result
                try {
                    val key = (chain.getArg(0) as Enum<*>).name
                    val name = if (key == "ON_PRIMARY") {
                        if (selected == 1) ON_PRIMARY_LIGHT else ON_PRIMARY_DARK
                    } else COLORS[key] ?: return@aroundMethod result
                    val resources = ctx.resources
                    val assets = resources.assets
                    val configuration = resources.configuration
                    val themed = cache.get(selected, assets, configuration) ?: run {
                        val original = Configuration(configuration)
                        val cfg = Configuration(original)
                        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            (if (selected == 1) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES)
                        ctx.createConfigurationContext(cfg).also { cache.put(selected, assets, original, it) }
                    }
                    val replacement = themed.getColor(colorIds.getValue(name))
                    val report = "VOLUMESTAR_COLOR mode=$selected"
                    if (report != lastColor) {
                        lastColor = report
                        HookEntry.log(report)
                    }
                    replacement
                } catch (t: Throwable) {
                    fail(t, loader)
                    result
                }
            }
        )
        for (descriptor in blurTypes) {
            val type = VolumeStarHooks.actual(descriptor!!, loader)
            for (m in type!!.getDeclaredMethods()) {
                val parameters = m.getParameterTypes()
                if (parameters.size == 0 || !View::class.java.isAssignableFrom(parameters[0]))
                    continue
                installed.add(
                    ModernHook.hookMethod(
                        m,
                        object : ModernHook.Callback() {
                            override fun beforeHookedMethod(p: ModernHook.Param) {
                                val view: View? = p.args[0] as View?
                                if (
                                    failed ||
                                        mode == 0 ||
                                        view == null ||
                                        view.getDisplay() == null ||
                                        view.getDisplay().getDisplayId() != 0
                                )
                                    return
                                blurDepth!!.set(blurDepth!!.get()!! + 1)
                                p.setObjectExtra("oneUiVolumeBlur", true)
                            }

                            override fun afterHookedMethod(p: ModernHook.Param) {
                                if (JavaBoolean.TRUE == p.getObjectExtra("oneUiVolumeBlur"))
                                    blurDepth!!.set(max(0, blurDepth!!.get()!! - 1))
                            }
                        },
                    )
                )
            }
        }
        val builder = Class.forName("android.view.SemBlurInfo\$Builder")
        installed.add(
            ModernHook.hookMethod(
                builder.getDeclaredMethod("setColorCurvePreset", Int::class.javaPrimitiveType),
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        if (failed || mode == 0 || blurDepth!!.get() == 0) return
                        p.args[0] = if (mode == 1) lightPreset else darkPreset
                        val report: String = "VOLUMESTAR_BLUR mode=" + mode + " preset=" + p.args[0]
                        if (report != lastBlur) {
                            lastBlur = report
                            HookEntry.log(report)
                        }
                    }
                },
            )
        )
        installed.add(
            ModernHook.hookMethod(
                init,
                object : ModernHook.Callback() {
                    override fun afterHookedMethod(p: ModernHook.Param) {
                        if (!p.hasThrowable() && pluginLoader === loader) {
                            plugin = WeakReference(p.thisObject)
                            p.thisObject?.let { SystemUiLiveObjects.remember("volumestar-panel", it) }
                        }
                    }
                },
            )
        )
        HookEntry.log("VOLUMESTAR_HOOK_READY callers=" + callers.size)
        onReady()
    }

    fun failure(): String? = failureDetail

    fun setMode(next: Int) {
        if (mode == next) return
        mode = next
        val loader = pluginLoader ?: return
        val current = plugin.get() ?: return
        val update = reconfigure ?: return
        if (failed || update.declaringClass.classLoader !== loader ||
            current.javaClass.classLoader !== loader) return
        try {
            update.invoke(current)
        } catch (t: Throwable) {
            fail(t, loader)
        }
    }

    @Synchronized
    private fun fail(t: Throwable, loader: ClassLoader?) {
        if (failed || loader !== pluginLoader) return
        val cause = t.cause ?: t
        val detail = "VolumeStar: ${cause.javaClass.simpleName}" +
            (cause.message?.let { ": $it" } ?: "")
        failureDetail = detail
        themes?.clear()
        themes = null
        val failedLoader = pluginLoader
        for (hook in installed) hook!!.unhook()
        installed.clear()
        HookEntry.log("VOLUMESTAR_DISABLED " + t)
        HostStatus.report(hostContext, "ERROR", detail)
        Handler(Looper.getMainLooper())
            .post(
                Runnable {
                    try {
                        val current = plugin.get()
                        if (pluginLoader === failedLoader && current != null) reconfigure?.invoke(current)
                    } catch (restore: Throwable) {
                        HookEntry.log(
                            "VOLUMESTAR_NATIVE_RESTORE_ERROR " + restore.javaClass.getSimpleName()
                        )
                    }
                }
            )
    }

    companion object {
        private const val PACKAGE: String = "com.samsung.android.soundassistant"
        private const val ON_PRIMARY_LIGHT = "volume_star_on_primary_color_black"
        private const val ON_PRIMARY_DARK = "volume_star_on_primary_color_white"
        private val COLORS = mapOf(
            "PRIMARY" to "volume_star_primary_color",
            "SECONDARY" to "volume_star_secondary_color",
            "BACKGROUND" to "volume_star_background_color",
            "ON_BACKGROUND" to "volume_star_on_background_color",
        )

        @JvmStatic
        @Throws(ClassNotFoundException::class)
        private fun actual(descriptor: String, loader: ClassLoader?): Class<*>? {
            return Class.forName(
                descriptor.substring(1, descriptor.length - 1).replace('/', '.'),
                false,
                loader,
            )
        }
    }
}
