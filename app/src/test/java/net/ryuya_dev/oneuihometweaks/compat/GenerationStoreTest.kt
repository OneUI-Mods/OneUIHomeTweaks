package net.ryuya_dev.oneuihometweaks.compat

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class GenerationStoreTest {
    private fun temporary(test: (File) -> Unit) {
        val dir = Files.createTempDirectory("oneui-discovery-test").toFile()
        try {
            test(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun positiveAndNegativeBindingsReuseOneAttempt() = temporary { dir ->
        val store = GenerationStore(dir)
        val expected = mapOf("class" to "actual.Type", "missing" to null)
        assertEquals(expected, store.readOrExplore("v1") { expected }.bindings)
        assertEquals(expected, store.readOrExplore("v1") { error("repeated exploration") }.bindings)
        assertEquals(expected, store.readExisting("v1")!!.bindings)
    }

    @Test
    fun updatesPermitExactlyOneNewAttempt() = temporary { dir ->
        val count = AtomicInteger()
        for (version in
            listOf(
                "apk1-module1",
                "apk1-module1",
                "apk2-module1",
                "apk2-module2",
                "apk2-module2",
            )) {
            GenerationStore(dir).readOrExplore(version) {
                count.incrementAndGet()
                emptyMap()
            }
        }
        assertEquals(3, count.get())
    }

    @Test
    fun failedAndNativeUnavailableResultsAreTerminal() = temporary { dir ->
        val store = GenerationStore(dir)
        assertEquals(
            "failed",
            store.readOrExplore("failure") { throw IllegalStateException() }.state,
        )
        assertEquals("failed", store.readOrExplore("failure") { error("must not retry") }.state)
        assertEquals(
            "native-unavailable",
            store.readOrExplore("native") { throw UnsatisfiedLinkError() }.state,
        )
        assertEquals(
            "native-unavailable",
            store.readOrExplore("native") { error("must not retry") }.state,
        )
    }

    @Test
    fun interruptionRetriesWithinLimitAndStopsAfterExhaustion() = temporary { dir ->
        val store = GenerationStore(dir, maxInterruptedAttempts = 3)
        // 1 回目・2 回目の中断後は再試行で回復できる。
        try {
            store.readOrExplore("recover") { throw AssertionError("1st interruption") }
        } catch (_: AssertionError) {}
        assertNull(store.readExisting("recover"))
        val recovered = store.readOrExplore("recover") { mapOf("ok" to "yes") }
        assertEquals("ready", recovered.state)
        assertEquals("yes", recovered.bindings["ok"])

        // 上限（3 回）連続で中断した場合は終端 interrupted となり再試行を停止する。
        repeat(3) {
            try {
                store.readOrExplore("loop") { throw AssertionError("repeated interruption") }
            } catch (_: AssertionError) {}
        }
        assertEquals("interrupted", store.readExisting("loop")?.state)
        assertEquals("interrupted", store.readOrExplore("loop") { error("must not retry") }.state)
    }

    @Test
    fun pruneExceptAndBaseGenerationGcRemoveObsoleteEntries() = temporary { dir ->
        val store = GenerationStore(dir)
        store.readOrExplore("gen-1") { mapOf("a" to "1") }
        store.readOrExplore("gen-2") { mapOf("a" to "2") }
        val deleted = store.pruneExcept(setOf("gen-2"))
        assertTrue(deleted >= 1)
        assertNull(store.readExisting("gen-1"))
        assertEquals("2", store.readExisting("gen-2")?.bindings?.get("a"))

        val featureDir = File(dir, "features")
        val featureStore = GenerationStore(featureDir)
        featureStore.pruneForBaseGeneration("base-v1")
        featureStore.readOrExplore("base-v1|feature=r1") { mapOf("k" to "v1") }
        assertNotNull(featureStore.readExisting("base-v1|feature=r1"))
        // 同一ベース世代では削除されない。
        assertEquals(0, featureStore.pruneForBaseGeneration("base-v1"))
        assertNotNull(featureStore.readExisting("base-v1|feature=r1"))
        // ベース世代が変わると旧ファイルが一括削除される。
        assertTrue(featureStore.pruneForBaseGeneration("base-v2") >= 1)
        assertNull(featureStore.readExisting("base-v1|feature=r1"))
    }

    @Test
    fun corruptionDoesNotCauseRepeatedExploration() = temporary { dir ->
        val store = GenerationStore(dir)
        store.readOrExplore("v1") { emptyMap() }
        File(dir, GenerationStore.digest("v1") + ".bin").writeBytes(byteArrayOf(0, 1))
        assertEquals("corrupt", store.readOrExplore("v1") { error("must not retry") }.state)
    }

    @Test
    fun concurrentInstancesShareOneExploration() = temporary { dir ->
        val count = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val jobs =
                (1..32).map {
                    Callable {
                        GenerationStore(dir).readOrExplore("same") {
                            count.incrementAndGet()
                            Thread.sleep(10)
                            mapOf("result" to "one")
                        }
                    }
                }
            pool.invokeAll(jobs).forEach { assertEquals("one", it.get().bindings["result"]) }
            assertEquals(1, count.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun unicodeRoundTripPreservesNullAndEmpty() {
        val expected = mapOf("日本語" to "絵文字✅", "empty" to "", "negative" to null)
        val result = GenerationStore.Result("ready", expected)
        assertEquals(result, GenerationStore.decode(GenerationStore.encode(result)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedValuesAreRejected() {
        GenerationStore.encode(GenerationStore.Result("ready", mapOf("key" to "x".repeat(4097))))
    }
}
