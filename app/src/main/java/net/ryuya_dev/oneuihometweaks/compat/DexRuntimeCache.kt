package net.ryuya_dev.oneuihometweaks.compat

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import net.ryuya_dev.oneuihometweaks.BackgroundExecutors
import net.ryuya_dev.oneuihometweaks.HookEntry
import org.luckypray.dexkit.DexKitBridge
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * 機能別 DexKit 探索結果の永続・インメモリキャッシュ。
 *
 * キャッシュヒット時は即座に結果を返し、ホストのメインスレッド上で初回キャッシュミスが発生した場合は
 * 同期スキャンによる ANR を防ぐためバックグラウンドワーカーへ解析と保存を逃がす。
 */
object DexRuntimeCache {
    /** メインスレッド上で初回探索がバックグラウンドへ委譲されたことを示す非致命例外。 */
    class PendingDiscoveryException(rule: String) :
        IllegalStateException("DexKit discovery deferred to background worker: $rule")

    @Volatile private var hostContext: Context? = null
    private val memoryProofs = ConcurrentHashMap<Pair<String, String>, Map<String, String?>>()
    private val failures = ConcurrentHashMap<Pair<String, String>, String>()
    private val inFlight = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val idleCallbacks = mutableListOf<() -> Unit>()
    private val worker: Executor by lazy {
        BackgroundExecutors.serial("DexRuntimeDiscovery", daemon = true)
    }

    /** テスト用のメインスレッド判定フック。実機では Looper 比較を使用する。 */
    @Volatile
    internal var mainThreadCheck: () -> Boolean = {
        runCatching { Looper.getMainLooper() === Looper.myLooper() }.getOrDefault(false)
    }

    /** テスト用のワーカー差し替えフック。 */
    @Volatile
    internal var workerOverride: Executor? = null

    fun exportProofs(): Array<Bundle> = memoryProofs.map { (key, evidence) ->
        Bundle().apply {
            putString("apk", key.first)
            putString("rule", key.second)
            putByteArray("evidence", GenerationStore.encode(GenerationStore.Result("ready", evidence)))
        }
    }.toTypedArray()

    fun importProofs(snapshot: Any?) {
        for (entry in snapshot as? Array<*> ?: return) {
            val bundle = entry as? Bundle ?: continue
            val apk = bundle.getString("apk") ?: continue
            val rule = bundle.getString("rule") ?: continue
            val bytes = bundle.getByteArray("evidence") ?: continue
            val result = GenerationStore.decode(bytes)
            if (result.state == "ready") memoryProofs[apk to rule] = result.bindings
        }
    }

    fun configure(context: Context) {
        hostContext = context
    }

    /** ホストプロセスの APK パスを返す。未構成時は null。 */
    fun hostApkPath(): String? = hostContext?.applicationInfo?.sourceDir

    /** テスト用にインメモリキャッシュと実行中状態をクリアする。 */
    internal fun clearForTest() {
        memoryProofs.clear()
        failures.clear()
        inFlight.clear()
        synchronized(idleCallbacks) { idleCallbacks.clear() }
    }

    /** バックグラウンドで実行中のウォームアップがすべて完了したタイミングでコールバックを実行する。 */
    internal fun whenWarmupIdle(action: () -> Unit) {
        val runNow = synchronized(idleCallbacks) {
            if (inFlight.isEmpty()) true
            else {
                idleCallbacks += action
                false
            }
        }
        if (runNow) action()
    }

    fun query(
        apk: String,
        rule: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): Map<String, String?> =
        runOffMainOrSync(apk, rule, null) { loadOrExplore(apk, rule, block) }
            ?: throw PendingDiscoveryException(rule)

    private fun loadOrExplore(
        apk: String,
        rule: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): Map<String, String?> {
        val context = checkNotNull(hostContext) { "Discovery cache not configured" }
        val uri = Uri.parse("content://${DexKitConfig.MODULE_ID}.dexkit/ready")
        val request =
            Bundle().apply {
                putString("apk", apk)
                putString("rule", rule)
            }
        val start =
            checkNotNull(
                callUnstableProvider(context, uri, "feature_begin", context.packageName, request)
            ) { "DexKit provider unavailable" }
        val token = start.getString("token")
        val result = if (token == null) {
            GenerationStore.decode(checkNotNull(start.getByteArray("snapshot")))
        } else {
            exploreAndFinish(context, uri, apk, rule, token, block)
        }
        check(result.state == "ready") {
            "Discovery unavailable for this version: ${result.state}" +
                (result.bindings["detail"]?.let { " ($it)" } ?: "")
        }
        return result.bindings
    }

    private fun notifyIfIdle() {
        val callbacks = synchronized(idleCallbacks) {
            if (inFlight.isNotEmpty() || idleCallbacks.isEmpty()) emptyList()
            else idleCallbacks.toList().also { idleCallbacks.clear() }
        }
        callbacks.forEach { runCatching(it) }
    }

    private fun exploreAndFinish(
        context: Context,
        uri: Uri,
        apk: String,
        rule: String,
        token: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): GenerationStore.Result {
        val explored =
            try {
                DexKitNative.load()
                DexKitBridge.create(apk).use { bridge ->
                    bridge.setThreadNum(2)
                    GenerationStore.Result("ready", block(bridge))
                }
            } catch (pending: PendingDiscoveryException) {
                throw pending
            } catch (error: Exception) {
                discoveryFailure("failed", error)
            } catch (error: LinkageError) {
                discoveryFailure("native-unavailable", error)
            }
        val bytes = GenerationStore.encode(explored)
        check(bytes.size <= 512 * 1024) { "Feature result too large" }
        val finishRequest =
            Bundle().apply {
                putString("apk", apk)
                putString("rule", rule)
                putString("token", token)
                putByteArray("snapshot", bytes)
            }
        val saved =
            callUnstableProvider(context, uri, "feature_finish", context.packageName, finishRequest)
        check(saved?.getBoolean("saved") == true) { "Discovery claim changed" }
        return explored
    }

    /**
     * プロバイダー終了時にホストプロセスが道連れ終了しないよう、不安定クライアント経由で `call` を実行する。
     */
    internal fun callUnstableProvider(
        context: Context,
        uri: Uri,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? {
        val client = context.contentResolver.acquireUnstableContentProviderClient(uri) ?: return null
        return try {
            client.call(method, arg, extras)
        } finally {
            runCatching { client.close() }
        }
    }

    /** メモリミス時は Provider の取得・永続キャッシュの読込から完了通知まで同じワーカーで行う。 */
    internal fun runOffMainOrSync(
        apk: String,
        rule: String,
        cached: Map<String, String?>?,
        discover: () -> Map<String, String?>,
    ): Map<String, String?>? {
        val key = apk to rule
        memoryProofs[key]?.let { return it }
        if (cached != null) return cached.also { memoryProofs[key] = it }
        failures[key]?.let { error(it) }
        val defer = mainThreadCheck()
        if (!inFlight.add(key)) return null

        fun finish() {
            inFlight.remove(key)
            notifyIfIdle()
        }
        fun resolve(): Map<String, String?> {
            memoryProofs[key]?.let { return it }
            failures[key]?.let { error(it) }
            return discover().also { memoryProofs[key] = it }
        }
        if (!defer) {
            try {
                return resolve()
            } finally {
                finish()
            }
        }
        try {
            (workerOverride ?: worker).execute {
                try {
                    resolve()
                } catch (_: PendingDiscoveryException) {
                    // 依存先の探索が終わるまでは非対応と確定しない。
                } catch (error: Throwable) {
                    // 次の登録試行で実際の失敗を返し、同じ世代で無限に再予約しない。
                    failures[key] = "${error.javaClass.simpleName}: ${error.message}"
                } finally {
                    finish()
                }
            }
        } catch (error: RuntimeException) {
            finish()
            throw error
        }
        return null
    }

    private fun discoveryFailure(state: String, error: Throwable): GenerationStore.Result {
        val message = error.message?.take(280)?.let { ": $it" } ?: ""
        return GenerationStore.Result(state, mapOf("detail" to error.javaClass.simpleName + message))
    }

    fun list(values: Map<String, String?>, key: String): List<String> =
        (0 until (values["$key.count"]?.toInt() ?: 0)).map { checkNotNull(values["$key.$it"]) }

    fun putList(values: MutableMap<String, String?>, key: String, list: List<String>) {
        values["$key.count"] = list.size.toString()
        list.forEachIndexed { index, value -> values["$key.$index"] = value }
    }
}
