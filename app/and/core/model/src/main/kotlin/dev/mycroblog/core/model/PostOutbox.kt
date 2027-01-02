package dev.mycroblog.core.model

import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class PostVisibility { PUBLIC, LOCAL, UNLISTED, PRIVATE, DIRECT }

/** The opaque id points to the app's private copy of an attachment. */
@Serializable
data class DraftMedia(
    val id: String,
    val mimeType: String,
    val description: String = "",
    val remoteId: String? = null,
    val focus: DraftFocus? = null,
    val storedFocus: DraftFocus? = null,
    /** The server's picture of a medium it already has. */
    val preview: String? = null,
    /** Whether a post attached it already. Its focal point can no longer change then. */
    val attached: Boolean = false,
)

@Serializable
data class DraftFocus(val x: Double = 0.0, val y: Double = 0.0) {
    init {
        require(x in -1.0..1.0 && y in -1.0..1.0)
    }
}

@Serializable
data class PostDraft(
    val text: String = "",
    val spoilerText: String = "",
    val language: String = "",
    val visibility: PostVisibility = PostVisibility.PUBLIC,
    val media: List<DraftMedia> = emptyList(),
    val sensitive: Boolean = false,
    val eventId: String? = null,
    val poll: EventPoll? = null,
    val quotedStatusId: String? = null,
    val article: ArticleDraft? = null,
    val policy: DraftPolicy? = null,
    /** The ETag of the server draft this was read from, or null when it is not known. */
    val serverVersion: String? = null,
    /** The server draft that this one replaces when it is saved, published or scheduled. */
    @SerialName("savedArticleId") val serverDraftId: String? = null,
    /** The published post or article that this one is the new content of. */
    val editedPostId: String? = null,
    /** What that post said when it was opened, which tells whether it changed since. */
    val editedFrom: PostDraft? = null,
    /** When the person wants it published, or null for now. */
    val scheduledAt: Long? = null,
    /** The decision of the server's review that refused it as it is, by which the author can appeal. */
    val refusalId: String? = null,
    val incoming: Boolean = false,
    val sharedReply: String? = null,
    val sharedAudience: PostVisibility? = null,
    val missingTarget: Boolean = false,
    val quoteVisibility: PostVisibility? = null,
    val quoteRemote: Boolean? = null,
    /** What the edited post quotes. An edit can take it away but not change it, so a new post has none here. */
    val quote: PostQuote? = null,
) {
    val quoteAudiences: List<PostVisibility>
        get() {
            if (quotedStatusId == null) return PostVisibility.entries
            val ceiling = quoteVisibility ?: return emptyList()
            if (eventId != null || article != null || ceiling == PostVisibility.DIRECT || quoteRemote == null) {
                return emptyList()
            }
            return ceiling.audiences().filter {
                !quoteRemote || it == PostVisibility.PUBLIC ||
                    it == PostVisibility.UNLISTED
            }
        }

    val hasWarning: Boolean get() = spoilerText.isNotBlank()

    /** What the server is told: a content warning covers the media too, and without media there is nothing to cover. */
    val marksSensitive: Boolean
        get() = if (article != null) sensitive else media.isNotEmpty() && (sensitive || hasWarning)

    val validQuote: Boolean get() = visibility in quoteAudiences

    /** Whether saving this edit takes the quote of its post away. */
    val removesQuote: Boolean get() = quote == null && editedFrom?.quote != null

    /** This edit as a new post of its own, which quotes what the edited one does where that is still known. */
    fun asCopy(): PostDraft {
        val copy = copy(
            serverDraftId = null,
            serverVersion = null,
            scheduledAt = null,
            editedPostId = null,
            editedFrom = null,
            refusalId = null,
            quote = null,
        )
        val source = quote?.takeIf { it.id != null } ?: return copy
        return copy.copy(
            quotedStatusId = source.id,
            quoteVisibility = source.visibility,
            quoteRemote = source.author?.handle?.drop(1)?.contains('@') != false,
        )
    }

    /** Whether both say the same of a post, wherever the server keeps its pictures now. */
    fun matches(other: PostDraft?): Boolean = other != null && content == other.content

    // The quoted post can change or go away by itself. Only whether this one quotes it is the author's.
    private val content
        get() = copy(
            editedFrom = null,
            refusalId = null,
            media = media.map { it.copy(preview = null, attached = false) },
            quote = quote?.let { PostQuote("") },
        )
}

enum class PostFailure { EXPIRED, REJECTED, MEDIA, SIGN_IN, DRAFT, CONFLICT, GONE, SCHEDULE }

/** What the queue does with a draft. */
enum class DeliveryKind { PUBLISH, SAVE, SCHEDULE, EDIT, DELETE_DRAFT }

/** The [time] is when a [DeliveryKind.SCHEDULE] publishes. */
data class Delivery(val kind: DeliveryKind = DeliveryKind.PUBLISH, val time: Long? = null)

/** A pending post until delivered, or an unsent one when [failure] is set. */
data class OutgoingPost(
    val id: String,
    val replyId: String?,
    val draft: PostDraft,
    val createdAt: Long,
    val failure: PostFailure? = null,
    val reason: String? = null,
    val delivery: Delivery = Delivery(),
    /** How much of the attachments has been sent, from 0 to 1, while they are being sent. */
    val progress: Float? = null,
)

/** Local drafts and the durable send queue of a signed-in account (ADR-0008 §6). */
interface PostOutbox {
    suspend fun load(context: ReaderContext, draftId: String?): PostDraft?

    suspend fun save(context: ReaderContext, draftId: String?, draft: PostDraft)

    suspend fun discardDraft(context: ReaderContext, draftId: String?)

    /** The copy on this device of a medium, or null when only the server has it. */
    fun file(context: ReaderContext, media: DraftMedia): File?

    suspend fun importMedia(context: ReaderContext, uriString: String): DraftMedia

    /** An incoming share has its own draft, independent of the account's unsent new post. */
    suspend fun enqueue(
        context: ReaderContext,
        replyId: String?,
        draft: PostDraft,
        draftId: String? = replyId,
        delivery: Delivery = Delivery(),
    ): String

    fun observe(context: ReaderContext): Flow<List<OutgoingPost>>

    /** A separate, recoverable copy that is never sent by a background worker. */
    suspend fun redraft(context: ReaderContext, replyId: String?, draft: PostDraft): String

    suspend fun retry(context: ReaderContext, id: String)

    /** Stops sending and keeps the post as an unsent draft. */
    suspend fun cancel(context: ReaderContext, id: String)

    suspend fun discard(context: ReaderContext, id: String)
}
