package dev.mycroblog.core.model

import java.net.URI
import java.net.URISyntaxException

/** The longest address that the server looks up. */
private const val MAX_ADDRESS = 2048

/** [text] as the web address of a page, or null when it is none. */
fun webAddress(text: String): String? {
    val address = text.trim()
    if (address.length > MAX_ADDRESS) return null
    val parts = try {
        URI(address)
    } catch (_: URISyntaxException) {
        return null
    }
    val isWeb = parts.scheme.equals("https", ignoreCase = true) || parts.scheme.equals("http", ignoreCase = true)
    return address.takeIf { isWeb && !parts.rawAuthority.isNullOrEmpty() && parts.rawUserInfo == null }
}

/** What the server knows of the post at an address. */
sealed interface FoundPost {
    data class Found(val postId: String) : FoundPost

    /** The server answered that no post is there which the reader may see. It can be the address of an account. */
    data object None : FoundPost

    data class Failed(val failure: TimelineFailure) : FoundPost
}

interface PostAddresses {
    /**
     * Finds the post at [address], a [webAddress]. The server asks the one the post is from when it does not know it,
     * and limits how often it does.
     */
    suspend fun find(context: ReaderContext, address: String): FoundPost
}
