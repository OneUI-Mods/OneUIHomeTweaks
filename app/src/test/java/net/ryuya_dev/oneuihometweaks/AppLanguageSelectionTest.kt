package net.ryuya_dev.oneuihometweaks

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageSelectionTest {
    private val options = AppLanguageSelection.options("システム設定に従う")

    @Test
    fun allLanguagesMatchTheirPickerPositions() {
        val tags = listOf("", "en", "ja", "ko", "zh-CN", "zh-TW", "ru", "pt-BR", "id", "tr", "es")
        assertEquals(tags, options.map { it.first })
        assertEquals("システム設定に従う", options.first().second)
        tags.forEachIndexed { index, tag ->
            assertEquals(tag, index, AppLanguageSelection.selectedIndex(tag))
        }
    }

    @Test
    fun indonesianUsesTheModernTagForBothCodes() {
        for (tags in listOf("id", "in", "id-ID", "in-ID", " IN-id ,en", "Id-ID,ja")) {
            assertEquals(tags, "id" to "Bahasa Indonesia", options[AppLanguageSelection.selectedIndex(tags)])
        }
    }

    @Test
    fun firstTagDeterminesTheSelectionRegardlessOfCase() {
        assertEquals("zh-TW", options[AppLanguageSelection.selectedIndex(" ZH-tw,zh-CN")].first)
        assertEquals("pt-BR", options[AppLanguageSelection.selectedIndex("Pt-br,in")].first)
        assertEquals("es", options[AppLanguageSelection.selectedIndex("es-MX,en")].first)
    }

    @Test
    fun emptyOrUnsupportedFirstTagFollowsSystem() {
        for (tags in listOf("", "  ", ",id", "fr,ja", "pt-PT", "zh-HK")) {
            assertEquals(tags, 0, AppLanguageSelection.selectedIndex(tags))
        }
    }
}
