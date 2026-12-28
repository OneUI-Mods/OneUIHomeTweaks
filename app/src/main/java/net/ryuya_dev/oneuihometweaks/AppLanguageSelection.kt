package net.ryuya_dev.oneuihometweaks

internal object AppLanguageSelection {
    private val languages = listOf(
        "en" to "English",
        "ja" to "日本語",
        "ko" to "한국어",
        "zh-CN" to "简体中文",
        "zh-TW" to "繁體中文",
        "ru" to "Русский",
        "pt-BR" to "Português (Brasil)",
        "id" to "Bahasa Indonesia",
        "tr" to "Türkçe",
        "es" to "Español",
    )

    fun options(followSystem: String) = listOf("" to followSystem) + languages

    fun selectedIndex(languageTags: String): Int {
        val first = languageTags.substringBefore(',').trim().lowercase()
        // Android がインドネシア語を旧コードの in で返す場合も id として扱う。
        val language = first.substringBefore('-').let { if (it == "in") "id" else it }
        // 先頭はシステム設定に従う選択肢。未設定・未対応のタグもここに戻す。
        return languages.indexOfFirst { (tag, _) ->
            tag.equals(first, ignoreCase = true) || tag == language
        } + 1
    }
}
