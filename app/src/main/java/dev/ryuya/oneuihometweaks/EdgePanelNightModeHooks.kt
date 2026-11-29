package dev.ryuya.oneuihometweaks

import android.app.Application
import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Looper
import android.view.Display
import dev.ryuya.oneuihometweaks.compat.DexSymbols
import dev.ryuya.oneuihometweaks.compat.compatibleDeclaredField
import dev.ryuya.oneuihometweaks.compat.compatibleDeclaredMethod
import java.lang.reflect.Modifier
import java.util.WeakHashMap

internal object EdgePanelNightModeHooks {
    fun install(app: Application, loader: ClassLoader) {
        val sdk = Build.VERSION.SDK_INT
        if (sdk != 37 || !HookCompatibility.matchesClockBuild(sdk, Build.DISPLAY)) return
        try {
            @Suppress("DEPRECATION")
            val version = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
            if (!HookCompatibility.matchesLauncherVersion(sdk, version)) return

            val service = DexSymbols.findClass(
                "com.samsung.app.honeyspace.edge.edgepanel.app.CocktailBarService", loader,
            )
            val observer = service.compatibleDeclaredField("configurationObserver").type
            val classifier = observer.compatibleDeclaredMethod("a", observer, Configuration::class.java)
            val context = observer.compatibleDeclaredMethod("b")
            val configEvent = DexSymbols.findClass("ln.a", loader)
            val callback = DexSymbols.findClass("fn.n", loader)
            val configurationChanged = callback.compatibleDeclaredMethod("onConfigurationChanged", Configuration::class.java)
            check(Modifier.isStatic(classifier.modifiers) && classifier.returnType.isAssignableFrom(configEvent))
            check(context.returnType == Context::class.java && ComponentCallbacks::class.java.isAssignableFrom(callback))
            val boolean = Boolean::class.javaPrimitiveType!!
            val event = configEvent.getDeclaredConstructor(Configuration::class.java, boolean, boolean, boolean, boolean, boolean)
            val isSkip = configEvent.compatibleDeclaredField("b")
            val isInit = configEvent.compatibleDeclaredField("c")
            val isRemake = configEvent.compatibleDeclaredField("d")
            val isOrientationChanged = configEvent.compatibleDeclaredField("e")
            val isNightChanged = configEvent.compatibleDeclaredField("f")
            check(listOf(isSkip, isInit, isRemake, isOrientationChanged, isNightChanged).all { it.type == boolean })
            val initialConfiguration = Configuration(app.resources.configuration)
            val configurations = WeakHashMap<Any, Configuration>()
            val main = Looper.getMainLooper()

            ModernHook.aroundMethod(classifier) { chain ->
                val result = chain.proceed()
                if (Looper.myLooper() !== main) return@aroundMethod result
                val owner = chain.args[0] ?: return@aroundMethod result
                val current = chain.args[1] as Configuration
                val previous = configurations.put(owner, Configuration(current)) ?: initialConfiguration
                if (previous.diff(current) != ActivityInfo.CONFIG_UI_MODE ||
                    (previous.uiMode xor current.uiMode) != Configuration.UI_MODE_NIGHT_MASK ||
                    !configEvent.isInstance(result) || isSkip.getBoolean(result) ||
                    !isInit.getBoolean(result) || !isRemake.getBoolean(result) ||
                    isOrientationChanged.getBoolean(result) || !isNightChanged.getBoolean(result) ||
                    (context.invoke(owner) as Context).display?.displayId != Display.DEFAULT_DISPLAY
                ) return@aroundMethod result

                // Samsung already refreshes panel views in place for an isRemake event. Keep
                // that path for a colors-only change, without stopping the window's service.
                event.newInstance(current, false, true, true, false, false).also {
                    HookEntry.log("EDGE_PANEL_THEME_REBUILT_IN_PLACE")
                }
            }
            ModernHook.deoptimize(configurationChanged)
            HookEntry.log("EDGE_PANEL_THEME_REFRESH_READY")
        } catch (error: Exception) {
            HookEntry.log("EDGE_PANEL_THEME_REFRESH_UNAVAILABLE " + error.javaClass.simpleName)
        }
    }
}
