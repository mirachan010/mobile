package dev.mycroblog.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mycroblog.core.designsystem.post.RunsText
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.initialOf
import dev.mycroblog.core.model.plainText

/** Behind a picture that loaded, in both themes: a dark logo on transparency stays visible. */
private val AvatarBacking = Color(0xFFF2F2F2)

/** The size of the initial in the circle. */
private const val INITIAL_SCALE = 0.45f

/**
 * A person's round picture. Until it has loaded, and when there is none or it does not load, the initial of [name] on a
 * tonal circle stands in, which a screen reader does not read.
 */
@Composable
fun Avatar(
    url: String?,
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
    var loaded by remember(url) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(size).clip(CircleShape).background(if (loaded) AvatarBacking else colors.secondaryContainer)
            .clearAndSetSemantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                    role = Role.Image
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            // It fills the circle at every text size.
            val textSize = with(LocalDensity.current) { (size * INITIAL_SCALE).toSp() }
            Text(
                remember(name) { initialOf(name) },
                color = colors.onSecondaryContainer,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = textSize, lineHeight = textSize),
                maxLines = 1,
                softWrap = false,
            )
        }
        if (!url.isNullOrBlank()) {
            MotionImage(
                url,
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onLoaded = { loaded = it },
            )
        }
    }
}

/** The [Avatar] of [account]. */
@Composable
fun Avatar(account: Account, modifier: Modifier = Modifier, size: Dp = 40.dp) =
    Avatar(account.avatar, account.displayName.plainText(), modifier, size)

/** The [Avatar] of an [account] of this device. */
@Composable
fun Avatar(
    account: SignedInAccount,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) = Avatar(account.avatar, account.displayName, modifier, size, contentDescription)

/** A person in a list: picture, display name with its emoji, and handle or [supporting]. */
@Composable
fun PersonRow(
    account: Account,
    modifier: Modifier = Modifier,
    supporting: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        modifier = if (onClick == null) modifier else modifier.clickable(onClick = onClick),
        content = { RunsText(account.displayName, account.emojis, maxLines = 1) },
        supportingContent = supporting ?: account.handle?.let { handle -> { HandleText(handle) } },
        trailingContent = trailing,
        leadingContent = { Avatar(account) },
    )
}

/** A handle reads from left to right in every language. */
@Composable
fun HandleText(handle: String, modifier: Modifier = Modifier) {
    Text(
        handle,
        modifier,
        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
