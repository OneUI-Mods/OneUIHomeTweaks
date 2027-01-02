package net.ryuya_dev.oneuihometweaks

import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HotPathRegressionTest {
    private class ActivityTaskManagerService {
        class H
    }

    private class ActivityRecord
    private class WindowManagerService {
        class H
    }

    private class SnapshotCache

    @Test
    fun layerOneSkipsLargeOwnersAndTheirHandlersButKeepsSnapshotCache() {
        val owners = setOf(
            ActivityTaskManagerService::class.java,
            ActivityTaskManagerService.H::class.java,
            ActivityRecord::class.java,
            WindowManagerService::class.java,
            WindowManagerService.H::class.java,
            SnapshotCache::class.java,
        )
        val exclusions = RecentsFocusDeopt.layer1Exclusions.mapTo(mutableSetOf()) {
            it.replace("com.android.server.wm.", javaClass.name + "\$")
        }
        assertEquals(
            setOf(SnapshotCache::class.java),
            RecentsFocusDeopt.filterLayer1TargetClasses(owners, exclusions),
        )
    }

    private class Callers {
        fun updateFocusedWindowLocked() = Unit
        fun updateFocusedWindowLocked(value: Int) = value
        private fun relayoutWindow() = Unit
        fun setState() = Unit
        fun completeResumeLocked() = Unit
        fun setStateLater() = Unit
        fun unrelated() = Unit
    }

    @Test
    fun callerSelectionKeepsOverloadsAndPrivateCallersWithoutMatchingPrefixes() {
        fun names(allowed: Set<String>) =
            RecentsFocusDeopt.selectCallers(Callers::class.java, allowed).map { it.name }.sorted()
        assertEquals(
            listOf("relayoutWindow", "updateFocusedWindowLocked", "updateFocusedWindowLocked"),
            names(RecentsFocusDeopt.focusCallers),
        )
        assertEquals(listOf("completeResumeLocked", "setState"), names(RecentsFocusDeopt.stateCallers))
    }

    private class Tile {
        @JvmField val viewModel = "旧"
        @JvmField val replacement = "新"
    }

    private class OtherTile {
        @JvmField val viewModel = "別"
    }

    @Test
    fun fieldCacheTracksTheDeclaringClassAndDexSymbolGeneration() {
        val fields = LegacyFieldCache("viewModel")
        val owner = Tile::class.java
        val original = fields.get(owner)
        assertSame(original, fields.get(owner))
        assertSame(OtherTile::class.java, fields.get(OtherTile::class.java).declaringClass)
        val binding = "F:" + owner.name + "#viewModel" to "replacement"
        DexSymbols.withBindingsForTest(checkNotNull(owner.classLoader).toString() to mapOf(binding)) {
            assertEquals("replacement", fields.get(owner).name)
            assertSame(fields.get(owner), fields.get(owner))
        }
        assertEquals("viewModel", fields.get(owner).name)
    }

    private class EditFlow(var editing: Boolean)

    @Test
    fun repeatedReadsCheckEditModeWithoutRescanningOrConverting() {
        val cache = LegacyPresentationCache()
        val native = mutableListOf(1)
        val grouped = mutableListOf(2)
        val flow = EditFlow(false)
        var scans = 0
        var conversions = 0
        fun read() = cache.read(
            native, 1L,
            findFlow = {
                scans++
                flow
            },
            editing = { (it as EditFlow).editing },
            present = {
                conversions++
                grouped
            },
        )
        assertSame(grouped, read())
        assertSame(grouped, read())
        flow.editing = true
        assertSame(native, read())
        flow.editing = false
        assertSame(grouped, read())
        assertEquals(1, scans)
        assertEquals(1, conversions)
    }

    @Test
    fun changedSourceOrGenerationCannotReuseAnEarlierEditFlow() {
        val cache = LegacyPresentationCache()
        val native = mutableListOf(1)
        val replacement = mutableListOf(1)
        val old = EditFlow(false)
        val current = EditFlow(true)
        val grouped = mutableListOf(2)
        fun read(list: MutableList<Int>, generation: Long, flow: EditFlow) =
            cache.read(list, generation, { flow }, { (it as EditFlow).editing }, { grouped })
        assertSame(grouped, read(native, 1L, old))
        assertSame(replacement, read(replacement, 1L, current))
        assertSame(native, read(native, 2L, current))
        current.editing = false
        assertSame(grouped, read(native, 2L, current))
    }

    @Test
    fun drawerOffOnlyNeedsColorAccessForRestoration() {
        assertFalse(needsDrawerColor(wantsOverride = false, applied = null))
        assertTrue(needsDrawerColor(wantsOverride = false, applied = 0))
        assertTrue(needsDrawerColor(wantsOverride = true, applied = null))
    }

    @Test
    fun liveTilesInstallOnlyOnFirstEnable() {
        val state = LiveTileRegistration()
        assertEquals("off", state.diagnostic)
        assertFalse(state.setEnabled(false))
        assertEquals("off", state.diagnostic)
        assertTrue(state.setEnabled(true))
        assertTrue(state.installing)
        assertFalse(state.enabled)
        assertFalse(state.setEnabled(true))
        state.complete(true)
        assertEquals("ready", state.diagnostic)
        assertFalse(state.installing)
        assertTrue(state.enabled)
        assertFalse(state.setEnabled(false))
        assertEquals("off", state.diagnostic)
        assertFalse(state.setEnabled(true))
        assertEquals("ready", state.diagnostic)
    }

    @Test
    fun liveTileCompletionRespectsDisablingDuringDiscovery() {
        val state = LiveTileRegistration()
        assertTrue(state.setEnabled(true))
        assertFalse(state.setEnabled(false))
        assertTrue(state.installing)
        state.complete(true)
        assertFalse(state.enabled)
        assertEquals("off", state.diagnostic)
        assertFalse(state.setEnabled(true))
        assertTrue(state.enabled)
    }

    @Test
    fun failedLiveTileDiscoveryDoesNotLoopOnRefresh() {
        val state = LiveTileRegistration()
        assertTrue(state.setEnabled(true))
        state.complete(false)
        assertFalse(state.enabled)
        assertFalse(state.installing)
        assertEquals("unavailable", state.diagnostic)
        assertFalse(state.setEnabled(true))
    }

    @Test
    fun volumeThemesRequireMatchingModeAssetIdentityAndConfigurationValue() {
        val cache = VolumeThemeCache<List<String>, Any>()
        val assets = listOf("plugin")
        val configuration = listOf("ja", "480")
        val light = Any()
        val dark = Any()
        cache.put(1, assets, configuration, light)
        assertSame(light, cache.get(1, assets, listOf("ja", "480")))
        assertNull(cache.get(2, assets, configuration))
        assertNull(cache.get(1, listOf("plugin"), configuration))
        assertNull(cache.get(1, assets, listOf("en", "480")))
        assertNull(cache.get(1, assets, listOf("ja", "640")))
        cache.put(2, assets, configuration, dark)
        assertSame(dark, cache.get(2, assets, configuration))
        assertSame(light, cache.get(1, assets, configuration))
        assertNull(cache.get(0, assets, configuration))
        cache.clear()
        assertNull(cache.get(1, assets, configuration))
        assertNull(cache.get(2, assets, configuration))
    }
}
