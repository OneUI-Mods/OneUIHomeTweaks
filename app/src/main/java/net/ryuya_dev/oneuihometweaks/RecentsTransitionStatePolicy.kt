package net.ryuya_dev.oneuihometweaks

/** 純正の履歴画面の遷移状態を復元する条件を判定する。 */
internal object RecentsTransitionStatePolicy {
    const val RECENT_SCREEN_TRANSITION_CLASS_NAME = "com.honeyspace.sdk.RecentScreen\$Transition"

    fun shouldForceResetOnInvalidate(
        recentsStartedInSession: Boolean,
        currentStartingInfoIsRecentsStarted: Boolean,
    ): Boolean = recentsStartedInSession && !currentStartingInfoIsRecentsStarted

    fun shouldRecoverStuckTransitionOnOpen(
        currentScreenStateClassName: String?,
        hasActiveLiveGesture: Boolean,
    ): Boolean =
        !hasActiveLiveGesture && currentScreenStateClassName == RECENT_SCREEN_TRANSITION_CLASS_NAME
}
