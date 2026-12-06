package net.ryuya_dev.oneuihometweaks

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/* Selects a single version profile; unsupported versions never inherit another profile. */
object HookCompatibility {
    @JvmStatic
    @ChecksSdkIntAtLeast(api = 36)
    fun isCurrentSupported(): Boolean {
        return HookCompatibility.supports(
            Build.VERSION.SDK_INT,
            Build.MANUFACTURER,
            Build.MODEL,
            Build.DEVICE,
            Build.DISPLAY,
        )
    }

    @JvmStatic
    fun matchesLauncherVersion(sdk: Int, version: Long): Boolean {
        // 特定の Launcher versionCode 縛りを廃止し、対象プラットフォーム＋各機能の DexKit／契約検証に委ねる。
        return HookCompatibility.platform(sdk) != HookCompatibility.Platform.UNSUPPORTED && version > 0L
    }

    @JvmStatic
    fun taskSceneView(sdk: Int): String? {
        return when (HookCompatibility.platform(sdk)) {
            HookCompatibility.Platform.ANDROID_16 -> Android16Hooks.TASK_SCENE_VIEW
            HookCompatibility.Platform.ANDROID_17 -> Android17Hooks.TASK_SCENE_VIEW
            HookCompatibility.Platform.UNSUPPORTED ->
                throw UnsupportedOperationException("Unreviewed task scene platform")
        }
    }

    @JvmStatic
    fun recentsCalls(sdk: Int): HookCompatibility.RecentsCalls? {
        return when (HookCompatibility.platform(sdk)) {
            HookCompatibility.Platform.ANDROID_16 ->
                HookCompatibility.RecentsCalls(
                    Android16Hooks.TOP_TASK_METHOD,
                    Android16Hooks.TOP_TASK_TAKES_DISPLAY,
                    Android16Hooks.FINISH_TAKES_TO_HOME,
                )
            HookCompatibility.Platform.ANDROID_17 ->
                HookCompatibility.RecentsCalls(
                    Android17Hooks.TOP_TASK_METHOD,
                    Android17Hooks.TOP_TASK_TAKES_DISPLAY,
                    Android17Hooks.FINISH_TAKES_TO_HOME,
                )
            HookCompatibility.Platform.UNSUPPORTED ->
                throw UnsupportedOperationException("Unreviewed recents platform")
        }
    }

    @JvmStatic
    fun taskSceneData(sdk: Int): String? {
        return when (HookCompatibility.platform(sdk)) {
            HookCompatibility.Platform.ANDROID_16 -> Android16Hooks.TASK_SCENE_DATA
            HookCompatibility.Platform.ANDROID_17 -> Android17Hooks.TASK_SCENE_DATA
            HookCompatibility.Platform.UNSUPPORTED ->
                throw UnsupportedOperationException("Unreviewed task scene platform")
        }
    }

    @JvmStatic
    fun matchesClockBuild(sdk: Int, display: String?): Boolean {
        // ビルド番号縛りを廃止し、対象 Android プラットフォームで一律にランタイム契約検証へ進める。
        return HookCompatibility.platform(sdk) != HookCompatibility.Platform.UNSUPPORTED
    }

    fun supportsRecentsFocusBackend(sdk: Int, fingerprint: String?): Boolean =
        supportsRecentsFocus(sdk, fingerprint)

    /**
     * 低メモリ回収時のホーム／履歴アクティビティ保持機能が利用可能かを判定する。
     * ビルド番号縛りは廃止し、対象 Android プラットフォームとランタイム契約検証で有効化する。
     */
    @JvmStatic
    fun supportsLauncherActivityRetention(sdk: Int, fingerprint: String?): Boolean =
        supportsRecentsFocusBackend(sdk, fingerprint)

    @JvmStatic
    fun platform(sdk: Int): HookCompatibility.Platform {
        return when {
            sdk == 36 -> HookCompatibility.Platform.ANDROID_16
            sdk >= 37 -> HookCompatibility.Platform.ANDROID_17
            else -> HookCompatibility.Platform.UNSUPPORTED
        }
    }

    @JvmStatic
    fun supportsRecentsFocus(sdk: Int, fingerprint: String?): Boolean {
        return when (HookCompatibility.platform(sdk)) {
            HookCompatibility.Platform.ANDROID_16 ->
                Android16Hooks.supportsRecentsFocus(sdk, fingerprint)
            HookCompatibility.Platform.ANDROID_17 ->
                Android17Hooks.supportsRecentsFocus(sdk, fingerprint)
            HookCompatibility.Platform.UNSUPPORTED -> false
        }
    }

    @JvmStatic
    fun supports(
        sdk: Int,
        manufacturer: String?,
        model: String?,
        device: String?,
        display: String?,
    ): Boolean {
        return when (HookCompatibility.platform(sdk)) {
            HookCompatibility.Platform.ANDROID_16 ->
                Android16Hooks.supports(sdk, manufacturer, model, device, display)
            HookCompatibility.Platform.ANDROID_17 ->
                Android17Hooks.supports(sdk, manufacturer, model, device, display)
            HookCompatibility.Platform.UNSUPPORTED -> false
        }
    }

    enum class Platform {
        ANDROID_16,
        ANDROID_17,
        UNSUPPORTED,
    }

    @JvmRecord
    data class RecentsCalls(
        val topTaskMethod: String?,
        val topTaskTakesDisplay: Boolean,
        val finishTakesToHome: Boolean,
    ) {
        override fun toString(): String =
            "RecentsCalls[topTaskMethod=$topTaskMethod, topTaskTakesDisplay=$topTaskTakesDisplay, finishTakesToHome=$finishTakesToHome]"
    }
}
