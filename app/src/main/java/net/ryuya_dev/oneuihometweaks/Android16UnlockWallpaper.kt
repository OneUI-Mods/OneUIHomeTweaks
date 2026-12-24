package net.ryuya_dev.oneuihometweaks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.Interpolator
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicInteger

/** One UI 8 のロック解除処理が選択した標準の壁紙アニメーションを調整する。 */
internal class Android16UnlockWallpaper internal constructor(type: Class<*>) {
    private val start = resolveStartMethod(type)
    private val opened = type.field("isOpen", Boolean::class.javaPrimitiveType!!)
    private val ended = type.field("ended", Boolean::class.javaPrimitiveType!!)
    private val running = type.field("runningAnim", ValueAnimator::class.java)
    private val from = type.field("startValue", Float::class.javaPrimitiveType!!, writable = true)
    private val to = type.field("finalValue", Float::class.javaPrimitiveType!!)
    private val duration = type.field("finalDuration", Long::class.javaPrimitiveType!!, writable = true)
    private val interpolator = type.field("finalInterpolator", Interpolator::class.java, writable = true)
    private val active = AtomicInteger()

    fun idle() = active.get() == 0

    private fun install(enabled: () -> Boolean) {
        check(ModernHook.deoptimize(start))
        ModernHook.aroundMethod(start) { chain ->
            val owner = chain.thisObject
            if (owner == null || !shouldTuneStart(start, chain.args) || !enabled() ||
                !ValueAnimator.areAnimatorsEnabled()
            ) return@aroundMethod chain.proceed()

            tune(owner) { chain.proceed() }
        }
    }

    private fun tune(owner: Any, invokeStock: () -> Any?): Any? {
        if (opened.getBoolean(owner) || ended.getBoolean(owner) || running.get(owner) != null ||
            to.getFloat(owner) != 1f
        ) return invokeStock()
        val originalDuration = duration.getLong(owner)
        if (originalDuration <= 0L) return invokeStock()
        val originalStart = from.getFloat(owner)
        val originalInterpolator = interpolator.get(owner)
        val generation = UnlockLogicRuntime.capture()
        val zoom = generation.call { it.wallpaperZoom() }
        if (zoom !in 0f..0.30f) return invokeStock()
        val startScale = 1f + zoom
        val time = generation.duration(UnlockLogicV1.WALLPAPER, 80L..700L)
        val curve = Interpolator { progress -> generation.call { it.wallpaperProgress(progress).validFraction() } }

        active.incrementAndGet()
        var handedOff = false
        try {
            from.setFloat(owner, startScale)
            duration.setLong(owner, time)
            interpolator.set(owner, curve)
            return invokeStock()
        } finally {
            try {
                // 開始処理中に別の要求が設定を書き換えた場合は、その設定を維持する。
                if (interpolator.get(owner) === curve) {
                    if (from.getFloat(owner) == startScale) from.setFloat(owner, originalStart)
                    if (duration.getLong(owner) == time) duration.setLong(owner, originalDuration)
                    interpolator.set(owner, originalInterpolator)
                }
                val animator = running.get(owner) as? ValueAnimator
                if (animator?.isStarted == true && animator.interpolator === curve) {
                    animator.addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            animation.removeListener(this)
                            active.decrementAndGet()
                        }
                    })
                    handedOff = true
                }
            } finally {
                if (!handedOff) active.decrementAndGet()
            }
        }
    }

    private fun Class<*>.field(name: String, expected: Class<*>, writable: Boolean = false) =
        getDeclaredField(name).apply {
            check(type == expected && !Modifier.isStatic(modifiers) && (!writable || !Modifier.isFinal(modifiers)))
            isAccessible = true
        }

    companion object {
        /** One UI 8.5 の引数付きメソッドがない場合だけ、8.0 の引数なしメソッドを探す。 */
        internal fun resolveStartMethod(type: Class<*>): Method {
            val method = try {
                type.getDeclaredMethod("startWallpaperAnimation", Boolean::class.javaPrimitiveType)
            } catch (_: NoSuchMethodException) {
                type.getDeclaredMethod("startWallpaperAnimation")
            }
            check(method.returnType == Void.TYPE && !Modifier.isStatic(method.modifiers))
            return method
        }

        internal fun shouldTuneStart(method: Method, args: Array<out Any?>): Boolean =
            shouldTuneStart(method, args.asList())

        // フックから渡される引数リストをそのまま使う。引数なし版では tune 内で対象の状態を判定する。
        private fun shouldTuneStart(method: Method, args: List<*>): Boolean =
            when (method.parameterCount) {
                1 -> args.firstOrNull() == true
                0 -> true
                else -> false
            }

        fun install(loader: ClassLoader, enabled: () -> Boolean): Android16UnlockWallpaper? = runCatching {
            val type = Class.forName("com.honeyspace.transition.anim.WallpaperAnimator", false, loader)
            check(type.classLoader === loader)
            Android16UnlockWallpaper(type).apply { install(enabled) }
        }.onFailure { HookEntry.log("HOME_UNLOCK_STOCK_WALLPAPER_UNAVAILABLE ${it.javaClass.simpleName}") }.getOrNull()
    }
}
