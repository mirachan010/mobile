package dev.mycroblog.core.api.models

import kotlin.Boolean
import kotlin.String
import kotlin.collections.List
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A browser's push subscription and the notification types to push to it.
 */
@Serializable
public data class PushSubscriptionRequest(
  /**
   * The push service URL (`PushSubscription.endpoint`), an `https` URL.
   */
  @SerialName("endpoint")
  public val endpoint: String,
  /**
   * The keys of a browser's push subscription (RFC 8291 §3), in base64url.
   */
  @SerialName("keys")
  public val keys: PushSubscriptionKeys,
  /**
   * The notification types to push, each at most once; empty pushes none. A type that the server
   * does not know is left out while `Instance.features` lists `web_push_every_type`; a server
   * without it refuses the request. A third-party client's subscription leaves out the moderator
   * notification types.
   */
  @SerialName("alerts")
  public val alerts: List<NotificationType>,
  /**
   * Subscribes to every notification type but these, whatever `alerts` names: also to the types
   * that later versions of the server add, without subscribing again. Empty leaves out none;
   * omitted, `alerts` tells the types. A type that the server does not know is kept, and left out
   * once the server has it. The types that the client does not get are not pushed. Offered while
   * `Instance.features` lists `web_push_every_type`; a server without it ignores the member.
   */
  @SerialName("alerts_except")
  public val alertsExcept: List<String>? = null,
  /**
   * Whether to push a message when the user reads notifications on another device, whatever
   * `alerts` names; false when omitted, also when the subscription had it. The message tells the
   * state that the stream event `notifications_read` tells, once for the reads of a few seconds
   * and with `Urgency: low`; the reads of this grant are not told. Offered while
   * `Instance.features` lists `web_push_notifications_read`.
   */
  @SerialName("notifications_read")
  public val notificationsRead: Boolean? = null,
)
