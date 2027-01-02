package dev.mycroblog.feature.profile.impl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mycroblog.core.designsystem.FailureBanner
import dev.mycroblog.core.designsystem.FailureState
import dev.mycroblog.core.designsystem.FormDialog
import dev.mycroblog.core.designsystem.HandleText
import dev.mycroblog.core.designsystem.LoadOlderAtEnd
import dev.mycroblog.core.designsystem.LoadingState
import dev.mycroblog.core.designsystem.LocalReaderActions
import dev.mycroblog.core.designsystem.PersonRow
import dev.mycroblog.core.designsystem.ReadingList
import dev.mycroblog.core.designsystem.StateMessage
import dev.mycroblog.core.designsystem.pageFooter
import dev.mycroblog.core.designsystem.readingColumn
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.core.model.TextRun
import dev.mycroblog.core.model.TimelineFailure
import dev.mycroblog.core.social.SocialViewModel
import dev.mycroblog.core.social.plain
import kotlinx.coroutines.delay

/**
 * Chooses the members of the list of [members] among the reader and the people they follow, the only ones the server
 * takes. The reader comes first. The search of a server before 0.4.1 also finds others, which it explains. It stays
 * open for several.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemberPicker(reader: ReaderContext, members: SocialFeed, model: SocialViewModel, close: () -> Unit) {
    var entered by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(entered) {
        delay(TYPING_MILLIS)
        query = entered.trim()
    }
    val finish = {
        model.closed(FORM)
        close()
    }
    val chosen = chosenMembers(reader, members, model)
    fun change(id: String, add: Boolean) {
        // The answer for the reader is final, and is read by now.
        chosen.asked.keys.removeAll { it != id && chosen.failure(it) == TimelineFailure.NotOwnMember }
        chosen.set(id, add)
        model.manage(reader, members, CommunityAction.Membership(members.value, id, add), FORM)
    }
    FormDialog(finish) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.community_add)) },
                    navigationIcon = {
                        IconButton(onClick = finish) {
                            Icon(Icons.Filled.Close, stringResource(R.string.community_close))
                        }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                OutlinedTextField(
                    entered,
                    { entered = it },
                    Modifier.readingColumn().padding(horizontal = 16.dp, vertical = 8.dp),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.community_search_people)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = if (entered.isEmpty()) {
                        null
                    } else {
                        {
                            IconButton(onClick = { entered = "" }) {
                                Icon(Icons.Filled.Clear, stringResource(R.string.community_clear))
                            }
                        }
                    },
                )
                val refused = chosen.asked.filterKeys { chosen.failure(it) != null }
                refused.keys.firstNotNullOfOrNull { chosen.failure(it) }?.let {
                    FailureBanner(it, { refused.forEach(::change) }.takeIf { _ -> it != TimelineFailure.NotOwnMember })
                }
                val feed = if (query.isEmpty()) {
                    SocialFeed(SocialKind.FOLLOWING, checkNotNull(reader.accountId))
                } else {
                    SocialFeed(SocialKind.SEARCH_ACCOUNTS, query, followed = true)
                }
                val own = ownAccount(reader, model)?.takeIf { it.matches(query, reader) }
                key(feed) {
                    People(reader, feed, model, own) { account, followed ->
                        val member = chosen.contains(account.id)
                        val enabled = !model.sending(reader, members.value to account.id)
                        MemberRow(account, member, followed || member, enabled) { change(account.id, it) }
                    }
                }
            }
        }
    }
}

/** The reader, as their profile says it or, until that was read, as they signed in. */
@Composable
private fun ownAccount(reader: ReaderContext, model: SocialViewModel): Account? {
    val feed = SocialFeed(SocialKind.ACCOUNT, checkNotNull(reader.accountId))
    val stored by remember(reader) { model.observe(reader, feed) }.collectAsStateWithLifecycle()
    return stored?.profile?.account
        ?: LocalReaderActions.current?.account?.takeIf { it.context == reader }?.let {
            Account(it.id, listOf(TextRun(it.displayName)), "@${it.username}", it.avatar, emptyList(), null)
        }
}

/** Whether a search for [query] finds the reader, whom the server leaves out of those they follow. */
internal fun Account.matches(query: String, reader: ReaderContext): Boolean {
    val term = query.trim().removePrefix("@")
    val username = handle.orEmpty().removePrefix("@")
    val address = "$username@${reader.origin.substringAfter("://")}"
    return displayName.plain().contains(term, ignoreCase = true) || username.contains(term, ignoreCase = true) ||
        address.startsWith(term, ignoreCase = true)
}

/** The members the server told of, on all pages, with the changes asked for here on top until they fail. */
private class Chosen(val failure: (String) -> TimelineFailure?) {
    val known = mutableStateMapOf<String, Boolean>()
    val asked = mutableStateMapOf<String, Boolean>()

    fun contains(id: String) = asked[id].takeIf { failure(id) == null } ?: (known[id] == true)

    fun set(id: String, member: Boolean) {
        known[id] = contains(id)
        asked[id] = member
    }
}

@Composable
private fun chosenMembers(reader: ReaderContext, members: SocialFeed, model: SocialViewModel): Chosen {
    val chosen = remember(reader, members) { Chosen { model.failure(reader, members.value to it) } }
    val stored by remember(reader, members) { model.observe(reader, members) }.collectAsStateWithLifecycle()
    val page = stored ?: SocialPage()
    val load = remember(reader, members) { model.load(reader, members) }
    LaunchedEffect(page.tools) { for (item in page.tools) chosen.known.putIfAbsent(item.id, true) }
    LaunchedEffect(page.hasOlder, load.loading, load.loadingOlder) {
        if (page.hasOlder && !load.loading && !load.loadingOlder && load.olderFailure == null) {
            model.loadOlder(reader, members)
        }
    }
    return chosen
}

@Composable
private fun People(
    reader: ReaderContext,
    feed: SocialFeed,
    model: SocialViewModel,
    own: Account?,
    row: @Composable (Account, allowed: Boolean) -> Unit,
) {
    LaunchedEffect(reader, feed) { model.open(reader, feed, place = "people") }
    val load = remember(reader, feed) { model.load(reader, feed) }
    val stored by remember(reader, feed) { model.observe(reader, feed) }.collectAsStateWithLifecycle()
    val page = stored ?: SocialPage()
    val following = feed.kind == SocialKind.FOLLOWING
    val failure = load.failure
    val list = rememberLazyListState()
    LoadOlderAtEnd(list, page.hasOlder && !load.loading && !load.loadingOlder && load.olderFailure == null) {
        model.loadOlder(reader, feed)
    }
    val others = page.accounts.filter { it.id != reader.accountId }
    if (others.isEmpty() && own != null) Box(Modifier.readingColumn()) { row(own, true) }
    when {
        others.isNotEmpty() -> ReadingList(Modifier.fillMaxSize(), state = list) {
            if (own != null) item(key = own.id) { row(own, true) }
            items(others, key = { it.id }) {
                row(it, following || page.relationships[it.id]?.following == true)
            }
            pageFooter(load.loadingOlder, load.olderFailure) { model.loadOlder(reader, feed) }
        }

        failure != null -> FailureState(failure, { model.refresh(reader, feed, false) })

        !page.loaded -> LoadingState()

        following -> StateMessage(
            stringResource(R.string.profile_no_following),
            icon = Icons.Outlined.Group,
            message = stringResource(R.string.community_only_followed),
        )

        own == null -> StateMessage(stringResource(R.string.community_none), icon = Icons.Outlined.Search)
    }
}

@Composable
private fun MemberRow(
    account: Account,
    member: Boolean,
    allowed: Boolean,
    enabled: Boolean,
    change: (Boolean) -> Unit,
) {
    PersonRow(
        account,
        Modifier.toggleable(member, enabled = allowed && enabled, role = Role.Checkbox, onValueChange = change),
        supporting = {
            Column {
                account.handle?.let { HandleText(it) }
                if (!allowed) Text(stringResource(R.string.community_not_followed))
            }
        },
        trailing = { Checkbox(member, null, enabled = allowed && enabled) },
    )
}

private const val FORM = "members"
private const val TYPING_MILLIS = 400L
