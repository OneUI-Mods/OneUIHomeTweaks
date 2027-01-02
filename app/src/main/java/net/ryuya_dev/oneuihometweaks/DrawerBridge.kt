package net.ryuya_dev.oneuihometweaks

import android.graphics.Color
import android.view.View
import android.view.View.OnAttachStateChangeListener
import dev.ryuya.xposedkit.snapshotKeys
import dev.ryuya.xposedkit.snapshotPairs
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.reflect.Method
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.jvm.JvmField

internal fun needsDrawerColor(wantsOverride: Boolean, applied: Int?): Boolean =
    wantsOverride || applied != null

/* アプリ一覧のラベルだけを純正の色設定 API で変更する。 */
class DrawerBridge {
    private var mode: Int = ColorPolicy.OFF
    private var active: Boolean = false
    private var setColor: Method? = null
    private var getColor: Method? = null
    private val views: MutableMap<View?, DrawerBridge.Saved?> =
        WeakHashMap<View?, DrawerBridge.Saved?>()

    @Throws(Exception::class)
    fun install(loader: ClassLoader?) {
        val icon =
            DexSymbols.findClass("com.honeyspace.ui.common.iconview.IconViewImpl", false, loader)
        val style =
            DexSymbols.findClass("com.honeyspace.sdk.source.entity.ItemStyle", false, loader)
        setColor = icon.compatibleMethod("setCustomLabelColor", Int::class.javaObjectType)
        getColor = icon.compatibleMethod("getCustomLabelColor")
        ModernHook.aroundAllConstructors(icon) { chain ->
            val result = chain.proceed()
            watch(chain.thisObject as View)
            result
        }
        ModernHook.aroundMethod(icon.compatibleMethod("setItemStyle", style)) { chain ->
            val result = chain.proceed()
            apply(chain.thisObject as View)
            result
        }
        HookEntry.log("DRAWER_HOOK_READY native custom-label API")
    }

    private val attachment = object : OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) { apply(view) }
        override fun onViewDetachedFromWindow(view: View) = Unit
    }

    private fun watch(view: View) {
        if (views.containsKey(view)) return
        views[view] = Saved()
        view.addOnAttachStateChangeListener(attachment)
    }

    internal fun stateForReload(): Array<WeakReference<View>> =
        views.snapshotKeys().filterNotNull().map { WeakReference(it) }.toTypedArray()

    internal fun reconnect(state: Any?) {
        for (value in (state as? Array<*>).orEmpty()) {
            ((value as? WeakReference<*>)?.get() as? View)?.let(::watch)
        }
    }

    internal fun closeForReload() {
        active = false
        for ((view, saved) in views.snapshotPairs()) {
            if (view == null) continue
            view.removeOnAttachStateChangeListener(attachment)
            if (saved?.applied != null) runCatching {
                if (getColor?.invoke(view) == saved.applied) setColor?.invoke(view, saved.original)
            }
        }
        views.clear()
    }

    fun setMode(mode: Int, active: Boolean) {
        this.mode = mode
        this.active = active
        for (view in views.snapshotKeys()) if (view != null) apply(view)
    }

    private fun drawer(view: View): Boolean {
        var parent = view.getParent()
        while (parent is View) {
            val name = parent.javaClass.compatibleName()
            if (
                name.startsWith("com.honeyspace.ui.honeypots.applist.presentation.") ||
                    name.startsWith("com.honeyspace.ui.honeypots.verticalapplist.presentation.")
            )
                return true
            parent = parent.getParent()
        }
        return false
    }

    private fun apply(view: View) {
        if (!view.isAttachedToWindow()) return
        try {
            var saved = views.get(view)
            if (saved == null) {
                watch(view)
                saved = requireNotNull(views[view])
            }
            val wantsOverride = active && (mode == ColorPolicy.BLACK || mode == ColorPolicy.WHITE)
            if (!needsDrawerColor(wantsOverride, saved.applied)) return
            val desired = if (wantsOverride && drawer(view)) {
                if (mode == ColorPolicy.BLACK) Color.BLACK else Color.WHITE
            } else null
            if (desired == null && saved.applied == null) return
            val current: Int? = getColor!!.invoke(view) as Int?
            if (desired != null) {
                if (saved.applied == null || current != saved.applied) saved.original = current
                setColor!!.invoke(view, desired)
                saved.applied = desired
            } else if (saved.applied != null) {
                if (current == saved.applied) setColor!!.invoke(view, saved.original)
                saved.applied = null
            }
        } catch (t: Throwable) {
            HookEntry.log("DRAWER_ERROR " + t.javaClass.getSimpleName())
        }
    }

    private class Saved {
        @JvmField var original: Int? = null
        @JvmField var applied: Int? = null
    }
}
