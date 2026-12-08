package net.ryuya_dev.oneuihometweaks.compat

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test

class ExternalClaimTest {
    private fun temporary(test: (File) -> Unit) {
        val directory = Files.createTempDirectory("module-owned-discovery").toFile()
        try {
            test(directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun onlyClaimantCanFinishAndCompletedResultCannotBeOverwritten() = temporary { directory ->
        val store = GenerationStore(directory)
        val token = store.beginExternal("v1").token!!
        val result =
            GenerationStore.Result("ready", mapOf("found" to "live.Type", "missing" to null))
        assertFalse(store.finishExternal("v1", "wrong", result))
        assertTrue(store.finishExternal("v1", token, result))
        assertFalse(store.finishExternal("v1", token, GenerationStore.Result("failed")))
        assertNull(store.beginExternal("v1").token)
        assertEquals(result, store.beginExternal("v1").result)
        assertEquals(result, store.readOrExplore("v1") { error("must not explore") })
    }

    @Test
    fun lostClaimRecoversAfterStaleTimeoutUpToRetryLimit() = temporary { directory ->
        var now = 1_000L
        val store = GenerationStore(
            directory,
            maxInterruptedAttempts = 3,
            staleClaimTimeoutMs = 60_000L,
            clock = { now },
        )
        val firstToken = store.beginExternal("v1").token!!
        // タイムアウト前は重複クレームを発行しない。
        now += 30_000L
        val active = GenerationStore(directory, 3, 60_000L) { now }.beginExternal("v1")
        assertNull(active.token)
        assertEquals("interrupted", active.result.state)

        // タイムアウト経過後は再試行クレームを発行し、古いトークンは無効化される。
        now += 40_000L
        val secondToken = GenerationStore(directory, 3, 60_000L) { now }.beginExternal("v1").token!!
        assertFalse(store.finishExternal("v1", firstToken, GenerationStore.Result("ready")))

        // 3 回目も失効すると上限到達で終端 interrupted になる。
        now += 70_000L
        assertNotNull(GenerationStore(directory, 3, 60_000L) { now }.beginExternal("v1").token)
        now += 70_000L
        val exhausted = GenerationStore(directory, 3, 60_000L) { now }.beginExternal("v1")
        assertNull(exhausted.token)
        assertEquals("interrupted", exhausted.result.state)
        assertFalse(store.finishExternal("v1", secondToken, GenerationStore.Result("ready")))
        assertNotNull(GenerationStore(directory, 3, 60_000L) { now }.beginExternal("v2").token)
    }

    @Test
    fun concurrentHostsHaveOneClaimEvenWhenCreatingTheDirectoryTogether() = temporary { parent ->
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(50) { iteration ->
                val directory = File(parent, "first-start-$iteration")
                val results =
                    pool
                        .invokeAll(
                            (1..16).map {
                                Callable {
                                    GenerationStore(directory).beginExternal("same-version")
                                }
                            }
                        )
                        .map { it.get() }
                assertEquals(1, results.count { it.token != null })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun nativeFailureAndCorruptionNeverIssueAnotherClaim() = temporary { directory ->
        val store = GenerationStore(directory)
        val token = store.beginExternal("native").token!!
        assertTrue(
            store.finishExternal("native", token, GenerationStore.Result("native-unavailable"))
        )
        assertNull(store.beginExternal("native").token)
        val broken = store.beginExternal("broken").token!!
        File(directory, GenerationStore.digest("broken") + ".bin").writeText("invalid")
        assertEquals("corrupt", store.beginExternal("broken").result.state)
        assertFalse(store.finishExternal("broken", broken, GenerationStore.Result("ready")))
    }
}
