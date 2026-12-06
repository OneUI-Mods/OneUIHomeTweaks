package net.ryuya_dev.oneuihometweaks

import kotlin.jvm.JvmStatic

/* Android 17 is reviewed independently; never fall back to Android 16 on a mismatch. */
object Android17Hooks {
    const val TOP_TASK_METHOD: String = "runningTaskForDisplayId"
    const val TOP_TASK_TAKES_DISPLAY: Boolean = true
    const val FINISH_TAKES_TO_HOME: Boolean = true
    const val LAUNCHER_VERSION: Long = 1800705053L
    const val TASK_SCENE_VIEW: String = "com.honeyspace.common.taskscene.TaskSceneView"
    const val TASK_SCENE_DATA: String = "com.honeyspace.common.taskscene.TaskSceneData"
    const val BUILD: String = "CP2A.260605.016.S948QOPU1BZI9"
    const val FINGERPRINT: String =
        "samsung/m3qjpnw/m3q:17/CP2A.260605.016/S948QOPU1BZI9_SJP1BZI9:user/release-keys"
    const val BZJC_BUILD: String = "CP2A.260605.016.S948QOPU1BZJC"
    const val BZJC_FINGERPRINT: String =
        "samsung/m3qjpnw/m3q:17/CP2A.260605.016/S948QOPU1BZJC_SJP1BZJC:user/release-keys"
    const val BZK6_BUILD: String = "CP2A.260605.016.S948QOPS1BZK6"
    const val BZK6_FINGERPRINT: String =
        "samsung/m3qjpnw/m3q:17/CP2A.260605.016/S948QOPS1BZK6_SJP1BZK6:user/release-keys"
    const val CANDIDATE_FIRMWARE: String = "S948QOPU1BZI9"

    /** ビルド番号縛りは廃止し、空でないビルド表記をすべて許容する（実際の互換性は各機能の契約検証で担保する）。 */
    fun matchesBuild(display: String?): Boolean = !display.isNullOrBlank()

    @JvmStatic
    fun supportsRecentsFocus(sdk: Int, fingerprint: String?): Boolean {
        // Fingerprint 縛りは廃止し、Android 17+ とランタイム契約検証で判定する。
        return sdk >= 37
    }

    @JvmStatic
    fun supports(
        sdk: Int,
        manufacturer: String?,
        model: String?,
        device: String?,
        display: String?,
    ): Boolean {
        // 機種名・ビルド番号縛りは廃止し、Samsung 製の Android 17+ 端末で各機能のランタイム／DexKit 契約検証を行う。
        return sdk >= 37 && "samsung".equals(manufacturer, ignoreCase = true)
    }
}
