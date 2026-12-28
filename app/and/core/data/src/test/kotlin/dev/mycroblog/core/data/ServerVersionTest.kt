package dev.mycroblog.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.mycroblog.core.api.RetryAfterRecorder
import dev.mycroblog.core.api.client.NetworkResult
import dev.mycroblog.core.api.client.PushClient
import dev.mycroblog.core.api.client.StatusesClient
import dev.mycroblog.core.data.auth.OAuthClient
import dev.mycroblog.core.data.auth.OAuthConfig
import dev.mycroblog.core.data.auth.Tokens
import dev.mycroblog.core.data.store.OutboxDatabase
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.CommunityDetails
import dev.mycroblog.core.model.EmojiChange
import dev.mycroblog.core.model.EventChange
import dev.mycroblog.core.model.EventFeed
import dev.mycroblog.core.model.EventResult
import dev.mycroblog.core.model.EventSection
import dev.mycroblog.core.model.FilterWord
import dev.mycroblog.core.model.HomeTimeline
import dev.mycroblog.core.model.InstanceLookup
import dev.mycroblog.core.model.PostDetail
import dev.mycroblog.core.model.PostDetailRequest
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.ReportDraft
import dev.mycroblog.core.model.ReportTarget
import dev.mycroblog.core.model.RoomAction
import dev.mycroblog.core.model.RoomQuery
import dev.mycroblog.core.model.ServerAddress
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.TimelineLoad
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The app reads the answers of a server older and newer than itself (ADR-0003 §4): every kind that the API document has
 * for the operations of the apps, as shared/fixtures/server-versions makes them.
 */
class ServerVersionTest {
    @get:Rule val folder = TemporaryFolder()

    private class Operation(val id: String, val method: String, val path: Regex, val status: Int, val answer: String)

    private val operations = read("operations").map { (id, value) ->
        val operation = value.jsonObject
        val path = operation.text("path").split(Regex("\\{[^}]*\\}")).joinToString("[^/]+") { Regex.escape(it) }
        Operation(
            id,
            operation.text("method"),
            Regex("/api/v1$path"),
            operation.getValue("status").jsonPrimitive.int,
            operation.text("answer"),
        )
        // A path of its own comes before one that a parameter fits, as /accounts/search before /accounts/{id}.
    }.sortedBy { "[^/]+" in it.path.pattern }
    private val answered = Collections.synchronizedSet(mutableSetOf<String>())
    private var version = "oldest"

    /** Answers that the server refuses with 422 before it takes any. */
    private var refusals = 0

    /** Whether the reader may see only the summary of a room. */
    private var closed = false
    private val sent = Collections.synchronizedList(mutableListOf<String>())

    private val context = ReaderContext("https://my.example", ID)
    private val database = inMemoryStore()
    private val vault = MemoryVault()
    private val stored by lazy { ReaderPreferences(folder.newFolder()) }
    private val engine = MockEngine { request ->
        sent += request.body.toByteArray().decodeToString()
        if (refusals-- > 0) return@MockEngine respond("", HttpStatusCode.UnprocessableEntity)
        val operation = operations.firstOrNull {
            it.method == request.method.value && it.path.matches(request.url.encodedPath)
        } ?: return@MockEngine respond("", HttpStatusCode.NoContent)
        if (closed && operation.id == "getVoiceRoom") return@MockEngine respond("", HttpStatusCode.Forbidden)
        answered += operation.answer
        val answer = read(version).getValue(operation.answer).jsonObject
        // The page after the first is the last.
        val body = if (request.url.parameters.contains("cursor")) JsonObject(answer - "next_cursor") else answer
        respond(
            body.toString(),
            HttpStatusCode.fromValue(operation.status),
            headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.ETag to listOf("\"1\"")),
        )
    }
    private val readers by lazy { ReaderRepository(engine, stored.store) }
    private val accounts by lazy {
        val oauth = OAuthClient(engine, OAuthConfig.Default)
        AccountRepository(engine, stored.store, vault, oauth, database, readers, CountingRevocations())
            .also { it.deviceLocale = { Locale.JAPAN } }
    }
    private val timelines by lazy { TimelineSync(engine, database, readers, accounts) }
    private val tools by lazy { AccountToolRepository(engine, accounts) }
    private val composer by lazy { ComposerRepository(accounts, engine) }
    private val events by lazy { EventRepository(engine, database, accounts) }
    private val moderation by lazy { ModerationRepository(engine, accounts, database) }
    private val notifications by lazy { NotificationRepository(engine, database, accounts, timelines) }
    private val social by lazy { SocialRepository(engine, database, accounts, timelines, notifications) }
    private val queue = Room.inMemoryDatabaseBuilder<OutboxDatabase>().setDriver(BundledSQLiteDriver()).build()
    private val drafts by lazy {
        val scheduler = object : PostScheduler {
            override suspend fun schedule(context: String, id: String) = Unit
            override suspend fun cancel(context: String) = Unit
        }
        DraftRepository(engine, accounts, OutboxStorage(queue, folder.newFolder(), scheduler), database, timelines)
    }
    private val rooms by lazy { VoiceRepository(engine, accounts, database) }

    private fun client() = authorizedClient(engine, checkNotNull(runBlocking { accounts.session(context) }))

    private fun loaded(result: Any) = when (result) {
        is TimelineLoad -> assertEquals(TimelineLoad.Loaded, result)
        is EventResult -> assertEquals(TimelineLoad.Loaded, result.outcome)
        else -> error("Not a result: $result")
    }

    /** Everything the app asks a server for, once for each kind of answer at the least. */
    private val requests: Map<String, suspend () -> Unit> = buildMap {
        put("the server") {
            val address = checkNotNull(ServerAddress.parse("my.example"))
            assertTrue(InstanceRepository(engine).lookUp(address) is InstanceLookup.Found)
        }
        put("the accounts") { assertTrue(accounts.refresh()) }
        put("the home timeline") { loaded(timelines.refresh(context, HomeTimeline)) }
        put("a thread") {
            assertEquals("Loaded", ThreadSync(engine, database, accounts).refresh(context, ID).toString())
        }
        for (kind in SocialKind.entries) {
            // Everything in the answers has the same ID, and the head of this list is a row of its own.
            val value = if (kind == SocialKind.REQUEST_ITEMS) OTHER else ID
            put("the list $kind") { loaded(social.load(context, SocialFeed(kind, value))) }
        }
        for (kind in listOf(
            SocialKind.MESSAGES,
            SocialKind.LISTS,
            SocialKind.FOLLOWED_TAGS,
            SocialKind.ANNOUNCEMENTS,
        )) {
            put("all of $kind") { loaded(social.load(context, SocialFeed(kind))) }
        }
        put("the earlier announcements") {
            loaded(social.load(context, SocialFeed(SocialKind.ANNOUNCEMENTS, "history")))
        }
        put("answering a request") {
            val answer = CommunityAction.Decide(ID, true)
            loaded(social.manage(context, SocialFeed(SocialKind.INTERACTION_REQUESTS), answer, "k"))
        }
        put("the people found among those followed") {
            loaded(social.load(context, SocialFeed(SocialKind.ACCOUNTS, "a", followed = true)))
        }
        put("whom the reader follows") { assertNull(social.followed(context, listOf(ID)).failure) }
        put("what can be searched") { assertNull(social.searchOptions(context).failure) }
        put("a conversation") { loaded(social.conversation(context, ID, hide = false)) }
        put("a new list") {
            val list = CommunityAction.NameList(null, "a")
            loaded(social.manage(context, SocialFeed(SocialKind.LISTS), list, "k"))
        }
        put("a new filter") {
            val filter = CommunityDetails.Filter("a", false, listOf("home"), listOf(FilterWord("a", false)), null)
            loaded(
                social.manage(context, SocialFeed(SocialKind.FILTERS), CommunityAction.SaveFilter(null, filter), "k"),
            )
        }
        put("the notifications") { loaded(notifications.refresh(context)) }
        put("a notification") { assertTrue(notifications.resolve(context, ID) is AlertTarget.Found) }
        put("the requests that wait") { notifications.refreshRequests(context) }
        put("the preferences") { tools.preferences(context) }
        put("how notifications come") { tools.delivery(context) }
        put("whose notifications come") { tools.noticeRules(context) }
        put("how long posts are kept") { tools.retention(context) }
        put("the badges") { tools.badges(context) }
        put("a badge") { tools.showBadge(context, ID, true) }
        put("the subscribed accounts") { tools.subscriptions(context, null) }
        put("the muted servers") { tools.mutedDomains(context, null) }
        put("muting a server") { tools.muteDomain(context, "a.example") }
        put("the aliases") { tools.aliases(context) }
        put("the own emoji") { tools.ownEmojis(context, null) }
        put("hiding an own emoji") { tools.changeEmoji(context, ID, EmojiChange(inPicker = false)) }
        put("the requests of emoji") { tools.emojiRequests(context, null) }
        put("withdrawing one") { tools.withdrawEmojiRequest(context, ID) }
        put("the membership") { tools.membership(context) }
        put("whether listed as a supporter") { tools.listed(context) }
        put("the supporters") { tools.supporters(context, null) }
        put("the profile of the server") { tools.about(context) }
        put("the restricted servers") { tools.restrictions(context, null) }
        put("what a new post starts with") { composer.defaults(context) }
        put("the source of a post") { drafts.source(context, ID) }
        put("the push subscription") {
            client().use { assertTrue(PushClient(it).getPushSubscription() is NetworkResult.Success) }
        }
        put("the emoji") { composer.emoji(context) }
        for (detail in PostDetail.entries) {
            put("the $detail of a post") {
                val request = PostDetailRequest(ID, detail, "en")
                val page = client().use {
                    StatusesClient(it).details(request, RetryAfterRecorder())
                }
                assertNull(page.failure)
            }
        }
        put("the drafts") {
            drafts.refresh(context, false)
            drafts.get(context, ID)
        }
        put("how an article looks") { drafts.preview(context, PostDraft()) }
        put("the decisions of the moderators") { moderation.loadHistory(context, false) }
        put("an appeal") { moderation.appeal(context, ID, "a", "k") }
        put("the appeal of a refusal") { moderation.current(context, ID) }
        put("a report") {
            moderation.submit(context, ReportDraft(ReportTarget.Person(someone)), "k")
        }
        for (section in EventSection.entries) {
            put("the $section of events") { loaded(events.load(context, EventFeed(section, ID, ID))) }
        }
        put("voting for a date") { loaded(events.change(context, ID, EventChange.Vote(ID, "yes"), "k")) }
        put("approving a guest") { loaded(events.change(context, ID, EventChange.Approval(ID, true), "k")) }
        put("inviting a guest") { loaded(events.change(context, ID, EventChange.Invitation(ID, true), "k")) }
        put("the rooms") { rooms.load(context, RoomQuery()) }
        put("the earlier rooms") { rooms.load(context, RoomQuery(history = true)) }
        put("a room") { rooms.loadRoom(context, ID) }
        put("a room that the reader may not enter") {
            closed = true
            rooms.loadRoom(context, ID)
            closed = false
        }
        put("who is invited to a room") { rooms.loadInvitations(context, ID) }
        put("inviting to a room") { rooms.act(context, ID, RoomAction.INVITE, ID) }
        put("entering a room") { rooms.join(context, ID) }
        put("staying in a room") { rooms.renew(context, ID, "s") }
        // The answer can say that the reader blocks the account, which hides what is from it.
        put("subscribing to an account") {
            val action = CommunityAction.Subscribe(ID, true)
            loaded(social.manage(context, SocialFeed(SocialKind.ACCOUNT, ID), action, "k"))
        }
    }

    private fun signedIn(test: suspend () -> Unit) = runBlocking {
        vault.write(context.key, Tokens("access", "refresh", Long.MAX_VALUE))
        stored.store.edit {
            it[stringPreferencesKey("accounts")] =
                """[{"origin":"https://my.example","id":"$ID","username":"a","displayName":"A"}]"""
        }
        test()
    }

    @After
    fun close() = runBlocking {
        stored.close()
        database.close()
        queue.close()
        engine.close()
    }

    private fun everyKindOfAnswerIsRead(version: String) = signedIn {
        this.version = version
        val failures = requests.mapNotNull { (name, request) ->
            runCatching { request() }.exceptionOrNull()?.let { "$name: $it" }
        }
        assertEquals("The answers of the $version server:\n" + failures.joinToString("\n"), 0, failures.size)
        val unread = operations.map { it.answer }.toSortedSet() - answered
        assertEquals(
            "No request of this test is answered with these: add one that reads them.",
            emptySet<String>(),
            unread,
        )
    }

    @Test
    fun theAnswersOfTheOldestServerAreRead() = everyKindOfAnswerIsRead("oldest")

    @Test
    fun theAnswersOfANewerServerAreRead() = everyKindOfAnswerIsRead("newer")

    @Test
    fun aNewPostNamesNoAudienceThatTheAppDoesNotKnow() = signedIn {
        version = "newer"
        val policy = PostDraft(text = "a", policy = composer.defaults(context).policy).policy?.request()
        assertNull(policy?.reply ?: policy?.announce ?: policy?.quote)
        assertEquals(PostVisibility.DIRECT, drafts.get(context, ID).draft.visibility)
    }

    @Test
    fun candidatesThatAreRefusedTogetherAreSentOneByOne() = signedIn {
        refusals = 1
        rooms.signal(context, ID, """{"session":"a","to":"b","kind":"candidate","candidates":["1","2"]}""", "k")
        val candidates = sent.map { Json.parseToJsonElement(it).jsonObject["candidate"]?.jsonPrimitive?.content }
        assertEquals(listOf(null, "1", "2"), candidates)
    }

    private companion object {
        val someone by lazy { Account(OTHER, emptyList(), "@a", null, emptyList(), null) }
        const val ID = "01890a5d-ac96-774b-bcce-b30209990001"
        const val OTHER = "01890a5d-ac96-774b-bcce-b30209990002"
        val files = mutableMapOf<String, JsonObject>()

        fun read(name: String) = files.getOrPut(name) {
            Json.parseToJsonElement(Fixtures.read("server-versions/$name.json")).jsonObject
        }

        fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    }
}
