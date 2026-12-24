package net.ryuya_dev.oneuihometweaks

import android.os.Build
import dev.ryuya.xposedkit.snapshotPairs
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod

/**
 * One UIのsystem_serverは実行中タスク用に最大20枚（1枚あたり約18 MBの非圧縮grallocバッファ）の
 * フル解像度スナップショットをメモリに保持する。
 * 標準実装は欠損時にディスク上の低解像度コピーへ安全にフォールバックするため、
 * TaskSnapshotCache・ActivitySnapshotCacheの上限を直近分へ抑え、世代終了時に標準上限へ復元する。
 */
internal object StockSnapshotCacheTrim {
    const val KEY = "snapshot_keep"
    const val AOSP = 5
    const val MIN = 2
    const val MAX = 20
    private const val ACTIVITY_MAX = 2

    private val tracked = WeakHashMap<Any, Boolean>()
    @Volatile private var trimCallback: ((Any, Boolean) -> Int)? = null

    /** 次回のスナップショット記録および追跡済みキャッシュへ即座に適用する保持枚数（Android標準は5）。 */
    @Volatile var keep = AOSP
        set(value) {
            field = value.coerceIn(MIN, MAX)
            trimTracked()
        }

    fun install(loader: ClassLoader, atm: Any? = null) {
        if (Build.VERSION.SDK_INT < 36) return
        val handles = mutableListOf<ModernHook.Handle>()
        var stockLimit = 0
        var limitField: Field? = null
        try {
            val base = DexSymbols.findClass("com.android.server.wm.SnapshotCache", false, loader)
            val tasks = DexSymbols.findClass("com.android.server.wm.TaskSnapshotCache", false, loader)
            val entry = DexSymbols.findClass("com.android.server.wm.SnapshotCache\$CacheEntry", false, loader)
            val limit = base.compatibleDeclaredField("sMaxSnapshotCache").apply { isAccessible = true }
            val lock = base.compatibleDeclaredField("mLock").apply { isAccessible = true }
            val running = base.compatibleDeclaredField("mRunningCache").apply { isAccessible = true }
            val stamp = entry.compatibleDeclaredField("timestamp").apply { isAccessible = true }
            val remove: Method =
                base.compatibleDeclaredMethod("removeRunningEntry", Integer::class.java)
                    .apply { isAccessible = true }
            val taskPut =
                tasks.declaredMethods
                    .single { it.name == "putSnapshot" && !it.isBridge && !it.isSynthetic }
                    .apply { isAccessible = true }
            val activityPut =
                runCatching {
                    val activityCache =
                        DexSymbols.findClass(
                            "com.android.server.wm.ActivitySnapshotCache",
                            false,
                            loader,
                        )
                    activityCache.declaredMethods
                        .single { it.name == "putSnapshot" && !it.isBridge && !it.isSynthetic }
                        .apply { isAccessible = true }
                }.getOrNull()

            limitField = limit
            stockLimit = limit.getInt(null)
            limit.setInt(null, keep)

            fun trim(cache: Any, isActivityCache: Boolean): Int {
                synchronized(tracked) { tracked[cache] = isActivityCache }
                val taskTarget = keep
                limit.setInt(null, taskTarget)
                // ActivitySnapshotCacheにはOne UI標準で上限が無いため、予測バック用の直近2枚までに制限する。
                val target = if (isActivityCache) minOf(taskTarget, ACTIVITY_MAX) else taskTarget
                var evicted = 0
                synchronized(lock.get(cache)!!) {
                    @Suppress("UNCHECKED_CAST")
                    val entries = running.get(cache) as android.util.ArrayMap<Int, Any>
                    while (entries.size > target) {
                        var oldest: Int? = null
                        var oldestAt = Long.MAX_VALUE
                        for (index in 0 until entries.size) {
                            val at = stamp.getLong(entries.valueAt(index))
                            if (at < oldestAt) {
                                oldestAt = at
                                oldest = entries.keyAt(index)
                            }
                        }
                        remove.invoke(cache, oldest ?: break)
                        evicted++
                    }
                }
                return evicted
            }

            trimCallback = ::trim

            handles +=
                ModernHook.aroundMethod(taskPut) { chain ->
                    val result = chain.proceed()
                    try {
                        chain.thisObject?.let { trim(it, false) }
                        SystemServerGraphicsTrim.notifySnapshotActivity()
                    } catch (error: Exception) {
                        HookEntry.log("STOCK_SNAPSHOT_TRIM_FAILED ${error.javaClass.simpleName}")
                    }
                    result
                }

            if (activityPut != null) {
                handles +=
                    ModernHook.aroundMethod(activityPut) { chain ->
                        val result = chain.proceed()
                        try {
                            chain.thisObject?.let { trim(it, true) }
                            SystemServerGraphicsTrim.notifySnapshotActivity()
                        } catch (error: Exception) {
                            HookEntry.log(
                                "STOCK_ACTIVITY_SNAPSHOT_TRIM_FAILED ${error.javaClass.simpleName}"
                            )
                        }
                        result
                    }
            }

            // ホットリロード前に既に蓄積していたスナップショットも即座に回収する。
            val initialEvicted = trimExistingFromAtm(atm, ::trim)

            ModernHook.onGenerationRetired {
                trimCallback = null
                synchronized(tracked) { tracked.clear() }
                runCatching { if (stockLimit > 0) limit.setInt(null, stockLimit) }
            }
            HookEntry.log(
                "STOCK_SNAPSHOT_TRIM_READY stock=$stockLimit keep=$keep " +
                    "activityMax=${minOf(keep, ACTIVITY_MAX)} " +
                    "activityCache=${activityPut != null} initialEvicted=$initialEvicted"
            )
        } catch (error: Exception) {
            handles.asReversed().forEach { it.unhook() }
            trimCallback = null
            limitField?.let { runCatching { if (stockLimit > 0) it.setInt(null, stockLimit) } }
            HookEntry.log(
                "STOCK_SNAPSHOT_TRIM_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}"
            )
        }
    }

    private fun trimTracked() {
        val trim = trimCallback ?: return
        val caches = synchronized(tracked) { tracked.snapshotPairs() }
        for ((cache, isActivityCache) in caches) {
            runCatching { trim(cache, isActivityCache) }
        }
    }

    /** 稼働中のActivityTaskManagerServiceからTask/Activityスナップショットキャッシュを取得し即時トリムする。 */
    private fun trimExistingFromAtm(atm: Any?, trim: (Any, Boolean) -> Int): Int {
        if (atm == null) return 0
        var evicted = 0
        runCatching {
            val wm = readField(atm, "mWindowManager") ?: return 0
            for ((controllerName, isActivity) in listOf(
                "mTaskSnapshotController" to false,
                "mActivitySnapshotController" to true,
            )) {
                val controller = readField(wm, controllerName) ?: continue
                val cache = readField(controller, "mCache") ?: continue
                evicted += trim(cache, isActivity)
            }
        }
        return evicted
    }

    private fun readField(target: Any, name: String): Any? {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            try {
                return current.getDeclaredField(name).apply { isAccessible = true }.get(target)
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }
}
