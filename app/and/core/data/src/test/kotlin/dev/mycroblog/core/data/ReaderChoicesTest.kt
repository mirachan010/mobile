package dev.mycroblog.core.data

import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.EventChange
import dev.mycroblog.core.model.EventFeed
import dev.mycroblog.core.model.EventReminderSettings
import dev.mycroblog.core.model.EventSection
import dev.mycroblog.core.model.ProfileScope
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.TimelineFailure
import dev.mycroblog.core.model.TimelineLoad
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the server is asked when a reader narrows a profile, adds themselves to a list or sets their reminders. */
class ReaderChoicesTest {
    @get:Rule val folder = TemporaryFolder()

    private val account = SignedInAccount("https://my.example", FakeMy.id(20), "me", "Me")
    private val context = account.context
    private val bob = FakeMy.id(21)
    private val list = FakeMy.id(30)
    private val members = SocialFeed(SocialKind.LIST_ACCOUNTS, list)
    private val database = inMemoryStore()
    private lateinit var preferences: ReaderPreferences
    private lateinit var social: SocialRepository
    private lateinit var events: EventRepository

    /** What the lists of posts were asked with: `exclude_boosts` and the cursor. */
    private val lists = mutableListOf<Pair<String?, String?>>()
    private val writes = mutableListOf<String>()

    /** The type of the problem that the server answers every change with, or null while it takes them. */
    private var refusal: String? = null
    private val engine = MockEngine { request ->
        val path = request.url.encodedPath.removePrefix("/api/v1/")
        val json = headersOf(HttpHeaders.ContentType, "application/json")
        if (request.method != HttpMethod.Get) {
            writes += "${request.method.value} $path ${request.body.toByteArray().decodeToString()}".trim()
            refusal?.let {
                val problem = """{"type":"/api/v1/problems/$it","title":"Follow them first","status":422}"""
                return@MockEngine respond(problem, HttpStatusCode.UnprocessableEntity, json)
            }
            if (path.startsWith("lists/")) return@MockEngine respond("", HttpStatusCode.NoContent)
            return@MockEngine respond("""{"minutes_before":[10080,45,5],"defaults":false}""", headers = json)
        }
        assertEquals("accounts/$bob/statuses", path)
        if (FakeMy.queryValue(request, "pinned") != null) return@MockEngine respond("""{"items":[]}""", headers = json)
        val own = FakeMy.queryValue(request, "exclude_boosts")
        val cursor = FakeMy.queryValue(request, "cursor")
        lists += own to cursor
        // With boosts the pages are 4, 3 and 2, 1; without them 4 and 2.
        val pages = if (own == "true") listOf(listOf(4), listOf(2)) else listOf(listOf(4, 3), listOf(2, 1))
        val page = if (cursor == null) pages.first() else pages.last()
        val next = if (cursor == null) ""","next_cursor":"${FakeMy.cursorAfter(page.last())}"""" else ""
        respond("""{"items":[${page.joinToString { FakeMy.status(it).toString() }}]$next}""", headers = json)
    }

    @Before
    fun open() = runBlocking<Unit> {
        preferences = ReaderPreferences(folder.newFolder())
        val accounts = signedIn(account, engine, database, preferences)
        social = SocialRepository(engine, database, accounts)
        events = EventRepository(engine, database, accounts)
    }

    @After
    fun close() {
        runBlocking { preferences.close() }
        database.close()
        engine.close()
    }

    private suspend fun shown(feed: SocialFeed) = social.observe(context, feed).first().posts.map { it.id }

    @Test
    fun thePostsWithoutBoostsAreAListOfTheirOwnOnEveryPage() = runBlocking {
        val all = SocialFeed(SocialKind.PROFILE, bob)
        val own = all.copy(withoutBoosts = true)
        for (feed in listOf(all, own)) {
            assertEquals(TimelineLoad.Loaded, social.load(context, feed))
            assertEquals(TimelineLoad.Loaded, social.load(context, feed, older = true))
        }
        assertEquals(
            listOf(
                null to null,
                null to FakeMy.cursorAfter(3),
                "true" to null,
                "true" to FakeMy.cursorAfter(4),
            ),
            lists,
        )
        assertEquals(listOf(4, 2).map(FakeMy::id), shown(own))
        assertEquals(listOf(4, 3, 2, 1).map(FakeMy::id), shown(all))
    }

    @Test
    fun everyListThatHoldsBoostsCanLeaveThemOut() = runBlocking {
        val scopes = ProfileScope.entries.filter { it.hasBoosts }
        for (scope in scopes) {
            val feed = SocialFeed(SocialKind.PROFILE, bob, scope, withoutBoosts = true)
            assertEquals(scope.name, TimelineLoad.Loaded, social.load(context, feed))
        }
        assertEquals(List(scopes.size) { "true" to null }, lists)
    }

    private suspend fun member(account: String, add: Boolean) =
        social.manage(context, members, CommunityAction.Membership(list, account, add), "key")

    @Test
    fun aPersonIsAddedToAListAndTakenOutOfItAsAnyoneElse() = runBlocking {
        val me = FakeMy.id(20)
        for (add in listOf(true, false)) assertEquals(TimelineLoad.Loaded, member(me, add))
        assertEquals(listOf("POST lists/$list/accounts/$me", "DELETE lists/$list/accounts/$me"), writes)
    }

    @Test
    fun onlyForThemselvesIsARefusedFollowTheServersAge() = runBlocking {
        val problem = TimelineLoad.Failed(TimelineFailure.Problem("Follow them first"))
        refusal = "not-followed"
        assertEquals(TimelineLoad.Failed(TimelineFailure.NotOwnMember), member(FakeMy.id(20), true))
        assertEquals(problem, member(bob, true))
        refusal = "too-many-list-members"
        assertEquals(problem, member(FakeMy.id(20), true))
    }

    @Test
    fun remindersAtTheLimitsAndBetweenTheUsualTimesAreSentAsTheyAre() = runBlocking {
        val settings = EventReminderSettings(listOf(10_080, 45, 5))
        val sent = events.change(context, null, EventChange.Reminders(settings), "key")
        assertEquals(TimelineLoad.Loaded, sent.outcome)
        assertTrue(writes.single(), writes.single().contains(""""minutes_before":[10080,45,5]"""))
        assertEquals(settings, events.observe(context, EventFeed(EventSection.REMINDERS)).first().reminders)
    }
}
