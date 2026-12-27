package dev.mycroblog.core.model

import java.util.Locale

/** How the server writes that a post has no language, or that the account chose none for its posts. */
const val NO_LANGUAGE = "und"

/** This language tag, or null when it says that none was chosen. */
fun String?.chosenLanguage(): String? = this?.trim()?.takeUnless { it.isEmpty() || it.equals(NO_LANGUAGE, true) }

/**
 * The language as posts name it. The server compares the tags of posts and of the languages chosen for timelines as they
 * are, so every client writes the same ones: without a region, except for Chinese, whose readers tell the two scripts
 * apart, and Brazilian Portuguese.
 */
val Locale.postLanguage: String
    get() {
        // The language of a Locale may be an old code (iw, in), which its tag never is.
        val code = toLanguageTag().substringBefore('-')
        return when {
            code == "pt" && country == "BR" -> "pt-BR"
            code != "zh" -> code.chosenLanguage() ?: Locale.ENGLISH.language
            script == "Hant" || (script.isEmpty() && country in listOf("TW", "HK", "MO")) -> "zh-TW"
            else -> "zh-CN"
        }
    }

/** The language in which the app shows its texts to a reader of this locale, as the server names it. */
val Locale.appLanguage: String
    get() = when (val language = postLanguage) {
        "pt" -> "pt-BR"
        in listOf("ja", "de", "es", "fr", "pt-BR", "zh-CN", "zh-TW") -> language
        else -> Locale.ENGLISH.language
    }

/** The language of a new post: the one [chosen] for it, else the account's default, else that of the [device]. */
fun PostingDefaults.newPostLanguage(device: Locale, chosen: String? = null): String =
    (chosen.chosenLanguage() ?: language.chosenLanguage())?.let { former[it] ?: it } ?: device.postLanguage

/** What defaults and drafts of earlier versions of the app name Chinese by. */
private val former = mapOf("zh-Hans" to "zh-CN", "zh-Hant" to "zh-TW")
