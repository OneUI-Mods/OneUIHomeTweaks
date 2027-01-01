package net.ryuya_dev.oneuihometweaks.compat

import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class DexSymbolsTest {
    private class ApkLoader(val path: String, parent: ClassLoader? = null) : ClassLoader(parent) {
        // 親委譲を保ったまま、各ローダーが実際に定義するクラスを用意する。
        val type =
            Proxy.newProxyInstance(this, arrayOf(Runnable::class.java)) { _, _, _ -> null }
                .javaClass

        override fun toString() = path
    }

    private val launcher = ApkLoader("launcher.apk")
    private val plugin = ApkLoader("homestar.apk", launcher)
    private val shared = launcher.type.name
    private val local = plugin.type.name
    private val original = "com.honeyspace.sdk.transition.AnimatableIconView"

    private fun assertUnproven(name: String) {
        val failure = assertThrows(ClassNotFoundException::class.java) {
            DexSymbols.findClass(name, false, plugin)
        }
        assertEquals("Unproven updated class: $name", failure.message)
    }

    @Test
    fun parentProofResolvesSharedClassDespiteMissingPluginProof() {
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$shared" to shared),
            plugin.path to mapOf("C:$shared" to null),
        ) {
            assertSame(launcher.type, DexSymbols.findClass(shared, false, plugin))
        }
    }

    @Test
    fun unprovenSharedClassIsRejectedByBothGroups() {
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$shared" to null),
            plugin.path to mapOf("C:$shared" to null),
        ) {
            assertUnproven(shared)
        }
    }

    @Test
    fun unprovenLocalClassCannotUseParentAlias() {
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$local" to shared),
            plugin.path to mapOf("C:$local" to null),
        ) {
            assertUnproven(local)
        }
    }

    @Test
    fun untrackedOwnerCannotBypassPluginRejection() {
        DexSymbols.withBindingsForTest(plugin.path to mapOf("C:$shared" to null)) {
            assertUnproven(shared)
        }
    }

    @Test
    fun provenPluginAliasTakesPriorityOverParentClass() {
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$shared" to shared),
            plugin.path to mapOf("C:$shared" to local),
        ) {
            assertSame(plugin.type, DexSymbols.findClass(shared, false, plugin))
        }
    }

    @Test
    fun uniqueRenamedParentClassResolvesThroughPlugin() {
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$original" to shared),
            plugin.path to mapOf("C:$original" to null),
        ) {
            assertSame(launcher.type, DexSymbols.findClass(original, true, plugin))
        }
    }

    @Test
    fun missingClassRequiresAProvenCandidate() {
        DexSymbols.withBindingsForTest(
            launcher.path to emptyMap(),
            plugin.path to mapOf("C:$original" to null),
        ) {
            assertThrows(ClassNotFoundException::class.java) {
                DexSymbols.findClass(original, false, plugin)
            }
        }
    }

    @Test
    fun candidateDefinedOutsideProvingGroupIsRejected() {
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$original" to local),
            plugin.path to mapOf("C:$original" to null),
        ) {
            assertThrows(ClassNotFoundException::class.java) {
                DexSymbols.findClass(original, false, plugin)
            }
        }
    }

    @Test
    fun multipleProvenParentsAreAmbiguous() {
        val nested = ApkLoader("nested.apk", plugin)
        DexSymbols.withBindingsForTest(
            launcher.path to mapOf("C:$original" to shared),
            plugin.path to mapOf("C:$original" to local),
            nested.path to mapOf("C:$original" to null),
        ) {
            assertThrows(ClassNotFoundException::class.java) {
                DexSymbols.findClass(original, false, nested)
            }
        }
    }
}
