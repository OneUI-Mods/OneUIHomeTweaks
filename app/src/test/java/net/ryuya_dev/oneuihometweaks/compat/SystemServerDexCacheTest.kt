package net.ryuya_dev.oneuihometweaks.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

class SystemServerDexCacheTest {
    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("system-server-dex-cache-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun stockBatteryLockCachesHitAndAvoidsMainStartupScan() = withTempDir { dir ->
        OneUiSyntheticsDexResolvers.resetCachesForTest()
        val fakeJar = File(dir, "services.jar").apply { writeBytes(ByteArray(128) { it.toByte() }) }
        val cacheFile = File(dir, "oneuihometweaks_dexkit.properties")
        val cache = SystemServerDexCache(cacheFile) { _, _ -> }
        val queuedTasks = mutableListOf<Runnable>()
        val deferredExecutor = Executor { queuedTasks += it }
        val scanCount = AtomicInteger(0)
        val expected = OneUiSyntheticsDexResolvers.StockBatteryLockBindings(
            observerClass = "com.android.server.BatteryService\$ResolvedObserver",
            runnableClass = "com.android.server.BatteryService\$ResolvedRunnable",
            applyMethod = "run\$PassThroughSettingsObserver",
        )

        // 初回はキャッシュミスのため同期スキャンせず null を返し、バックグラウンド解析を 1 件だけ予約する。
        val first = OneUiSyntheticsDexResolvers.resolveStockBatteryLock(
            jar = fakeJar,
            cache = cache,
            moduleVersion = 413,
            fingerprint = "fp-a",
            executor = deferredExecutor,
            scanner = {
                scanCount.incrementAndGet()
                expected
            },
        )
        assertNull(first)
        assertEquals(0, scanCount.get())
        assertEquals(1, queuedTasks.size)

        // バックグラウンドワーカー実行後に永続キャッシュへ保存される。
        queuedTasks.removeAt(0).run()
        assertEquals(1, scanCount.get())
        assertTrue(cacheFile.isFile)

        // メモリキャッシュクリア後（再起動相当）も永続キャッシュから即時ヒットし再スキャンしない。
        OneUiSyntheticsDexResolvers.resetCachesForTest()
        val afterReboot = OneUiSyntheticsDexResolvers.resolveStockBatteryLock(
            jar = fakeJar,
            cache = cache,
            moduleVersion = 413,
            fingerprint = "fp-a",
            executor = deferredExecutor,
            scanner = { error("キャッシュヒット時に再スキャンしてはならない") },
        )
        assertEquals(expected, afterReboot)
    }

    @Test
    fun cacheInvalidatesWhenFingerprintOrJarChanges() = withTempDir { dir ->
        val fakeJar = File(dir, "services.jar").apply { writeBytes(ByteArray(64)) }
        val cacheFile = File(dir, "oneuihometweaks_dexkit.properties")
        val cache = SystemServerDexCache(cacheFile) { _, _ -> }
        val key1 = SystemServerDexCache.CacheKey(
            schemaVersion = SystemServerDexCache.SCHEMA_VERSION,
            moduleVersion = 413,
            fingerprint = "fp-1",
            jarPath = fakeJar.path,
            jarLength = fakeJar.length(),
            jarLastModified = fakeJar.lastModified(),
        )
        val bindings = OneUiSyntheticsDexResolvers.StockBatteryLockBindings("Obs", "Run", "apply")
        assertTrue(cache.write(key1, bindings))
        assertTrue(cache.read(key1) is SystemServerDexCache.LookupResult.Hit)

        assertTrue(cache.read(key1.copy(fingerprint = "fp-2")) is SystemServerDexCache.LookupResult.CacheMiss)
        assertTrue(cache.read(key1.copy(moduleVersion = 414)) is SystemServerDexCache.LookupResult.CacheMiss)
        assertTrue(cache.read(key1.copy(jarLength = 128L)) is SystemServerDexCache.LookupResult.CacheMiss)
        assertTrue(cache.read(key1.copy(schemaVersion = 2)) is SystemServerDexCache.LookupResult.CacheMiss)

        // 未存在（missing）キャッシュも正しく保持され、再スキャンを抑止できる。
        assertTrue(cache.write(key1, null))
        assertTrue(cache.read(key1) is SystemServerDexCache.LookupResult.Missing)
    }

    @Test
    fun dexRuntimeCacheOffloadsMainThreadMissAndCachesInMemory() {
        DexRuntimeCache.clearForTest()
        val prevMainCheck = DexRuntimeCache.mainThreadCheck
        val prevWorker = DexRuntimeCache.workerOverride
        try {
            val tasks = mutableListOf<Runnable>()
            val scanCalls = AtomicInteger(0)
            DexRuntimeCache.mainThreadCheck = { true }
            DexRuntimeCache.workerOverride = Executor { tasks += it }

            // メインスレッド上の初回ミスは同期実行せずバックグラウンドへ委譲する。
            val first = DexRuntimeCache.runOffMainOrSync("/app/SystemUI.apk", "rule-1", null) {
                scanCalls.incrementAndGet()
                mapOf("k" to "v")
            }
            assertNull(first)
            assertEquals(0, scanCalls.get())
            assertEquals(1, tasks.size)

            tasks.removeAt(0).run()
            assertEquals(1, scanCalls.get())

            // 完了後はメインスレッド上でもインメモリキャッシュから即座に返る。
            val hit = DexRuntimeCache.runOffMainOrSync("/app/SystemUI.apk", "rule-1", null) {
                error("キャッシュヒット時に再探索してはならない")
            }
            assertNotNull(hit)
            assertEquals("v", hit!!["k"])
        } finally {
            DexRuntimeCache.mainThreadCheck = prevMainCheck
            DexRuntimeCache.workerOverride = prevWorker
            DexRuntimeCache.clearForTest()
        }
    }

    @Test
    fun identityKeySeparatesLastUpdateTimeAndPathsWithPipe() {
        val key = DexKitProvider.buildIdentityKey(
            schema = 2,
            moduleVersion = 413L,
            profileHash = "abc",
            sdkInt = 37,
            fingerprint = "fp",
            pkg = "com.android.systemui",
            targetVersion = 37L,
            lastUpdateTime = 1700000000L,
            pathEntries = listOf("/system/SystemUI.apk:100:200"),
        )
        assertTrue(key.contains("|1700000000|/system/SystemUI.apk:100:200"))
    }
}
