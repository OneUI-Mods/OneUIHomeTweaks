package net.ryuya_dev.oneuihometweaks.compat

import net.ryuya_dev.oneuihometweaks.BuildConfig
import net.ryuya_dev.oneuihometweaks.ClockDateDiscovery
import org.luckypray.dexkit.DexKitBridge
import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.*
import net.ryuya_dev.oneuihometweaks.BackgroundExecutors
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** 対象はモジュールで固定し、外部から APK パスやクエリを指定させない。 */
class DexKitProvider : ContentProvider() {
    private val worker = BackgroundExecutors.serial("DexKitFirstStartup")
    private val results = ConcurrentHashMap<String, Pair<String, GenerationStore.Result>>()
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val discoveryStarts = java.util.concurrent.atomic.AtomicInteger()

    override fun onCreate(): Boolean {
        // メインスレッド起動を阻害しないよう、初期リフレッシュと旧世代 GC はバックグラウンドで非同期実行する。
        worker.execute { refresh() }
        return true
    }

    private fun identity(pkg: String): Pair<String, List<File>>? =
        try {
            val c = context!!
            val info = c.packageManager.getApplicationInfo(pkg, 0)
            val version = c.packageManager.getPackageInfo(pkg, 0)
            val paths = (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).map(::File)
            val moduleVersion = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode
            val key =
                buildIdentityKey(
                    schema = DexKitConfig.SCHEMA,
                    moduleVersion = moduleVersion,
                    profileHash = DexKitConfig.PROFILE_HASH,
                    sdkInt = Build.VERSION.SDK_INT,
                    fingerprint = Build.FINGERPRINT,
                    pkg = pkg,
                    targetVersion = version.longVersionCode,
                    lastUpdateTime = version.lastUpdateTime,
                    pathEntries = paths.map { "${it.path}:${it.length()}:${it.lastModified()}" },
                )
            key to paths
        } catch (_: Exception) {
            null
        }

    private fun refresh() {
        for (pkg in DexKitConfig.TARGETS) {
            if (pkg !in DexKitConfig.PROFILE_PACKAGES[Build.VERSION.SDK_INT].orEmpty()) continue
            val (generation, files) = identity(pkg) ?: continue
            val app = context ?: return
            if (results[pkg]?.first == generation || !pending.add(generation)) continue
            fun finish(result: GenerationStore.Result) {
                results[pkg] = generation to result
                pending.remove(generation)
                runCatching {
                    app.contentResolver.notifyChange(Uri.parse("content://${app.packageName}.dexkit/ready"), null)
                }
            }
            try {
                worker.execute {
                    // 既存ファイルの読込、排他、マーカー、同期書込の失敗も終端結果として通知する。
                    var result = GenerationStore.Result("failed")
                    try {
                        result = GenerationStore.guarded {
                            val store = GenerationStore(File(app.filesDir, "dexkit-bindings/$pkg"))
                            val current = store.readExisting(generation) ?: store.readOrExplore(generation) {
                                discoveryStarts.incrementAndGet()
                                explore(pkg, files.first())
                            }
                            runCatching { store.pruneExcept(setOf(generation)) }
                            current
                        }
                    } finally {
                        finish(result)
                    }
                }
            } catch (_: RuntimeException) {
                finish(GenerationStore.Result("failed"))
            }
        }
    }

    private fun explore(pkg: String, apk: File): Map<String, String?> {
        val profiles = DexKitProfiles.load(Build.VERSION.SDK_INT, pkg)
        val output = linkedMapOf<String, String?>()
        val systemUi = pkg == "com.android.systemui"
        fun unavailable() = DexKitConfig.CLASSES_BY_TARGET[pkg].orEmpty().associate { "C:$it" to null }
        // 同じ基本 APK の時計判定と全プロファイルでブリッジを共有する。
        try {
            DexKitNative.load()
            DexKitBridge.create(apk.path).use { bridge ->
                bridge.setThreadNum(2)
                if (systemUi) {
                    output[ClockDateDiscovery.PROOF] =
                        runCatching { ClockDateDiscovery.resolve(bridge) }.getOrDefault(false).toString()
                }
                if (profiles.isEmpty()) return output
                val hash = DexKitEngine.apkDigest(apk)
                for (profile in profiles) {
                    val resolved = if (systemUi) {
                        runCatching { DexKitEngine.explore(bridge, hash, profile) }.getOrElse { unavailable() }
                    } else DexKitEngine.explore(bridge, hash, profile)
                    for ((key, value) in resolved) {
                        if (!output.containsKey(key)) output[key] = value
                        else if (output[key] != value) output[key] = null
                    }
                }
            }
        } catch (error: Throwable) {
            if (!systemUi) throw error
            output.putIfAbsent(ClockDateDiscovery.PROOF, "false")
            if (profiles.isNotEmpty()) output.putAll(unavailable())
        }
        return output
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uid = Binder.getCallingUid()
        val own = uid == context!!.applicationInfo.uid
        if (method == "status") {
            require(own || uid == 2000 || uid == 0) { "Status caller unavailable" }
            refresh()
            return Bundle().apply {
                putString("state", if (pending.isEmpty()) "idle" else "preparing")
                putInt("completed", results.size)
                putInt("discoveryStarts", discoveryStarts.get())
                for ((pkg, value) in results) {
                    putString(pkg, value.second.state)
                    putInt("$pkg.unresolved", value.second.bindings.values.count { it == null })
                }
            }
        }
        require(
            method in setOf("bindings", "feature_begin", "feature_finish") &&
                arg != null &&
                (own || arg in DexKitConfig.HOSTS),
        ) {
            "Unsupported request"
        }
        require(own || context!!.packageManager.getPackagesForUid(uid).orEmpty().contains(arg)) {
            "Host UID mismatch"
        }
        if (method.startsWith("feature_")) return feature(method, checkNotNull(extras))
        refresh()
        val merged = linkedMapOf<String, String?>()
        var ready = true
        for (pkg in DexKitConfig.TARGETS) {
            if (pkg !in DexKitConfig.PROFILE_PACKAGES[Build.VERSION.SDK_INT].orEmpty()) continue
            val expected = identity(pkg) ?: continue
            val result = results[pkg]
            if (result == null || result.first != expected.first) {
                ready = false
                continue
            }
            val data =
                if (result.second.state == "ready") result.second.bindings
                else DexKitConfig.CLASSES_BY_TARGET[pkg].orEmpty().associate { "C:$it" to null }
            DexRuntimeCache.putList(merged, "$pkg|paths", expected.second.map { it.path })
            for ((key, value) in data) merged["$pkg|$key"] = value
        }
        return Bundle().apply {
            putInt("moduleVersion", BuildConfig.VERSION_CODE)
            putBoolean("ready", ready)
            if (ready) {
                val bytes = GenerationStore.encode(GenerationStore.Result("ready", merged))
                check(bytes.size <= 512 * 1024) { "Binding bundle too large" }
                putByteArray("snapshot", bytes)
            }
        }
    }

    /** 登録済みの機能とインストール済みの対象 APK に限ってキャッシュを許可する。 */
    private fun feature(method: String, request: Bundle): Bundle {
        val rule = checkNotNull(request.getString("rule"))
        require(rule.length <= 4096 && DexKitConfig.FEATURE_PREFIXES.any { rule.startsWith(it) }) {
            "Unrecognized feature rule"
        }
        val apk = checkNotNull(request.getString("apk"))
        val sources =
            DexKitConfig.TARGETS.mapNotNull { pkg ->
                identity(pkg)?.let { Triple(pkg, it.first, it.second) }
            }
        val source =
            sources.singleOrNull { (_, _, files) -> files.any { it.path == apk } }
                ?: throw SecurityException("Feature APK is not an installed target")
        val store = GenerationStore(File(context!!.filesDir, "dexkit-features/${source.first}"))
        store.pruneForBaseGeneration(source.second)
        val generation = source.second + "|feature=" + rule
        return Bundle().apply {
            if (method == "feature_begin") {
                val claim = store.beginExternal(generation)
                claim.token?.let { putString("token", it) }
                val bytes = GenerationStore.encode(claim.result)
                check(bytes.size <= 512 * 1024)
                putByteArray("snapshot", bytes)
            } else {
                val bytes = checkNotNull(request.getByteArray("snapshot"))
                require(bytes.size <= 512 * 1024)
                putBoolean(
                    "saved",
                    store.finishExternal(
                        generation,
                        checkNotNull(request.getString("token")),
                        GenerationStore.decode(bytes),
                    ),
                )
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = throw UnsupportedOperationException()

    companion object {
        /** 世代識別キーを `|` 区切り欠落なく構築する純粋関数。 */
        internal fun buildIdentityKey(
            schema: Int,
            moduleVersion: Long,
            profileHash: String,
            sdkInt: Int,
            fingerprint: String,
            pkg: String,
            targetVersion: Long,
            lastUpdateTime: Long,
            pathEntries: List<String>,
        ): String =
            (listOf(
                schema.toString(),
                moduleVersion.toString(),
                profileHash,
                sdkInt.toString(),
                fingerprint,
                pkg,
                targetVersion.toString(),
                lastUpdateTime.toString(),
            ) + pathEntries).joinToString("|")
    }
}
