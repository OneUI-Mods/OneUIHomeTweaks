package net.ryuya_dev.oneuihometweaks

/**
 * メイン画面（`displayId == 0`）で実行中のアプリ起動アニメーションに対し、
 * 無関係な仮想ディスプレイ（`displayId > 0`）由来のトランジションが `mergeAnimation` で割り込んで
 * 起動アニメーションを強制キャンセルしてしまう One UI 純正の競合を防ぐ純粋判定ポリシー。
 */
internal object LauncherLaunchMergePolicy {
    /** メインディスプレイ ID。 */
    const val DEFAULT_DISPLAY_ID: Int = 0

    /**
     * 割り込みトランジションのディスプレイ情報から、メイン画面の起動アニメーションを中断せずに
     * サイレント吸収（適用＋完了通知のみ）すべきかを判定する。
     *
     * 以下のすべてを満たす場合のみ `true` を返す:
     * 1. `changes` および `roots` のいずれもメインディスプレイ（`0`）を含まない。
     * 2. 不明ディスプレイ（`< 0`）のみで完結するトランジションではない。
     * 3. 少なくとも1つ以上のセカンダリ／仮想ディスプレイ（`> 0`）を対象としている。
     */
    fun shouldAbsorbSecondaryDisplayMerge(
        changeDisplayIds: IntArray,
        rootDisplayIds: IntArray,
    ): Boolean {
        var hasSecondaryDisplay = false
        for (displayId in changeDisplayIds) {
            if (displayId == DEFAULT_DISPLAY_ID) return false
            if (displayId > DEFAULT_DISPLAY_ID) {
                hasSecondaryDisplay = true
            }
        }
        for (displayId in rootDisplayIds) {
            if (displayId == DEFAULT_DISPLAY_ID) return false
            if (displayId > DEFAULT_DISPLAY_ID) {
                hasSecondaryDisplay = true
            }
        }
        return hasSecondaryDisplay
    }
}
