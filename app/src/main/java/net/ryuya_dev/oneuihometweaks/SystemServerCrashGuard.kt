package net.ryuya_dev.oneuihometweaks

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import dev.ryuya.xposedkit.CrashGuardPolicy
import dev.ryuya.xposedkit.CrashGuardStorage
import dev.ryuya.xposedkit.SystemServerCrashGuard as KitSystemServerCrashGuard
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** システムの起動判定と正常確認を同じモジュール、端末、解除世代に結び付ける。 */
internal class SystemServerCrashGuard private constructor(
    file: File,
    warnLog: (String, Throwable?) -> Unit,
    private val moduleVersion: Int,
    private val fingerprint: String,
    private val resetEpoch: Long,
) {
    internal constructor(
        file: File,
        warnLog: (String, Throwable?) -> Unit = ::warn,
    ) : this(file, warnLog, 0, "", 0L)

    private val kit = KitSystemServerCrashGuard(
        filePath = file.path,
        logTag = TAG,
        maxStrikes = MAX_CRASHES,
        strikeWindowMs = CRASH_WINDOW_MS,
        healthyDelayMs = HEALTHY_DELAY_MS,
        onWarn = warnLog,
    )
    private var isBlocked = false
    private var previousAttempts = 0

    @Synchronized
    fun blocked(): Boolean = isBlocked

    /** 許可された今回の試行を除き、未完了だった起動の数だけを返す。 */
    @Synchronized
    internal fun attempts(): Int = previousAttempts

    @Synchronized
    fun healthy() {
        if (isBlocked) return
        kit.markHealthy(moduleVersion, fingerprint, resetEpoch)
        previousAttempts = 0
    }

    fun cancelAttempt() = healthy()

    companion object {
        private const val TAG = "OneUIHomeTweaks"
        const val DEFAULT_PATH: String = "/data/system/oneuihometweaks_system_guard.properties"
        const val CRASH_WINDOW_MS: Long = CrashGuardPolicy.DEFAULT_STRIKE_WINDOW_MS
        const val MAX_CRASHES: Int = CrashGuardPolicy.DEFAULT_MAX_STRIKES
        const val HEALTHY_DELAY_MS: Long = CrashGuardPolicy.DEFAULT_SYSTEM_HEALTHY_DELAY_MS

        private fun warn(message: String, error: Throwable?) {
            if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        }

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

        /** 経過時間とプロセス番号は従来の呼び出し元のために残し、判定には実時間を使う。 */
        @Suppress("UNUSED_PARAMETER")
        internal fun enter(
            file: File,
            moduleVersion: Int,
            fingerprint: String,
            resetEpoch: Long,
            nowMillis: Long,
            elapsedMillis: Long,
            pid: Int,
            warnLog: (String, Throwable?) -> Unit = ::warn,
        ): SystemServerCrashGuard {
            val guard = SystemServerCrashGuard(file, warnLog, moduleVersion, fingerprint, resetEpoch)
            val allowed = guard.kit.beginAttempt(moduleVersion, fingerprint, resetEpoch, nowMs = nowMillis)
            // 3 回目の保存時点で次回の停止が予約されるが、今回の正常確認はまだ有効。
            guard.isBlocked = !allowed
            guard.previousAttempts = if (allowed) {
                val saved = CrashGuardStorage.read(file, signatureKey = "fingerprint", onWarn = warnLog)
                (saved.strikes - 1).coerceIn(0, MAX_CRASHES - 1)
            } else {
                MAX_CRASHES
            }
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
