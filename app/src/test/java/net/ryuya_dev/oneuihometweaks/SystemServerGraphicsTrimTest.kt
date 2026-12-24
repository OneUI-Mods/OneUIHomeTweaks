package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertNull
import org.junit.Test

class SystemServerGraphicsTrimTest {
    private open class Parent

    private class NullContext : Parent() {
        @JvmField val mContext: Any? = null
    }

    private class WrongType {
        @JvmField val mContext = "invalid"
    }

    @Test(timeout = 2_000L)
    fun nullInputReturnsNull() {
        assertNull(SystemServerGraphicsTrim.extractContext(null))
    }

    @Test(timeout = 2_000L)
    fun missingFieldReturnsNull() {
        assertNull(SystemServerGraphicsTrim.extractContext(Parent()))
    }

    @Test(timeout = 2_000L)
    fun nullFieldInSubclassDoesNotLoop() {
        assertNull(SystemServerGraphicsTrim.extractContext(NullContext()))
    }

    @Test(timeout = 2_000L)
    fun nonContextFieldDoesNotLoop() {
        assertNull(SystemServerGraphicsTrim.extractContext(WrongType()))
    }
}
