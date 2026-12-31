package dev.mycroblog.core.api.models

import java.net.URI
import java.util.UUID
import kotlin.Boolean
import kotlin.String
import kotlin.collections.List
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The Web Push subscription of a grant.
 */
@Serializable
public data class PushSubscription(
  /**
   * The ID of a resource, a UUIDv7 in its canonical string form.
   */
  @Contextual
  @SerialName("id")
  public val id: UUID,
  /**
   * The push service URL of the browser's subscription.
   */
  @Contextual
  @SerialName("endpoint")
  public val endpoint: URI,
  /**
   * The notification types that are pushed, in a stable order: those of the request without the
   * ones that the server does not know or the client does not get. With `alerts_except`, every
   * type that is pushed now.
   */
  @SerialName("alerts")
  public val alerts: List<NotificationType>,
  /**
   * The types that a subscription to every type leaves out, in a stable order, with those that the
   * server does not know; omitted when the subscription is to the types of `alerts` alone.
   */
  @SerialName("alerts_except")
  public val alertsExcept: List<String>? = null,
  /**
   * Whether a message is pushed when the user reads notifications on another device.
   */
  @SerialName("notifications_read")
  public val notificationsRead: Boolean? = null,
  /**
   * The instance's VAPID public key now. When it differs from the key the browser
   * subscribed with, the subscription receives nothing; subscribe again.
   */
  @SerialName("server_key")
  public val serverKey: String,
)
