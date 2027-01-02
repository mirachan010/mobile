package dev.mycroblog.core.model

import java.text.Normalizer

/** The most hashtags that an account follows. */
const val MAX_FOLLOWED_TAGS = 100

private const val MAX_TAG_LENGTH = 257
private val TAG = Regex("[\\p{L}\\p{M}\\p{Nd}_]+")
private val LETTER = Regex("[\\p{L}\\p{M}]")

/**
 * Whether the server takes [name], without its `#`, as a hashtag: letters, marks, digits and underscores under NFKC, one
 * of them a letter or a mark.
 */
fun isHashtag(name: String): Boolean {
    val normal = Normalizer.normalize(name, Normalizer.Form.NFKC)
    return normal.codePointCount(0, normal.length) <= MAX_TAG_LENGTH && TAG.matches(normal) &&
        LETTER.containsMatchIn(normal)
}
