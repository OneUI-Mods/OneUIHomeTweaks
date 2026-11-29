package dev.ryuya.oneuihometweaks

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import dev.ryuya.oneuihometweaks.compat.DexSymbols
import dev.ryuya.oneuihometweaks.compat.compatibleDeclaredMethod
import dev.ryuya.oneuihometweaks.compat.compatibleMethod
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.WeakHashMap

internal class SoundPlaybackSettingsHook {
    private val screens = WeakHashMap<Any, WeakReference<Any>>()
    private var dialog: AppPlaybackDialog? = null
    private var reconnect: ((Any) -> Unit)? = null
    private var remove: ((Any) -> Unit)? = null

    fun install(app: Application, loader: ClassLoader): Boolean = runCatching {
        check(app.checkSelfPermission("android.permission.MANAGE_APP_OPS_MODES") ==
            PackageManager.PERMISSION_GRANTED)
        val sound = DexSymbols.findClass("com.samsung.android.settings.asbase.audio.SoundSettings", loader)
        val preference = DexSymbols.findClass("androidx.preference.Preference", loader)
        val group = DexSymbols.findClass("androidx.preference.PreferenceGroup", loader)
        val click = DexSymbols.findClass("androidx.preference.Preference\$OnPreferenceClickListener", loader)
        val platform = AppPlaybackOps(app)
        val getActivity = sound.compatibleMethod("getActivity")
        val getScreen = sound.compatibleMethod("getPreferenceScreen")
        val find = group.compatibleMethod("findPreference", CharSequence::class.java)
        val add = group.compatibleMethod("addPreference", preference)
        val removePreference = group.compatibleMethod("removePreference", preference)
        val constructor = preference.getConstructor(Context::class.java)
        val setKey = preference.compatibleMethod("setKey", String::class.java)
        val setTitle = preference.compatibleMethod("setTitle", CharSequence::class.java)
        val setSummary = preference.compatibleMethod("setSummary", CharSequence::class.java)
        val getOrder = preference.compatibleMethod("getOrder")
        val setOrder = preference.compatibleMethod("setOrder", Int::class.javaPrimitiveType)
        val setPersistent = preference.compatibleMethod("setPersistent", Boolean::class.javaPrimitiveType)
        val listen = preference.compatibleMethod("setOnPreferenceClickListener", click)

        remove = { screen -> find.invoke(screen, KEY)?.let { removePreference.invoke(screen, it) } }
        reconnect = attach@{ fragment ->
            if (!sound.isInstance(fragment)) return@attach
            val activity = getActivity.invoke(fragment) as? Activity ?: return@attach
            val screen = getScreen.invoke(fragment) ?: return@attach
            if (find.invoke(screen, KEY) != null) return@attach
            val strings = activity.createPackageContext(BuildConfig.APPLICATION_ID, 0)
            val item = constructor.newInstance(activity)
            setKey.invoke(item, KEY)
            setTitle.invoke(item, strings.getText(R.string.app_playback_title))
            setSummary.invoke(item, strings.getText(R.string.app_playback_summary))
            setPersistent.invoke(item, false)
            val anchor = find.invoke(screen, "multi_sound") ?: find.invoke(screen, "sound_effect")
            val order = anchor?.let { getOrder.invoke(it) as Int }
            if (order != null && order < Int.MAX_VALUE) setOrder.invoke(item, order + 1)
            val listener = Proxy.newProxyInstance(click.classLoader, arrayOf(click)) { proxy, method, args ->
                when (method.name) {
                    "onPreferenceClick" -> {
                        runCatching {
                            dialog?.close()
                            dialog = AppPlaybackDialog(activity, strings, platform).also { it.show() }
                        }.onFailure { HookEntry.log("APP_PLAYBACK_DIALOG ${it.javaClass.simpleName}") }
                        true
                    }
                    "toString" -> KEY
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.firstOrNull()
                    else -> null
                }
            }
            listen.invoke(item, listener)
            check(add.invoke(screen, item) == true)
            screens[fragment] = WeakReference(screen)
        }
        val resume = sound.compatibleDeclaredMethod("onResume")
        val pause = sound.compatibleDeclaredMethod("onPause")
        ModernHook.hookMethod(resume, object : ModernHook.Callback() {
            override fun afterHookedMethod(call: ModernHook.Param) {
                if (!call.hasThrowable()) attach(call.thisObject)
            }
        })
        ModernHook.hookMethod(pause, object : ModernHook.Callback() {
            override fun afterHookedMethod(call: ModernHook.Param) {
                dialog?.close()
                dialog = null
            }
        })
        ModernHook.deoptimize(resume)
        ModernHook.deoptimize(pause)
    }.onFailure { HookEntry.log("APP_PLAYBACK_SETTINGS ${it.javaClass.simpleName}") }.isSuccess

    fun liveFragments(): Array<WeakReference<Any>> = screens.keys.map(::WeakReference).toTypedArray()

    fun reattach(state: Array<*>) {
        for (entry in state) attach((entry as? WeakReference<*>)?.get())
    }

    private fun attach(fragment: Any?) {
        if (fragment == null) return
        runCatching { reconnect?.invoke(fragment) }
            .onFailure { HookEntry.log("APP_PLAYBACK_ATTACH ${it.javaClass.simpleName}") }
    }

    fun close() {
        dialog?.close()
        dialog = null
        for (ref in screens.values) {
            runCatching { ref.get()?.let { remove?.invoke(it) } }
                .onFailure { HookEntry.log("APP_PLAYBACK_RETIRE ${it.javaClass.simpleName}") }
        }
        screens.clear()
        reconnect = null
        remove = null
    }

    private companion object {
        const val KEY = "oneui_mods_app_playback"
    }
}
