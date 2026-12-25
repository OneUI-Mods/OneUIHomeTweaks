package net.ryuya_dev.oneuihometweaks

import android.app.Application
import android.os.Build
import net.ryuya_dev.oneuihometweaks.compat.OneUiSyntheticsDexResolvers

/** 更新可能な SystemUI のフック。実行中の SystemUI のクラスローダーで対象を解決する。 */
internal class SignedSystemUiHooks(private val clockOnly: Boolean = false) : SystemUiCodeV1 {
    override val apiVersion: Int get() = 1

    override fun install(app: Application, loader: ClassLoader) {
        if (clockOnly) {
            ClockDateHooks().install(app, loader)
            return
        }
        if (BuildConfig.SHADE_FRAME_RATE_CACHE) ShadeFrameRateRequests.install(loader)
        if (BuildConfig.SHADE_TRIM_DEBOUNCE) DiscoveryRetryRunner.feature("SHADE_TRIM") {
            OneUiSyntheticsDexResolvers.resolveShadeGraphicsTrim()
            ShadeGraphicsTrim.install(loader)
            true
        }
        DiscoveryRetryRunner.feature("SYSTEMUI_GRAPHICS_TRIM") {
            SystemUiIdleGraphicsTrim.install(app, loader)
            true
        }
        if (BuildConfig.SHADE_PERF_TRACE && Build.VERSION.SDK_INT == 37) {
            ShadePerformanceTrace.install(loader)
        }
        BackGestureArrowHooks.install(app, loader)
        AppUnlockMotion.install(app, loader)
        if (Build.VERSION.SDK_INT == 37) DiscoveryRetryRunner.feature("STOCK_SURFACE_ANIMATION") {
            OneUiSyntheticsDexResolvers.resolveStockSurfaceAnim()
            StockSurfaceAnimationHooks.install(app, loader)
            true
        }
        InteractionRefresh.install(app, loader, home = false)
        DiscoveryRetryRunner.feature("QUICK_PANEL") {
            if (Build.VERSION.SDK_INT == 37) OneUiSyntheticsDexResolvers.resolveQuickPanelA17()
            QuickPanelHooks().install(app, loader)
            true
        }
        ClockDateHooks().install(app, loader)
        DiscoveryRetryRunner.feature("VOLUME") {
            VolumeHooks().install(app, loader)
            true
        }
    }
}
