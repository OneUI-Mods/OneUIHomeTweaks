package net.ryuya_dev.oneuihometweaks

import android.app.Activity
import android.os.Handler
import android.os.Trace
import android.view.View
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * ホーム画面が非表示になったあとの全面キャッシュ回収（CACHE_TRIM_ALL）と、
 * ホーム表示中・アニメーション終了後のアイドル状態での未使用GPUスクラッチ回収（CACHE_TRIM_RESOURCES）を
 * 行い、描画コンテキストやフォントキャッシュを維持したまま不要なGPUメモリを解放する。
 */
internal class LauncherGraphicsTrim private constructor(
    private val main: Handler,
    private val transitionsIdle: () -> Boolean,
    private val trimAllCaches: () -> Unit,
    private val trimScratchResources: () -> Unit,
) {
    private val started = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
    private var home = WeakReference<Activity>(null)
    private var available = true
    private var enabled = false
    private val trim = Runnable {
        val decor = home.get()?.window?.peekDecorView() ?: return@Runnable
        if (!enabled || !available || started.isNotEmpty() || decor.windowVisibility == View.VISIBLE ||
            !transitionsIdle()
        ) return@Runnable

        val traced = Trace.isEnabled()
        if (traced) Trace.beginSection("OneUI Home hidden graphics trim")
        try {
            trimAllCaches()
            val purged = NativeHeapPurge.purge()
            HookEntry.log("LAUNCHER_HIDDEN_GRAPHICS_TRIM heapPurged=$purged")
        } catch (error: ReflectiveOperationException) {
            available = false
            HookEntry.log("LAUNCHER_GRAPHICS_TRIM_FAILED " + error.javaClass.simpleName)
        } finally {
            if (traced) Trace.endSection()
        }
    }

    private val idleScratchTrim = Runnable {
        if (!enabled || !available || !transitionsIdle()) return@Runnable
        val traced = Trace.isEnabled()
        if (traced) Trace.beginSection("OneUI Home idle scratch trim")
        try {
            // アクティブなテクスチャやフォントキャッシュを残し、解放可能なGPUスクラッチ／ステンシルのみ回収する。
            trimScratchResources()
            val purged = NativeHeapPurge.purge()
            HookEntry.log("LAUNCHER_IDLE_SCRATCH_TRIM heapPurged=$purged")
        } catch (error: ReflectiveOperationException) {
            available = false
            HookEntry.log("LAUNCHER_IDLE_SCRATCH_TRIM_FAILED " + error.javaClass.simpleName)
        } finally {
            if (traced) Trace.endSection()
        }
    }

    fun resumedHome(activity: Activity) {
        home = WeakReference(activity)
        started(activity)
        scheduleIdleScratchTrim()
    }

    fun started(activity: Activity) {
        if (started.add(activity)) {
            main.removeCallbacks(trim)
            main.removeCallbacks(idleScratchTrim)
        }
    }

    fun stopped(activity: Activity, isHome: Boolean = false) {
        if (isHome && home.get() == null) {
            home = WeakReference(activity)
        }
        val removed = started.remove(activity)
        if (removed || isHome) {
            main.removeCallbacks(idleScratchTrim)
            scheduleIfHidden()
        }
    }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (value) {
            scheduleIfHidden()
            // ホットリロード時点でホーム表示中であっても、蓄積済みの解放可能GPUスクラッチを安全に回収する。
            scheduleIdleScratchTrim(INITIAL_SCRATCH_DELAY_MS)
        } else {
            main.removeCallbacks(trim)
            main.removeCallbacks(idleScratchTrim)
        }
    }

    private fun scheduleIfHidden() {
        if (enabled && available && started.isEmpty() && home.get() != null) {
            main.removeCallbacks(trim)
            main.postDelayed(trim, HIDDEN_DELAY_MS)
        }
    }

    private fun scheduleIdleScratchTrim(delayMs: Long = IDLE_SCRATCH_DELAY_MS) {
        if (enabled && available) {
            main.removeCallbacks(idleScratchTrim)
            main.postDelayed(idleScratchTrim, delayMs)
        }
    }

    fun destroyed(activity: Activity) {
        started.remove(activity)
        if (home.get() !== activity) return
        home.clear()
        main.removeCallbacks(trim)
        main.removeCallbacks(idleScratchTrim)
    }

    fun close() {
        main.removeCallbacks(trim)
        main.removeCallbacks(idleScratchTrim)
        started.clear()
        home.clear()
    }

    companion object {
        const val KEY = "home_graphics_trim"
        private const val HIDDEN_DELAY_MS = 12_000L
        private const val IDLE_SCRATCH_DELAY_MS = 15_000L
        private const val INITIAL_SCRATCH_DELAY_MS = 5_000L

        fun create(main: Handler, loader: ClassLoader?, transitionsIdle: () -> Boolean): LauncherGraphicsTrim? =
            try {
                val renderer = DexSymbols.findClass("android.graphics.HardwareRenderer", loader)
                val trim = renderer.compatibleDeclaredMethod("trimCaches", Int::class.javaPrimitiveType)
                // 描画コンテキストを維持したまま、非表示時は全キャッシュ、表示中アイドル時は未使用スクラッチのみ解放する。
                val allCaches = renderer.compatibleDeclaredField("CACHE_TRIM_ALL").getInt(null)
                val scratchResources =
                    runCatching {
                        renderer.compatibleDeclaredField("CACHE_TRIM_RESOURCES").getInt(null)
                    }.getOrDefault(allCaches)
                LauncherGraphicsTrim(
                    main = main,
                    transitionsIdle = transitionsIdle,
                    trimAllCaches = { trim.invoke(null, allCaches) },
                    trimScratchResources = { trim.invoke(null, scratchResources) },
                )
            } catch (error: Exception) {
                HookEntry.log("LAUNCHER_GRAPHICS_TRIM_UNAVAILABLE " + error.javaClass.simpleName)
                null
            }
    }
}
