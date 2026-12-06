package net.ryuya_dev.oneuihometweaks

import android.annotation.SuppressLint
import net.ryuya_dev.oneuihometweaks.compat.DexKitNative
import java.io.IOException
import java.lang.reflect.Method

/**
 * Bionic Scudo の mallopt(M_PURGE_ALL, 0) を呼び出し、プロセス内の解放済みネイティブヒープ
 * （空きプール）をOSへ即時返却するヘルパ。機能・状態には一切影響しない。
 * system_server など外部 .so の dlopen が制限される環境では、フレームワーク内蔵の
 * ActivityThread.nPurgePendingResources() へ自動フォールバックする。
 */
@SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "PrivateApi")
internal object NativeHeapPurge {
    private val available: Boolean by lazy {
        try {
            DexKitNative.loadModuleLibrary("oneui_heap_purge")
            true
        } catch (error: LinkageError) {
            HookEntry.log("NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        } catch (error: IOException) {
            HookEntry.log("NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        } catch (error: SecurityException) {
            HookEntry.log("NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        }
    }

    private val frameworkPurge: Method? by lazy {
        runCatching {
            Class.forName("android.app.ActivityThread")
                .getDeclaredMethod("nPurgePendingResources")
                .apply { isAccessible = true }
        }.getOrNull()
    }

    /** 未使用Scudoネイティブヒープの返却を試行し、成功時のみ true を返す。 */
    fun purge(): Boolean {
        if (available) {
            try {
                if (nativePurge()) return true
            } catch (error: LinkageError) {
                HookEntry.log("NATIVE_HEAP_PURGE_FAILED ${error.javaClass.simpleName}")
            }
        }
        val method = frameworkPurge ?: return false
        return runCatching {
            method.invoke(null)
            true
        }.getOrDefault(false)
    }

    @JvmStatic
    private external fun nativePurge(): Boolean
}
