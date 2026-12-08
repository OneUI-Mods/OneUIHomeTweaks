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
import org.json.JSONObject

/** Fixed, module-owned target list. External callers cannot supply APK paths or queries. */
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

    private fun catalog(): JSONObject =
        DexKitProvider::class
            .java
            .classLoader!!
            .getResourceAsStream("oneui-dexkit-profiles.json")!!
            .bufferedReader()
            .use { JSONObject(it.readText()) }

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
            if (results[pkg]?.first == generation || generation in pending) continue
            val store = GenerationStore(File(context!!.filesDir, "dexkit-bindings/$pkg"))
            val cached = store.readExisting(generation)
            if (cached != null) {
                results[pkg] = generation to cached
                store.pruneExcept(setOf(generation))
                continue
            }
            if (!pending.add(generation)) continue
            worker.execute {
                try {
                    val result =
                        store.readOrExplore(generation) {
                            discoveryStarts.incrementAndGet()
                            val output = linkedMapOf<String, String?>()
                            val systemUi = pkg == "com.android.systemui"
                            if (systemUi) {
                                val proof = runCatching {
                                    DexKitNative.load()
                                    DexKitBridge.create(files.first().path).use { bridge ->
                                        bridge.setThreadNum(2)
                                        ClockDateDiscovery.resolve(bridge)
                                    }
                                }.getOrDefault(false)
                                output[ClockDateDiscovery.PROOF] = proof.toString()
                            }
                            val profiles = catalog().getJSONArray("profiles")
                            var matchedProfile = false
                            for (i in 0 until profiles.length()) {
                                val profile = profiles.getJSONObject(i)
                                if (
                                    profile.getString("package") != pkg ||
                                        profile.getInt("sdk") != Build.VERSION.SDK_INT
                                )
                                    continue
                                // A profile describes the complete base APK. A previously unknown
                                // split is not guessed; its classes remain on their existing
                                // guards.
                                val resolved = if (systemUi) {
                                    runCatching { DexKitEngine.explore(files.first(), profile) }.getOrElse {
                                        DexKitConfig.CLASSES_BY_TARGET[pkg].orEmpty().associate { "C:$it" to null }
                                    }
                                } else DexKitEngine.explore(files.first(), profile)
                                for ((key, value) in resolved) {
                                    if (!output.containsKey(key)) output[key] = value
                                    else if (output[key] != value) output[key] = null
                                }
                                matchedProfile = true
                            }
                            check(systemUi || matchedProfile) { "No reviewed Android profile" }
                            output
                        }
                    results[pkg] = generation to result
                    store.pruneExcept(setOf(generation))
                    context!!
                        .contentResolver
                        .notifyChange(
                            Uri.parse("content://${context!!.packageName}.dexkit/ready"),
                            null,
                        )
                } finally {
                    pending.remove(generation)
                }
            }
        }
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

    /** Only fixed feature families and installed target APK paths can own a cache entry. */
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
