package net.ryuya_dev.oneuihometweaks.compat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DexKitProfilesTest {
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    @Test
    fun allMatchingDataSurvivesSplittingInDefinitionOrder() {
        val original = checkNotNull(javaClass.classLoader?.getResourceAsStream("oneui-dexkit-profiles.json"))
            .bufferedReader().use { JSONObject(it.readText()).getJSONArray("profiles").objects() }
        assertEquals(12, original.size)
        val groups = original.groupBy { it.getInt("sdk") to it.getString("package") }
        assertEquals(10, groups.size)
        var classes = 0
        var methods = 0
        var fields = 0
        var overloads = 0
        for ((target, expected) in groups) {
            val (sdk, pkg) = target
            val restored = DexKitProfiles.load(sdk, pkg)
            assertEquals(expected.size, restored.size)
            for ((index, profile) in expected.withIndex()) {
                val owners = profile.getJSONArray("classes").objects()
                val members = owners.flatMap { it.getJSONArray("methods").objects() }
                val keys = members.map { it.getString("key") }.toSet()
                classes += owners.size
                methods += members.size
                overloads += members.size - keys.size
                // 原本から照合の分岐で到達しない証拠だけを取り除く。キーや戻り値は加工しない。
                for (method in members) {
                    if (method.getJSONArray("anchors").length() > 0 ||
                        DexKitEngine.stableName(method.getString("name")) ||
                        method.getString("ops").isEmpty() || method.getJSONArray("invokes").length() == 0
                    ) {
                        method.remove("ops")
                        method.remove("invokes")
                    }
                }
                for (owner in owners) {
                    for (field in owner.getJSONArray("fields").objects()) {
                        fields++
                        for (kind in listOf("readers", "writers")) {
                            val refs = field.getJSONArray(kind)
                            field.remove(kind)
                            if (DexKitEngine.stableName(field.getString("name"))) continue
                            // 照合で参照できるのは同じプロファイルの allMatched に含まれるキーだけ。
                            val used = (0 until refs.length()).map { refs.getString(it) }.filter { it in keys }
                            if (used.isNotEmpty()) field.put(kind, JSONArray(used))
                        }
                    }
                }
                // 配列の各要素を順に比較するため、同一キーで異なる戻り値も検出できる。
                assertEquals("$target / $index", toCanonicalValue(profile), toCanonicalValue(restored[index]))
            }
        }
        assertEquals(806, classes)
        assertEquals(5185, methods)
        assertEquals(1629, fields)
        assertEquals(30, overloads)
    }

    /** Android SDK の org.json には similar() が無いため、構造比較用の標準コレクションへ変換する。 */
    private fun toCanonicalValue(value: Any?): Any? = when (value) {
        is JSONObject -> buildMap {
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, toCanonicalValue(value.get(key)))
            }
        }
        is JSONArray -> List(value.length()) { index -> toCanonicalValue(value.get(index)) }
        else -> value
    }

    @Test
    fun android15ClockDoesNotNeedAProfile() {
        assertTrue(DexKitProfiles.load(35, "com.android.systemui").isEmpty())
    }
}
