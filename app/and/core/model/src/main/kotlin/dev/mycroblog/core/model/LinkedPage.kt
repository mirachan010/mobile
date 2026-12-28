package dev.mycroblog.core.model

import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The page of the reader's own server that a post links to. The server decides which link counts and what the reader may
 * see, and gives it with the post; the card of the page stands for the link ([leavingOut]).
 */
@Serializable
sealed interface LinkedPage {
    /** A voice room as it was when the post was read. The host, the speakers and the count are those of an open one. */
    @Serializable
    @SerialName("room")
    data class Room(
        val id: String,
        val name: String,
        val open: Boolean,
        val icon: RoomIcon? = null,
        val host: Account? = null,
        /** A few of those who speak beside the host. */
        val speakers: List<Account> = emptyList(),
        val count: Int? = null,
    ) : LinkedPage

    @Serializable
    @SerialName("event")
    data class Event(
        val id: String,
        val title: String,
        val date: EventDate,
        /** The name of the time zone of the event. */
        val zone: String,
        val state: String,
        /** Who organizes the event, or null when the reader may not see them. */
        val organizer: Account?,
    ) : LinkedPage {
        /** Whether the event took place and is over. One whose date is still voted on has none to be past. */
        fun ended(now: Long): Boolean = state == "scheduled" && date.end <= now
    }

    /** The start of a post or an article: a preview and not a quote, so it opens neither a warning nor sensitive media. */
    @Serializable
    @SerialName("post")
    data class Post(
        val id: String,
        val author: Account,
        /** The title of an article, or null for any other post. */
        val title: String? = null,
        /** The content warning, which stands for the title and the text. */
        val warning: String? = null,
        val excerpt: String,
        /** Whether a picture is kept back because the media are sensitive. */
        val sensitive: Boolean = false,
        val image: String? = null,
        val imageDescription: String? = null,
    ) : LinkedPage

    @Serializable
    @SerialName("profile")
    data class Profile(
        val account: Account,
        /** The start of what the person says of themselves, as plain text. */
        val note: String,
    ) : LinkedPage

    /** The page on the web, on the server at [origin], or null for an account without a handle. */
    fun address(origin: String): String? {
        val path = when (this) {
            is Room -> "voice/$id"
            is Event -> "events/$id"
            is Post -> author.handle?.let { "$it/status/$id" }
            is Profile -> account.handle
        }
        return path?.let { origin.trimEnd('/') + "/" + it }
    }
}

/**
 * Whether [href] is an address of the page on the server at [origin], with any query or fragment. A post is found by its
 * ID alone, since the handle in its address may have changed.
 */
private fun LinkedPage.isNamedBy(href: String, origin: String): Boolean = try {
    val address = URI(href.trim())
    val host = address.webHost()
    val steps = address.path.orEmpty().split('/').drop(1).map(String::lowercase)
    host != null && host == URI(origin).webHost() && when (this) {
        is LinkedPage.Room -> steps == listOf("voice", id.lowercase())

        is LinkedPage.Event -> steps == listOf("events", id.lowercase())

        is LinkedPage.Post -> steps.size == 3 && steps[0].length > 1 && steps[0].startsWith("@") &&
            steps[1] == "status" && steps[2] == id.lowercase()

        is LinkedPage.Profile -> account.handle?.lowercase().let { handle ->
            handle != null && steps.size == 1 &&
                (steps[0] == handle || ('@' !in handle.drop(1) && steps[0] == "$handle@$host"))
        }
    }
} catch (_: URISyntaxException) {
    false
}

/** The host of an address of the web in small letters, with its port unless that is the one of the scheme. */
private fun URI.webHost(): String? {
    val usual = when (scheme?.lowercase()) {
        "http" -> 80
        "https" -> 443
        else -> return null
    }
    val name = host?.lowercase()?.ifEmpty { null } ?: return null
    return if (port == -1 || port == usual) name else "$name:$port"
}

/**
 * The text without the link to [page] on the server at [origin] that ends it, with the white space around that link and
 * the paragraph that it leaves empty; the text as it is when it does not end so. The rule is
 * `shared/fixtures/own-pages/cases.json`.
 */
fun List<ContentBlock>.leavingOut(page: LinkedPage, origin: String): List<ContentBlock> {
    val last = lastOrNull()?.takeIf { it.type == BlockType.PARAGRAPH && it.level == null } ?: return this
    val runs = last.runs.trimEnd()
    val link = runs.lastOrNull()?.link?.takeIf { it.type == LinkType.URL } ?: return this
    if (!page.isNamedBy(link.href, origin)) return this
    val rest = runs.dropLastWhile { it.link == link }.trimEnd()
    return dropLast(1) + if (rest.isEmpty()) emptyList() else listOf(last.copy(runs = rest))
}

private fun List<ContentRun>.trimEnd(): List<ContentRun> {
    val kept = dropLastWhile { it is TextRun && it.text.isBlank() }
    val end = kept.lastOrNull() as? TextRun ?: return kept
    return kept.dropLast(1) + end.copy(text = end.text.trimEnd())
}
