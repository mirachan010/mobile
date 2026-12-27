package dev.mycroblog.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.mycroblog.core.data.auth.OAuthClient
import dev.mycroblog.core.data.auth.OAuthConfig
import dev.mycroblog.core.data.auth.Tokens
import dev.mycroblog.core.data.store.OutboxDatabase
import dev.mycroblog.core.model.ActionKind
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialAction
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.TimelineLoad
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.Collections
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A change that the reader makes in one place shows in every stored list that it touches. */
class ListsAfterChangesTest {
    @get:Rule val folder = TemporaryFolder()

    private val account = SignedInAccount("https://my.example", FakeMy.id(100), "me", "Me")
    private val context = account.context
    private val posts = SocialFeed(SocialKind.PROFILE, account.id)
    private val followers = SocialFeed(SocialKind.FOLLOWERS, account.id)
    private val following = SocialFeed(SocialKind.FOLLOWING, account.id)
    private val written = listOf(6, 5, 4, 3, 2, 1)
    private val people = (11..16).toList()

    @Volatile private var pinned = emptyList<Int>()

    @Volatile private var newsRead = false
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    private val author = FakeMy.status(1).getValue("account").jsonObject

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath.removePrefix("/api/v1/")
        requests += "${request.method.value} $path"
        val start = FakeMy.queryValue(request, "cursor")?.toInt() ?: 0
        val body = when {
            path == "accounts/${account.id}/statuses" -> if (FakeMy.queryValue(request, "pinned") == "true") {
                page(pinned.map(FakeMy::status))
            } else {
                page(written.map(FakeMy::status), start)
            }

            path.endsWith("/pin") -> {
                val n = written.first { FakeMy.id(it) in path }
                pinned = if (request.method == HttpMethod.Delete) pinned - n else listOf(n) + pinned
                FakeMy.status(n).toString()
            }

            path == "accounts/${account.id}/followers" || path == "accounts/${account.id}/following" ->
                page(people.map { JsonObject(author + ("id" to JsonPrimitive(FakeMy.id(it)))) }, start)

            path.endsWith("/follower") -> relation(path, following = true, followedBy = false)

            path.endsWith("/follow") -> relation(path, following = false, followedBy = true)

            path == "announcements/$NEWS/read" -> announcement(true)

            path == "notifications" -> page(listOf(2, 1).map(::notice))

            path == "notifications/marker" -> """{"unread_count":${if (newsRead) 1 else 2}}"""

            path == "notifications/${FakeMy.id(2)}/read" -> {
                newsRead = true
                return@MockEngine respond("", HttpStatusCode.NoContent)
            }

            else -> error(path)
        }
        respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private fun page(items: List<JsonElement>, start: Int = 0): String {
        val next = (start + SIZE).takeIf { it < items.size }?.let { mapOf("next_cursor" to JsonPrimitive("$it")) }
        val shown = JsonArray(items.drop(start).take(SIZE))
        return JsonObject(mapOf("items" to shown) + next.orEmpty()).toString()
    }

    private fun relation(path: String, following: Boolean, followedBy: Boolean) =
        """{"id":"${path.split('/')[1]}","following":$following,"followed_by":$followedBy}"""

    private fun announcement(read: Boolean) = """{"id":"$NEWS","title":"News","content":"<p>News</p>",
        "published_at":"2026-12-01T00:00:00Z","revised_at":"2026-12-01T00:00:00Z","read":$read,"ended":false}"""

    /** The second one tells of an announcement. */
    private fun notice(n: Int) = JsonObject(
        FakeMy.status(n).filterKeys { it in setOf("id", "created_at") } +
            mapOf(
                "type" to JsonPrimitive(if (n == 2) "announcement" else "follow"),
                "read" to JsonPrimitive(false),
            ) + if (n == 2) {
                mapOf("announcement" to storeJson().parseToJsonElement(announcement(false)))
            } else {
                mapOf("account" to author)
            },
    )

    private val database = inMemoryStore()
    private val queue = Room.inMemoryDatabaseBuilder<OutboxDatabase>().setDriver(BundledSQLiteDriver()).build()
    private lateinit var preferences: ReaderPreferences
    private lateinit var notifications: NotificationRepository
    private lateinit var social: SocialRepository
    private lateinit var actions: SocialActionRepository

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
        val sync = TimelineSync(engine, database, readers, accounts)
        notifications = NotificationRepository(engine, database, accounts, sync)
        social = SocialRepository(engine, database, accounts, notifications = notifications)
        val scheduler = object : PostScheduler {
            override suspend fun schedule(context: String, id: String) = Unit
        }
        val storage = OutboxStorage(queue, folder.newFolder(), scheduler)
        actions = SocialActionRepository(engine, accounts, database, storage, social::relationship, social::pinned)
    }

    @After
    fun close() {
        runBlocking { preferences.close() }
        queue.close()
        database.close()
        engine.close()
    }

    private suspend fun loadTwoPages(feed: SocialFeed) {
        assertEquals(TimelineLoad.Loaded, social.load(context, feed))
        assertEquals(TimelineLoad.Loaded, social.load(context, feed, older = true))
    }

    private fun ids(numbers: List<Int>) = numbers.map(FakeMy::id)

    private suspend fun shownPosts() = social.observe(context, posts).first().posts.map { it.id }

    private suspend fun shownPeople(feed: SocialFeed) = social.observe(context, feed).first().accounts.map { it.id }

    @Test
    fun aPinnedPostMovesToTheTopAndBackAndTheListKeepsItsLength() = runBlocking {
        loadTwoPages(posts)
        assertEquals(ids(listOf(6, 5, 4, 3)), shownPosts())

        val pin = SocialAction(ActionKind.PIN, FakeMy.id(4))
        assertEquals(TimelineLoad.Loaded, actions.act(context, pin))
        assertEquals(ids(listOf(4, 6, 5, 3)), shownPosts())
        assertEquals(setOf(FakeMy.id(4)), social.observe(context, posts).first().pinnedIds)

        assertEquals(TimelineLoad.Loaded, actions.act(context, pin.copy(kind = ActionKind.UNPIN)))
        assertEquals(ids(listOf(6, 5, 4, 3)), shownPosts())
        assertTrue(social.observe(context, posts).first().pinnedIds.isEmpty())
    }

    @Test
    fun aPinReadsNoListThatWasNeverOpened() = runBlocking {
        assertEquals(TimelineLoad.Loaded, actions.act(context, SocialAction(ActionKind.PIN, FakeMy.id(4))))
        assertEquals(listOf("POST statuses/${FakeMy.id(4)}/pin"), requests.toList())
    }

    @Test
    fun aRemovedFollowerLeavesTheFollowersOnAnyPage() = runBlocking {
        loadTwoPages(followers)
        loadTwoPages(following)
        val change = CommunityAction.RemoveFollower(FakeMy.id(14))
        assertEquals(TimelineLoad.Loaded, social.manage(context, SocialFeed(SocialKind.ACCOUNT), change, "key"))
        assertEquals(ids(listOf(11, 12, 13)), shownPeople(followers))
        assertEquals(ids(listOf(11, 12, 13, 14)), shownPeople(following))
    }

    @Test
    fun whoIsUnfollowedLeavesTheFollowedOnAnyPage() = runBlocking {
        loadTwoPages(followers)
        loadTwoPages(following)
        actions.act(context, SocialAction(ActionKind.UNFOLLOW, FakeMy.id(14)))
        assertTrue(actions.send(actions.pending(context).first().single().id))
        assertEquals(ids(listOf(11, 12, 13)), shownPeople(following))
        assertEquals(ids(listOf(11, 12, 13, 14)), shownPeople(followers))
    }

    @Test
    fun anAnnouncementThatIsReadReadsItsNotificationAlone() = runBlocking {
        assertEquals(TimelineLoad.Loaded, notifications.refresh(context))
        assertEquals(2, notifications.state(context).first().unreadCount)
        val feed = SocialFeed(SocialKind.ANNOUNCEMENTS)
        assertEquals(TimelineLoad.Loaded, social.manage(context, feed, CommunityAction.Read(NEWS), "key"))
        assertEquals(listOf(true, false), notifications.items(context).first().map { it.read })
        assertEquals(1, notifications.state(context).first().unreadCount)
    }

    private companion object {
        /** How many entries a page has. */
        const val SIZE = 2
        val NEWS = FakeMy.id(50)
    }
}
