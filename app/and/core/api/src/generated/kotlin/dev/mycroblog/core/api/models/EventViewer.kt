package dev.mycroblog.core.api.models

import kotlin.Boolean
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What an event says of the user who reads it.
 */
@Serializable
public data class EventViewer(
  /**
   * Whether the user organizes the event.
   */
  @SerialName("organizer")
  public val organizer: Boolean,
  /**
   * Whether the user co-organizes the event.
   */
  @SerialName("coorganizer")
  public val coorganizer: Boolean,
  /**
   * Whether the user has an invitation that was not revoked.
   */
  @SerialName("invited")
  public val invited: Boolean,
  /**
   * The user's answer; omitted before the user answers.
   */
  @SerialName("answer")
  public val answer: EventAnswer? = null,
  /**
   * Whether the user sees the places shown to the approved: the organizer or a co-organizer
   * approved the user's answer, or the user is the organizer or a co-organizer.
   */
  @SerialName("approved")
  public val approved: Boolean,
  /**
   * What the user may do with the board of an event.
   */
  @SerialName("board")
  public val board: EventBoardAccess,
  /**
   * Whether the user blocks someone who answered `going` or `maybe`, or who answered the date
   * poll of an `unscheduled` event; never who, nor how many. Someone who blocks the user does not
   * count, also when both block each other. Needs `read:blocks` or `write:blocks`, and is
   * omitted without them and in lists of events.
   */
  @SerialName("blocks_attendee")
  public val blocksAttendee: Boolean? = null,
  /**
   * As `blocks_attendee`, for the people the user mutes. Needs `read:mutes` or `write:mutes`,
   * and is omitted without them and in lists of events.
   */
  @SerialName("mutes_attendee")
  public val mutesAttendee: Boolean? = null,
  /**
   * Whether the attendees, or the answers to the date poll, include someone who is not listed to
   * the user, whatever the reason. Omitted in lists of events.
   */
  @SerialName("unlisted_attendees")
  public val unlistedAttendees: Boolean? = null,
)
