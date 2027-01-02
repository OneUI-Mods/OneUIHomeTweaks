package net.ryuya_dev.oneuihometweaks

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache
import org.luckypray.dexkit.DexKitBridge

/**
 * SystemUIの通知シェード／クイックパネル制御クラス（ShadeControllerImpl）と
 * 開閉メソッド・展開状態フィールドをDexKitで一意に特定する。
 */
internal object SystemUiIdleGraphicsTrimDiscovery {
    const val RULE: String = "systemui-idle-graphics-trim-v1"
    private const val HIDE_MARKER: String = "ShadeControllerImpl#makeExpandedInvisible"

    fun resolve(dex: DexKitBridge): Map<String, String?> {
        val hideMethod =
            dex.findMethod {
                matcher {
                    usingStrings(HIDE_MARKER)
                    paramCount = 0
                    returnType = "void"
                }
            }.filter { !Modifier.isStatic(it.modifiers) }.singleOrNull() ?: return emptyMap()

        val owner = hideMethod.declaredClass ?: return emptyMap()
        val showMethod =
            owner.methods
                .filter {
                    !Modifier.isStatic(it.modifiers) &&
                        it.paramTypeNames == listOf("boolean") &&
                        it.returnTypeName == "void" &&
                        (it.name == "makeExpandedVisible" ||
                            it.usingStrings.any { text -> text.contains("makeExpandedVisible") })
                }
                .singleOrNull() ?: return emptyMap()

        val expandedField =
            hideMethod.usingFields
                .map { it.field }
                .distinctBy { it.descriptor }
                .filter {
                    it.declaredClassName == owner.name &&
                        !Modifier.isStatic(it.modifiers) &&
                        it.typeName == "boolean"
                }
                .singleOrNull() ?: return emptyMap()

        return mapOf(
            "controller" to owner.name,
            "hide" to hideMethod.name,
            "show" to showMethod.name,
            "expanded" to expandedField.name,
        )
    }
}

/**
 * SystemUIでシェードが閉じたあともステータスバー常時表示により回収されずに残る
 * CPUグリフキャッシュ（十数MB）および解放可能なGPUスクラッチキャッシュを、
 * シェード非展開で一定時間経過したタイミングでのみ安全に回収するフック。
 */
@SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "PrivateApi")
internal object SystemUiIdleGraphicsTrim {
    const val KEY: String = "systemui_graphics_trim"
    const val DEFAULT_ENABLED: Boolean = true
    private const val IDLE_DELAY_MS: Long = 15_000L
    private const val INITIAL_DELAY_MS: Long = 6_000L
    private const val SCREEN_OFF_DELAY_MS: Long = 3_000L

    fun install(app: Context, loader: ClassLoader) {
        val handles = mutableListOf<ModernHook.Handle>()
        var pendingWorker: ThreadPoolExecutor? = null
        var cleanup: (() -> Unit)? = null
        try {
            val bindings =
                DexRuntimeCache.query(
                    app.applicationInfo.sourceDir,
                    SystemUiIdleGraphicsTrimDiscovery.RULE,
                    SystemUiIdleGraphicsTrimDiscovery::resolve,
                )
            val controllerName = bindings["controller"] ?: return
            val hideName = bindings["hide"] ?: return
            val showName = bindings["show"] ?: return
            val expandedName = bindings["expanded"] ?: return

            val controllerClass = Class.forName(controllerName, false, loader)
            val hideMethod =
                controllerClass.getDeclaredMethod(hideName).apply { isAccessible = true }
            val showMethod =
                controllerClass
                    .getDeclaredMethod(showName, Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }
            val expandedField: Field =
                controllerClass.getDeclaredField(expandedName).apply { isAccessible = true }
            check(expandedField.type == Boolean::class.javaPrimitiveType)

            val hrClass = Class.forName("android.graphics.HardwareRenderer")
            val trimCaches: Method =
                hrClass.getDeclaredMethod("trimCaches", Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            val cacheTrimAll: Int =
                hrClass.getDeclaredField("CACHE_TRIM_ALL").apply { isAccessible = true }.getInt(null)

            val main = Handler(Looper.getMainLooper())
            val worker = BackgroundExecutors.serial("OneUiSystemUiTrimConfig")
            pendingWorker = worker

            val enabled = AtomicBoolean(DEFAULT_ENABLED)
            val retired = AtomicBoolean(false)
            val shadeExpanded = AtomicBoolean(false)
            var lastController: java.lang.ref.WeakReference<Any>? = null

            val trimTask = Runnable {
                if (retired.get() || !enabled.get() || shadeExpanded.get()) return@Runnable
                val ctrl = lastController?.get()
                if (ctrl != null && runCatching { expandedField.getBoolean(ctrl) }.getOrDefault(false)) {
                    return@Runnable
                }
                runCatching {
                    // 描画コンテキストを維持したまま、CPUグリフキャッシュと未使用GPUスクラッチだけを解放する。
                    trimCaches.invoke(null, cacheTrimAll)
                    worker.execute {
                        if (!retired.get()) {
                            val purged = NativeHeapPurge.purge()
                            HookEntry.log("SYSTEMUI_GRAPHICS_TRIM_EXECUTED heapPurged=$purged")
                        }
                    }
                }.onFailure { error ->
                    HookEntry.log("SYSTEMUI_GRAPHICS_TRIM_FAILED ${error.javaClass.simpleName}")
                }
            }

            fun schedule(delayMs: Long) {
                if (retired.get() || !enabled.get() || shadeExpanded.get()) return
                main.removeCallbacks(trimTask)
                main.postDelayed(trimTask, delayMs)
            }

            fun readConfig() {
                if (retired.get()) return
                val uri = ConfigProvider.URI ?: return
                runCatching {
                    app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use
                        val master =
                            cursor.getInt(cursor.getColumnIndexOrThrow("enabled")) != 0 &&
                                cursor.getInt(cursor.getColumnIndexOrThrow("systemui_enabled")) != 0
                        val col = cursor.getColumnIndex(KEY)
                        val next = master && (col < 0 || cursor.getInt(col) != 0)
                        enabled.set(next)
                        main.post {
                            if (next) schedule(INITIAL_DELAY_MS) else main.removeCallbacks(trimTask)
                        }
                    }
                }
            }

            handles += ModernHook.aroundMethod(showMethod) { chain ->
                shadeExpanded.set(true)
                main.removeCallbacks(trimTask)
                chain.thisObject?.let { lastController = java.lang.ref.WeakReference(it) }
                chain.proceed()
            }
            handles += ModernHook.aroundMethod(hideMethod) { chain ->
                val result = chain.proceed()
                chain.thisObject?.let { ctrl ->
                    lastController = java.lang.ref.WeakReference(ctrl)
                    shadeExpanded.set(
                        runCatching { expandedField.getBoolean(ctrl) }.getOrDefault(false)
                    )
                }
                if (!shadeExpanded.get()) schedule(IDLE_DELAY_MS)
                result
            }

            val observer =
                object : ContentObserver(main) {
                    override fun onChange(selfChange: Boolean) {
                        if (!retired.get()) runCatching { worker.execute { readConfig() } }
                    }
                }
            val screenOffReceiver =
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                            schedule(SCREEN_OFF_DELAY_MS)
                        }
                    }
                }
            val close = {
                retired.set(true)
                main.removeCallbacks(trimTask)
                worker.shutdown()
                runCatching { app.contentResolver.unregisterContentObserver(observer) }
                runCatching { app.unregisterReceiver(screenOffReceiver) }
                Unit
            }
            cleanup = close
            ModernHook.onGenerationRetired(close)
            ModernHook.afterGenerationActivation {
                if (retired.get()) return@afterGenerationActivation
                try {
                    ConfigProvider.URI?.let { app.contentResolver.registerContentObserver(it, false, observer) }
                    app.registerReceiver(
                        screenOffReceiver,
                        IntentFilter(Intent.ACTION_SCREEN_OFF),
                        Context.RECEIVER_NOT_EXPORTED,
                    )
                    runCatching { worker.execute { readConfig() } }
                } catch (error: Throwable) {
                    close()
                    handles.asReversed().forEach { runCatching { it.unhook() } }
                    HookEntry.log("SYSTEMUI_GRAPHICS_TRIM_UNAVAILABLE $error")
                }
            }
            HookEntry.log(
                "SYSTEMUI_GRAPHICS_TRIM_READY class=$controllerName hide=$hideName show=$showName field=$expandedName"
            )
        } catch (error: Throwable) {
            handles.asReversed().forEach { runCatching { it.unhook() } }
            cleanup?.invoke() ?: pendingWorker?.shutdown()
            if (error is DexRuntimeCache.PendingDiscoveryException) throw error
            HookEntry.log(
                "SYSTEMUI_GRAPHICS_TRIM_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}"
            )
        }
    }
}
