package dev.mycroblog.core.designsystem.post

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mycroblog.core.designsystem.R
import dev.mycroblog.core.model.PostRecord
import dev.mycroblog.core.model.PostVisibility

/** The icon of a visibility. A direct post bears the letter of the direct messages in the navigation. */
val PostVisibility.icon: ImageVector
    get() = when (this) {
        PostVisibility.PUBLIC -> Icons.Outlined.Public
        PostVisibility.LOCAL -> Icons.Outlined.LocationCity
        PostVisibility.UNLISTED -> Icons.Outlined.Bedtime
        PostVisibility.PRIVATE -> Icons.Outlined.Lock
        PostVisibility.DIRECT -> Icons.Outlined.Mail
    }

val PostVisibility.label: Int
    get() = when (this) {
        PostVisibility.PUBLIC -> R.string.post_public
        PostVisibility.LOCAL -> R.string.post_local
        PostVisibility.UNLISTED -> R.string.post_unlisted
        PostVisibility.PRIVATE -> R.string.post_private
        PostVisibility.DIRECT -> R.string.post_direct
    }

/** Who sees [post], as an icon with its name. The board of an event decides who sees the posts on it. */
@Composable
internal fun AudienceIcon(post: PostRecord) {
    if (post.eventId != null) {
        AudienceIcon(Icons.Outlined.Event, R.string.post_board)
    } else {
        AudienceIcon(post.visibility)
    }
}

/** An icon for [visibility], or none when the app cannot tell what it is. */
@Composable
internal fun AudienceIcon(visibility: PostVisibility?) {
    if (visibility != null) AudienceIcon(visibility.icon, visibility.label)
}

@Composable
private fun AudienceIcon(icon: ImageVector, label: Int) {
    Icon(icon, stringResource(label), Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
