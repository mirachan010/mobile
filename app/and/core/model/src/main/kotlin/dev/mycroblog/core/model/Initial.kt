package dev.mycroblog.core.model

private val Grapheme = Regex("\\X")
private val LetterOrDigit = Regex("[\\p{L}\\p{N}]")

/**
 * What stands in for the avatar of an account with this display [name]: its first letter or digit with the marks on it,
 * in upper case, or nothing when it has neither.
 */
fun initialOf(name: String): String =
    Grapheme.findAll(name).map { it.value }.firstOrNull { LetterOrDigit.containsMatchIn(it) }.orEmpty().uppercase()
