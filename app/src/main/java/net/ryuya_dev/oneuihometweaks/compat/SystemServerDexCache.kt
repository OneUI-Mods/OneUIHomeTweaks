package net.ryuya_dev.oneuihometweaks.compat

import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * `system_server` で解決した DexKit 結果を `/data/system/oneuihometweaks_dexkit.properties` へ
 * 世代キー付きで永続キャッシュするストア。
 *
 * キャッシュキーには `schemaVersion`、`moduleVersion`、`Build.FINGERPRINT`、および
 * `services.jar` の `path`・`length`・`lastModified` を含め、`fd.sync()` と原子リネームで保存する。
 */
internal class SystemServerDexCache(
    private val file: File = File(DEFAULT_PATH),
    private val warnLog: (String, Throwable?) -> Unit = { msg, err ->
        if (err != null) Log.w(TAG, msg, err) else Log.w(TAG, msg)
    },
) {
    /** キャッシュの識別キー。いずれか 1 要素でも変化した場合はキャッシュミス扱いとする。 */
    data class CacheKey(
        val schemaVersion: Int,
        val moduleVersion: Int,
        val fingerprint: String,
        val jarPath: String,
        val jarLength: Long,
        val jarLastModified: Long,
    )

    /** 永続キャッシュから読み出された状態。 */
    sealed class LookupResult {
        /** 解決済みのバインディングがヒットした状態。 */
        data class Hit(val bindings: OneUiSyntheticsDexResolvers.StockBatteryLockBindings) : LookupResult()

        /** 当該 ROM では対象シンボルが存在しないことが確認済みの状態。 */
        data object Missing : LookupResult()

        /** キャッシュ未作成または世代不一致により再解析が必要な状態。 */
        data object CacheMiss : LookupResult()
    }

    /** 指定キーに一致するキャッシュを読み出す。 */
    @Synchronized
    fun read(key: CacheKey): LookupResult {
        val props = Properties()
        try {
            FileInputStream(file).use { input -> props.load(input) }
        } catch (_: FileNotFoundException) {
            return LookupResult.CacheMiss
        } catch (error: IOException) {
            warnLog("system_server DexKit キャッシュの読み込みに失敗しました: ${file.path}", error)
            return LookupResult.CacheMiss
        } catch (error: IllegalArgumentException) {
            warnLog("system_server DexKit キャッシュの形式が不正のため破棄します: ${file.path}", error)
            return LookupResult.CacheMiss
        }

        if (!matchesKey(props, key)) return LookupResult.CacheMiss

        return when (props.getProperty("state")) {
            STATE_READY -> {
                val observer = props.getProperty("observerClass")?.takeIf { it.isNotBlank() }
                    ?: return LookupResult.CacheMiss
                val runnable = props.getProperty("runnableClass")?.takeIf { it.isNotBlank() }
                    ?: return LookupResult.CacheMiss
                val apply = props.getProperty("applyMethod")?.takeIf { it.isNotBlank() }
                    ?: return LookupResult.CacheMiss
                LookupResult.Hit(
                    OneUiSyntheticsDexResolvers.StockBatteryLockBindings(
                        observerClass = observer,
                        runnableClass = runnable,
                        applyMethod = apply,
                    ),
                )
            }
            STATE_MISSING -> LookupResult.Missing
            else -> LookupResult.CacheMiss
        }
    }

    /** 解析結果（解決済み、または未検出）を一時ファイル + `fd.sync()` + 原子リネームで永続保存する。 */
    @Synchronized
    fun write(key: CacheKey, bindings: OneUiSyntheticsDexResolvers.StockBatteryLockBindings?): Boolean {
        val props = Properties().apply {
            setProperty("schemaVersion", key.schemaVersion.toString())
            setProperty("moduleVersion", key.moduleVersion.toString())
            setProperty("fingerprint", key.fingerprint)
            setProperty("jarPath", key.jarPath)
            setProperty("jarLength", key.jarLength.toString())
            setProperty("jarLastModified", key.jarLastModified.toString())
            if (bindings != null) {
                setProperty("state", STATE_READY)
                setProperty("observerClass", bindings.observerClass)
                setProperty("runnableClass", bindings.runnableClass)
                setProperty("applyMethod", bindings.applyMethod)
            } else {
                setProperty("state", STATE_MISSING)
            }
        }
        return try {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val pending = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(pending).use { out ->
                props.store(out, "One UI Home Tweaks system_server DexKit cache")
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    pending.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    pending.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        } catch (error: IOException) {
            warnLog("system_server DexKit キャッシュの保存に失敗しました: ${file.path}", error)
            false
        } catch (error: SecurityException) {
            warnLog("system_server DexKit キャッシュの保存権限がありません: ${file.path}", error)
            false
        }
    }

    private fun matchesKey(props: Properties, key: CacheKey): Boolean =
        props.getProperty("schemaVersion") == key.schemaVersion.toString() &&
            props.getProperty("moduleVersion") == key.moduleVersion.toString() &&
            props.getProperty("fingerprint") == key.fingerprint &&
            props.getProperty("jarPath") == key.jarPath &&
            props.getProperty("jarLength") == key.jarLength.toString() &&
            props.getProperty("jarLastModified") == key.jarLastModified.toString()

    companion object {
        private const val TAG = "OneUIHomeTweaks"
        const val DEFAULT_PATH: String = "/data/system/oneuihometweaks_dexkit.properties"
        const val SCHEMA_VERSION: Int = 1
        private const val STATE_READY = "ready"
        private const val STATE_MISSING = "missing"
    }
}
