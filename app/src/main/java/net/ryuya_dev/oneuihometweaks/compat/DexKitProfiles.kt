package net.ryuya_dev.oneuihometweaks.compat

import org.json.JSONArray
import org.json.JSONObject

/** 対象 APK の定義だけを読み、照合で必要なキーと参照を原本の順に復元する。 */
internal object DexKitProfiles {
    fun load(sdk: Int, pkg: String): List<JSONObject> {
        // Android 15 の時計はコード側の契約だけで判定する。
        if (sdk == 35) return emptyList()
        val path = "dexkit/$sdk/$pkg.json"
        val profiles = checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) { path }
            .bufferedReader().use { JSONArray(it.readText()) }
        check(profiles.length() > 0)
        return List(profiles.length()) { index ->
            profiles.getJSONObject(index).also {
                check(it.getInt("sdk") == sdk && it.getString("package") == pkg)
                restore(it.getJSONArray("classes"))
            }
        }
    }

    private fun restore(classes: JSONArray) {
        val keys = ArrayList<String>()
        for (i in 0 until classes.length()) {
            val owner = classes.getJSONObject(i)
            val name = owner.getString("name")
            val methods = owner.getJSONArray("methods")
            for (j in 0 until methods.length()) {
                val method = methods.getJSONObject(j)
                val params = method.getJSONArray("params")
                val types = (0 until params.length()).joinToString(",") { params.getString(it) }
                val key = "M:$name#${method.getString("name")}($types)"
                method.put("key", key)
                keys.add(key)
            }
        }
        // 後続のクラスへの参照もあるため、全メソッドの採番が終わってから展開する。
        for (i in 0 until classes.length()) {
            val owner = classes.getJSONObject(i)
            val name = owner.getString("name")
            val fields = owner.getJSONArray("fields")
            for (j in 0 until fields.length()) {
                val field = fields.getJSONObject(j)
                field.put("key", "F:$name#${field.getString("name")}")
                for (kind in listOf("readers", "writers")) {
                    val refs = field.optJSONArray(kind) ?: continue
                    for (k in 0 until refs.length()) refs.put(k, keys[refs.getInt(k)])
                }
            }
        }
    }
}
