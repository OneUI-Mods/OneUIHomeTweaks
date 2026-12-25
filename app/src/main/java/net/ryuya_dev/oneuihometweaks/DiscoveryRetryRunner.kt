package net.ryuya_dev.oneuihometweaks

import android.os.Handler
import android.os.Looper
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache.PendingDiscoveryException

/** 探索が保留された試行の起動保護を取り消し、探索完了後に同じ起動処理をやり直す。 */
internal object DiscoveryRetryRunner {
    const val MAX_DISCOVERY_RETRIES = 8

    /** 保留した機能だけを登録元の世代で再試行する。世代終了後は登録しない。 */
    fun feature(
        name: String,
        onFailure: (Throwable) -> Unit = { HookEntry.log("${name}_UNAVAILABLE $it") },
        onComplete: (Boolean) -> Unit = {},
        post: (() -> Unit) -> Unit = { Handler(Looper.getMainLooper()).post(it) },
        install: () -> Boolean,
    ) {
        val scope = ModernHook.registrationScope()
        run<Unit>(
            shouldStop = { false },
            cancelAttempt = {},
            scheduleRetry = { _, retry ->
                DexRuntimeCache.whenWarmupIdle {
                    post {
                        if (scope == null) retry()
                        else SystemUiHookScopes.dispatch(scope, {}, retry)
                    }
                }
            },
            onFailure = { _, error ->
                onFailure(error)
                onComplete(false)
            },
        ) {
            onComplete(install())
        }
    }

    fun <G : Any> run(
        shouldStop: () -> Boolean,
        cancelAttempt: (G?) -> Unit,
        scheduleRetry: (PendingDiscoveryException, () -> Unit) -> Unit,
        onFailure: (Int, Throwable) -> Unit,
        install: (trackGuard: (G) -> Unit) -> Unit,
    ) {
        fun attempt(index: Int) {
            if (index > 0 && shouldStop()) return
            var activeGuard: G? = null
            try {
                install { activeGuard = it }
            } catch (error: Throwable) {
                cancelAttempt(activeGuard)
                if (error is PendingDiscoveryException && index < MAX_DISCOVERY_RETRIES) {
                    scheduleRetry(error) { attempt(index + 1) }
                } else {
                    onFailure(index, error)
                }
            }
        }
        attempt(0)
    }
}
