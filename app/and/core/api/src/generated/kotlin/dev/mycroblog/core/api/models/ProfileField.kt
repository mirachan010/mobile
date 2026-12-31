package dev.mycroblog.core.api.models

import kotlin.String
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One metadata field of a profile.
 */
@Serializable
public data class ProfileField(
  /**
   * The field's name, as plain text.
   */
  @SerialName("name")
  public val name: String,
  /**
   * The field's value as sanitized HTML.
   */
  @SerialName("value")
  public val `value`: String,
  /**
   * Since when the value, one link, is verified: its page links back to the profile with `rel="me"`. It says that whoever controls the page names the
   * profile as theirs, nothing about who they are. Absent when the value is not verified, and always absent for the accounts of other servers.
   */
  @SerialName("verified_at")
  public val verifiedAt: Instant? = null,
)
