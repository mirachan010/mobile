package dev.mycroblog.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.mycroblog.core.api.ApiJson
import dev.mycroblog.core.api.models.Status
import dev.mycroblog.core.data.auth.OAuthClient
import dev.mycroblog.core.data.auth.OAuthConfig
import dev.mycroblog.core.data.auth.Tokens
import dev.mycroblog.core.data.store.OutboxDatabase
import dev.mycroblog.core.data.store.PageEntity
import dev.mycroblog.core.data.store.TimelineEntity
import dev.mycroblog.core.model.ActionKind
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.CommunityDetails
import dev.mycroblog.core.model.FilterWord
import dev.mycroblog.core.model.HomeTimeline
import dev.mycroblog.core.model.PostMarks
import dev.mycroblog.core.model.PreferenceChange
import dev.mycroblog.core.model.PublicTimeline
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialAction
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.Timeline
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.core.model.TimelinePost
import dev.mycroblog.core.model.plainText
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the stored lists say of their posts, and how they follow what the reader or an author changes. */
class StoredListsTest {
    @get:Rule val folder = TemporaryFolder()

    private val account = SignedInAccount("https://my.example", FakeMy.id(500), "me", "Me")
    private val context = account.context
    private val bob = FakeMy.id(501)
    private val list = SocialFeed(SocialKind.LIST_POSTS, FakeMy.id(600))
    private val tag = SocialFeed(SocialKind.HASHTAG, "cats")
    private val bookmarks = SocialFeed(SocialKind.BOOKMARKS)

    /** The posts of every list of the server, newest first, in pages of [PAGE], and what it says of one in a list. */
    @Volatile private var listed = (60 downTo 1).toList()

    @Volatile private var fields = emptyMap<String, Map<String, JsonElement>>()

    @Volatile private var offline = false
    private val asked = ConcurrentLinkedQueue<String>()

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath.removePrefix("/api/v1/")
        val cursor = FakeMy.queryValue(request, "cursor")
        asked += if (cursor == null) path else "$path older"
        val body = when {
            path == "streaming" -> return@MockEngine respond(
                ByteChannel(),
                headers = headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )

            path.startsWith("timelines/") || path == "bookmarks" -> {
                if (offline) return@MockEngine respond("", HttpStatusCode.ServiceUnavailable)
                page(path, cursor?.toInt() ?: 0)
            }

            path.endsWith("/context") -> """{"ancestors":[],"descendants":[]}"""

            path.startsWith("statuses/") -> post(60, fields["thread"].orEmpty()).toString()

            path == "accounts/relationships" -> """{"items":[{"id":"$bob","following":true}]}"""

            path.startsWith("accounts/$bob/") -> """{"id":"$bob","following":false}"""

            path.startsWith("followed_tags") || path.startsWith("tags/") -> """{"name":"cats","following":true}"""

            path == "filters" ->
                """{"id":"${FakeMy.id(700)}","title":"word","action":"warn","contexts":["home"],"expired":false,
                "keywords":[{"keyword":"word","whole_word":false}],"created_at":"2026-01-01T00:00:00Z"}"""

            path == "notifications/marker" -> """{"unread_count":0}"""

            path == "preferences" -> PREFERENCES

            request.method.value == "DELETE" -> return@MockEngine respond("", HttpStatusCode.NoContent)

            else -> """{"items":[]}"""
        }
        respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private val database = inMemoryStore()
    private val dao = database.timelines()
    private val queue = Room.inMemoryDatabaseBuilder<OutboxDatabase>().setDriver(BundledSQLiteDriver()).build()
    private val timelines = TimelineRepository(database)
    private lateinit var preferences: ReaderPreferences
    private lateinit var sync: TimelineSync
    private lateinit var threads: ThreadSync
    private lateinit var notifications: NotificationRepository
    private lateinit var social: SocialRepository
    private lateinit var actions: SocialActionRepository
    private lateinit var tools: AccountToolRepository

    private fun post(n: Int, fields: Map<String, JsonElement> = emptyMap()) = JsonObject(
        FakeMy.status(n) + mapOf("bookmarked" to JsonPrimitive(true), "quote" to quote(FakeMy.status(1))) + fields,
    )

    private fun quote(status: JsonObject) =
        JsonObject(mapOf("state" to JsonPrimitive("accepted"), "quoted_status" to status))

    private fun page(path: String, start: Int): String {
        val items = listed.drop(start).take(PAGE).map { n ->
            post(n, if (n == listed.first()) fields[path].orEmpty() else emptyMap())
        }
        val end = start + PAGE
        val next = if (end < listed.size) mapOf("next_cursor" to JsonPrimitive("$end")) else emptyMap()
        return JsonObject(mapOf("items" to JsonArray(items)) + next).toString()
    }

    private fun filtered(title: String) = JsonArray(
        listOf(
            JsonObject(
                mapOf(
                    "filter" to JsonObject(
                        mapOf("id" to JsonPrimitive(FakeMy.id(700)), "title" to JsonPrimitive(title)),
                    ),
                    "keyword_matches" to JsonArray(listOf(JsonPrimitive(title))),
                ),
            ),
        ),
    )

    /** What a list says of a post that a filter folds, with its quote, and that a hashtag brought. */
    private val marked = mapOf(
        "filtered" to filtered("word"),
        "quote" to quote(JsonObject(FakeMy.status(1) + ("filtered" to filtered("Sports")))),
        "followed_tags" to JsonArray(listOf(JsonPrimitive("cats"))),
    )
    private val marks = PostMarks(listOf("word"), "Sports", listOf("cats"))

    @Before
    fun open() = runBlocking<Unit> {
        preferences = ReaderPreferences(folder.newFolder())
        preferences.store.edit { it[stringPreferencesKey("accounts")] = storeJson().encodeToString(listOf(account)) }
        val vault = MemoryVault()
        vault.write(context.key, Tokens("access", "refresh", Long.MAX_VALUE))
        val readers = ReaderRepository(engine, preferences.store)
        val oauth = OAuthClient(engine, OAuthConfig.Default)
        val accounts =
            AccountRepository(engine, preferences.store, vault, oauth, database, readers, CountingRevocations())
        val scheduler = object : PostScheduler {
            override suspend fun schedule(context: String, id: String) = Unit
        }
        val storage = OutboxStorage(queue, folder.newFolder(), scheduler)
        sync = TimelineSync(engine, database, readers, accounts)
        threads = ThreadSync(engine, database, accounts)
        notifications = NotificationRepository(engine, database, accounts, sync)
        social = SocialRepository(engine, database, accounts, sync)
        actions = SocialActionRepository(
            engine,
            accounts,
            database,
            storage,
            social::relationship,
            social::pinned,
            sync,
        )
        tools = AccountToolRepository(engine, accounts, sync)
    }

    @After
    fun close() {
        runBlocking { preferences.close() }
        queue.close()
        database.close()
        engine.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) {
        withTimeout(30_000) { body() }
    }

    private suspend fun eventually(condition: suspend () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(10)
    }

    private suspend fun refresh(timeline: Timeline) = assertEquals(TimelineLoad.Loaded, sync.refresh(context, timeline))

    private suspend fun load(feed: SocialFeed) = assertEquals(TimelineLoad.Loaded, social.load(context, feed))

    private suspend fun posts(timeline: Timeline): List<TimelinePost> = timelines.posts(context, timeline).first()

    private suspend fun posts(feed: SocialFeed): List<TimelinePost> = social.observe(context, feed).first().posts

    private suspend fun ids(timeline: Timeline) = dao.ids(context.key, timeline.apiName)

    private suspend fun ids(feed: SocialFeed) = dao.social(context.key, feed.key).drop(1).map { it.id }

    private fun ids(numbers: List<Int>) = numbers.map(FakeMy::id)

    private suspend fun event(kind: String, status: JsonObject, timeline: Timeline = HomeTimeline) =
        sync.applyEvent(context, timeline, StreamEvent(kind, status.toString()))

    private fun TimelinePost.marks() = post.marks

    private suspend fun focus() =
        ThreadRepository(database).thread(context, FakeMy.id(60)).first().posts.single().post.marks()

    @Test
    fun answersFromElsewhereLeaveTheMarksOfHome() = test {
        fields = mapOf("timelines/home" to marked)
        refresh(HomeTimeline)
        assertEquals(marks, posts(HomeTimeline).first().marks())
        assertEquals("word", posts(HomeTimeline).first().contentWarning?.plainText())

        refresh(PublicTimeline.LOCAL)
        for (feed in listOf(bookmarks, list)) load(feed)
        threads.refresh(context, FakeMy.id(60))
        assertEquals(TimelineLoad.Loaded, actions.act(context, SocialAction(ActionKind.BOOKMARK, FakeMy.id(60))))
        event("status_update", post(60), PublicTimeline.LOCAL)

        assertEquals(marks, posts(HomeTimeline).first().marks())
        assertEquals(PostMarks.NONE, posts(PublicTimeline.LOCAL).first().marks())
        for (feed in listOf(bookmarks, list)) assertEquals(PostMarks.NONE, posts(feed).first().marks())
        assertEquals(PostMarks.NONE, focus())
        assertNull(posts(bookmarks).first().contentWarning)
    }

    @Test
    fun theMarksOfAThreadOrAListStayThere() = test {
        fields = mapOf(
            "thread" to mapOf("filtered" to filtered("thread")),
            "timelines/list/${list.value}" to mapOf("filtered" to filtered("list")),
        )
        refresh(HomeTimeline)
        load(list)
        threads.refresh(context, FakeMy.id(60))
        assertEquals(listOf("thread"), focus().filterTitles)
        assertEquals(listOf("list"), posts(list).first().post.filterTitles)
        assertEquals(PostMarks.NONE, posts(HomeTimeline).first().marks())
    }

    @Test
    fun aBoostHasMarksOfItsOwn() = test {
        val original = post(61)
        event("update", original)
        val boost = FakeMy.status(62) + mapOf("boost" to original, "filtered" to filtered("word"))
        event("update", JsonObject(boost))
        assertEquals(listOf(listOf("word"), emptyList()), posts(HomeTimeline).map { it.post.filterTitles })
    }

    /** An edit can bring a filtered word or take it away. The stream of Home judges for the lists too. */
    @Test
    fun theStreamJudgesAnEditedPostWhereItsFiltersApply() = test {
        fields = mapOf("timelines/home" to mapOf("followed_tags" to JsonArray(listOf(JsonPrimitive("cats")))))
        for (timeline in listOf(HomeTimeline, PublicTimeline.LOCAL)) refresh(timeline)
        load(list)

        event("status_update", post(60, mapOf("filtered" to filtered("word"))))
        assertEquals(PostMarks(listOf("word"), followedTags = listOf("cats")), posts(HomeTimeline).first().marks())
        assertEquals(listOf("word"), posts(list).first().post.filterTitles)
        assertEquals(PostMarks.NONE, posts(PublicTimeline.LOCAL).first().marks())

        event("status_update", post(60))
        assertEquals(PostMarks(followedTags = listOf("cats")), posts(HomeTimeline).first().marks())
        assertEquals(PostMarks.NONE, posts(list).first().marks())
    }

    @Test
    fun deletingPruningAndSigningOutLeaveNoMarks() = test {
        for (n in 1..3) event("update", post(n, marked))
        suspend fun kept() = (1..3).filter { dao.marksOf(context.key, "home", FakeMy.id(it)) != null }
        assertEquals(listOf(1, 2, 3), kept())
        dao.removePost(context.key, FakeMy.id(3))
        assertEquals(listOf(1, 2), kept())
        dao.upsertTimeline(TimelineEntity(context.key, "home", true, null, null, 0))
        dao.prune(1, 10)
        assertEquals(listOf(2), kept())
        dao.deleteContext(context.key)
        assertEquals(emptyList<Int>(), kept())
    }

    /** Four pages of Home and of the public timeline are stored, and the reader is on the second one of Home. */
    private suspend fun store() {
        for (timeline in listOf(HomeTimeline, PublicTimeline.LOCAL)) {
            refresh(timeline)
            repeat(3) { assertEquals(TimelineLoad.Loaded, sync.loadOlder(context, timeline)) }
        }
        dao.updatePosition(context.key, "home", ids(HomeTimeline)[PAGE + 4], 0)
        for (feed in listOf(list, tag)) {
            load(feed)
            assertEquals(TimelineLoad.Loaded, social.load(context, feed, older = true))
        }
    }

    /** What the server lists after a change: some posts of every page are gone. */
    private val after = listed - setOf(58, 48, 35)

    private fun replacedBy(all: Boolean, change: suspend () -> Unit) = test {
        store()
        val place = dao.timeline(context.key, "home")?.anchorId
        listed = after
        asked.clear()

        change()

        eventually { ids(HomeTimeline) == ids(after.take(2 * PAGE)) }
        assertEquals(place, dao.timeline(context.key, "home")?.anchorId)
        val before = (60 downTo 21).toList()
        eventually { ids(PublicTimeline.LOCAL) == ids(if (all) after.take(PAGE) else before) }
        assertFalse("a timeline that is not stored was read", asked.any { "federated" in it })
        for (feed in listOf(list, tag)) {
            load(feed)
            val kept = if (all || feed == list) emptyList() else (49 downTo 41).toList()
            assertEquals(feed.key, ids(after.take(PAGE) + kept), ids(feed))
        }
        // They are current again: a refresh meets Home on the first page.
        asked.clear()
        refresh(HomeTimeline)
        assertEquals(listOf("timelines/home"), asked.toList())
        assertEquals(ids(after.take(2 * PAGE)), ids(HomeTimeline))
    }

    private suspend fun manage(kind: SocialKind, action: CommunityAction) =
        assertEquals(TimelineLoad.Loaded, social.manage(context, SocialFeed(kind), action, "key"))

    private suspend fun send(kind: ActionKind) {
        assertEquals(TimelineLoad.Loaded, actions.act(context, SocialAction(kind, bob)))
        actions.pending(context).first().singleOrNull()?.let { assertTrue(actions.send(it.id)) }
    }

    @Test
    fun aDeletedFilterReplacesEveryTimeline() =
        replacedBy(all = true) { manage(SocialKind.FILTERS, CommunityAction.DeleteFilter(FakeMy.id(700))) }

    @Test
    fun aFollowReplacesHomeAndTheLists() = replacedBy(all = false) { send(ActionKind.FOLLOW) }

    @Test
    fun anUnfollowReplacesHomeAndTheLists() = replacedBy(all = false) { send(ActionKind.UNFOLLOW) }

    @Test
    fun hiddenBoostsReplaceHomeAndTheLists() =
        replacedBy(all = false) { manage(SocialKind.ACCOUNT, CommunityAction.ShowBoosts(bob, false)) }

    @Test
    fun theEndOfABlockReplacesEveryTimeline() = replacedBy(all = true) { send(ActionKind.UNBLOCK) }

    @Test
    fun theEndOfAMuteReplacesEveryTimeline() =
        replacedBy(all = true) { manage(SocialKind.MUTES, CommunityAction.Restore(bob)) }

    @Test
    fun theEndOfAMutedServerReplacesEveryTimeline() =
        replacedBy(all = true) { tools.unmuteDomain(context, "remote.example") }

    @Test
    fun otherLanguagesReplaceEveryTimeline() =
        replacedBy(all = true) { tools.change(context, PreferenceChange.TimelineLanguages(listOf("ja"))) }

    /** The server applies the languages that it knew when the stream opened. */
    @Test
    fun otherLanguagesOpenTheStreamsAgain() = test {
        val streams = listOf(HomeTimeline, PublicTimeline.LOCAL).map { launch { sync.stream(context, it) } }
        fun opened() = asked.filter { it.startsWith("streaming") }.sorted()
        eventually { opened().size == 2 }
        tools.change(context, PreferenceChange.TimelineLanguages(listOf("ja")))
        eventually { opened().size == 4 }
        assertEquals(List(2) { "streaming" } + List(2) { "streaming/timelines/local" }, opened())
        streams.forEach { it.cancelAndJoin() }
    }

    @Test
    fun aChangeThatCannotBeReadKeepsTheListUntilTheNextRefresh() = test {
        store()
        dao.updatePosition(context.key, "home", null, 0)
        offline = true
        sync.renew(context, Renewal.ALL).join()
        assertEquals(ids((60 downTo 21).toList()), ids(HomeTimeline))
        offline = false
        listed = after
        refresh(HomeTimeline)
        assertEquals(ids(after.take(PAGE)), ids(HomeTimeline))
    }

    @Test
    fun aFilterLeavesTheQuotesToTheAnswersThatFollow() = test {
        store()
        offline = true
        val filter = CommunityDetails.Filter("word", false, listOf("home"), listOf(FilterWord("word", false)), null)
        manage(SocialKind.FILTERS, CommunityAction.SaveFilter(null, filter))
        assertTrue(posts(HomeTimeline).all { it.post.quote?.id == FakeMy.id(1) })
    }

    private suspend fun quote() = posts(HomeTimeline).first().post.quote

    /** The store has the quoted post only inside the posts that quote it. */
    @Test
    fun anEditReachesTheQuotesOfThePost() = test {
        refresh(HomeTimeline)
        fun edited(text: String) = JsonObject(
            FakeMy.status(1) + mapOf(
                "content" to JsonPrimitive("<p>$text</p>"),
                "spoiler_text" to JsonPrimitive("Careful"),
                "quote" to JsonNull,
            ),
        )
        event("status_update", edited("By the stream"))
        assertEquals("By the stream", quote()?.text)
        assertEquals("Careful", quote()?.warning)
        assertEquals("accepted", quote()?.state)
        assertFalse(dao.hasPost(context.key, FakeMy.id(1)))

        sync.edited(context, ApiJson.decodeFromString(Status.serializer(), edited("By the author").toString()))
        assertEquals("By the author", quote()?.text)
        assertEquals(PAGE, dao.quotingPosts(context.key, FakeMy.id(1)).size)
    }

    @Test
    fun aPostThatTheServerLearnsOfLateDoesNotGoOnTop() = test {
        listed = listOf(80, 70)
        refresh(HomeTimeline)
        event("update", post(75))
        // A boost counts by its own ID, not by that of the old post.
        event("update", JsonObject(FakeMy.status(76) + ("boost" to post(90))))
        assertEquals(ids(listOf(80, 70)), ids(HomeTimeline))
        event("update", JsonObject(FakeMy.status(81) + ("boost" to post(5))))
        assertEquals(ids(listOf(81, 80, 70)), ids(HomeTimeline))
        val me = JsonObject(
            FakeMy.status(1).getValue("account").jsonObject + ("id" to JsonPrimitive(FakeMy.id(500))),
        )
        event("update", post(74, mapOf("account" to me)))
        sync.published(context, ApiJson.decodeFromString(Status.serializer(), post(73).toString()))
        assertEquals(ids(listOf(73, 74, 81, 80, 70)), ids(HomeTimeline))
        event("update", post(75), PublicTimeline.LOCAL)
        assertEquals(ids(listOf(75)), ids(PublicTimeline.LOCAL))
    }

    /** Post 65 waited for the list to catch up, which has newer ones by then. */
    @Test
    fun anOldPostThatWaitedForTheCatchUpDoesNotGoOnTop() = test {
        refresh(HomeTimeline)
        val hold = dao.journal.hold(context.key, "home")
        dao.journal.asking { asked ->
            for (n in listOf(65, 85)) event("update", post(n))
            val page = PageEntity(emptyList(), emptyList(), listOf(FakeMy.id(80)), null)
            dao.refreshTimeline(context.key, "home", page, emptySet(), false, emptySet(), asked, context.accountId)
        }
        dao.journal.drop(context.key, "home", hold)
        assertEquals(ids(listOf(85, 80)), ids(HomeTimeline))
    }

    @Test
    fun aPostThatAListLearnsOfLateDoesNotGoOnTop() = test {
        listed = listOf(80, 70)
        load(list)
        for (n in listOf(75, 81)) {
            val update = """{"list_id":"${list.value}","status":${post(n)}}"""
            social.applyEvent(context, list, StreamEvent("list_update", update))
        }
        assertEquals(ids(listOf(81, 80, 70)), ids(list))
    }

    @Test
    fun aNotificationHasMarksOfItsOwn() = test {
        refresh(HomeTimeline)
        val status = post(60, marked)
        val notification = JsonObject(
            status.filterKeys { it in setOf("id", "created_at", "account") } +
                mapOf("type" to JsonPrimitive("mention"), "read" to JsonPrimitive(false), "status" to status),
        )
        notifications.applyEvent(context, StreamEvent("notification", notification.toString()))
        assertEquals(marks, notifications.items(context).first().single().post?.marks())
        assertEquals(PostMarks.NONE, posts(HomeTimeline).first().marks())
    }

    private companion object {
        const val PAGE = 10
        const val PREFERENCES =
            """{"locale":"en","locale_follows_browser":true,"time_zone":"Asia/Tokyo","time_zone_chosen":true,
               "time_zone_follows_browser":false,"default_visibility":"public",
               "default_interaction_policy":{"reply":{"automatic":"followers"},
               "announce":{"automatic":"everyone"},"quote":{"automatic":"mentioned"}},
               "default_post_language":"ja","require_media_description":false,"timeline_auto_insert":true,
               "link_card_size":"large","timeline_languages":["ja"]}"""
    }
}
