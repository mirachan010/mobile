package dev.mycroblog.core.data

import dev.mycroblog.core.model.FoundPost
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.TimelineFailure
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the reader's server is asked for the address of a post, and what the app makes of its answer. */
class PostAddressRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val account = SignedInAccount("https://my.example", FakeMy.id(20), "me", "Me")
    private val database = inMemoryStore()
    private lateinit var preferences: ReaderPreferences
    private lateinit var addresses: PostAddressRepository

    /** The path of each request after the API's root, and the address that it looks up. */
    private val asked = mutableListOf<Pair<String, String?>>()

    /** The answer to every request: a status and its body, or null when none comes. */
    private var answer: Pair<Int, String>? = 200 to FakeMy.status(1).toString()
    private val engine = MockEngine { request ->
        asked += request.url.encodedPath.removePrefix("/api/v1/") to FakeMy.queryValue(request, "uri")
        assertEquals("Bearer access", request.headers[HttpHeaders.Authorization])
        val (status, body) = answer ?: throw IOException("no answer")
        val json = HttpHeaders.ContentType to listOf("application/json")
        val headers = if (status == 429) headersOf(json, HttpHeaders.RetryAfter to listOf("60")) else headersOf(json)
        respond(body, HttpStatusCode.fromValue(status), headers)
    }

    @Before
    fun open() = runBlocking<Unit> {
        preferences = ReaderPreferences(folder.newFolder())
        addresses = PostAddressRepository(engine, signedIn(account, engine, database, preferences))
    }

    @After
    fun close() {
        runBlocking { preferences.close() }
        database.close()
        engine.close()
    }

    private suspend fun find(address: String) = addresses.find(account.context, address)

    private fun problem(status: Int, title: String) = status to
        """{"type":"/api/v1/problems/refused","title":"$title","status":$status}"""

    @Test
    fun aPostOfAnotherServerIsLookedUpByItsWholeAddress() = runBlocking {
        val address = "https://two.example/@bob/1?a=b&c=d+e#猫"
        assertEquals(FoundPost.Found(FakeMy.id(1)), find(address))
        assertEquals(listOf("statuses/lookup" to address), asked)
    }

    @Test
    fun anAddressWithoutEncryptionIsSentAsTheOneTheServerTakes() = runBlocking {
        assertEquals(FoundPost.Found(FakeMy.id(1)), find("http://two.example/1"))
        assertEquals(listOf<Pair<String, String?>>("statuses/lookup" to "https://two.example/1"), asked)
    }

    @Test
    fun aPostOfTheReadersServerIsReadByTheIdInItsAddress() = runBlocking {
        val id = FakeMy.id(1)
        val forms = listOf(
            "https://my.example/@alice/$id",
            "https://my.example/statuses/$id",
            "https://MY.example/@alice/$id/?from=app#top",
            "http://my.example/@alice/$id",
        )
        for (address in forms) assertEquals(address, FoundPost.Found(id), find(address))
        assertEquals(List(forms.size) { "statuses/$id" to null }, asked)
    }

    @Test
    fun aPageOfTheReadersServerThatIsNoPostIsNotAskedFor() = runBlocking {
        for (page in listOf("", "/", "/@alice", "/about")) {
            assertEquals(page, FoundPost.None, find("https://my.example$page"))
        }
        assertTrue(asked.isEmpty())
    }

    @Test
    fun noPostAndNoAnswerAreToldApart() = runBlocking<Unit> {
        for (address in listOf("https://two.example/1", "https://my.example/@alice/${FakeMy.id(1)}")) {
            answer = problem(404, "Not found")
            assertEquals(FoundPost.None, find(address))
            answer = null
            assertEquals(FoundPost.Failed(TimelineFailure.NoAnswer), find(address))
            answer = problem(403, "No federation")
            assertEquals(FoundPost.Failed(TimelineFailure.Problem("No federation")), find(address))
        }
    }

    @Test
    fun theLimitOfTheServerSaysWhenToTryAgain() = runBlocking<Unit> {
        answer = problem(429, "Too many requests")
        val before = System.currentTimeMillis()
        val failure = (find("https://two.example/1") as FoundPost.Failed).failure as TimelineFailure.RateLimited
        val retry = checkNotNull(failure.retryAtMillis)
        assertTrue("${retry - before}", retry - before in 59_000..70_000)
    }

    @Test
    fun withoutTheAccountNothingIsAsked() = runBlocking {
        val other = ReaderContext("https://my.example", FakeMy.id(21))
        assertTrue(addresses.find(other, "https://two.example/1") is FoundPost.Failed)
        assertTrue(asked.isEmpty())
    }
}
