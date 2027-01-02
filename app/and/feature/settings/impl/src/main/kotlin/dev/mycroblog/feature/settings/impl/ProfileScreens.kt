package dev.mycroblog.feature.settings.impl

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mycroblog.core.designsystem.ConfirmDialog
import dev.mycroblog.core.designsystem.HandleText
import dev.mycroblog.core.designsystem.LocalReaderActions
import dev.mycroblog.core.designsystem.PersonRow
import dev.mycroblog.core.designsystem.post.label
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.KeptPosts
import dev.mycroblog.core.model.isHashtag

/** The hashtags on the profile. */
@Composable
internal fun FeaturedTagsScreen(model: AccountToolsViewModel, up: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val state by model.tags.uiState.collectAsStateWithLifecycle()
    val add = stringResource(R.string.tags_add)
    // A tag moves here while it is dragged, and on the server when it is dropped.
    var order by remember(state.value) { mutableStateOf(state.value.orEmpty()) }
    SectionScreen(
        stringResource(R.string.tools_tags),
        model.tags,
        up,
        empty = EmptySection(
            stringResource(R.string.tags_empty),
            stringResource(R.string.tags_explain, MAX_FEATURED_TAGS),
            add,
            { adding = true },
        ) { it.isEmpty() },
        actions = { tags -> if (tags.size < MAX_FEATURED_TAGS) AddButton(add) { adding = true } },
    ) { _, current ->
        item { Note(stringResource(R.string.tags_explain, MAX_FEATURED_TAGS)) }
        itemsIndexed(order, key = { _, tag -> tag }) { index, tag ->
            TagRow(
                tag,
                index,
                order.lastIndex,
                current.sending(tag),
                drag = { order = order.moving(tag, order.indexOf(tag) + it) },
                drop = { if (order != state.value) model.moveTag(tag, order.indexOf(tag)) },
                move = { model.moveTag(tag, index + it) },
                remove = { model.removeTag(tag) },
            )
        }
    }
    if (adding) {
        val tags = state.value.orEmpty()
        val twice = stringResource(R.string.tags_twice)
        val wrong = stringResource(R.string.tags_wrong)
        TextDialog(
            add,
            stringResource(R.string.tags_label),
            "",
            state.saves[AccountToolsViewModel.NEW],
            onSave = { model.addTag(it.removePrefix("#")) },
            onClose = {
                adding = false
                model.tags.settle(AccountToolsViewModel.NEW)
            },
            confirm = stringResource(R.string.tools_add),
        ) { text ->
            val tag = text.removePrefix("#")
            when {
                tag.isNotBlank() && !isHashtag(tag.trim()) -> wrong

                // The new one is in the list a moment before its dialog closes.
                state.saves[AccountToolsViewModel.NEW] == null && tags.any { it.equals(tag, true) } -> twice

                else -> null
            }
        }
    }
}

/** A hashtag that a drag of its handle or a tap of its arrows moves. [last] is the position of the last one. */
@Composable
private fun TagRow(
    tag: String,
    index: Int,
    last: Int,
    sending: Boolean,
    drag: (Int) -> Unit,
    drop: () -> Unit,
    move: (Int) -> Unit,
    remove: () -> Unit,
) {
    var offset by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val dragging = rememberDraggableState { delta ->
        if (height > 0) {
            offset += delta
            val steps = (offset / height).toInt().coerceIn(-index, last - index)
            if (steps != 0) {
                offset -= steps * height
                drag(steps)
            }
            if ((index == 0 && offset < 0) || (index == last && offset > 0)) offset = 0f
        }
    }
    ListItem(
        modifier = Modifier.onSizeChanged { height = it.height }.zIndex(if (offset == 0f) 0f else 1f)
            .graphicsLayer { translationY = offset },
        leadingContent = {
            // The arrows do the same for those who cannot drag.
            Icon(
                Icons.Filled.DragHandle,
                null,
                Modifier.draggable(
                    dragging,
                    Orientation.Vertical,
                    enabled = !sending && last > 0,
                    onDragStopped = {
                        offset = 0f
                        drop()
                    },
                ).padding(12.dp),
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ move(-1) }, enabled = !sending && index > 0) {
                    Icon(Icons.Filled.ArrowUpward, stringResource(R.string.tags_up, tag))
                }
                IconButton({ move(1) }, enabled = !sending && index < last) {
                    Icon(Icons.Filled.ArrowDownward, stringResource(R.string.tags_down, tag))
                }
                RowButton(Icons.Outlined.Delete, stringResource(R.string.tags_remove, tag), sending, remove)
            }
        },
    ) { Text("#$tag") }
}

@Composable
internal fun BadgesScreen(model: AccountToolsViewModel, up: () -> Unit) {
    SectionScreen(
        stringResource(R.string.tools_badges),
        model.badges,
        up,
        empty = EmptySection(stringResource(R.string.badges_empty)) { it.isEmpty() },
    ) { badges, state ->
        item { Note(stringResource(R.string.badges_explain)) }
        for (badge in badges) {
            item(key = badge.id) {
                SwitchRow(badge.label, badge.shown, busy = state.sending(badge.id)) { model.showBadge(badge.id, it) }
            }
        }
    }
}

@Composable
internal fun ListingScreen(model: AccountToolsViewModel, up: () -> Unit) {
    SectionScreen(stringResource(R.string.tools_listing), model.listing, up) { listed, state ->
        item {
            SwitchRow(
                stringResource(R.string.listing_show),
                listed,
                supporting = stringResource(R.string.listing_explain),
                busy = state.sending(AccountToolsViewModel.NEW),
                onChange = model::setListed,
            )
        }
    }
}

/** The people whose new posts the account is notified of. */
@Composable
internal fun SubscriptionsScreen(model: AccountToolsViewModel, up: () -> Unit) {
    var stopping by rememberSaveable { mutableStateOf<String?>(null) }
    val state by model.subscriptions.uiState.collectAsStateWithLifecycle()
    SectionScreen(
        stringResource(R.string.tools_subscriptions),
        model.subscriptions,
        up,
        empty = EmptySection(
            stringResource(R.string.subscriptions_empty),
            stringResource(R.string.subscriptions_explain),
        ) { it.items.isEmpty() && it.next == null },
    ) { page, current ->
        for (account in page.items) {
            item(key = account.id) {
                PersonRow(
                    account,
                    trailing = {
                        RowButton(
                            Icons.Outlined.NotificationsOff,
                            stringResource(R.string.tools_unsubscribe),
                            current.sending(account.id),
                        ) { stopping = account.id }
                    },
                    onClick = openProfile(account),
                )
            }
        }
    }
    val account = state.value?.items?.firstOrNull { it.id == stopping }
    if (account != null) {
        ConfirmDialog(
            title = stringResource(R.string.subscriptions_stop, account.handle.orEmpty().isolated()),
            confirm = stringResource(R.string.tools_unsubscribe),
            onConfirm = {
                stopping = null
                model.unsubscribe(account.id)
            },
            onDismiss = { stopping = null },
        )
    }
}

@Composable
internal fun MutedDomainsScreen(model: AccountToolsViewModel, up: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var unmuting by rememberSaveable { mutableStateOf<String?>(null) }
    val state by model.domains.uiState.collectAsStateWithLifecycle()
    val add = stringResource(R.string.tools_mute)
    SectionScreen(
        stringResource(R.string.tools_domains),
        model.domains,
        up,
        empty = EmptySection(
            stringResource(R.string.domains_empty),
            stringResource(R.string.domains_explain),
            add,
            { adding = true },
        ) { it.items.isEmpty() && it.next == null },
        actions = { AddButton(add) { adding = true } },
    ) { page, current ->
        item { Note(stringResource(R.string.domains_explain)) }
        for (domain in page.items) {
            item(key = domain) {
                ListItem(trailingContent = {
                    RowButton(
                        Icons.Outlined.Delete,
                        stringResource(R.string.domains_unmute, domain.isolated()),
                        current.sending(domain),
                    ) { unmuting = domain }
                }) { HostText(domain) }
            }
        }
    }
    if (adding) {
        val wrong = stringResource(R.string.domains_wrong)
        TextDialog(
            add,
            stringResource(R.string.domains_label),
            "",
            state.saves[AccountToolsViewModel.NEW],
            onSave = model::muteDomain,
            onClose = {
                adding = false
                model.domains.settle(AccountToolsViewModel.NEW)
            },
            confirm = stringResource(R.string.domains_mute),
            hint = stringResource(R.string.domains_hint),
        ) { text -> if (text.any { it.isWhitespace() || it in "/@:" }) wrong else null }
    }
    unmuting?.let { domain ->
        ConfirmDialog(
            title = stringResource(R.string.domains_unmute_ask, domain.isolated()),
            confirm = stringResource(R.string.tools_unmute),
            onConfirm = {
                unmuting = null
                model.unmuteDomain(domain)
            },
            onDismiss = { unmuting = null },
        )
    }
}

/** The other accounts of the same person, which only the server's own pages change. */
@Composable
internal fun AliasesScreen(model: AccountToolsViewModel, origin: String, up: () -> Unit) {
    SectionScreen(stringResource(R.string.tools_aliases), model.aliases, up) { aliases, _ ->
        item { Note(stringResource(R.string.aliases_explain)) }
        if (aliases.isEmpty()) item { ListItem { Text(stringResource(R.string.aliases_empty)) } }
        for (alias in aliases) {
            item(key = alias.uri) {
                val handle = alias.handle?.takeIf { it.isNotBlank() }
                ListItem(supportingContent = handle?.let { { HandleText(alias.uri) } }) {
                    HostText(handle?.let { "@" + it.removePrefix("@") } ?: alias.uri)
                }
            }
        }
        item { BrowserRow(settingsPage(origin, "account/aliases"), stringResource(R.string.tools_manage_web)) }
    }
}

/** When the server deletes the account's posts by itself, which only the server's own pages change. */
@Composable
internal fun RetentionScreen(model: AccountToolsViewModel, origin: String, up: () -> Unit) {
    SectionScreen(stringResource(R.string.tools_web_account_auto_delete), model.retention, up) { policy, _ ->
        item {
            ValueRow(
                stringResource(R.string.pref_retention),
                if (policy.enabled) {
                    pluralStringResource(R.plurals.pref_retention_period, policy.days, policy.days)
                } else {
                    stringResource(R.string.pref_off)
                },
            )
        }
        policy.serverMaximumDays?.let { days ->
            item {
                ValueRow(
                    stringResource(R.string.pref_retention_maximum),
                    pluralStringResource(R.plurals.pref_retention_days, days, days),
                )
            }
        }
        policy.enforcedFrom?.let {
            item { ValueRow(stringResource(R.string.pref_retention_effective), readerDay(it)) }
        }
        val kept = policy.kept.map { it.label } + policy.keptVisibilities.map { it.label }
        if (policy.enabled && kept.isNotEmpty()) {
            item {
                ValueRow(stringResource(R.string.pref_retention_keep), kept.map { stringResource(it) }.joinToString())
            }
        }
        if (policy.enabled && policy.keptBoosts > 0) {
            item {
                ValueRow(
                    stringResource(R.string.pref_retention_boosts),
                    pluralStringResource(R.plurals.pref_retention_least, policy.keptBoosts, policy.keptBoosts),
                )
            }
        }
        if (policy.enabled && policy.keptFavourites > 0) {
            item {
                ValueRow(
                    stringResource(R.string.pref_retention_favourites),
                    pluralStringResource(R.plurals.pref_retention_least, policy.keptFavourites, policy.keptFavourites),
                )
            }
        }
        item { BrowserRow(settingsPage(origin, "account/auto-delete"), stringResource(R.string.tools_manage_web)) }
    }
}

/** Opens the profile of [account], or null for a reader without an account, who has no profiles to open. */
@Composable
internal fun openProfile(account: Account): (() -> Unit)? {
    val actions = LocalReaderActions.current?.takeIf { it.account != null } ?: return null
    return { actions.profile(account.id) }
}

@Composable
internal fun AddButton(label: String, onClick: () -> Unit) {
    IconButton(onClick) { Icon(Icons.Filled.Add, label) }
}

/** The one action of a row, which its progress replaces while the server answers. */
@Composable
internal fun RowButton(icon: ImageVector, label: String, sending: Boolean, onClick: () -> Unit) {
    if (sending) RowProgress() else IconButton(onClick) { Icon(icon, label) }
}

/** An address reads from left to right in every language. */
@Composable
internal fun HostText(text: String) {
    Text(
        text,
        style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
    )
}

private val KeptPosts.label: Int
    @StringRes get() = when (this) {
        KeptPosts.PINNED -> R.string.pref_retention_pinned
        KeptPosts.BOOKMARKED -> R.string.pref_retention_bookmarked
        KeptPosts.FAVOURITED -> R.string.pref_notice_favourite
        KeptPosts.MEDIA -> R.string.pref_retention_media
        KeptPosts.POLLS -> R.string.pref_retention_polls
        KeptPosts.ARTICLES -> R.string.pref_retention_articles
    }

/** The most hashtags a server shows on a profile. */
private const val MAX_FEATURED_TAGS = 10
