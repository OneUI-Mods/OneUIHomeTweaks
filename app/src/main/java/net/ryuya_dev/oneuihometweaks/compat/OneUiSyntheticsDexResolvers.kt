package net.ryuya_dev.oneuihometweaks.compat

import net.ryuya_dev.oneuihometweaks.HookEntry
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import java.io.File
import java.lang.reflect.Modifier

/**
 * OneUIHomeTweaks 内の R8 合成クラス・ラムダ・メソッドを機能単位で構造解決する DexKit リゾルバー群。
 * 各機能ごとに独立した DexRuntimeCache ルールで永続キャッシュされる。
 */
internal object OneUiSyntheticsDexResolvers {
    private const val QS_TILES = "com.android.systemui.samsung.quicksetting.ui.tiles."

    /** QuickPanelAndroid17 / Preview 用解決結果。 */
    data class QuickPanelA17Bindings(
        val brightBarCaller: String?,
        val volumeBarCaller: String?,
        val progressBarContent: String?,
        val kindField: String?,
        val verticalField: String?,
        val scopeField: String?,
        val contextField: String?,
        val modifierField: String?,
        val maxWidthMethod: String?,
        val maxHeightMethod: String?,
        val previewLambda: String?,
    )

    /** SystemUI サーフェス／ウィンドウ描画フック用解決結果。 */
    data class StockSurfaceAnimBindings(
        val splitDimClass: String?,
        val splitDimSurfaceField: String?,
        val keyguardScaleClass: String?,
        val activityEmbeddingClass: String?,
        val activityEmbeddingAdaptersField: String?,
        val activityEmbeddingTimerField: String?,
        val oneHandedYOffsetClass: String?,
        val freeformImeMoveClass: String?,
        val freeformImeCleanupClass: String?,
    )

    /** ShadeGraphicsTrim 用解決結果。 */
    data class ShadeGraphicsTrimBindings(
        val displayIdMethod: String?,
    )

    /** Launcher 側合成シンボル解決結果。 */
    data class LauncherSyntheticsBindings(
        val pipListenerClass: String?,
        val wakeupListenerClass: String?,
        val freeGridLoadPageClass: String?,
        val freeGridGetClass: String?,
        val topWindowUpdaterMethod: String?,
        val relayerDeliverMethod: String?,
        val liveIconGetCaller: String?,
        val liveIconJobCaller: String?,
        val liveIconFolderObserver: String?,
    )

    /** system_server (services.jar) の BatteryService パススルーロック最適化用解決結果。 */
    data class StockBatteryLockBindings(
        val observerClass: String,
        val runnableClass: String,
        val applyMethod: String,
    )

    @Volatile private var batteryLockCache: StockBatteryLockBindings? = null

    /** 機能: quickpanel-a17-v1 (SystemUI.apk) */
    fun resolveQuickPanelA17(): QuickPanelA17Bindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        val map = runCatching {
            DexRuntimeCache.query(apk, "quickpanel-a17-v1") { bridge ->
                val out = linkedMapOf<String, String?>()

                out["brightBarCaller"] = bridge.findClass {
                    searchPackages("com.android.systemui.samsung.quicksetting.ui.tiles")
                    matcher {
                        className("${QS_TILES}BrightBarWithTileKt\$", StringMatchType.StartsWith)
                        fields {
                            add { type = "com.android.systemui.samsung.quicksetting.domain.model.items.BrightBarWithTile" }
                            add { type = "com.android.systemui.samsung.quicksetting.ui.base.spannablegrid.SpannableGridTileScope" }
                        }
                        methods { add { name = "invoke"; paramCount = 2 } }
                    }
                }.singleOrNull()?.name

                out["volumeBarCaller"] = bridge.findClass {
                    searchPackages("com.android.systemui.samsung.quicksetting.ui.tiles")
                    matcher {
                        className("${QS_TILES}VolumeBarWithTileKt\$", StringMatchType.StartsWith)
                        fields {
                            add { type = "com.android.systemui.samsung.quicksetting.domain.model.items.VolumeBarWithTile" }
                            add { type = "com.android.systemui.samsung.quicksetting.ui.base.spannablegrid.SpannableGridTileScope" }
                        }
                        methods { add { name = "invoke"; paramCount = 2 } }
                    }
                }.singleOrNull()?.name

                val content = bridge.findClass {
                    searchPackages("com.android.systemui.samsung.quicksetting.ui.tiles")
                    matcher {
                        className("${QS_TILES}IconProgressBarKt\$", StringMatchType.StartsWith)
                        fields {
                            add { type = "android.content.Context" }
                            add { type = "com.android.systemui.qs.SecQSPanelResourcePicker" }
                            add { type = "com.android.systemui.samsung.quicksetting.ui.base.spannablegrid.SpannableGridTileScope" }
                            add { type = "androidx.compose.ui.Modifier" }
                        }
                        methods { add { name = "invoke"; paramCount = 3 } }
                    }
                }.singleOrNull()
                out["progressBarContent"] = content?.name
                out["kindField"] = content?.fields?.singleOrNull {
                    it.typeName == "int" && !it.name.startsWith("\$r8\$")
                }?.name
                out["verticalField"] = content?.fields?.firstOrNull {
                    it.typeName == "boolean" && it.name == "f\$0"
                }?.name
                out["scopeField"] = content?.fields?.singleOrNull {
                    it.typeName == "com.android.systemui.samsung.quicksetting.ui.base.spannablegrid.SpannableGridTileScope"
                }?.name
                out["contextField"] = content?.fields?.singleOrNull {
                    it.typeName == "android.content.Context"
                }?.name
                out["modifierField"] = content?.fields?.singleOrNull {
                    it.typeName == "androidx.compose.ui.Modifier"
                }?.name

                out["maxWidthMethod"] = bridge.findMethod {
                    searchPackages("androidx.compose.foundation.layout")
                    matcher {
                        declaredClass = "androidx.compose.foundation.layout.BoxWithConstraintsScopeImpl"
                        name("getMaxWidth-", StringMatchType.StartsWith)
                        paramCount = 0
                    }
                }.singleOrNull()?.name

                out["maxHeightMethod"] = bridge.findMethod {
                    searchPackages("androidx.compose.foundation.layout")
                    matcher {
                        declaredClass = "androidx.compose.foundation.layout.BoxWithConstraintsScopeImpl"
                        name("getMaxHeight-", StringMatchType.StartsWith)
                        paramCount = 0
                    }
                }.singleOrNull()?.name

                out["previewLambda"] = bridge.findClass {
                    searchPackages("com.android.systemui.samsung.quicksetting.ui.tiles")
                    matcher {
                        className("${QS_TILES}IconProgressBarWithTileKt\$", StringMatchType.StartsWith)
                        fields {
                            add { type = "com.android.systemui.samsung.quicksetting.ui.base.spannablegrid.SpannableGridTileScope" }
                            add { type = "androidx.compose.ui.Modifier" }
                        }
                        methods { add { name = "invoke" } }
                    }
                }.singleOrNull()?.name

                HookEntry.log("QUICKPANEL_A17_DEXKIT_RESOLVED count=${out.values.count { it != null }}/${out.size}")
                out
            }
        }.onFailure {
            HookEntry.log("QUICKPANEL_A17_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull() ?: return null

        return QuickPanelA17Bindings(
            brightBarCaller = map["brightBarCaller"],
            volumeBarCaller = map["volumeBarCaller"],
            progressBarContent = map["progressBarContent"],
            kindField = map["kindField"],
            verticalField = map["verticalField"],
            scopeField = map["scopeField"],
            contextField = map["contextField"],
            modifierField = map["modifierField"],
            maxWidthMethod = map["maxWidthMethod"],
            maxHeightMethod = map["maxHeightMethod"],
            previewLambda = map["previewLambda"],
        )
    }

    /** 機能: stock-surface-anim-v1 (SystemUI.apk) */
    fun resolveStockSurfaceAnim(): StockSurfaceAnimBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        val map = runCatching {
            DexRuntimeCache.query(apk, "stock-surface-anim-v1") { bridge ->
                val out = linkedMapOf<String, String?>()

                val splitDim = bridge.findClass {
                    searchPackages("com.android.wm.shell.common.split")
                    matcher {
                        className("com.android.wm.shell.common.split.ResizingEffectPolicy\$", StringMatchType.StartsWith)
                        interfaces { add("android.animation.ValueAnimator\$AnimatorUpdateListener") }
                        fields { add { type = "android.view.SurfaceControl" } }
                        methods { add { name = "onAnimationUpdate"; paramTypes("android.animation.ValueAnimator") } }
                    }
                }.singleOrNull()
                out["splitDim"] = splitDim?.name
                out["splitDimSurface"] = splitDim?.fields?.singleOrNull { it.typeName == "android.view.SurfaceControl" }?.name

                out["keyguardScale"] = bridge.findClass {
                    searchPackages("com.android.systemui.keyguard")
                    matcher {
                        className("com.android.systemui.keyguard.KeyguardCustomAnimation\$", StringMatchType.StartsWith)
                        interfaces { add("android.animation.ValueAnimator\$AnimatorUpdateListener") }
                        fields {
                            add { name = "\$leash"; type = "android.view.SurfaceControl" }
                            add { name = "\$windowBounds"; type = "android.graphics.Rect" }
                        }
                        methods { add { name = "onAnimationUpdate"; paramTypes("android.animation.ValueAnimator") } }
                    }
                }.singleOrNull()?.name

                val embedding = bridge.findClass {
                    searchPackages("com.android.wm.shell.activityembedding")
                    matcher {
                        className("com.android.wm.shell.activityembedding.ActivityEmbeddingAnimationRunner\$", StringMatchType.StartsWith)
                        interfaces { add("android.animation.ValueAnimator\$AnimatorUpdateListener") }
                        fields {
                            add { type = "java.util.List" }
                            add { type = "android.animation.ValueAnimator" }
                        }
                        methods { add { name = "onAnimationUpdate"; paramTypes("android.animation.ValueAnimator") } }
                    }
                }.singleOrNull()
                out["activityEmbedding"] = embedding?.name
                out["embeddingAdapters"] = embedding?.fields?.singleOrNull { it.typeName == "java.util.List" }?.name
                out["embeddingTimer"] = embedding?.fields?.singleOrNull { it.typeName == "android.animation.ValueAnimator" }?.name

                out["oneHandedYOffset"] = bridge.findClass {
                    searchPackages("com.android.wm.shell.onehanded")
                    matcher {
                        superClass = "com.android.wm.shell.onehanded.OneHandedAnimationController\$OneHandedTransitionAnimator"
                        methods {
                            add {
                                name = "applySurfaceControlTransaction"
                                paramTypes("android.view.SurfaceControl", "android.view.SurfaceControl\$Transaction", "float")
                            }
                        }
                    }
                }.singleOrNull()?.name

                val freeformListeners = bridge.findClass {
                    searchPackages("com.android.wm.shell.freeform.ime")
                    matcher {
                        className("com.android.wm.shell.freeform.ime.FreeformImeController\$", StringMatchType.StartsWith)
                        interfaces { add("android.animation.ValueAnimator\$AnimatorUpdateListener") }
                        fields { add { name = "this\$0"; type = "com.android.wm.shell.freeform.ime.FreeformImeController" } }
                        methods { add { name = "onAnimationUpdate"; paramTypes("android.animation.ValueAnimator") } }
                    }
                }
                out["freeformImeCleanup"] = freeformListeners.singleOrNull { cls ->
                    cls.fields.any { it.name == "\$taskIdsToRemove" && it.typeName == "java.util.List" }
                }?.name
                out["freeformImeMove"] = freeformListeners.singleOrNull { cls ->
                    cls.fields.none { it.name == "\$taskIdsToRemove" } && cls.name.contains("adjustFreeformPosition")
                }?.name ?: freeformListeners.singleOrNull { cls ->
                    cls.fields.none { it.name == "\$taskIdsToRemove" }
                }?.name

                HookEntry.log("STOCK_SURFACE_ANIM_DEXKIT_RESOLVED count=${out.values.count { it != null }}/${out.size}")
                out
            }
        }.onFailure {
            HookEntry.log("STOCK_SURFACE_ANIM_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull() ?: return null

        return StockSurfaceAnimBindings(
            splitDimClass = map["splitDim"],
            splitDimSurfaceField = map["splitDimSurface"],
            keyguardScaleClass = map["keyguardScale"],
            activityEmbeddingClass = map["activityEmbedding"],
            activityEmbeddingAdaptersField = map["embeddingAdapters"],
            activityEmbeddingTimerField = map["embeddingTimer"],
            oneHandedYOffsetClass = map["oneHandedYOffset"],
            freeformImeMoveClass = map["freeformImeMove"],
            freeformImeCleanupClass = map["freeformImeCleanup"],
        )
    }

    /** 機能: shade-graphics-trim-v1 (SystemUI.apk) */
    fun resolveShadeGraphicsTrim(): ShadeGraphicsTrimBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        val map = runCatching {
            DexRuntimeCache.query(apk, "shade-graphics-trim-v1") { bridge ->
                val method = bridge.findMethod {
                    searchPackages("com.android.systemui.shade")
                    matcher {
                        declaredClass = "com.android.systemui.shade.ShadeControllerImpl"
                        name("getDisplayId", StringMatchType.StartsWith)
                        returnType = "int"
                        paramCount = 0
                    }
                }.singleOrNull()?.name
                HookEntry.log("SHADE_GRAPHICS_TRIM_DEXKIT_RESOLVED method=$method")
                mapOf("displayId" to method)
            }
        }.onFailure {
            HookEntry.log("SHADE_GRAPHICS_TRIM_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull() ?: return null

        return ShadeGraphicsTrimBindings(displayIdMethod = map["displayId"])
    }

    /** 機能: launcher-synthetics-v1 (TouchWizHome_2017.apk) */
    fun resolveLauncherSynthetics(): LauncherSyntheticsBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        val map = runCatching {
            DexRuntimeCache.query(apk, "launcher-synthetics-v1") { bridge ->
                val out = linkedMapOf<String, String?>()

                out["pipListener"] = bridge.findClass {
                    searchPackages("com.honeyspace.transition.anim")
                    matcher {
                        className("com.honeyspace.transition.anim.SwipePipToHomeAnimator\$", StringMatchType.StartsWith)
                        fields { add { name = "this\$0"; type = "com.honeyspace.transition.anim.SwipePipToHomeAnimator" } }
                        methods { add { name = "onUpdate"; paramTypes("android.graphics.RectF", "float"); returnType = "void" } }
                    }
                }.singleOrNull()?.name

                out["wakeupListener"] = bridge.findClass {
                    searchPackages("com.honeyspace.gesture.recentsanimation")
                    matcher {
                        className("com.honeyspace.gesture.recentsanimation.LeashUpdater\$", StringMatchType.StartsWith)
                        interfaces { add("android.animation.Animator\$AnimatorListener") }
                        fields { add { type = "com.honeyspace.transition.utils.SurfaceTransaction" } }
                        methods { add { name = "onAnimationEnd"; paramTypes("android.animation.Animator") } }
                    }
                }.singleOrNull()?.name

                val freeGridRepo = "com.honeyspace.ui.honeypots.freegrid.data.repository.FreeGridRepositoryImpl"
                out["freeGridLoadPage"] = bridge.findClass {
                    searchPackages("com.honeyspace.ui.honeypots.freegrid.data.repository")
                    matcher {
                        className("$freeGridRepo\$loadByPage\$", StringMatchType.StartsWith)
                        interfaces { add("kotlin.jvm.functions.Function2") }
                        methods {
                            add {
                                name = "<init>"
                                paramTypes(
                                    "com.honeyspace.sdk.database.entity.ItemGroupData",
                                    freeGridRepo,
                                    "kotlin.coroutines.CoroutineContext",
                                    "boolean",
                                    "com.honeyspace.sdk.HoneyState",
                                    "kotlin.coroutines.Continuation",
                                )
                            }
                        }
                    }
                }.singleOrNull()?.name

                out["freeGridGet"] = bridge.findClass {
                    searchPackages("com.honeyspace.ui.honeypots.freegrid.data.repository")
                    matcher {
                        className("$freeGridRepo\$get\$", StringMatchType.StartsWith)
                        methods { add { name = "invokeSuspend"; paramTypes("java.lang.Object") } }
                    }
                }.singleOrNull()?.name

                val playerImpl = "com.honeyspace.transition.anim.floating.PlayerImpl"
                out["topWindowUpdater"] = bridge.findMethod {
                    searchPackages("com.honeyspace.transition.anim.floating")
                    matcher {
                        declaredClass = playerImpl
                        name("setupTopWindowUpdater\$lambda", StringMatchType.StartsWith)
                        paramCount = 7
                        modifiers = Modifier.STATIC
                    }
                }.singleOrNull { m ->
                    m.paramTypeNames.getOrNull(3) == playerImpl && m.paramTypeNames.getOrNull(4) == "android.view.View"
                }?.name

                val relayer = "com.honeyspace.transition.anim.floating.utils.RectFSpringRelayer"
                out["relayerDeliver"] = bridge.findMethod {
                    searchPackages("com.honeyspace.transition.anim.floating.utils")
                    matcher {
                        declaredClass = relayer
                        name("postUpdate\$lambda", StringMatchType.StartsWith)
                        paramTypes(relayer)
                        modifiers = Modifier.STATIC
                    }
                }.singleOrNull()?.name

                val supplier = "com.honeyspace.ui.common.iconview.LiveIconSupplier"
                out["liveIconGet"] = bridge.findClass {
                    searchPackages("com.honeyspace.ui.common.iconview")
                    matcher {
                        className("$supplier\$get\$", StringMatchType.StartsWith)
                        methods {
                            add {
                                name = "invokeSuspend"
                                paramTypes("java.lang.Object")
                                invokeMethods { add { declaredClass = supplier; name = "access\$updateIcon" } }
                            }
                        }
                    }
                }.singleOrNull()?.name

                out["liveIconJob"] = bridge.findClass {
                    searchPackages("com.honeyspace.ui.common.iconview")
                    matcher {
                        className("$supplier\$setUpdateJob\$", StringMatchType.StartsWith)
                        methods {
                            add {
                                name = "invokeSuspend"
                                paramTypes("java.lang.Object")
                                invokeMethods { add { declaredClass = supplier; name = "access\$updateIcon" } }
                            }
                        }
                    }
                }.singleOrNull()?.name

                out["liveIconFolderObserver"] = bridge.findMethod {
                    matcher {
                        name = "invoke"
                        paramTypes("java.lang.Object")
                        invokeMethods {
                            add {
                                declaredClass = "com.honeyspace.common.iconview.LiveIconManager"
                                name = "clear"
                            }
                        }
                    }
                }.firstOrNull { m ->
                    val cls = m.declaredClass
                    cls != null && cls.interfaces.any { it.name == "kotlin.jvm.functions.Function1" } &&
                        m.usingStrings.contains("view")
                }?.declaredClassName

                HookEntry.log("LAUNCHER_SYNTHETICS_DEXKIT_RESOLVED count=${out.values.count { it != null }}/${out.size}")
                out
            }
        }.onFailure {
            HookEntry.log("LAUNCHER_SYNTHETICS_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull() ?: return null

        return LauncherSyntheticsBindings(
            pipListenerClass = map["pipListener"],
            wakeupListenerClass = map["wakeupListener"],
            freeGridLoadPageClass = map["freeGridLoadPage"],
            freeGridGetClass = map["freeGridGet"],
            topWindowUpdaterMethod = map["topWindowUpdater"],
            relayerDeliverMethod = map["relayerDeliver"],
            liveIconGetCaller = map["liveIconGet"],
            liveIconJobCaller = map["liveIconJob"],
            liveIconFolderObserver = map["liveIconFolderObserver"],
        )
    }

    /** 機能: stock-battery-lock-v1 (system_server: /system/framework/services.jar) */
    fun resolveStockBatteryLock(): StockBatteryLockBindings? {
        batteryLockCache?.let { return it }
        val jar = File("/system/framework/services.jar")
        if (!jar.isFile || !jar.canRead()) return null
        return runCatching {
            DexKitNative.load()
            DexKitBridge.create(jar.path).use { bridge ->
                bridge.setThreadNum(2)
                val apply = bridge.findMethod {
                    searchPackages("com.android.server")
                    matcher {
                        declaredClass("com.android.server.BatteryService\$", StringMatchType.StartsWith)
                        name("PassThroughSettingsObserver", StringMatchType.Contains)
                        paramCount = 0
                        returnType = "void"
                    }
                }.singleOrNull() ?: return@use null

                val observer = bridge.findClass {
                    searchPackages("com.android.server")
                    matcher {
                        className("com.android.server.BatteryService\$", StringMatchType.StartsWith)
                        superClass = "android.database.ContentObserver"
                        fields { add { name = "this\$0"; type = "com.android.server.BatteryService" } }
                        usingStrings("led_indicator_charing", "Led Low Battery Settings = ")
                    }
                }.singleOrNull() ?: return@use null

                StockBatteryLockBindings(
                    observerClass = observer.name,
                    runnableClass = apply.declaredClassName,
                    applyMethod = apply.name,
                ).also {
                    batteryLockCache = it
                    HookEntry.log("STOCK_BATTERY_LOCK_DEXKIT_RESOLVED observer=${it.observerClass} runnable=${it.runnableClass}")
                }
            }
        }.onFailure {
            HookEntry.log("STOCK_BATTERY_LOCK_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull()
    }
}
