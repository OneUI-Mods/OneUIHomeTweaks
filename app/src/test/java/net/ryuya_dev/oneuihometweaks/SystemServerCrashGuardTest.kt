package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SystemServerCrashGuardTest {
    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("system-server-guard-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun threeUnhealthyStartsWithinWindowBlockNextStart() = withTempDir { dir ->
        val guardFile = File(dir, "guard.properties")
        val g1 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 1_000L, 10_000L, 101) { _, _ -> }
        assertFalse(g1.blocked())
        assertEquals(0, g1.attempts())

        val g2 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 11_000L, 20_000L, 102) { _, _ -> }
        assertFalse(g2.blocked())
        assertEquals(1, g2.attempts())

        val g3 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 21_000L, 30_000L, 103) { _, _ -> }
        assertFalse(g3.blocked())
        assertEquals(2, g3.attempts())

        val g4 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 31_000L, 40_000L, 104) { _, _ -> }
        assertTrue(g4.blocked())
        assertEquals(3, g4.attempts())
    }

    @Test
    fun healthyAndCancelAttemptPreventCrashCounting() = withTempDir { dir ->
        val guardFile = File(dir, "guard.properties")
        val g1 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 1_000L, 10_000L, 101) { _, _ -> }
        g1.healthy()

        val g2 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 11_000L, 20_000L, 102) { _, _ -> }
        assertFalse(g2.blocked())
        assertEquals(0, g2.attempts())
        g2.cancelAttempt()

        val g3 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 21_000L, 30_000L, 103) { _, _ -> }
        assertFalse(g3.blocked())
        assertEquals(0, g3.attempts())
    }

    @Test
    fun crashOutside600SecondWindowResetsCounter() = withTempDir { dir ->
        val guardFile = File(dir, "guard.properties")
        SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 1_000L, 10_000L, 101) { _, _ -> }
        SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 11_000L, 20_000L, 102) { _, _ -> }

        val afterWindow = SystemServerCrashGuard.enter(
            guardFile, 100, "fp-1", 0L, 700_000L, 700_000L, 103,
        ) { _, _ -> }
        assertFalse(afterWindow.blocked())
        assertEquals(0, afterWindow.attempts())
    }

    @Test
    fun rebootBootloopWithin600SecondsStillCountsAndBlocks() = withTempDir { dir ->
        val guardFile = File(dir, "guard.properties")
        SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 100_000L, 50_000L, 101) { _, _ -> }
        // カーネル再起動で単調時刻が巻き戻っても、ウォールクロック差が 600 秒以内ならカウントする。
        val g2 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 140_000L, 15_000L, 102) { _, _ -> }
        assertEquals(1, g2.attempts())
        val g3 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 180_000L, 12_000L, 103) { _, _ -> }
        assertEquals(2, g3.attempts())
        val g4 = SystemServerCrashGuard.enter(guardFile, 100, "fp-1", 0L, 220_000L, 10_000L, 104) { _, _ -> }
        assertTrue(g4.blocked())
    }

    @Test
    fun moduleVersionFingerprintAndResetEpochUnblockGuard() = withTempDir { dir ->
        val guardFile = File(dir, "guard.properties")
        fun tripBlock(moduleVer: Int, fp: String, epoch: Long) {
            var t = 1_000L
            repeat(4) { i ->
                SystemServerCrashGuard.enter(guardFile, moduleVer, fp, epoch, t, t, 200 + i) { _, _ -> }
                t += 5_000L
            }
        }

        tripBlock(100, "fp-1", 0L)
        val afterModuleUpdate = SystemServerCrashGuard.enter(
            guardFile, 101, "fp-1", 0L, 30_000L, 30_000L, 210,
        ) { _, _ -> }
        assertFalse(afterModuleUpdate.blocked())

        tripBlock(101, "fp-1", 0L)
        val afterFingerprintUpdate = SystemServerCrashGuard.enter(
            guardFile, 101, "fp-2", 0L, 30_000L, 30_000L, 211,
        ) { _, _ -> }
        assertFalse(afterFingerprintUpdate.blocked())

        tripBlock(101, "fp-2", 0L)
        val afterResetEpoch = SystemServerCrashGuard.enter(
            guardFile, 101, "fp-2", 555L, 30_000L, 30_000L, 212,
        ) { _, _ -> }
        assertFalse(afterResetEpoch.blocked())
    }

    @Test
    fun ioFailureLogsWarningInsteadOfThrowing() = withTempDir { dir ->
        // 既存ディレクトリと同名のファイルパスを指定して保存時の IOException を発生させる。
        val directoryAsTarget = File(dir, "blocked-dir").apply { mkdirs() }
        val warnings = mutableListOf<String>()
        val guard = SystemServerCrashGuard.enter(
            file = directoryAsTarget,
            moduleVersion = 100,
            fingerprint = "fp-1",
            resetEpoch = 0L,
            nowMillis = 1_000L,
            elapsedMillis = 1_000L,
            pid = 300,
            warnLog = { message, _ -> warnings += message },
        )
        assertFalse(guard.blocked())
        assertTrue(warnings.isNotEmpty())
    }
}
