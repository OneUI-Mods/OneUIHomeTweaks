package net.ryuya_dev.oneuihometweaks

import android.os.IBinder
import kotlin.jvm.JvmField

/** SystemUI に描画先を要求できるのはモジュールアプリだけに限定する。 */
object QuickPanelPreviewIpc {
    const val DESCRIPTOR: String = "net.ryuya_dev.oneuihometweaks.quickpanel.preview"
    @JvmField val CREATE: Int = IBinder.FIRST_CALL_TRANSACTION
    @JvmField val RELEASE: Int = QuickPanelPreviewIpc.CREATE + 1
    const val REGISTER: String = "qs_preview_register"
    const val UNREGISTER: String = "qs_preview_unregister"
    const val BACKEND: String = "qs_preview_backend"
    const val MAX_PIXELS: Int = 4096
}

/** 新旧世代の登録と解除が別の Binder スレッドから届いても、新しい参照を消さない。 */
internal class PreviewBackend<T : Any> {
    private val current = java.util.concurrent.atomic.AtomicReference<T>()
    fun get(): T? = current.get()
    fun register(backend: T) = current.set(backend)
    fun unregister(backend: T): Boolean = current.compareAndSet(backend, null)
}

/** 引き渡しに成功した時点で所有権は SurfaceView に移る。 */
internal inline fun <T : Any> transferPreview(
    result: T,
    current: Boolean,
    release: (T) -> Unit,
    attach: (T) -> Unit,
) {
    var transferred = false
    try {
        if (!current) return
        attach(result)
        transferred = true
    } finally {
        if (!transferred) release(result)
    }
}
