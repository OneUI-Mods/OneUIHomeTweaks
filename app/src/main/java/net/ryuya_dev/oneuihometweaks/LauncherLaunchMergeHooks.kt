package net.ryuya_dev.oneuihometweaks

import android.app.Application
import android.os.Build
import android.os.IBinder
import android.view.SurfaceControl
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * メイン画面（`displayId == 0`）でアプリ起動アニメーション（`ShellAnimationRunner`）を再生中に、
 * 無関係な仮想ディスプレイ（`displayId > 0`）のウィンドウ追加トランジションが `mergeAnimation` で割り込んで
 * `onAnimationCancelled()` により起動アニメを途中切断してしまう純正 One UI の競合を解消するフック。
 *
 * 対象トランジションがセカンダリ／仮想ディスプレイのみで構成されている場合、
 * `IRemoteTransition.mergeAnimation` の正規契約通りに `t.apply()`・`info.releaseAllSurfaces()`・
 * `finishCallback.onTransitionFinished(null, null)` のみを実行して吸収し、
 * メイン画面の起動アニメーションを最後まで滑らかに完走させる。
 */
internal object LauncherLaunchMergeHooks {
    private const val REMOTE_ANIMATION_RUNNER_COMPAT =
        "com.android.systemui.animation.RemoteAnimationRunnerCompat"
    private const val REMOTE_TRANSITION_STUB = "android.window.RemoteTransitionStub"
    private const val TRANSITION_INFO = "android.window.TransitionInfo"
    private const val FINISH_CALLBACK = "android.window.IRemoteTransitionFinishedCallback"
    private const val WINDOW_CONTAINER_TRANSACTION = "android.window.WindowContainerTransaction"
    private const val SHELL_ANIMATION_RUNNER = "com.honeyspace.transition.ShellAnimationRunner"

    fun install(app: Application, loader: ClassLoader) {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            installHooks(loader)
            HookEntry.log("LAUNCHER_LAUNCH_MERGE_FIX_READY")
        } catch (error: Exception) {
            HookEntry.log("LAUNCHER_LAUNCH_MERGE_FIX_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        } catch (error: LinkageError) {
            HookEntry.log("LAUNCHER_LAUNCH_MERGE_FIX_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun installHooks(loader: ClassLoader) {
        val compatClass = DexSymbols.findClass(REMOTE_ANIMATION_RUNNER_COMPAT, false, loader)
        val stubBaseClass = DexSymbols.findClass(REMOTE_TRANSITION_STUB, false, loader)
        val transitionInfoClass = DexSymbols.findClass(TRANSITION_INFO, false, loader)
        val finishCallbackClass = DexSymbols.findClass(FINISH_CALLBACK, false, loader)
        val wctClass = DexSymbols.findClass(WINDOW_CONTAINER_TRANSACTION, false, loader)
        val shellRunnerClass = runCatching {
            DexSymbols.findClass(SHELL_ANIMATION_RUNNER, false, loader)
        }.getOrNull()

        val wrapperClass = resolveWrapperStubClass(compatClass, stubBaseClass, loader)
            ?: throw IllegalStateException("RemoteAnimationRunnerCompat wrapper stub not found")

        val mergeMethod = wrapperClass.declaredMethods.firstOrNull { method ->
            method.name == "mergeAnimation" &&
                method.parameterTypes.size == 5 &&
                method.parameterTypes[0] == IBinder::class.java &&
                method.parameterTypes[1] == transitionInfoClass &&
                method.parameterTypes[2] == SurfaceControl.Transaction::class.java &&
                method.parameterTypes[3] == IBinder::class.java &&
                method.parameterTypes[4] == finishCallbackClass
        } ?: throw IllegalStateException("mergeAnimation signature mismatch in ${wrapperClass.name}")
        mergeMethod.isAccessible = true

        val finishRunnablesField = wrapperClass.declaredFields.firstOrNull { field ->
            field.name == "mFinishRunnables" || Map::class.java.isAssignableFrom(field.type)
        }?.apply { isAccessible = true }
        val runnerField = wrapperClass.declaredFields.firstOrNull { field ->
            field.name.contains("runner", ignoreCase = true) ||
                field.type.name.contains("IRemoteAnimationRunner")
        }?.apply { isAccessible = true }

        val getChangesMethod = transitionInfoClass.getMethod("getChanges")
        val getRootCountMethod = transitionInfoClass.getMethod("getRootCount")
        val getRootMethod = transitionInfoClass.getMethod("getRoot", Int::class.javaPrimitiveType)
        val releaseAllSurfacesMethod = transitionInfoClass.getMethod("releaseAllSurfaces")

        val changeClass = DexSymbols.findClass("$TRANSITION_INFO\$Change", false, loader)
        val getStartDisplayIdMethod = runCatching { changeClass.getMethod("getStartDisplayId") }.getOrNull()
        val getEndDisplayIdMethod = runCatching { changeClass.getMethod("getEndDisplayId") }.getOrNull()

        val rootClass = DexSymbols.findClass("$TRANSITION_INFO\$Root", false, loader)
        val getRootDisplayIdMethod = runCatching { rootClass.getMethod("getDisplayId") }.getOrNull()

        val onTransitionFinishedMethod = finishCallbackClass.getMethod(
            "onTransitionFinished",
            wctClass,
            SurfaceControl.Transaction::class.java,
        )

        val api = MergeApi(
            finishRunnablesField = finishRunnablesField,
            runnerField = runnerField,
            shellRunnerClass = shellRunnerClass,
            getChangesMethod = getChangesMethod,
            getRootCountMethod = getRootCountMethod,
            getRootMethod = getRootMethod,
            releaseAllSurfacesMethod = releaseAllSurfacesMethod,
            getStartDisplayIdMethod = getStartDisplayIdMethod,
            getEndDisplayIdMethod = getEndDisplayIdMethod,
            getRootDisplayIdMethod = getRootDisplayIdMethod,
            onTransitionFinishedMethod = onTransitionFinishedMethod,
        )

        ModernHook.hookMethod(
            mergeMethod,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val stub = param.thisObject ?: return
                    val info = param.args[1] ?: return
                    val tx = param.args[2] as? SurfaceControl.Transaction ?: return
                    val mergeTarget = param.args[3] as? IBinder ?: return
                    val finishCallback = param.args[4] ?: return

                    if (!isActiveShellRunnerTarget(stub, mergeTarget, api)) return

                    val changeDisplayIds = collectChangeDisplayIds(info, api)
                    val rootDisplayIds = collectRootDisplayIds(info, api)
                    if (
                        !LauncherLaunchMergePolicy.shouldAbsorbSecondaryDisplayMerge(
                            changeDisplayIds = changeDisplayIds,
                            rootDisplayIds = rootDisplayIds,
                        )
                    ) {
                        return
                    }

                    // セカンダリ／仮想ディスプレイ専用の割り込みトランジションを正規に完了させ、
                    // メイン画面で再生中のアプリ起動アニメーションへのキャンセル波及を防ぐ。
                    runCatching {
                        tx.apply()
                    }.onFailure { error ->
                        HookEntry.log("LAUNCHER_LAUNCH_MERGE_TX_WARN ${error.javaClass.simpleName}")
                    }
                    runCatching { tx.close() }
                    runCatching { api.releaseAllSurfacesMethod.invoke(info) }
                    runCatching { api.onTransitionFinishedMethod.invoke(finishCallback, null, null) }
                        .onFailure { error ->
                            HookEntry.log("LAUNCHER_LAUNCH_MERGE_FINISH_WARN ${error.javaClass.simpleName}")
                        }
                    param.setResult(null)
                    HookEntry.log(
                        "LAUNCHER_LAUNCH_MERGE_ABSORBED changes=${changeDisplayIds.joinToString(",")} " +
                            "roots=${rootDisplayIds.joinToString(",")}",
                    )
                }
            },
        )
    }

    private fun resolveWrapperStubClass(
        compatClass: Class<*>,
        stubBaseClass: Class<*>,
        loader: ClassLoader,
    ): Class<*>? {
        compatClass.declaredClasses.firstOrNull { stubBaseClass.isAssignableFrom(it) }?.let { return it }
        for (index in 1..4) {
            val candidate = runCatching {
                DexSymbols.findClass("${compatClass.name}\$$index", false, loader)
            }.getOrNull()
            if (candidate != null && stubBaseClass.isAssignableFrom(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun isActiveShellRunnerTarget(stub: Any, mergeTarget: IBinder, api: MergeApi): Boolean {
        val shellClass = api.shellRunnerClass
        if (shellClass != null && api.runnerField != null) {
            val runner = runCatching { api.runnerField.get(stub) }.getOrNull()
            if (runner == null || !shellClass.isInstance(runner)) return false
        }
        val mapField = api.finishRunnablesField ?: return true
        val finishMap = runCatching { mapField.get(stub) as? Map<*, *> }.getOrNull() ?: return true
        return synchronized(finishMap) { finishMap.containsKey(mergeTarget) }
    }

    private fun collectChangeDisplayIds(info: Any, api: MergeApi): IntArray {
        val changes = runCatching { api.getChangesMethod.invoke(info) as? List<*> }.getOrNull()
            ?: return IntArray(0)
        if (changes.isEmpty()) return IntArray(0)
        val result = ArrayList<Int>(changes.size * 2)
        for (change in changes) {
            if (change == null) continue
            val startId = runCatching { api.getStartDisplayIdMethod?.invoke(change) as? Int }.getOrNull()
            val endId = runCatching { api.getEndDisplayIdMethod?.invoke(change) as? Int }.getOrNull()
            if (startId != null) result.add(startId)
            if (endId != null) result.add(endId)
        }
        return result.toIntArray()
    }

    private fun collectRootDisplayIds(info: Any, api: MergeApi): IntArray {
        val count = runCatching { api.getRootCountMethod.invoke(info) as? Int }.getOrNull() ?: 0
        if (count <= 0) return IntArray(0)
        val result = IntArray(count) { -1 }
        for (i in 0 until count) {
            val root = runCatching { api.getRootMethod.invoke(info, i) }.getOrNull() ?: continue
            val displayId = runCatching { api.getRootDisplayIdMethod?.invoke(root) as? Int }.getOrNull()
            if (displayId != null) {
                result[i] = displayId
            }
        }
        return result
    }

    private class MergeApi(
        val finishRunnablesField: Field?,
        val runnerField: Field?,
        val shellRunnerClass: Class<*>?,
        val getChangesMethod: Method,
        val getRootCountMethod: Method,
        val getRootMethod: Method,
        val releaseAllSurfacesMethod: Method,
        val getStartDisplayIdMethod: Method?,
        val getEndDisplayIdMethod: Method?,
        val getRootDisplayIdMethod: Method?,
        val onTransitionFinishedMethod: Method,
    )
}
