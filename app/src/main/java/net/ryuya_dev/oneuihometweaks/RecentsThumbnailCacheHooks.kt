package net.ryuya_dev.oneuihometweaks

import dev.ryuya.xposedkit.snapshotPairs
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache

/**
 * One UI Homeの履歴サムネイルLruCache（標準40件／カルーセル20件）の上限を適正化し、
 * 古い履歴ビットマップによるヒープ膨張を抑えるポリシー。
 */
internal object RecentsThumbnailCachePolicy {
    const val KEY: String = "recents_thumbnail_cache_diet"
    const val DEFAULT_ENABLED: Boolean = true
    const val DIET_MAIN_MAX: Int = 10
    const val DIET_CAROUSEL_MAX: Int = 6

    /** 有効時は上限を超過する場合のみ縮小し、無効時は標準上限をそのまま返す。 */
    fun targetSize(stockSize: Int, enabled: Boolean, dietLimit: Int): Int {
        if (stockSize <= 0) return stockSize
        if (!enabled) return stockSize
        return if (stockSize > dietLimit) dietLimit else stockSize
    }
}

/**
 * DexKitで特定したOne UI Homeの履歴サムネイルキャッシュのLruCache上限を動的に調整するフック。
 * 直近のアプリ表示は即時のまま保ち、古い履歴のみ必要時に再読み込みさせる。
 */
internal class RecentsThumbnailCacheHooks {
    private data class StockLimits(val mainMax: Int, val carouselMax: Int)

    private val tracked = Collections.synchronizedMap(WeakHashMap<Any, StockLimits>())
    @Volatile private var enabled: Boolean = false
    @Volatile private var retired: Boolean = false
    private var mainField: Field? = null
    private var carouselField: Field? = null
    private var resizeMethod: Method? = null
    private var maxSizeMethod: Method? = null
    private var reportedApplied: Boolean = false

    fun install(loader: ClassLoader?, apk: String): Boolean {
        if (loader == null) return false
        return try {
            val bindings =
                DexRuntimeCache.query(
                    apk,
                    RecentsThumbnailCacheDiscovery.RULE,
                    RecentsThumbnailCacheDiscovery::resolve,
                )
            val cacheClassName = bindings["cache_class"] ?: return false
            val mainFieldName = bindings["main_field"] ?: return false
            val carouselFieldName = bindings["carousel_field"] ?: return false

            val cacheClass = Class.forName(cacheClassName, false, loader)
            val lruClass = Class.forName(LRU_CACHE, false, loader)
            val main = cacheClass.getDeclaredField(mainFieldName).apply { isAccessible = true }
            val carousel =
                cacheClass.getDeclaredField(carouselFieldName).apply { isAccessible = true }
            check(
                main.type == lruClass &&
                    carousel.type == lruClass &&
                    !Modifier.isStatic(main.modifiers) &&
                    !Modifier.isStatic(carousel.modifiers) &&
                    main.name != carousel.name
            ) {
                "Unexpected thumbnail LruCache field contract"
            }
            val resize =
                lruClass.getMethod("resize", Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            val maxSize = lruClass.getMethod("maxSize").apply { isAccessible = true }

            mainField = main
            carouselField = carousel
            resizeMethod = resize
            maxSizeMethod = maxSize
            retired = false

            // 新規生成されたキャッシュインスタンスを即座に記録・調整する。
            for (ctor in cacheClass.declaredConstructors) {
                ModernHook.aroundMethod(ctor) { chain ->
                    val result = chain.proceed()
                    chain.thisObject?.let { trackAndApply(it, force = true) }
                    result
                }
            }
            // ホットリロード前に生成済みのインスタンスも初回参照時に捕捉して調整する。
            for (method in cacheClass.declaredMethods) {
                if (
                    !Modifier.isStatic(method.modifiers) &&
                        method.returnType.name == THUMBNAIL_DATA
                ) {
                    ModernHook.aroundMethod(method) { chain ->
                        chain.thisObject?.let { trackAndApply(it, force = false) }
                        chain.proceed()
                    }
                }
            }
            ModernHook.onGenerationRetired {
                retired = true
                restoreAllAndClear()
            }
            HookEntry.log(
                "RECENTS_THUMBNAIL_CACHE_READY class=$cacheClassName main=$mainFieldName carousel=$carouselFieldName"
            )
            true
        } catch (pending: DexRuntimeCache.PendingDiscoveryException) {
            throw pending
        } catch (error: Exception) {
            HookEntry.log(
                "RECENTS_THUMBNAIL_CACHE_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}"
            )
            false
        } catch (error: LinkageError) {
            HookEntry.log(
                "RECENTS_THUMBNAIL_CACHE_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}"
            )
            false
        }
    }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        applyAll()
    }

    private fun trackAndApply(instance: Any, force: Boolean) {
        if (retired) return
        val existing = synchronized(tracked) { tracked[instance] }
        if (existing != null) {
            if (force) applyTo(instance, existing)
            return
        }
        val mainCache = mainField?.get(instance) ?: return
        val carouselCache = carouselField?.get(instance) ?: return
        val max = maxSizeMethod ?: return
        val stockMain = (max.invoke(mainCache) as? Int) ?: return
        val stockCarousel = (max.invoke(carouselCache) as? Int) ?: return
        val limits = StockLimits(stockMain, stockCarousel)
        synchronized(tracked) { tracked[instance] = limits }
        applyTo(instance, limits)
    }

    private fun applyAll() {
        val snapshot = synchronized(tracked) { tracked.snapshotPairs() }
        for ((instance, limits) in snapshot) {
            applyTo(instance, limits)
        }
    }

    private fun applyTo(instance: Any, limits: StockLimits) {
        val mainCache = mainField?.get(instance) ?: return
        val carouselCache = carouselField?.get(instance) ?: return
        val resize = resizeMethod ?: return
        val max = maxSizeMethod ?: return
        val active = enabled && !retired
        val desiredMain =
            RecentsThumbnailCachePolicy.targetSize(
                limits.mainMax,
                active,
                RecentsThumbnailCachePolicy.DIET_MAIN_MAX,
            )
        val desiredCarousel =
            RecentsThumbnailCachePolicy.targetSize(
                limits.carouselMax,
                active,
                RecentsThumbnailCachePolicy.DIET_CAROUSEL_MAX,
            )
        runCatching {
            val currentMain = (max.invoke(mainCache) as? Int) ?: -1
            if (desiredMain > 0 && currentMain != desiredMain) {
                resize.invoke(mainCache, desiredMain)
            }
            val currentCarousel = (max.invoke(carouselCache) as? Int) ?: -1
            if (desiredCarousel > 0 && currentCarousel != desiredCarousel) {
                resize.invoke(carouselCache, desiredCarousel)
            }
            if (active && !reportedApplied) {
                reportedApplied = true
                HookEntry.log(
                    "RECENTS_THUMBNAIL_CACHE_APPLIED main=${limits.mainMax}->$desiredMain carousel=${limits.carouselMax}->$desiredCarousel"
                )
            }
        }
    }

    private fun restoreAllAndClear() {
        val snapshot = synchronized(tracked) { tracked.snapshotPairs() }
        val resize = resizeMethod
        val main = mainField
        val carousel = carouselField
        if (resize != null && main != null && carousel != null) {
            for ((instance, limits) in snapshot) {
                runCatching {
                    main.get(instance)?.let { if (limits.mainMax > 0) resize.invoke(it, limits.mainMax) }
                    carousel.get(instance)?.let {
                        if (limits.carouselMax > 0) resize.invoke(it, limits.carouselMax)
                    }
                }
            }
        }
        synchronized(tracked) { tracked.clear() }
    }

    private companion object {
        const val LRU_CACHE: String = "androidx.collection.LruCache"
        const val THUMBNAIL_DATA: String =
            "com.android.systemui.shared.recents.model.ThumbnailData"
    }
}
