package dev.mycroblog.core.data

import dev.mycroblog.core.api.ApiJson
import dev.mycroblog.core.api.RetryAfterRecorder
import dev.mycroblog.core.api.client.NetworkError
import dev.mycroblog.core.api.client.NetworkResult
import dev.mycroblog.core.api.client.TimelinesClient
import dev.mycroblog.core.api.models.Status
import dev.mycroblog.core.api.models.StatusPage
import dev.mycroblog.core.api.problem
import dev.mycroblog.core.api.queryValue
import dev.mycroblog.core.data.store.AccountEntity
import dev.mycroblog.core.data.store.PageEntity
import dev.mycroblog.core.data.store.PostEntity
import dev.mycroblog.core.data.store.StoreDatabase
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.HomeTimeline
import dev.mycroblog.core.model.MixedTimeline
import dev.mycroblog.core.model.PostMarks
import dev.mycroblog.core.model.PostRecord
import dev.mycroblog.core.model.PublicTimeline
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.Timeline
import dev.mycroblog.core.model.TimelineFailure
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.core.model.TimelineLoader
import io.ktor.client.engine.HttpClientEngine
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The one component that writes the timelines of a reader context into the store (ADR-0008 §1). Screens read what it
 * wrote through [TimelineRepository].
 */
@Singleton
class TimelineSync @Inject constructor(
    private val engine: HttpClientEngine,
    private val database: StoreDatabase,
    private val readers: ReaderRepository,
    private val accounts: AccountRepository? = null,
) : TimelineLoader {
    private val dao = database.timelines()
    private val records = DecodedCache(PostRecord.serializer())
    private val authors = DecodedCache(Account.serializer())
    internal val accountStreams = accounts?.accountStreams ?: AccountStreams { contextClient(engine, null, it) }

    /**
     * Reads the newest page and follows its cursor until it meets the stored order, up to [MAX_PAGES] pages; the new
     * posts go on top of the stored ones. If it does not meet them, the stored order is replaced (ADR-0008 §3). With
     * nothing stored, it reads the newest page only. A list that a change of the reader made stale is replaced in any
     * case, down to where the reader is in it. Nothing waits for it: what was written since it asked stays.
     */
    override suspend fun refresh(context: ReaderContext, timeline: Timeline): TimelineLoad = guarded {
        if (timeline == MixedTimeline) return combinedLoad(context, ::refresh)
        dao.journal.asking { asked ->
            // What the reader posted is on top whether or not the posts below it were read.
            val stored = dao.ids(context.key, timeline.apiName) - dao.journal.loose(context.key, timeline.apiName)
            val state = dao.timeline(context.key, timeline.apiName)
            val place = if (state?.stale == true) {
                val seen = dao.open.places(context.key, timeline.apiName).flatten().toSet() + state.anchorId
                stored.indexOfLast { it in seen }
            } else {
                null
            }
            read(context, timeline, stored, asked, place)
        }
    }

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Notes that the reader changed what the server lists in the stored lists of [renewal], and reads those that are
     * shown again in place of what is stored. Whoever made the change does not wait for the answers. A list that cannot
     * be read now stays as it is until its next refresh.
     */
    internal suspend fun renew(context: ReaderContext, renewal: Renewal): Job {
        accounts.writeForContext(context) {
            dao.markStale(context.key, renewal.timelines.map { it.apiName }, renewal.feeds)
        }
        return background.launch {
            accountStreams.socialEvents.emit(context to StreamEvent(RENEWED, ""))
            for (timeline in renewal.timelines) {
                if (dao.timeline(context.key, timeline.apiName)?.stale == true) launch { refresh(context, timeline) }
            }
        }
    }

    /** The server applies the languages that it knew when a stream opened. */
    internal suspend fun languagesChanged(context: ReaderContext): Job {
        accountStreams.reopen(context)
        return renew(context, Renewal.ALL)
    }

    private suspend fun read(
        context: ReaderContext,
        timeline: Timeline,
        stored: List<String>,
        asked: Long,
        place: Int? = null,
    ): TimelineLoad {
        val positions = stored.withIndex().associate { it.value to it.index }
        val statuses = mutableListOf<Status>()
        var cursor: String? = null
        var last: Int? = null
        // With nothing stored there is nothing to meet: the newest page is the timeline, and older ones load as the
        // reader scrolls, so that opening a timeline costs one request of the server's rate limit.
        for (number in 1..(if (stored.isEmpty()) 1 else MAX_PAGES)) {
            val page = when (val result = fetch(context, timeline, cursor)) {
                is Fetched.Page -> result.page
                is Fetched.Failure -> return fail(context, timeline, result.failure)
            }
            // Keep the whole overlap: edits and deletions may have happened while disconnected.
            statuses += page.items
            cursor = page.nextCursor
            last = (page.items.mapNotNull { positions[it.id.toString()] } + listOfNotNull(last)).maxOrNull()
            if (cursor == null || (last ?: -1) >= (place ?: 0)) break
        }
        val overlaps = cursor != null && last != null
        val covered = if (overlaps) stored.take((last ?: 0) + 1) else stored
        // At the end of the server's list everything stored was covered. A list that was not met is dropped whole.
        val hidden = if (overlaps || cursor == null) hidden(context, timeline) else emptySet()
        val page = page(context, statuses, cursor)
        accounts.writeForContext(context) {
            dao.refreshTimeline(
                context.key,
                timeline.apiName,
                page,
                covered.toSet(),
                meets = overlaps && place == null,
                hidden,
                asked,
                context.accountId,
                replaces = place != null,
            )
        }
        return TimelineLoad.Loaded
    }

    /** The entries of [timeline] that a block or a mute hides now. */
    private suspend fun hidden(context: ReaderContext, timeline: Timeline): Set<String> {
        val exclusions = dao.exclusions(context).first()
        if (exclusions.isEmpty) return emptySet()
        return withContext(Dispatchers.Default) {
            dao.rows(context.key, timeline.apiName).first().mapNotNull { it.toPost(records, authors) }
                .filter { exclusions.hides(it, timeline.place) }.mapTo(mutableSetOf()) { it.id }
        }
    }

    override suspend fun reload(context: ReaderContext, timeline: Timeline): TimelineLoad = guarded {
        if (timeline == MixedTimeline) return combinedLoad(context, ::reload)
        dao.journal.asking { asked -> read(context, timeline, emptyList(), asked, place = -1) }
    }

    /** Appends the next older page to the stored order; at the end of the timeline it does nothing. */
    override suspend fun loadOlder(context: ReaderContext, timeline: Timeline): TimelineLoad {
        if (timeline == MixedTimeline) return combinedLoad(context, ::loadOlder)
        return guarded {
            dao.journal.asking { asked ->
                val state = dao.timeline(context.key, timeline.apiName)
                if (state == null || !state.loaded) return refresh(context, timeline)
                val cursor = state.nextCursor ?: return TimelineLoad.Loaded
                val page = when (val result = fetch(context, timeline, cursor)) {
                    is Fetched.Page -> page(context, result.page.items, result.page.nextCursor)
                    is Fetched.Failure -> return fail(context, timeline, result.failure)
                }
                accounts.writeForContext(context) {
                    dao.addOlder(context.key, timeline.apiName, page, cursor, asked)
                }
                TimelineLoad.Loaded
            }
        }
    }

    /** Each source advances its own cursor. Never retry a rate-limited server with the second request. */
    private suspend fun combinedLoad(
        context: ReaderContext,
        load: suspend (ReaderContext, Timeline) -> TimelineLoad,
    ): TimelineLoad {
        var failure: TimelineLoad.Failed? = null
        for (source in MixedTimeline.sources) {
            val result = load(context, source)
            if (result is TimelineLoad.Failed) {
                if (result.failure is TimelineFailure.RateLimited) return result
                failure = failure ?: result
            }
        }
        return failure ?: TimelineLoad.Loaded
    }

    /**
     * Cuts every list to its newest [MAX_ENTRIES] entries, keeps the [MAX_THREADS] threads read last, and drops the
     * records none holds. What readers are in stays. A store that fails is left as it is until the next time.
     */
    suspend fun prune() {
        guarded { dao.prune(MAX_ENTRIES, MAX_THREADS).let { TimelineLoad.Loaded } }
    }

    private var pruned: TimeMark? = null

    /** Prunes the store at once and then [every] so often, also when it stops in between and goes on later. */
    suspend fun keepPruned(every: Long = PRUNE_MILLIS) {
        while (true) {
            pruned?.let { delay(every - it.elapsedNow().inWholeMilliseconds) }
            prune()
            pruned = TimeSource.Monotonic.markNow()
        }
    }

    /**
     * The outcome of [block], or [TimelineFailure.Unexpected] when the store throws: a failure of the store never
     * escapes to a screen. Cancellation still propagates.
     */
    private inline fun guarded(block: () -> TimelineLoad): TimelineLoad = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        TimelineLoad.Failed(TimelineFailure.Unexpected)
    }

    private suspend fun fail(context: ReaderContext, timeline: Timeline, failure: TimelineFailure): TimelineLoad {
        if (failure == TimelineFailure.NotOffered && timeline is PublicTimeline) {
            if (context.accountId == null) readers.hide(context, timeline) else accounts?.hide(context, timeline)
        }
        return TimelineLoad.Failed(failure)
    }

    private suspend fun page(context: ReaderContext, statuses: List<Status>, nextCursor: String?) =
        withContext(Dispatchers.Default) {
            val records = statuses.map { it.toRecords() }
            PageEntity(
                records.flatMap { it.posts }.map { it.toEntity(context) },
                records.flatMap { it.accounts }.distinctBy { it.id }.map { it.toEntity(context) },
                statuses.map { it.id.toString() },
                nextCursor,
                records.associate { it.id to it.marks },
            )
        }

    /**
     * The server starts at the instant of subscription, so each connection begins with reading the gap. The events that
     * follow do not wait for that: a new post joins the timeline once it was read, the rest is written as it comes.
     */
    override suspend fun stream(context: ReaderContext, timeline: Timeline, onRefresh: (TimelineLoad) -> Unit) {
        if (context.accountId == null) return
        if (timeline == MixedTimeline) {
            coroutineScope {
                val results = mutableMapOf<Timeline, TimelineLoad>()
                MixedTimeline.sources.forEach { source ->
                    launch {
                        stream(context, source) { result ->
                            results[source] = result
                            val failed = results.values.filterIsInstance<TimelineLoad.Failed>()
                            onRefresh(failed.firstOrNull { it.failure is TimelineFailure.RateLimited }
                                ?: failed.firstOrNull() ?: TimelineLoad.Loaded)
                        }
                    }
                }
            }
            return
        }
        coroutineScope {
            val opened = Channel<Unit>(Channel.CONFLATED)
            launch {
                for (open in opened) {
                    catchUp(onRefresh) { refresh(context, timeline) }
                    if (timeline == HomeTimeline) refreshExclusions(context)
                }
            }
            var hold: Long? = null
            val onOpen: suspend () -> Unit = {
                hold = dao.journal.hold(context.key, timeline.apiName)
                opened.send(Unit)
            }
            try {
                if (timeline == HomeTimeline) {
                    accountStreams.collect(context, onOpen) { applyEvent(context, timeline, it) }
                } else {
                    accountStreams.reopening(context) {
                        readTimelineStream(
                            client = { contextClient(engine, accounts, context) },
                            timeline = timeline,
                            onOpen = onOpen,
                            onNotOffered = { onRefresh(fail(context, timeline, TimelineFailure.NotOffered)) },
                            onEvent = { applyEvent(context, timeline, it) },
                        )
                    }
                }
            } finally {
                hold?.let { dao.journal.drop(context.key, timeline.apiName, it) }
                opened.close()
            }
        }
    }

    internal suspend fun refreshExclusions(context: ReaderContext) {
        guarded {
            contextClient(engine, accounts, context).use { it.refreshExclusions(context, dao, accounts) }
            TimelineLoad.Loaded
        }
    }

    /** Edits affect every timeline and thread of this context. Only a new entry changes the order. */
    internal suspend fun applyEvent(context: ReaderContext, timeline: Timeline, event: StreamEvent) {
        withContext(Dispatchers.Default) {
            when (event.kind) {
                "delete" -> {
                    val id = ApiJson.parseToJsonElement(event.data).jsonObject["id"]?.jsonPrimitive?.content
                        ?: return@withContext
                    accounts.writeForContext(context) { dao.removePost(context.key, id) }
                }

                "update" -> add(context, timeline, ApiJson.decodeFromString(Status.serializer(), event.data))

                "status_update" -> {
                    val status = ApiJson.decodeFromString(Status.serializer(), event.data)
                    edit(context, status, judged = timeline.judged)
                }

                else -> Unit
            }
        }
    }

    /** Apply the server's confirmation even when Home is hidden. Stream echoes deduplicate by post id. */
    internal suspend fun published(context: ReaderContext, status: Status) =
        add(context, HomeTimeline, status, own = true)

    /** Replaces the records of a post that the author changed, wherever the store holds it. */
    internal suspend fun edited(context: ReaderContext, status: Status) = edit(context, status, judged = emptyList())

    private suspend fun add(context: ReaderContext, timeline: Timeline, status: Status, own: Boolean = false) {
        val page = page(context, listOf(status), null)
        accounts.writeForContext(context) {
            dao.addStatus(context.key, timeline.apiName, page, own, context.accountId)
        }
    }

    private suspend fun edit(context: ReaderContext, status: Status, judged: List<String>) {
        val page = page(context, listOf(status), null)
        accounts.writeForContext(context) { dao.editStatus(context.key, page, judged, context.accountId) }
    }

    /** The lists, by name or pattern, to which the server applies the same filters as to this timeline. */
    private val Timeline.judged
        get() = if (this == HomeTimeline) {
            listOf(apiName, "${SocialKind.LIST_POSTS}:*")
        } else {
            PublicTimeline.entries.map { it.apiName } + "${SocialKind.HASHTAG}:*"
        }

    private suspend fun fetch(context: ReaderContext, timeline: Timeline, cursor: String?): Fetched {
        val retryAfter = RetryAfterRecorder()
        val result = contextClient(engine, accounts, context, retryAfter).use { client ->
            val api = TimelinesClient(client)
            val encoded = cursor?.let(::queryValue)
            when (timeline) {
                MixedTimeline -> error("Mixed timeline has no API endpoint")
                HomeTimeline -> api.getHomeTimeline(cursor = encoded)
                PublicTimeline.LOCAL -> api.getLocalTimeline(cursor = encoded)
                PublicTimeline.FEDERATED -> api.getFederatedTimeline(cursor = encoded)
            }
        }
        return when (result) {
            is NetworkResult.Success -> Fetched.Page(result.data)
            is NetworkResult.Failure -> Fetched.Failure(result.error.toFailure(retryAfter.value))
        }
    }

    private sealed interface Fetched {
        class Page(val page: StatusPage) : Fetched

        class Failure(val failure: TimelineFailure) : Fetched
    }

    companion object {
        /** The most pages a refresh follows to meet the stored order (ADR-0008 §3). */
        const val MAX_PAGES = 5

        /** The most entries the store keeps of a list, above and a little below its reader (ADR-0008 §3). */
        const val MAX_ENTRIES = 1000

        /** How long the store grows before it is cut again. */
        const val PRUNE_MILLIS = 600_000L

        /** The most threads the store keeps, the ones read last and those that are open. */
        const val MAX_THREADS = 50
    }
}

/** The stored lists in which a change of the reader changes what the server lists, the feeds by patterns of their keys. */
internal enum class Renewal(val timelines: List<Timeline>, val feeds: List<String>) {
    /** What there is of whom the reader follows. */
    FOLLOWED(listOf(HomeTimeline), listOf("${SocialKind.LIST_POSTS}:*")),

    /** What a block, a mute, a keyword filter or the languages leave out. */
    ALL(
        listOf(HomeTimeline) + PublicTimeline.entries,
        listOf("${SocialKind.LIST_POSTS}:*", "${SocialKind.HASHTAG}:*", "*${SocialKind.POSTS}:*"),
    ),
}

/** The event that tells the open lists, as the stream does, that they are no longer current. */
internal const val RENEWED = "renewed"

/**
 * Reads with [refresh] what a stream missed before it opened. What the stream brings waits for this, so one that fails
 * is tried again, after a longer time each.
 */
internal suspend fun catchUp(onRefresh: (TimelineLoad) -> Unit, refresh: suspend () -> TimelineLoad) {
    var attempt = 0
    while (true) {
        val load = refresh()
        onRefresh(load)
        val failure = (load as? TimelineLoad.Failed)?.failure ?: return
        if (failure == TimelineFailure.NotOffered) return
        val now = System.currentTimeMillis()
        val until = (failure as? TimelineFailure.RateLimited)?.retryAtMillis ?: now
        delay(maxOf(until - now, streamRetryMillis(0, null, attempt++, now)))
    }
}

internal fun NetworkError.toFailure(retryAfter: String?): TimelineFailure = when (this) {
    is NetworkError.Http -> when (statusCode) {
        HTTP_NOT_FOUND -> TimelineFailure.NotOffered

        HTTP_TOO_MANY_REQUESTS -> TimelineFailure.RateLimited(
            retryAfter?.let { retryAtMillis(it, System.currentTimeMillis()) },
        )

        else -> problem()?.let { TimelineFailure.Problem(it.title) } ?: TimelineFailure.Unexpected
    }

    is NetworkError.Serialization -> TimelineFailure.Unexpected

    is NetworkError.Network, is NetworkError.Unknown -> TimelineFailure.NoAnswer
}

private const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_MANY_REQUESTS = 429

/**
 * When a `Retry-After` of [value] says to try again, in milliseconds since the epoch, from [nowMillis]: a number of
 * seconds or an HTTP date (RFC 9110 §10.2.3); null when it is neither.
 */
internal fun retryAtMillis(value: String, nowMillis: Long): Long? {
    val trimmed = value.trim()
    trimmed.toLongOrNull()?.let { seconds -> return if (seconds < 0) null else nowMillis + seconds * MILLIS }
    return try {
        ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}

private const val MILLIS = 1000L

private val StoreJson = storeJson()

internal fun PostRecord.toEntity(context: ReaderContext) = PostEntity(
    context = context.key,
    id = id,
    accountId = accountId,
    boostId = boostId,
    // Every place shares the record: what one of them says of the post stays out.
    data = StoreJson.encodeToString(PostRecord.serializer(), marked(PostMarks.NONE)),
)

internal fun Account.toEntity(context: ReaderContext) =
    AccountEntity(context.key, id, StoreJson.encodeToString(Account.serializer(), this))
