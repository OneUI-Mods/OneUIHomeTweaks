package net.ryuya_dev.oneuihometweaks

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import dev.ryuya.xposedkit.CrashGuardPolicy
import dev.ryuya.xposedkit.CrashGuardStorage
import java.io.File
import java.io.IOException

/** ホストごとの起動保護。今回の起動可否と、次回の停止予約を区別する。 */
class CrashGuard private constructor(
    private val file: File,
    private val hostSignature: String,
    private val resetEpoch: Long,
    private val isBlocked: Boolean,
) {
    fun blocked(): Boolean = isBlocked

    @Synchronized
    fun healthy() {
        if (isBlocked) return
        val state = CrashGuardPolicy.evaluateHealthy(BuildConfig.VERSION_CODE, hostSignature, resetEpoch)
        CrashGuardStorage.write(file, state, onWarn = ::warn)
    }

    fun cancelAttempt() = healthy()

    companion object {
        const val FILE: String = "net.ryuya_dev.oneuihometweaks.guard"
        private const val SYSTEM_UI_PREFIX = "com.android.systemui:"
        private val appearanceHelpers = setOf("edgelighting", "screenshot", "fgservices", "multiwindowui")

        internal fun isSystemUiAppearanceHelper(process: String?): Boolean =
            process?.startsWith(SYSTEM_UI_PREFIX) == true && process.removePrefix(SYSTEM_UI_PREFIX) in appearanceHelpers

        internal fun systemUiFiles() = listOf(FILE) + appearanceHelpers.map { "$FILE.$it" }

        @JvmStatic
        @Throws(Exception::class)
        fun enter(context: Context): CrashGuard = enter(context, context.packageName, FILE)

        /** 稼働中の世代から正常確認だけを引き継ぐ。3 回目の試行でも新規起動として扱わない。 */
        internal fun resume(context: Context): CrashGuard {
            val file = File(context.filesDir, FILE)
            val saved = CrashGuardStorage.read(file, onWarn = ::warn)
            return CrashGuard(file, saved.scopeSignature.substringBefore('|'), saved.resetEpoch, isBlocked = false)
        }

        internal fun enterSystemUiAppearanceHelper(context: Context, process: String): CrashGuard {
            require(isSystemUiAppearanceHelper(process))
            return enter(context, process, "$FILE.${process.removePrefix(SYSTEM_UI_PREFIX)}")
        }

        private fun enter(context: Context, processName: String, fileName: String): CrashGuard {
            val file = File(context.filesDir, fileName)
            val saved = CrashGuardStorage.read(file, onWarn = ::warn)
            val resetEpoch = ConfigProvider.guardResetEpoch(context).takeIf { it > 0L } ?: saved.resetEpoch
            val elapsed = SystemClock.elapsedRealtime()

            // 未完了の試行だけ署名の末尾に PID と起動時の経過時間を保存し、版の比較前に取り除く。
            val signatureParts = saved.scopeSignature.split('|')
            val savedVersion = signatureParts.first().toLongOrNull() ?: 0L
            val hostVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            }.getOrNull()?.takeIf { it > 0L } ?: savedVersion
            val hostSignature = hostVersion.toString()
            val previousPid = signatureParts.getOrNull(1)?.toIntOrNull()
            val previousElapsed = signatureParts.getOrNull(2)?.toLongOrNull() ?: 0L
            val confirmedCrash = previousPid != null && previousElapsed > 0L &&
                elapsed - previousElapsed in 0L..CrashGuardPolicy.DEFAULT_STRIKE_WINDOW_MS &&
                lastExit(context, processName, previousPid, saved.lastAttemptAtMs) == StartupPolicy.Exit.CRASH
            val current = if (previousPid != null && !confirmedCrash) {
                // 手動再起動、バックグラウンド ANR、終了理由不明、端末再起動では連続回数を引き継がない。
                CrashGuardPolicy.evaluateHealthy(BuildConfig.VERSION_CODE, hostSignature, resetEpoch)
            } else {
                saved.copy(scopeSignature = if (savedVersion > 0L) savedVersion.toString() else hostSignature)
            }
            val (allowed, next) = CrashGuardPolicy.evaluateBegin(
                current, BuildConfig.VERSION_CODE, hostSignature, resetEpoch,
            )
            if (saved.disabled && previousPid == null && allowed) {
                if (saved.resetEpoch != resetEpoch) {
                    HookEntry.log("GUARD_RESET_BY_USER process=$processName epoch=${saved.resetEpoch}->$resetEpoch")
                } else {
                    HookEntry.log(
                        "GUARD_RESET_ON_VERSION_CHANGE process=$processName " +
                            "module=${saved.moduleVersion}->${BuildConfig.VERSION_CODE} host=$savedVersion->$hostVersion",
                    )
                }
            }
            // 停止確定後は PID を残さず、以降の通常終了で保護が解除されるのを防ぐ。
            val state = if (allowed) {
                next.copy(scopeSignature = "$hostSignature|${Process.myPid()}|$elapsed")
            } else {
                next
            }
            if (!CrashGuardStorage.write(file, state, onWarn = ::warn)) {
                throw IOException("起動保護の状態を保存できません: $file")
            }
            return CrashGuard(file, hostSignature, resetEpoch, isBlocked = !allowed)
        }

        private fun lastExit(context: Context, processName: String, pid: Int, started: Long): StartupPolicy.Exit {
            try {
                val manager = context.getSystemService(ActivityManager::class.java)
                val exit = manager?.getHistoricalProcessExitReasons(context.packageName, pid, 8)
                    ?.firstOrNull { it.processName == processName && it.pid == pid && it.timestamp >= started }
                    ?: return StartupPolicy.Exit.UNKNOWN
                return StartupPolicy.classifyExit(exit.reason, exit.importance, exit.description)
            } catch (_: RuntimeException) {
                return StartupPolicy.Exit.UNKNOWN
            }
        }

        private fun warn(message: String, error: Throwable?) {
            HookEntry.log("GUARD_IO_ERROR $message ${error?.javaClass?.simpleName}")
        }
    }
}
