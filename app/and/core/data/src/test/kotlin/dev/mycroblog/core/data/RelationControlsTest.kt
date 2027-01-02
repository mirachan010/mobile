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
import dev.mycroblog.core.model.SocialRelation
import dev.mycroblog.core.model.TimelineLoad
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

/** What the changes of a follow and of a mute send, and what the app then knows of them. */
class RelationControlsTest {
    @get:Rule val folder = TemporaryFolder()

    private val account = SignedInAccount("https://my.example", FakeMy.id(20), "me", "Me")
    private val context = account.context
    private val bob = FakeMy.id(21)
    private val feed = SocialFeed(SocialKind.ACCOUNT, bob)
    private val person = JsonObject(
        FakeMy.status(1).getValue("account").jsonObject +
            mapOf("id" to JsonPrimitive(bob), "acct" to JsonPrimitive("bob@two.example")),
    )

    /** What the server says of the reader and Bob. */
    private var relationship = ""

    /** The writes: the method, the path after Bob and the body. */
    private val writes = mutableListOf<String>()
    private val engine = MockEngine { request ->
        val path = request.url.encodedPath.removePrefix("/api/v1/")
        if (request.method != HttpMethod.Get) {
            val body = request.body.toByteArray().decodeToString()
            writes += "${request.method.value} ${path.removePrefix("accounts/$bob/")} $body".trim()
        }
        val body = when (path) {
            "accounts/$bob" -> person.toString()
            "accounts/relationships" -> """{"items":[{"id":"$bob",$relationship}]}"""
            "events" -> """{"items":[]}"""
            else -> """{"id":"$bob",$relationship}"""
        }
        respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }
    private val database = inMemoryStore()
    private val queue = Room.inMemoryDatabaseBuilder<OutboxDatabase>().setDriver(BundledSQLiteDriver()).build()
    private lateinit var preferences: ReaderPreferences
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
        social = SocialRepository(engine, database, accounts)
        val scheduler = object : PostScheduler {
            override suspend fun schedule(context: String, id: String) = Unit
        }
        val storage = OutboxStorage(queue, folder.newFolder(), scheduler) { error("No media") }
        actions = SocialActionRepository(engine, accounts, database, storage, social::relationship, social::pinned)
    }

    @After
    fun close() {
        runBlocking { preferences.close() }
        queue.close()
        database.close()
        engine.close()
    }

    private suspend fun read(server: String): SocialRelation {
        relationship = server
        assertEquals(TimelineLoad.Loaded, social.load(context, feed))
        return known()
    }

    private suspend fun known() = checkNotNull(social.observe(context, feed).first().profile?.relation)

    private suspend fun change(action: CommunityAction): SocialRelation {
        assertEquals(TimelineLoad.Loaded, social.manage(context, feed, action, "key-${writes.size}"))
        return known()
    }

    @Test
    fun aSubscriptionAskedForWithAFollowThatWaitsIsRememberedUntilItsServerAnswers() = runBlocking<Unit> {
        assertFalse(read(WAITING).subscriptionAsked)
        val asked = change(CommunityAction.Subscribe(bob, true, withRequest = true))
        assertEquals(listOf("""POST follow {"notify":true}"""), writes)
        assertTrue(asked.subscriptionAsked)
        assertFalse(asked.subscribed)
        assertTrue(read(WAITING).subscriptionAsked)

        val accepted = read(""""following":true,"requested":false,"notify":true""")
        assertTrue(accepted.subscribed)
        assertFalse(accepted.subscriptionAsked)
    }

    @Test
    fun aSubscriptionAskedForIsTakenBackOrGoesWithTheRequest() = runBlocking<Unit> {
        read(WAITING)
        change(CommunityAction.Subscribe(bob, true, withRequest = true))
        assertFalse(change(CommunityAction.Subscribe(bob, false, withRequest = true)).subscriptionAsked)
        assertEquals("DELETE subscribe", writes.last())

        change(CommunityAction.Subscribe(bob, true, withRequest = true))
        assertFalse(read(""""following":false,"requested":false,"notify":false""").subscriptionAsked)
        assertFalse(read(WAITING).subscriptionAsked)
    }

    @Test
    fun aSubscriptionWithoutARequestLeavesTheFollowAlone() = runBlocking<Unit> {
        read(""""following":false,"requested":false,"notify":false""")
        relationship = """"following":false,"requested":false,"notify":true"""
        val relation = change(CommunityAction.Subscribe(bob, true))
        assertTrue(relation.subscribed)
        assertFalse(relation.subscriptionAsked)
        relationship = """"following":false,"requested":false,"notify":false"""
        assertFalse(change(CommunityAction.Subscribe(bob, false)).subscribed)
        assertEquals(listOf("POST subscribe", "DELETE subscribe"), writes)
    }

    @Test
    fun whetherBoostsShowIsSetOnAFollowThatWaits() = runBlocking<Unit> {
        assertTrue(read(WAITING).showBoosts)
        relationship = WAITING.replace(""""show_boosts":true""", """"show_boosts":false""")
        val relation = change(CommunityAction.ShowBoosts(bob, false))
        assertEquals(listOf("""POST follow {"show_boosts":false}"""), writes)
        assertFalse(relation.showBoosts)
        assertTrue(relation.requested)
    }

    @Test
    fun theSettingsOfAMuteAreKnownAndReplacedByAnother() = runBlocking<Unit> {
        val end = "2999-01-01T00:00:00Z"
        val muted = read(""""muting":true,"muting_notifications":false,"muting_expires_at":"$end"""")
        assertEquals(false, muted.mutesNotifications)
        assertEquals(Instant.parse(end).toEpochMilli(), muted.mutedUntil)

        relationship = """"muting":true,"muting_notifications":true"""
        assertEquals(TimelineLoad.Loaded, actions.act(context, SocialAction(ActionKind.MUTE, bob)))
        val forever = known()
        assertTrue(forever.muting)
        assertEquals(true, forever.mutesNotifications)
        assertNull(forever.mutedUntil)

        val silent = SocialAction(ActionKind.MUTE, bob, muteSeconds = 3_600, hideNotifications = false)
        relationship = """"muting":true,"muting_notifications":false,"muting_expires_at":"$end""""
        assertEquals(TimelineLoad.Loaded, actions.act(context, silent))
        assertEquals(Instant.parse(end).toEpochMilli(), known().mutedUntil)
        assertEquals(false, known().mutesNotifications)
        assertTrue(writes.last(), writes.last().startsWith("POST mute"))
        assertEquals(
            storeJson().parseToJsonElement("""{"hide_notifications":false,"duration":3600}"""),
            storeJson().parseToJsonElement(writes.last().removePrefix("POST mute ")),
        )
    }

    private companion object {
        const val WAITING = """"following":false,"requested":true,"notify":false,"show_boosts":true"""
    }
}
