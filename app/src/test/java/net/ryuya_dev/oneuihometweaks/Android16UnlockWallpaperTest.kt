package net.ryuya_dev.oneuihometweaks

import android.animation.ValueAnimator
import android.view.animation.Interpolator
import net.ryuya_dev.oneuihometweaks.Android16UnlockWallpaper.Companion.resolveStartMethod
import net.ryuya_dev.oneuihometweaks.Android16UnlockWallpaper.Companion.shouldTuneStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNUSED_PARAMETER")
class Android16UnlockWallpaperTest {
    @Test
    fun oneUi85TunesOnlyWhenTheFirstArgumentIsTrue() {
        val method = resolveStartMethod(OneUi85Animator::class.java)
        assertEquals(Boolean::class.javaPrimitiveType, method.parameterTypes.single())
        assertTrue(shouldTuneStart(method, arrayOf(true)))
        assertFalse(shouldTuneStart(method, arrayOf(false)))
        assertFalse(shouldTuneStart(method, emptyArray()))
        assertFalse(shouldTuneStart(method, arrayOf("true")))
        assertFalse(shouldTuneStart(method, arrayOf<Any?>(null)))
    }

    @Test
    fun oneUi80FallsBackToNoArgumentsAndAllowsTuning() {
        val method = resolveStartMethod(OneUi80Animator::class.java)
        assertEquals(0, method.parameterCount)
        assertTrue(shouldTuneStart(method, emptyArray()))
        assertTrue(shouldTuneStart(method, arrayOf(false)))
    }

    @Test
    fun booleanOverloadTakesPrecedence() {
        val method = resolveStartMethod(BothOverloads::class.java)
        assertEquals(Boolean::class.javaPrimitiveType, method.parameterTypes.single())
    }

    @Test
    fun missingStartMethodThrows() {
        assertThrows(NoSuchMethodException::class.java) {
            resolveStartMethod(Any::class.java)
        }
    }

    @Test
    fun unsupportedParameterCountSkipsTuning() {
        val method = TwoArguments::class.java.getDeclaredMethod(
            "startWallpaperAnimation",
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        assertFalse(shouldTuneStart(method, arrayOf(true, true)))
    }

    @Test
    fun nonVoidBooleanMethodIsRejectedEvenWithValidFallback() {
        assertThrows(IllegalStateException::class.java) {
            resolveStartMethod(NonVoidBooleanStart::class.java)
        }
    }

    @Test
    fun nonVoidNoArgMethodIsRejected() {
        assertThrows(IllegalStateException::class.java) {
            resolveStartMethod(NonVoidNoArgStart::class.java)
        }
    }

    @Test
    fun staticBooleanMethodIsRejected() {
        assertThrows(IllegalStateException::class.java) {
            resolveStartMethod(StaticBooleanStart::class.java)
        }
    }

    @Test
    fun staticNoArgMethodIsRejected() {
        assertThrows(IllegalStateException::class.java) {
            resolveStartMethod(StaticNoArgStart::class.java)
        }
    }

    @Test
    fun oneUi85AnimatorStartsIdle() {
        assertTrue(Android16UnlockWallpaper(OneUi85Animator::class.java).idle())
    }

    @Test
    fun oneUi80AnimatorStartsIdle() {
        assertTrue(Android16UnlockWallpaper(OneUi80Animator::class.java).idle())
    }

    // 本体は getDeclaredField で調べるため、各クラスに直接フィールドを宣言する。
    private class OneUi85Animator {
        @JvmField var isOpen = false
        @JvmField var ended = false
        @JvmField var runningAnim: ValueAnimator? = null
        @JvmField var startValue = 1.1f
        @JvmField var finalValue = 1f
        @JvmField var finalDuration = 300L
        @JvmField var finalInterpolator: Interpolator? = null

        fun startWallpaperAnimation(unlock: Boolean) {}
    }

    private class OneUi80Animator {
        @JvmField var isOpen = false
        @JvmField var ended = false
        @JvmField var runningAnim: ValueAnimator? = null
        @JvmField var startValue = 1.1f
        @JvmField var finalValue = 1f
        @JvmField var finalDuration = 300L
        @JvmField var finalInterpolator: Interpolator? = null

        fun startWallpaperAnimation() {}
    }

    private class BothOverloads {
        fun startWallpaperAnimation() {}
        fun startWallpaperAnimation(unlock: Boolean) {}
    }

    private class TwoArguments {
        fun startWallpaperAnimation(unlock: Boolean, animate: Boolean) {}
    }

    private class NonVoidBooleanStart {
        fun startWallpaperAnimation(unlock: Boolean) = unlock
        fun startWallpaperAnimation() {}
    }

    private class NonVoidNoArgStart {
        fun startWallpaperAnimation() = true
    }

    private object StaticBooleanStart {
        @JvmStatic fun startWallpaperAnimation(unlock: Boolean) {}
    }

    private object StaticNoArgStart {
        @JvmStatic fun startWallpaperAnimation() {}
    }
}
