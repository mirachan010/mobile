package dev.mycroblog.core.model

import java.net.URI
import java.net.URISyntaxException

/** What a link in the text of a post, or the card of a page it links to, opens in the app. */
sealed interface PostLink {
    data class Profile(val accountId: String) : PostLink

    data class Hashtag(val name: String) : PostLink

    data class Room(val id: String) : PostLink

    data class Event(val id: String) : PostLink
}

/** What a [link] of the text opens in the app, or null when it opens in the browser. */
fun PostRecord.inApp(link: RunLink): PostLink? = hashtagLinks[link.href]?.let(PostLink::Hashtag) ?: when (link.type) {
    LinkType.MENTION -> mentionLinks[link.href]?.let(PostLink::Profile)
    LinkType.HASHTAG -> hashtagOf(link.href)?.let(PostLink::Hashtag)
    LinkType.URL -> null
}

/** The last part of the path, decoded: how servers name the page of a hashtag. */
private fun hashtagOf(href: String): String? = try {
    val part = URI(href).rawPath.orEmpty().trimEnd('/').substringAfterLast('/')
    URI("/$part").path.drop(1).takeUnless { it.isEmpty() || '/' in it || it == "." || it == ".." }
} catch (_: URISyntaxException) {
    null
}
