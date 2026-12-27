package dev.mycroblog.core.model

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguagesTest {
    @Test
    fun aNewPostTakesWhatWasChosenThenTheDefaultThenTheDevice() {
        for (none in listOf("", " ", "und", "UND")) {
            val defaults = PostingDefaults(language = none)
            assertEquals("ja", defaults.newPostLanguage(Locale.JAPAN))
            assertEquals("ja", defaults.newPostLanguage(Locale.JAPAN, none))
            assertEquals("fr", defaults.newPostLanguage(Locale.JAPAN, "fr"))
            assertEquals("en", PostingDefaults(language = "en").newPostLanguage(Locale.JAPAN, none))
            assertEquals("zh-CN", PostingDefaults(language = "zh-Hans").newPostLanguage(Locale.JAPAN, none))
            assertNull(none.chosenLanguage())
        }
        assertNull(null.chosenLanguage())
    }

    @Test
    fun theAppNamesTheLanguageOfItsTexts() {
        val tags = mapOf(
            "ja-JP" to "ja",
            "en-GB" to "en",
            "fr-CA" to "fr",
            "pt-PT" to "pt-BR",
            "zh-Hans-SG" to "zh-CN",
            "zh-HK" to "zh-TW",
            "ko-KR" to "en",
        )
        assertEquals(tags, tags.mapValues { Locale.forLanguageTag(it.key).appLanguage })
    }

    @Test
    fun theDeviceNamesItsLanguageAsPostsDo() {
        val tags = mapOf(
            "ja-JP" to "ja",
            "en-US" to "en",
            "sr-Latn-RS" to "sr",
            "zh-CN" to "zh-CN",
            "zh" to "zh-CN",
            "zh-TW" to "zh-TW",
            "zh-HK" to "zh-TW",
            "zh-Hans-HK" to "zh-CN",
            "zh-Hant-TW" to "zh-TW",
            "pt-BR" to "pt-BR",
            "pt-PT" to "pt",
            "iw-IL" to "he",
            "he-IL" to "he",
            "in-ID" to "id",
            "und-JP" to "en",
        )
        assertEquals(tags, tags.mapValues { Locale.forLanguageTag(it.key).postLanguage })
    }
}
