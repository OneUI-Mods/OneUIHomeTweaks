package net.ryuya_dev.oneuihometweaks

import android.graphics.Rect
import net.ryuya_dev.oneuihometweaks.HomeUnlockWallpaper.Companion.invokeCloseStart
import net.ryuya_dev.oneuihometweaks.HomeUnlockWallpaper.Companion.resolveCloseStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class HomeUnlockWallpaperTest {
    private val bounds = Rect()
    private val callback: () -> Unit = {}
    private val callbackType = Function0::class.java

    @Test
    fun phoneKeepsSixArgumentsAndReturnsPendingStart() {
        val animator = PhoneAnimator()
        val method = resolveCloseStart(animator.javaClass, callbackType)
        assertEquals(6, method.parameterCount)
        assertSame(animator.token, invokeCloseStart(method, animator, bounds, callback))
        assertCommonArguments(animator.arguments)
    }

    @Test
    fun tabletAppendsZeroAndReturnsPendingStart() {
        val animator = TabletAnimator()
        val method = resolveCloseStart(animator.javaClass, callbackType)
        assertEquals(7, method.parameterCount)
        assertEquals(Int::class.javaPrimitiveType, method.parameterTypes.last())
        assertSame(animator.token, invokeCloseStart(method, animator, bounds, callback))
        assertCommonArguments(animator.arguments)
        assertEquals(0, animator.arguments[6])
    }

    private fun assertCommonArguments(arguments: List<Any>) {
        assertSame(bounds, arguments[0])
        assertEquals(listOf(true, false, true), arguments.subList(1, 4))
        assertSame(callback, arguments[4])
        assertEquals(true, arguments[5])
    }

    @Test
    fun sixArgumentsTakePrecedenceWhenBothOverloadsExist() {
        val method = resolveCloseStart(BothOverloads::class.java, callbackType)
        assertEquals(6, method.parameterCount)
    }

    @Test
    fun boxedIntIsNotAValidTabletSignature() {
        assertThrows(NoSuchMethodException::class.java) {
            resolveCloseStart(BoxedIntAnimator::class.java, callbackType)
        }
    }

    private class PhoneAnimator {
        fun interface PendingStart { fun cancel() }
        val token = PendingStart {}
        lateinit var arguments: List<Any>

        fun closeStart(
            bounds: Rect, first: Boolean, second: Boolean, third: Boolean, callback: () -> Unit, fourth: Boolean,
        ): PendingStart {
            arguments = listOf(bounds, first, second, third, callback, fourth)
            return token
        }
    }

    private class TabletAnimator {
        fun interface PendingStart { fun cancel() }
        val token = PendingStart {}
        lateinit var arguments: List<Any>

        fun closeStart(
            bounds: Rect, first: Boolean, second: Boolean, third: Boolean, callback: () -> Unit, fourth: Boolean,
            extra: Int,
        ): PendingStart {
            arguments = listOf(bounds, first, second, third, callback, fourth, extra)
            return token
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private class BothOverloads {
        @JvmOverloads
        fun closeStart(
            bounds: Rect, first: Boolean, second: Boolean, third: Boolean, callback: () -> Unit, fourth: Boolean,
            extra: Int = 0,
        ) {}
    }

    @Suppress("UNUSED_PARAMETER")
    private class BoxedIntAnimator {
        fun closeStart(
            bounds: Rect, first: Boolean, second: Boolean, third: Boolean, callback: () -> Unit, fourth: Boolean,
            extra: Int?,
        ) {}
    }
}
