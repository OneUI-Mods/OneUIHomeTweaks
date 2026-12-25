package net.ryuya_dev.oneuihometweaks.compat

import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import net.ryuya_dev.oneuihometweaks.DiscoveryRetryRunner
import net.ryuya_dev.oneuihometweaks.SystemUiHookScope
import net.ryuya_dev.oneuihometweaks.SystemUiHookScopes
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache.PendingDiscoveryException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class DeferredDiscoveryTest {
    private val mainCheck = DexRuntimeCache.mainThreadCheck
    private val previousWorker = DexRuntimeCache.workerOverride
    private val queue = ArrayDeque<Runnable>()

    @Before
    fun prepare() {
        DexRuntimeCache.clearForTest()
        DexRuntimeCache.mainThreadCheck = { true }
        DexRuntimeCache.workerOverride = Executor { queue.addLast(it) }
    }

    @After
    fun restore() {
        DexRuntimeCache.mainThreadCheck = mainCheck
        DexRuntimeCache.workerOverride = previousWorker
        DexRuntimeCache.clearForTest()
    }

    @Test
    fun mainThreadMissDefersEvenProviderAcquisition() {
        // 未構成の状態でもメインスレッドでは Context や Binder を参照しない。
        repeat(2) {
            assertThrows(PendingDiscoveryException::class.java) {
                DexRuntimeCache.query("base.apk", "missing") { error("探索はまだ実行しない") }
            }
        }
        assertEquals(1, queue.size)
        var idle = false
        DexRuntimeCache.whenWarmupIdle { idle = true }
        assertFalse(idle)
        queue.removeFirst().run()
        assertTrue(idle)
        val failure = assertThrows(IllegalStateException::class.java) {
            DexRuntimeCache.query("base.apk", "missing") { emptyMap() }
        }
        assertFalse(failure is PendingDiscoveryException)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun onlyOutstandingFeaturesRetryOnceAfterAllWorkersFinish() {
        val installed = mutableListOf<String>()
        val failures = mutableListOf<Throwable>()
        val scans = mutableListOf<String>()
        for (name in listOf("ready", "thumbnail", "live")) {
            DiscoveryRetryRunner.feature(name, onFailure = { failures.add(it) }, post = { it() }) {
                if (name != "ready") {
                    DexRuntimeCache.runOffMainOrSync("base.apk", name, null) {
                        scans += name
                        mapOf("proof" to name)
                    } ?: throw PendingDiscoveryException(name)
                }
                installed += name
                true
            }
        }
        assertEquals(listOf("ready"), installed)
        assertTrue(scans.isEmpty())
        queue.removeFirst().run()
        assertEquals(listOf("ready"), installed)
        queue.removeFirst().run()
        assertEquals(listOf("ready", "thumbnail", "live"), installed)
        assertEquals(listOf("thumbnail", "live"), scans)
        assertTrue(failures.isEmpty())
        assertTrue(queue.isEmpty())
    }

    @Test
    fun retiredScopeCannotInstallLateHooks() {
        val scope = SystemUiHookScope { throw it }
        assertTrue(SystemUiHookScopes.trySwitch(scope) { it?.close() })
        var attempts = 0
        try {
            SystemUiHookScopes.bind(scope) {
                DiscoveryRetryRunner.feature("late", post = { it() }) {
                    attempts++
                    DexRuntimeCache.runOffMainOrSync("base.apk", "late", null) { emptyMap() }
                        ?: throw PendingDiscoveryException("late")
                    true
                }
            }
        } finally {
            assertTrue(SystemUiHookScopes.tryRetire {})
        }
        queue.removeFirst().run()
        assertEquals(1, attempts)
    }

    @Test
    fun rejectedSubmissionAndFailedWriteReleasePendingWork() {
        var idle = 0
        DexRuntimeCache.runOffMainOrSync("a", "write", null) { throw IOException() }
        DexRuntimeCache.whenWarmupIdle { idle++ }
        queue.removeFirst().run()
        assertEquals(1, idle)
        DexRuntimeCache.workerOverride = Executor { throw RejectedExecutionException() }
        assertThrows(RejectedExecutionException::class.java) {
            DexRuntimeCache.runOffMainOrSync("b", "write", null) { emptyMap() }
        }
        DexRuntimeCache.whenWarmupIdle { idle++ }
        assertEquals(2, idle)
    }

    @Test
    fun storageFailuresAreTerminalAndCorruptStateCanCrossIpc() {
        val file = Files.createTempFile("dexkit", ".file").toFile()
        try {
            val result = GenerationStore.guarded {
                GenerationStore(file).readOrExplore("v") { error("保存先を作成できない") }
            }
            assertEquals("failed", result.state)
            assertEquals("failed", GenerationStore.guarded { throw IOException() }.state)
            val corrupt = GenerationStore.Result("corrupt")
            assertEquals(corrupt, GenerationStore.decode(GenerationStore.encode(corrupt)))
        } finally {
            file.delete()
        }
    }
}
