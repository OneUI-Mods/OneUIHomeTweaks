package net.ryuya_dev.oneuihometweaks

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import dev.ryuya.xposedkit.PendingOldHooks
import io.github.libxposed.api.XposedInterface
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols

/** API 102 が読み込む SystemUI フックを世代ごとに管理する。 */
internal object SystemUiCodeRuntime {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val pendingOldHooks = PendingOldHooks {
        HookEntry.log("SYSTEMUI_OLD_HOOK_UNHOOK_ERROR ${it.javaClass.simpleName}: ${it.message}")
    }
    private var host: Application? = null
    private var hostLoader: ClassLoader? = null
    private var markHealthy: Runnable? = null
    private var healthDeadline = 0L
    @Volatile private var reconnectState: Array<*>? = null

    private var clockOnlyGeneration = false

    internal fun resolveClockOnly(savedClockOnly: Any?, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        savedClockOnly == true || sdkInt < 36

    fun start(
        app: Application,
        loader: ClassLoader,
        guard: CrashGuard? = null,
        healthDelay: Long = 15_000L,
        clockOnly: Boolean = false,
    ) {
        if (Looper.myLooper() !== main.looper) {
            main.post { reportFailure { start(app, loader, guard, healthDelay, clockOnly) } }
            return
        }
        if (host != null) {
            guard?.cancelAttempt()
            return
        }
        val scope = SystemUiHookScope {
            HookEntry.log("SYSTEMUI_CODE_LIFECYCLE_ERROR ${it.javaClass.simpleName}: ${it.message}")
        }
        try {
            val session = ModernHook.beginDeoptSession(loader, "systemui")
            scope.onRetire { ModernHook.retireDeoptSession(session) }
            SystemUiHookScopes.bind(scope) { SignedSystemUiHooks(clockOnly).install(app, loader) }
            check(SystemUiHookScopes.trySwitch(scope) { it?.close() })
            session.scheduleCallGraph(app)
        } catch (error: Throwable) {
            scope.close()
            throw error
        }
        host = app
        hostLoader = loader
        clockOnlyGeneration = clockOnly
        if (guard != null) {
            val task = Runnable {
                markHealthy = null
                healthDeadline = 0L
                guard.healthy()
            }
            markHealthy = task
            healthDeadline = SystemClock.uptimeMillis() + healthDelay
            main.postDelayed(task, healthDelay)
        }
        HookEntry.log("SYSTEMUI_CODE_READY version=${BuildConfig.VERSION_CODE}")
    }

    fun handOff(save: (Array<*>) -> Unit): Boolean {
        return MainThreadReload.run(main) handOff@{
            val app = host
            val loader = hostLoader
            if (app == null || loader == null) {
                val state = reconnectState ?: return@handOff false
                save(state)
                reconnectState = null
                pendingOldHooks.unhookAll()
                DexSymbols.cancelPendingPreparation()
                return@handOff true
            }
            SystemUiHookScopes.tryRetire {
                // 世代間では稼働中の Android オブジェクトと直列化済みの検証結果だけを渡す。
                save(arrayOf(app, loader, SystemUiLiveObjects.exportState(),
                    DexRuntimeCache.exportProofs(), healthDeadline, clockOnlyGeneration))
            }.also { retired ->
                if (retired) {
                    pendingOldHooks.unhookAll()
                    markHealthy?.let(main::removeCallbacks)
                    markHealthy = null
                    healthDeadline = 0L
                    DexSymbols.cancelPendingPreparation()
                    host = null
                    hostLoader = null
                }
            }
        }
    }

    fun resume(state: Array<*>, oldHookHandles: Collection<XposedInterface.HookHandle>) {
        pendingOldHooks.track(oldHookHandles)
        try {
            val app = requireNotNull(state.getOrNull(0) as? Application)
            check(app.packageName == "com.android.systemui" && HostStartupGate.unlocked(app))
            check(MainThreadReload.run(main) {
                check(host == null)
                reconnectState = state
                DexSymbols.whenDiscovered(app) {
                    if (reconnectState !== state) return@whenDiscovered
                    try {
                        reportFailure {
                            SystemUiLiveObjects.importState(state.getOrNull(2))
                            DexRuntimeCache.importProofs(state.getOrNull(3))
                            val deadline = state.getOrNull(4) as? Long ?: 0L
                            val guard = if (deadline > 0) CrashGuard.resume(app) else null
                            val clockOnly = resolveClockOnly(state.getOrNull(5))
                            start(app, app.classLoader, guard,
                                (deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L), clockOnly)
                            HookEntry.log(
                                "ONEUI_MODS_HOT_RELOAD package=${BuildConfig.APPLICATION_ID} " +
                                    "version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}"
                            )
                        }
                    } finally {
                        if (reconnectState === state) reconnectState = null
                        pendingOldHooks.unhookAll()
                    }
                }
                true
            }) { "SystemUI main thread was unavailable for hook setup" }
        } catch (error: Throwable) {
            if (reconnectState === state) reconnectState = null
            pendingOldHooks.unhookAll()
            throw error
        }
    }

    private inline fun reportFailure(action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            HookEntry.log("SYSTEMUI_CODE_INSTALL_REJECTED ${error.javaClass.simpleName}: ${error.message}")
        } catch (error: LinkageError) {
            HookEntry.log("SYSTEMUI_CODE_INSTALL_REJECTED ${error.javaClass.simpleName}: ${error.message}")
        }
    }
}
