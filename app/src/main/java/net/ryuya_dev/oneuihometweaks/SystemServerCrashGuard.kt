package net.ryuya_dev.oneuihometweaks

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * `system_server` 専用の軽量クラッシュ保護ガード。
 *
 * ブート直後の連続クラッシュによるブートループを防ぐため、600 秒窓で 3 回の未完了起動を検知した場合に
 * 次回以降の `system_server` フック適用を自動停止する。状態は一時ファイルへ書き出した上で
 * `fd.sync()` と原子リネームにより永続化し、I/O 失敗は `Log.w` で明示記録する。
 */
internal class SystemServerCrashGuard internal constructor(
    private val file: File,
    private val warnLog: (String, Throwable?) -> Unit = { msg, err ->
        if (err != null) Log.w(TAG, msg, err) else Log.w(TAG, msg)
    },
) {
    private val state: Properties = Properties()

    /** 現在クラッシュ保護によりフック適用が停止されているかを返す。 */
    @Synchronized
    fun blocked(): Boolean = state.getProperty("blocked", "false").toBoolean()

    /** 現在の連続クラッシュ試行回数を返す（テストおよび診断用）。 */
    @Synchronized
    internal fun attempts(): Int = state.getProperty("attempts", "0").toIntOrNull() ?: 0

    /**
     * 起動安定確認後に保護状態を正常完了へ更新する。
     * すでにブロック済みの場合は解除しない。
     */
    @Synchronized
    fun healthy() {
        if (blocked()) return
        state.setProperty("healthy", "true")
        state.setProperty("attempts", "0")
        saveSafely("healthy")
    }

    /**
     * 非対応環境やフック未登録で終了する経路の試行を取り消し、誤カウントを防ぐ。
     * すでにブロック済みの場合は解除しない。
     */
    @Synchronized
    fun cancelAttempt() {
        if (blocked()) return
        state.setProperty("healthy", "true")
        state.setProperty("attempts", "0")
        saveSafely("cancelAttempt")
    }

    @Synchronized
    private fun loadSafely() {
        try {
            FileInputStream(file).use { input -> state.load(input) }
        } catch (_: FileNotFoundException) {
            // 初回起動や手動リセット後はファイル不在のため既定状態から開始する。
        } catch (error: IOException) {
            warnLog("system_server クラッシュ保護ファイルの読み込みに失敗しました: ${file.path}", error)
        } catch (error: IllegalArgumentException) {
            warnLog("system_server クラッシュ保護ファイルの形式が不正のため初期化します: ${file.path}", error)
            state.clear()
        }
    }

    @Synchronized
    private fun saveSafely(operation: String) {
        try {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val pending = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(pending).use { out ->
                state.store(out, "One UI Home Tweaks system_server startup protection")
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    pending.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    pending.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (error: IOException) {
            warnLog("system_server クラッシュ保護ファイルの保存に失敗しました ($operation): ${file.path}", error)
        } catch (error: SecurityException) {
            warnLog("system_server クラッシュ保護ファイルの保存権限がありません ($operation): ${file.path}", error)
        }
    }

    companion object {
        private const val TAG = "OneUIHomeTweaks"
        const val DEFAULT_PATH: String = "/data/system/oneuihometweaks_system_guard.properties"
        const val CRASH_WINDOW_MS: Long = 600_000L
        const val MAX_CRASHES: Int = 3
        const val HEALTHY_DELAY_MS: Long = 50_000L

        private val schedulerLock = Any()
        private var healthyExecutor: ScheduledExecutorService? = null
        private var pendingHealthy: ScheduledFuture<*>? = null

        /** 実際の `system_server` 環境向けにクラッシュ保護へ入場する。 */
        fun enter(resetEpoch: Long = 0L): SystemServerCrashGuard = enter(
            file = File(DEFAULT_PATH),
            moduleVersion = BuildConfig.VERSION_CODE,
            fingerprint = Build.FINGERPRINT.orEmpty(),
            resetEpoch = resetEpoch,
            nowMillis = System.currentTimeMillis(),
            elapsedMillis = SystemClock.elapsedRealtime(),
            pid = Process.myPid(),
        )

        /** テスト可能な引数を受け取り、`system_server` のクラッシュ保護状態を評価・永続化する。 */
        internal fun enter(
            file: File,
            moduleVersion: Int,
            fingerprint: String,
            resetEpoch: Long,
            nowMillis: Long,
            elapsedMillis: Long,
            pid: Int,
            warnLog: (String, Throwable?) -> Unit = { msg, err ->
                if (err != null) Log.w(TAG, msg, err) else Log.w(TAG, msg)
            },
        ): SystemServerCrashGuard {
            val guard = SystemServerCrashGuard(file, warnLog)
            guard.loadSafely()

            val savedModuleVersion = guard.state.getProperty("moduleVersion", "0").toIntOrNull() ?: 0
            val savedFingerprint = guard.state.getProperty("fingerprint", "")
            val savedResetEpoch = guard.state.getProperty("resetEpoch", "0").toLongOrNull() ?: 0L
            if (
                shouldReset(
                    savedModuleVersion = savedModuleVersion,
                    currentModuleVersion = moduleVersion,
                    savedFingerprint = savedFingerprint,
                    currentFingerprint = fingerprint,
                    savedResetEpoch = savedResetEpoch,
                    currentResetEpoch = resetEpoch,
                )
            ) {
                guard.state.setProperty("blocked", "false")
                guard.state.remove("blockedSince")
                guard.state.setProperty("attempts", "0")
                guard.state.setProperty("healthy", "true")
            }

            var count = guard.state.getProperty("attempts", "0").toIntOrNull() ?: 0
            val previousHealthy = guard.state.getProperty("healthy", "true").toBoolean()
            val previousElapsed = guard.state.getProperty("elapsed", "0").toLongOrNull() ?: 0L
            val previousStarted = guard.state.getProperty("started", "0").toLongOrNull() ?: 0L
            if (!guard.blocked()) {
                count = nextAttemptCount(
                    previousCount = count,
                    previousHealthy = previousHealthy,
                    previousElapsed = previousElapsed,
                    currentElapsed = elapsedMillis,
                    previousStarted = previousStarted,
                    currentStarted = nowMillis,
                )
                val nowBlocked = count >= MAX_CRASHES
                guard.state.setProperty("blocked", nowBlocked.toString())
                if (nowBlocked) {
                    guard.state.setProperty("blockedSince", nowMillis.toString())
                }
            }

            guard.state.setProperty("schema", "1")
            guard.state.setProperty("moduleVersion", moduleVersion.toString())
            guard.state.setProperty("fingerprint", fingerprint)
            if (resetEpoch > 0L) {
                guard.state.setProperty("resetEpoch", resetEpoch.toString())
            }
            guard.state.setProperty("attempts", count.toString())
            guard.state.setProperty("started", nowMillis.toString())
            guard.state.setProperty("elapsed", elapsedMillis.toString())
            guard.state.setProperty("pid", pid.toString())
            guard.state.setProperty("healthy", "false")
            guard.saveSafely("enter")
            return guard
        }

        /** モジュール更新・OS Fingerprint 更新・ユーザーリセットエポック更新で保護を解除すべきか判定する。 */
        internal fun shouldReset(
            savedModuleVersion: Int,
            currentModuleVersion: Int,
            savedFingerprint: String,
            currentFingerprint: String,
            savedResetEpoch: Long,
            currentResetEpoch: Long,
        ): Boolean {
            if (savedModuleVersion != 0 && savedModuleVersion != currentModuleVersion) return true
            if (savedFingerprint.isNotEmpty() && savedFingerprint != currentFingerprint) return true
            return currentResetEpoch > 0L && currentResetEpoch != savedResetEpoch
        }

        /**
         * 前回の未完了起動からの経過時間に基づき次回のクラッシュ試行回数を算出する。
         *
         * `system_server` 再起動（単調時刻が継続）および端末再起動ループ（単調時刻が巻き戻るが
         * ウォールクロック差が 600 秒以内）の双方を 600 秒窓で検知する。
         */
        internal fun nextAttemptCount(
            previousCount: Int,
            previousHealthy: Boolean,
            previousElapsed: Long,
            currentElapsed: Long,
            previousStarted: Long,
            currentStarted: Long,
        ): Int {
            val bounded = previousCount.coerceIn(0, MAX_CRASHES)
            if (previousHealthy) return 0
            val withinMonotonicWindow =
                previousElapsed > 0L &&
                    currentElapsed >= previousElapsed &&
                    currentElapsed - previousElapsed <= CRASH_WINDOW_MS
            val withinWallWindowAfterReboot =
                previousElapsed > 0L &&
                    currentElapsed < previousElapsed &&
                    previousStarted > 0L &&
                    currentStarted >= previousStarted &&
                    currentStarted - previousStarted <= CRASH_WINDOW_MS
            if (!withinMonotonicWindow && !withinWallWindowAfterReboot) return 0
            return (bounded + 1).coerceAtMost(MAX_CRASHES)
        }

        /** 起動安定確認の遅延タイマーを予約し、指定時間経過後に `healthy()` を記録する。 */
        fun scheduleHealthy(guard: SystemServerCrashGuard, delayMs: Long = HEALTHY_DELAY_MS) {
            synchronized(schedulerLock) {
                pendingHealthy?.cancel(false)
                val executor = healthyExecutor ?: Executors.newSingleThreadScheduledExecutor { runnable ->
                    Thread(runnable, "OneUiSystemGuardHealthy").apply { isDaemon = true }
                }.also { healthyExecutor = it }
                pendingHealthy = executor.schedule(
                    {
                        try {
                            guard.healthy()
                        } finally {
                            synchronized(schedulerLock) {
                                pendingHealthy = null
                                healthyExecutor?.shutdown()
                                healthyExecutor = null
                            }
                        }
                    },
                    delayMs.coerceAtLeast(0L),
                    TimeUnit.MILLISECONDS,
                )
            }
        }

        /** ホットリロード退避時などに未実行の安定確認タイマーを停止する。 */
        fun cancelPendingHealthy() {
            synchronized(schedulerLock) {
                pendingHealthy?.cancel(false)
                pendingHealthy = null
                healthyExecutor?.shutdownNow()
                healthyExecutor = null
            }
        }
    }
}
