package net.ryuya_dev.oneuihometweaks

import dev.ryuya.xposedkit.CancelHandle
import dev.ryuya.xposedkit.UnlockGate

/** リスナー登録中のロック解除も含め、起動処理を一度だけ呼び出す。 */
internal class UnlockStartup(
    private val isUnlocked: () -> Boolean,
    private val subscribe: (() -> Unit) -> (() -> Unit),
) {
    fun run(ready: () -> Unit) {
        UnlockGate.run(
            isUnlocked = isUnlocked,
            subscribe = { check ->
                val remove = subscribe(check)
                CancelHandle { remove() }
            },
            onUnlocked = ready,
        )
    }
}
