package net.ryuya_dev.oneuihometweaks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Build
import android.os.Looper
import android.view.Display
import android.view.View
import android.os.SystemClock
import dev.ryuya.xposedkit.snapshotPairs
import java.util.WeakHashMap
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache
import java.lang.reflect.Modifier

/** 認証完了後のホーム遷移の見た目を調整する。 */
internal class HomeUnlockMotion {
    private data class Pending(
        val generation: UnlockLogicRuntime.Generation, val duration: Long, val expires: Long,
    )
    private val pending = WeakHashMap<View, Pending>()
    @Volatile private var enabled = false
    private var active: HomeUnlockReveal? = null
    private var wallpaper: HomeUnlockWallpaper? = null
    private var stockWallpaper: Android16UnlockWallpaper? = null
    private var reported = false

    internal fun idleForHotReload(): Boolean {
        val now = SystemClock.uptimeMillis()
        for ((view, entry) in pending.snapshotPairs()) {
            if (entry.expires <= now) pending.remove(view)
        }
        return active == null && pending.isEmpty() && stockWallpaper?.idle() != false
    }

    fun configure(value: Boolean) {
        if (enabled != value) HookEntry.log("HOME_UNLOCK_MOTION_CONFIG enabled=$value")
        enabled = value
        if (!value) {
            pending.clear()
            active?.finish()
            wallpaper?.stop()
        }
    }

    fun install(loader: ClassLoader, apk: String, proof: Map<String, String?>? = null): Boolean {
        if (!supportsDevice()) return false
        return try {
            installHooks(loader, apk, proof)
            when (Build.VERSION.SDK_INT) {
                36 -> stockWallpaper = Android16UnlockWallpaper.install(loader) { enabled }
                37 -> wallpaper = HomeUnlockWallpaper.install(loader)
            }
            // API 102 によりホームのコードは世代単位で更新される。
            HookEntry.log("HOME_UNLOCK_MOTION_READY")
            true
        } catch (pending: DexRuntimeCache.PendingDiscoveryException) {
            throw pending
        } catch (error: Exception) {
            HookEntry.log("HOME_UNLOCK_MOTION_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        } catch (error: LinkageError) {
            HookEntry.log("HOME_UNLOCK_MOTION_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        }
    }

    private fun installHooks(loader: ClassLoader, apk: String, proof: Map<String, String?>?) {
        val known = mapOf("controller" to "v5.t", "start" to "e", "listener" to "v5.q", "root" to "c")
        val (play, start, rootView) = if (proof != null) bind(loader, proof)
            else runCatching { bind(loader, known) }.getOrElse { bind(loader, discover(apk)) }

        val startHook = ModernHook.hookMethod(start, object : ModernHook.Callback() {
            override fun beforeHookedMethod(param: ModernHook.Param) {
                if (!enabled || Looper.myLooper() !== Looper.getMainLooper() || param.args[1] == true) return
                val animator = param.args[0] as? ValueAnimator ?: return
                if (!ValueAnimator.areAnimatorsEnabled()) return
                val root = rootView.get(param.thisObject) as? View ?: return
                if (!eligible(root)) return
                val generation = if (play == null) {
                    // 標準処理では解除判定後のコルーチン内でアニメーターが生成される。
                    if (animator.duration != SAMSUNG_DURATION || animator.startDelay < 0L) return
                    UnlockLogicRuntime.capture().also {
                        animator.duration = it.duration(UnlockLogicV1.HOME, 100L..850L)
                    }
                } else {
                    val selection = pending.remove(root) ?: return
                    if (animator.duration != selection.duration || SystemClock.uptimeMillis() > selection.expires) return
                    selection.generation
                }
                active?.finish()
                animator.interpolator = android.animation.TimeInterpolator { progress ->
                    generation.call { it.homeOpacity(progress).validFraction() }
                }
                val reveal = HomeUnlockReveal(root, animator, generation) {
                    if (active === it) active = null
                }
                active = reveal
                reveal.start()
                wallpaper?.play(root, generation)
                if (!reported) {
                    reported = true
                    HookEntry.log("HOME_UNLOCK_MOTION_STARTED ${reveal.description} code=${generation.version}")
                }
            }
        })
        if (play == null) return
        try {
            ModernHook.hookMethod(play, object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    if (!enabled || Looper.myLooper() !== Looper.getMainLooper()) return
                    if (param.args[1] != SAMSUNG_DURATION || (param.args[2] as Long) < 0L) return
                    val root = param.args[0] as? View ?: return
                    if (!eligible(root) || !ValueAnimator.areAnimatorsEnabled()) return
                    val generation = UnlockLogicRuntime.capture()
                    val duration = generation.duration(UnlockLogicV1.HOME, 100L..850L)
                    pending[root] = Pending(generation, duration, SystemClock.uptimeMillis() + 4000L)
                    param.args[1] = duration
                }
            })
        } catch (error: Throwable) {
            startHook.unhook()
            throw error
        }
    }

    private data class Bindings(
        val play: java.lang.reflect.Method?,
        val start: java.lang.reflect.Method,
        val root: java.lang.reflect.Field,
    )

    private fun bind(loader: ClassLoader, names: Map<String, String?>): Bindings {
        val controller = Class.forName(checkNotNull(names["controller"]), false, loader)
        val listener = Class.forName(checkNotNull(names["listener"]), false, loader)
        check(controller.classLoader === loader && listener.classLoader === loader)
        check(controller.superclass?.name == HomeUnlockDiscovery.CONTROLLER_PARENT)
        check(AnimatorListenerAdapter::class.java.isAssignableFrom(listener))
        val root = listener.getDeclaredField(checkNotNull(names["root"])).apply { isAccessible = true }
        check(root.type == View::class.java && !Modifier.isStatic(root.modifiers))
        check(names.containsKey("start"))
        val play = names["start"]?.let {
            controller.getDeclaredMethod(it, View::class.java, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
        }
        val start = listener.getDeclaredMethod(
            "onAnimationStart", Animator::class.java, Boolean::class.javaPrimitiveType,
        )
        check(listOfNotNull(play, start).all { it.returnType == Void.TYPE && !Modifier.isStatic(it.modifiers) })
        return Bindings(play, start, root)
    }

    private fun eligible(root: View): Boolean =
        root.isAttachedToWindow && root.display?.displayId == Display.DEFAULT_DISPLAY

    companion object {
        const val KEY = "home_unlock_motion"
        const val DEFAULT_ENABLED = true
        private const val SAMSUNG_DURATION = 200L

        fun discover(apk: String): Map<String, String?> =
            DexRuntimeCache.query(apk, HomeUnlockDiscovery.RULE, HomeUnlockDiscovery::resolve)

        internal fun shouldEnable(unlockReady: Boolean, homeEnabled: Boolean, enabled: Boolean) =
            unlockReady && homeEnabled && enabled

        fun usesLauncherOnly(): Boolean = Build.VERSION.SDK_INT in 35..36

        /** メーカー名縛りを廃止し、対象 SDK とランチャー契約の一致で判定する。 */
        fun supportsDevice(): Boolean = Build.VERSION.SDK_INT in 35..37
    }
}
