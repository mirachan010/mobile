package dev.mycroblog.core.api.models

import java.util.UUID
import kotlin.Boolean
import kotlin.String
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A preview of the post or the article that a status's text links to by its page on this server,
 * as the user sees it when the status is read. It is omitted when the user may not see the post,
 * blocks or mutes its author, or has a keyword filter that matches it, whatever its action, since a
 * card has no fold. A post on the board of an event and a link of a status to itself have none
 * either. The link then stays a plain link. It is not a quote: it needs no approval, notifies
 * nobody, and is never federated. It holds no card of its own. See `StatusEvent` for which link
 * decides and how clients show it.
 */
@Serializable
public data class StatusLinkedStatus(
  /**
   * The ID of a resource, a UUIDv7 in its canonical string form.
   */
  @Contextual
  @SerialName("id")
  public val id: UUID,
  /**
   * An account, as clients show it.
   */
  @SerialName("account")
  public val account: Account,
  @SerialName("created_at")
  public val createdAt: Instant,
  /**
   * The title of an article; omitted for any other post.
   */
  @SerialName("title")
  public val title: String? = null,
  /**
   * The content warning; `excerpt` is then empty and `image` omitted. Omitted for none.
   */
  @SerialName("content_warning")
  public val contentWarning: String? = null,
  /**
   * The start of the text, or the summary of an article, as plain text of up to 200 characters;
   * empty for none.
   */
  @SerialName("excerpt")
  public val excerpt: String,
  /**
   * The language of the texts, BCP 47; omitted when unknown.
   */
  @SerialName("language")
  public val language: String? = null,
  /**
   * Whether the post has media that are marked sensitive; `image` is then omitted.
   */
  @SerialName("sensitive")
  public val sensitive: Boolean,
  /**
   * The cover of an article, or the first image of the post; omitted for none.
   */
  @SerialName("image")
  public val image: LinkCardImage? = null,
)
