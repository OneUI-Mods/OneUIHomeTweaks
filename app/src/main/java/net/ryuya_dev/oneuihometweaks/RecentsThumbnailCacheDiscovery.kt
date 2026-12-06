package net.ryuya_dev.oneuihometweaks

import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge

/**
 * One UI Homeの最近使ったアプリ（Recents）用サムネイルキャッシュクラスと、
 * メイン／カルーセル用の2つのLruCacheフィールドをDexKitで一意に特定する。
 */
internal object RecentsThumbnailCacheDiscovery {
    const val RULE: String = "recents-thumbnail-cache-v1"
    private const val LRU_CACHE: String = "androidx.collection.LruCache"
    private const val THUMBNAIL_DATA: String =
        "com.android.systemui.shared.recents.model.ThumbnailData"

    fun resolve(dex: DexKitBridge): Map<String, String?> {
        val carouselMethod =
            dex.findMethod {
                matcher {
                    name = "getTaskThumbnailForCarousel"
                    paramTypes("int")
                    returnType = THUMBNAIL_DATA
                }
            }.filter { method ->
                if (Modifier.isStatic(method.modifiers)) return@filter false
                val owner = method.declaredClass ?: return@filter false
                val lruFields =
                    owner.fields.filter {
                        !Modifier.isStatic(it.modifiers) && it.typeName == LRU_CACHE
                    }
                if (lruFields.size != 2) return@filter false
                owner.methods.any { ctor ->
                    ctor.name == "<init>" &&
                        ctor.invokes.any { call ->
                            call.declaredClassName == LRU_CACHE &&
                                call.name == "<init>" &&
                                call.paramTypeNames == listOf("int")
                        }
                }
            }.singleOrNull() ?: return emptyMap()

        val owner = carouselMethod.declaredClass ?: return emptyMap()
        val lruFields =
            owner.fields.filter { !Modifier.isStatic(it.modifiers) && it.typeName == LRU_CACHE }
        val carouselField =
            carouselMethod.usingFields
                .map { it.field }
                .distinctBy { it.descriptor }
                .filter {
                    it.declaredClassName == owner.name &&
                        !Modifier.isStatic(it.modifiers) &&
                        it.typeName == LRU_CACHE
                }
                .singleOrNull() ?: return emptyMap()
        val mainField =
            lruFields.singleOrNull { it.name != carouselField.name } ?: return emptyMap()

        return mapOf(
            "cache_class" to owner.name,
            "main_field" to mainField.name,
            "carousel_field" to carouselField.name,
        )
    }
}
