package net.ryuya_dev.oneuihometweaks

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * system_serverのRenderThread上に解放可能なまま滞留するGPUスクラッチキャッシュ
 * （TextureRenderTargetやBuffer Object等、計数十MB）を、system_server内に可視ウィンドウが無い
 * アイドル時間帯に限って安全に回収するフック。常駐スレッドや定期ポーリングは追加しない。
 */
@SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "PrivateApi")
internal object SystemServerGraphicsTrim {
    private const val INITIAL_DELAY_MS: Long = 5_000L
    private const val ACTIVITY_IDLE_DELAY_MS: Long = 10_000L
    private const val SCREEN_OFF_DELAY_MS: Long = 4_000L

    private val retired = AtomicBoolean(false)
    @Volatile private var scheduleAction: ((Long) -> Unit)? = null

    @Volatile private var register: ((Context) -> Unit)? = null
    val needsContext: Boolean get() = register != null

    @Synchronized
    fun attach(atm: Any) {
        val action = register ?: return
        val context = extractContext(atm) ?: return
        register = null
        action(context)
    }

    fun install() {
        try {
            val hrClass = Class.forName("android.graphics.HardwareRenderer")
            val trimCaches: Method =
                hrClass.getDeclaredMethod("trimCaches", Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            val cacheTrimAll: Int =
                hrClass.getDeclaredField("CACHE_TRIM_ALL").apply { isAccessible = true }.getInt(null)

            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wmgGetInstance: Method = wmgClass.getMethod("getInstance")
            val wmgViewsField: Field =
                wmgClass.getDeclaredField("mViews").apply { isAccessible = true }

            val main = Handler(Looper.getMainLooper())
            retired.set(false)

            fun hasVisibleSystemWindow(): Boolean =
                runCatching {
                    val instance = wmgGetInstance.invoke(null) ?: return false
                    val views = wmgViewsField.get(instance) as? List<*> ?: return false
                    views.any { (it as? View)?.windowVisibility == View.VISIBLE }
                }.getOrDefault(true)

            val trimTask = Runnable {
                if (retired.get() || hasVisibleSystemWindow()) return@Runnable
                runCatching {
                    trimCaches.invoke(null, cacheTrimAll)
                    val purged = NativeHeapPurge.purge()
                    HookEntry.log("SYSTEM_SERVER_GRAPHICS_TRIM_EXECUTED heapPurged=$purged")
                }.onFailure { error ->
                    HookEntry.log("SYSTEM_SERVER_GRAPHICS_TRIM_FAILED ${error.javaClass.simpleName}")
                }
            }

            val scheduler: (Long) -> Unit = { delayMs ->
                if (!retired.get()) {
                    main.removeCallbacks(trimTask)
                    main.postDelayed(trimTask, delayMs)
                }
            }
            scheduleAction = scheduler
            scheduler(INITIAL_DELAY_MS)

            var unregister: (() -> Unit)? = null
            register = { systemContext ->
                val receiver =
                    object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            if (retired.get()) return
                            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                                scheduler(SCREEN_OFF_DELAY_MS)
                            }
                        }
                    }
                // ActivityManagerService ロックを必要とする registerReceiver / unregisterReceiver は
                // WindowManagerGlobalLock を保持し得るホットリロード引退経路から隔離し、
                // 常にメイン Looper 上で順序通り実行することで AB-BA デッドロックを防ぐ。
                main.post {
                    if (retired.get()) return@post
                    runCatching {
                        systemContext.registerReceiver(
                            receiver,
                            IntentFilter(Intent.ACTION_SCREEN_OFF),
                            Context.RECEIVER_NOT_EXPORTED,
                        )
                        unregister = { systemContext.unregisterReceiver(receiver) }
                    }
                }
            }

            ModernHook.onGenerationRetired {
                retired.set(true)
                register = null
                scheduleAction = null
                main.removeCallbacks(trimTask)
                // RecentsFocusServer.handOff() が WindowManagerGlobalLock を保持した状態で呼ばれるため、
                // AMS ロックを取得する unregisterReceiver() は必ずロック外のメイン Looper へオフロードする。
                main.post {
                    runCatching { unregister?.invoke() }
                    unregister = null
                }
            }
            HookEntry.log("SYSTEM_SERVER_GRAPHICS_TRIM_READY")
        } catch (error: Exception) {
            HookEntry.log(
                "SYSTEM_SERVER_GRAPHICS_TRIM_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}"
            )
        } catch (error: LinkageError) {
            HookEntry.log(
                "SYSTEM_SERVER_GRAPHICS_TRIM_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}"
            )
        }
    }

    /** スナップショット記録などシステム描画が発生した後に、遅延GPUキャッシュ回収を再予約する。 */
    fun notifySnapshotActivity() {
        scheduleAction?.invoke(ACTIVITY_IDLE_DELAY_MS)
    }

    internal fun extractContext(atm: Any?): Context? {
        if (atm == null) return null
        return runCatching {
            var current: Class<*>? = atm.javaClass
            while (current != null) {
                try {
                    val value = current.getDeclaredField("mContext").apply { isAccessible = true }.get(atm)
                    if (value is Context) return@runCatching value
                } catch (_: NoSuchFieldException) {
                    // このクラスにフィールドがない場合も親クラスを調べる。
                }
                current = current.superclass
            }
            null
        }.getOrNull()
    }
}
