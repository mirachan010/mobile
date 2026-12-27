package dev.mycroblog.core.api.models

import java.util.UUID
import kotlin.String
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The event of this server that a status's text links to (`/events/{id}` on the server's domain),
 * as the user sees it when the status is read. Present only for a signed-in user who sees the
 * event, with `read:events`; for anyone else it is omitted and the link stays a plain link. It
 * never tells where the event is. It does not change while the status is shown.
 *
 * A status has at most one of `voice_room`, `event`, `linked_status`, and `linked_account`: the
 * first link of its text to a room, an event, a post, or a profile on this server decides, whether
 * or not the user sees what it names; a mention is no such link. A status with media, a poll, or a
 * quote has none of the last three. Clients show it in place of `card`, and may then leave the
 * trailing link to it out of the text, as for `card`.
 */
@Serializable
public data class StatusEvent(
  /**
   * The ID of a resource, a UUIDv7 in its canonical string form.
   */
  @Contextual
  @SerialName("id")
  public val id: UUID,
  @SerialName("title")
  public val title: String,
  /**
   * As `starts_at` of `Event`.
   */
  @SerialName("starts_at")
  public val startsAt: Instant,
  /**
   * As `ends_at` of `Event`; the event is over once it is past.
   */
  @SerialName("ends_at")
  public val endsAt: Instant,
  /**
   * The IANA name of the event's time zone.
   */
  @SerialName("time_zone")
  public val timeZone: String,
  /**
   * Whether an event is `unscheduled` (it polls its date and no candidate was confirmed yet),
   * `scheduled`, or `canceled`. An event that ended is still `scheduled`: its `ends_at` is in the
   * past.
   */
  @SerialName("state")
  public val state: EventState,
  /**
   * As `organizer` of `Event`.
   */
  @SerialName("organizer")
  public val organizer: Account,
)
