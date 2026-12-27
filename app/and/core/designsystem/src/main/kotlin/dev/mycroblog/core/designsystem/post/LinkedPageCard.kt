package dev.mycroblog.core.designsystem.post

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.mycroblog.core.designsystem.Avatar
import dev.mycroblog.core.designsystem.HandleText
import dev.mycroblog.core.designsystem.LocalReaderOptions
import dev.mycroblog.core.designsystem.MotionImage
import dev.mycroblog.core.designsystem.R
import dev.mycroblog.core.designsystem.label
import dev.mycroblog.core.designsystem.rememberMinute
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.LinkedPage

/**
 * What stands for a page that a post links to: a picture above the text, or beside it where the reader chose small
 * cards.
 */
@Composable
internal fun PostCardFrame(
    banner: String?,
    thumbnail: String?,
    alt: String?,
    onClick: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            banner?.let { MotionImage(it, alt, Modifier.fillMaxWidth().heightIn(max = 260.dp)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                thumbnail?.let {
                    MotionImage(
                        it,
                        alt,
                        Modifier.size(72.dp).clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
            }
        }
    }
    if (onClick == null) {
        OutlinedCard(Modifier.fillMaxWidth(), content = body)
    } else {
        OutlinedCard(onClick, Modifier.fillMaxWidth(), content = body)
    }
}

/**
 * The card of a [page] of the reader's own server that a post links to: what the page is, what it is called or says, and
 * who made it, last, so that the card of a post does not pass for a quote. A sensitive post that links to it
 * [hidesImage]. An ended room has nothing left to [open].
 */
@Composable
internal fun LinkedPageCard(page: LinkedPage, hidesImage: Boolean, open: () -> Unit) {
    val small = LocalReaderOptions.current.smallCards
    val post = page as? LinkedPage.Post
    val image = post?.image?.takeUnless { hidesImage }
    PostCardFrame(
        banner = image.takeUnless { small },
        thumbnail = image.takeIf { small },
        alt = post?.imageDescription,
        onClick = open.takeUnless { page is LinkedPage.Room && !page.open },
    ) {
        when (page) {
            is LinkedPage.Room -> RoomText(page)
            is LinkedPage.Event -> EventText(page)
            is LinkedPage.Post -> PostText(page)
            is LinkedPage.Profile -> ProfileText(page)
        }
    }
}

@Composable
private fun RoomText(room: LinkedPage.Room) {
    Kind(R.string.page_voice_room, if (room.open) null else State(R.string.page_ended, Icons.Outlined.EventAvailable))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        room.icon?.let { icon -> ReactionGlyph(icon.name, icon.emoji) }
        Title(room.name)
    }
    if (!room.open) return
    room.host?.let { Person(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (room.speakers.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                room.speakers.forEach { Avatar(it.avatar, size = 22.dp) }
            }
        }
        val count = room.count ?: 0
        Text(
            pluralStringResource(R.plurals.voice_participants, count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        stringResource(R.string.voice_join),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun EventText(event: LinkedPage.Event) {
    val ended = event.ended(rememberMinute(event.id))
    val canceled = event.state == "canceled"
    val color = if (ended || canceled) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
    Kind(
        R.string.page_event,
        when {
            canceled -> State(R.string.page_canceled, Icons.Outlined.EventBusy)
            ended -> State(R.string.page_ended, Icons.Outlined.EventAvailable)
            else -> null
        },
    )
    Title(event.title, color)
    Text(
        if (event.state == "unscheduled") stringResource(R.string.page_date_open) else event.date.label(event.zone),
        style = MaterialTheme.typography.bodyMedium,
        color = color,
    )
    event.organizer?.let { Person(it) }
}

@Composable
private fun PostText(post: LinkedPage.Post) {
    Kind(if (post.title == null) R.string.page_post else R.string.page_article)
    val warning = post.warning
    if (warning != null) {
        Hidden(warning, MaterialTheme.typography.titleSmall, LocalContentColor.current)
    } else {
        post.title?.let { Title(it) }
        if (post.excerpt.isNotBlank()) Excerpt(post.excerpt, if (post.title == null) 4 else 2)
        if (post.sensitive) {
            val label = stringResource(R.string.page_sensitive)
            Hidden(label, MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Person(post.author)
}

@Composable
private fun ProfileText(profile: LinkedPage.Profile) {
    val account = profile.account
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(account.avatar, size = 44.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Kind(R.string.page_profile)
            RunsText(
                account.displayName,
                account.emojis,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
            )
            account.handle?.let { HandleText(it) }
        }
    }
    if (profile.note.isNotBlank()) Excerpt(profile.note, 2)
}

private class State(val label: Int, val icon: ImageVector)

/** What the page is, and beside it what became of it. */
@Composable
private fun Kind(label: Int, state: State? = null) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = color)
        if (state != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(state.icon, null, Modifier.size(16.dp), tint = color)
                Text(stringResource(state.label), style = MaterialTheme.typography.labelMedium, color = color)
            }
        }
    }
}

@Composable
private fun Title(text: String, color: Color = Color.Unspecified) = Text(
    text,
    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
    color = color,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun Excerpt(text: String, lines: Int) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
)

/** A line for what the card keeps back, or the warning that stands for it. */
@Composable
private fun Hidden(text: String, style: TextStyle, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Outlined.VisibilityOff, null, Modifier.size(18.dp), tint = color)
        Text(text, style = style, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Person(account: Account) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(account.avatar, size = 18.dp)
        RunsText(
            account.displayName,
            account.emojis,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
