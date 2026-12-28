package dev.mycroblog.core.data

import dev.mycroblog.core.api.models.Account as ApiAccount
import dev.mycroblog.core.api.models.CustomEmoji as ApiCustomEmoji
import dev.mycroblog.core.api.models.InteractionPermission
import dev.mycroblog.core.api.models.MediaAttachment
import dev.mycroblog.core.api.models.MediaAttachmentType
import dev.mycroblog.core.api.models.Status
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.Article
import dev.mycroblog.core.model.CustomEmoji
import dev.mycroblog.core.model.EventDate
import dev.mycroblog.core.model.LinkedPage
import dev.mycroblog.core.model.Media
import dev.mycroblog.core.model.MediaType
import dev.mycroblog.core.model.PollChoice
import dev.mycroblog.core.model.PostContentParser
import dev.mycroblog.core.model.PostCounts
import dev.mycroblog.core.model.PostMarks
import dev.mycroblog.core.model.PostPoll
import dev.mycroblog.core.model.PostQuote
import dev.mycroblog.core.model.PostReaction
import dev.mycroblog.core.model.PostRecord
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.core.model.RoomIcon
import dev.mycroblog.core.model.TimelinePost

/** The records the store keeps of a status: its own and, for a boost, the boosted one's, with their accounts. */
internal class StatusRecords(val posts: List<PostRecord>, val accounts: List<Account>) {
    val id get() = posts.first().id

    /** What the answer says of the status for the list it is from. The row of a boost has those of the boosted post. */
    val marks: PostMarks
        get() {
            val shown = posts.last()
            return posts.first().marks.copy(quoteFilter = shown.quote?.filter)
        }
}

/** The records of this status, its content parsed (once, here, off the main thread by the caller). */
internal fun Status.toRecords(): StatusRecords {
    val boosted = boost
    val posts = listOfNotNull(toPostRecord(), boosted?.toPostRecord())
    val accounts = listOfNotNull(account.toAccount(), boosted?.account?.toAccount()).distinctBy { it.id }
    return StatusRecords(posts, accounts)
}

/** The status as a timeline shows it, from its records as the store would keep them. */
internal fun Status.toTimelinePost(): TimelinePost {
    val records = toRecords()
    val accounts = records.accounts.associateBy { it.id }
    val entry = records.posts.first()
    val boosted = records.posts.getOrNull(1)
    return checkNotNull(timelinePost(entry, accounts.getValue(entry.accountId), boosted, accounts::get))
}

/**
 * The timeline post of the stored [entry] by [entryAuthor]: for a boost, the [boosted] post by its author (as
 * [authorOf] gives it), with [entryAuthor] as the booster. Null when the boosted post is missing.
 */
internal fun timelinePost(
    entry: PostRecord,
    entryAuthor: Account,
    boosted: PostRecord?,
    authorOf: (String) -> Account?,
): TimelinePost? {
    if (entry.boostId == null) return TimelinePost(entry.id, boostedBy = null, author = entryAuthor, post = entry)
    if (boosted == null) return null
    val author = authorOf(boosted.accountId) ?: return null
    val original = if (entry.filterTitles.isEmpty()) boosted else boosted.copy(filterTitles = entry.filterTitles)
    return TimelinePost(entry.id, boostedBy = entryAuthor, author = author, post = original)
}

internal fun ApiAccount.toAccount(): Account {
    val emojis = emojis.map { it.toModel() }
    val name = displayName.ifEmpty { username }.ifEmpty { domain }
    return Account(
        id = id.toString(),
        displayName = PostContentParser.parsePlainRuns(name, emojis),
        handle = acct.takeIf { it.isNotEmpty() }?.let { "@$it" },
        avatar = (avatar?.animated?.small ?: avatar?.small)?.url?.toString(),
        emojis = emojis,
        url = url.toString(),
    )
}

private fun Status.toPostRecord(includeQuote: Boolean = true): PostRecord {
    val preview = quote?.takeIf { includeQuote }?.let { value ->
        val source = value.quotedStatus
        val state = value.state.value
        if (source == null || source.account.unavailable == true ||
            state !in setOf("accepted", "legacy", "muted_account", "blocked_domain")
        ) {
            PostQuote(state)
        } else {
            PostQuote.from(state, source.toPostRecord(includeQuote = false), source.account.toAccount())
        }
    }
    val emojis = emojis.map { it.toModel() }
    return PostRecord(
        id = id.toString(),
        accountId = account.id.toString(),
        boostId = boost?.id?.toString(),
        createdAt = createdAt.toEpochMilliseconds(),
        url = url?.toString(),
        language = language,
        followedTags = followedTags.orEmpty(),
        card = card?.takeIf { it.url.scheme?.lowercase() in listOf("https", "http") }?.let {
            dev.mycroblog.core.model.PostLinkCard(
                it.url.toString(),
                it.title,
                it.description,
                listOfNotNull(it.siteName, it.authorName).filter(String::isNotEmpty).joinToString(" · "),
                it.image?.url?.toString(),
                it.image?.description,
            )
        },
        filterTitles = filtered.map { it.filter.title },
        contentWarning = spoilerText.takeIf(String::isNotBlank)?.let { PostContentParser.parsePlainRuns(it, emojis) },
        article = article?.let { Article(it.title, it.summary, PostContentParser.parseHtml(content, emojis)) },
        content =
            article?.let {
                PostContentParser.parsePlainText(
                    listOf(it.title, it.summary).filter { value ->
                        value.isNotBlank()
                    }.joinToString("\n"),
                    emojis,
                )
            }
                ?: PostContentParser.parseHtml(content, emojis),
        sensitive = sensitive,
        media = article?.let { listOfNotNull(it.cover?.toModel()) } ?: mediaAttachments.map { it.toModel() },
        omittedMediaCount = omittedMediaCount ?: 0,
        edited = editedAt != null,
        counts = PostCounts(replies = repliesCount, boosts = boostsCount, favourites = favouritesCount),
        emojis = emojis,
        allowsBoost = eventBoard == null && permissions?.announce != InteractionPermission.DENIED,
        allowsReply = permissions?.reply != InteractionPermission.DENIED,
        approvalRequired = permissions?.reply == InteractionPermission.PENDING,
        pendingBoost = boostApproval?.value == "pending",
        pendingApproval = approval?.value == "pending",
        declinedApproval = approval?.value == "rejected",
        favourited = favourited == true,
        boosted = this.boosted == true,
        bookmarked = bookmarked == true,
        pinned = pinned == true,
        threadMuted = muted == true,
        reactions = reactions.map {
            PostReaction(it.name, it.count, it.me == true, it.shortcode, it.domain, it.emoji?.toModel())
        },
        reaction = reactions.firstOrNull { it.me == true }?.name,
        allowsQuote = eventBoard == null && permissions?.quote != InteractionPermission.DENIED,
        quoteApprovalRequired = permissions?.quote == InteractionPermission.PENDING,
        quote = preview,
        quotedPostId = preview?.id,
        quoteState = preview?.state,
        rules = interactionPolicy?.postRules().orEmpty(),
        mentionedHandles = mentions.associate { it.id.toString() to "@${it.acct}" },
        mentionLinks = mentions.associate { it.url.toString() to it.id.toString() },
        hashtagLinks = tags.flatMap { tag -> tag.links.orEmpty().map { it to tag.name } }.toMap(),
        poll = poll?.let { ballot ->
            PostPoll(
                ballot.id.toString(),
                ballot.multiple,
                ballot.expired,
                ballot.voted == true,
                ballot.options.mapIndexed { index, option ->
                    PollChoice(option.title, option.votesCount, index in ballot.ownVotes.orEmpty())
                },
                ballot.expiresAt?.toEpochMilliseconds(),
                ballot.votesCount,
                ballot.votersCount,
            )
        },
        eventId = eventBoard?.eventId?.toString(),
        page = linkedPage(),
        visibility = PostVisibility.entries.firstOrNull { it.name == visibility.name },
    )
}

/** The page the server gives with the status: one at most. */
private fun Status.linkedPage(): LinkedPage? {
    voiceRoom?.let { room ->
        return LinkedPage.Room(
            room.id.toString(),
            room.name,
            open = room.state.value == "open",
            icon = room.icon?.let { RoomIcon(it.name, it.emoji?.toModel()) },
            host = room.host?.toAccount(),
            speakers = room.speakers.orEmpty().map { it.toAccount() },
            count = room.participantsCount,
        )
    }
    event?.let { event ->
        return LinkedPage.Event(
            event.id.toString(),
            event.title,
            EventDate(event.startsAt.toEpochMilliseconds(), event.endsAt.toEpochMilliseconds()),
            event.timeZone,
            event.state.value,
            event.organizer.takeIf { it.unavailable != true }?.toAccount(),
        )
    }
    linkedStatus?.let { post ->
        return LinkedPage.Post(
            post.id.toString(),
            post.account.toAccount(),
            title = post.title,
            warning = post.contentWarning,
            excerpt = post.excerpt,
            sensitive = post.sensitive,
            image = post.image?.url?.toString(),
            imageDescription = post.image?.description,
        )
    }
    return linkedAccount?.let { account ->
        val note = PostContentParser.parseHtml(account.note, emptyList()).joinToString("\n") { it.plainText }
        LinkedPage.Profile(account.toAccount(), note.take(NOTE_LENGTH))
    }
}

private const val NOTE_LENGTH = 200

private fun MediaAttachment.toModel(): Media {
    val width = meta.width
    val height = meta.height
    return Media(
        type = when (type) {
            MediaAttachmentType.IMAGE -> MediaType.IMAGE
            MediaAttachmentType.GIFV -> MediaType.GIFV
            MediaAttachmentType.VIDEO -> MediaType.VIDEO
            MediaAttachmentType.AUDIO -> MediaType.AUDIO
            MediaAttachmentType.UNKNOWN, MediaAttachmentType.UNRECOGNIZED -> MediaType.UNKNOWN
        },
        description = description?.takeIf { it.isNotBlank() },
        preview = (variants?.animated?.medium?.url ?: previewUrl)?.toString(),
        blurhash = blurhash,
        aspectRatio = if (width != null && height != null && height > 0) width / height.toFloat() else null,
        url = url?.toString(),
        still = variants?.large?.url?.toString() ?: previewUrl?.toString(),
    )
}

internal fun ApiCustomEmoji.toModel() = CustomEmoji(shortcode, url.toString(), staticUrl.toString())
