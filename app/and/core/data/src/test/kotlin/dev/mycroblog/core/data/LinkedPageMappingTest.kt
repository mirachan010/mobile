package dev.mycroblog.core.data

import dev.mycroblog.core.api.ApiJson
import dev.mycroblog.core.api.models.EventState
import dev.mycroblog.core.api.models.LinkCardImage
import dev.mycroblog.core.api.models.Status
import dev.mycroblog.core.api.models.StatusEvent
import dev.mycroblog.core.api.models.StatusLinkedStatus
import dev.mycroblog.core.api.models.StatusVoiceRoom
import dev.mycroblog.core.api.models.StatusVoiceRoomState
import dev.mycroblog.core.api.models.VoiceRoomIcon
import dev.mycroblog.core.model.EventDate
import dev.mycroblog.core.model.LinkedPage
import dev.mycroblog.core.model.PostRecord
import dev.mycroblog.core.model.RoomIcon
import java.net.URI
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The page of the server that a status links to is kept with the post, as the server gives it (#308). */
class LinkedPageMappingTest {
    private val status = ApiJson.decodeFromString<Status>(Fixtures.read("thread/status.json"))
    private val author = status.account
    private val id = status.id

    /** The page as the store gives it back. */
    private fun page(status: Status): LinkedPage? {
        val json = storeJson()
        return json.decodeFromString<PostRecord>(json.encodeToString(status.toTimelinePost().post)).page
    }

    @Test
    fun aRoomThatIsOpenSaysWhoIsInIt() {
        val room = StatusVoiceRoom(
            id,
            StatusVoiceRoomState.OPEN,
            "Tea",
            VoiceRoomIcon("🍵"),
            author,
            listOf(author),
            4,
        )
        val person = author.toAccount()
        val shown = LinkedPage.Room(id.toString(), "Tea", true, RoomIcon("🍵"), person, listOf(person), 4)
        assertEquals(shown, page(status.copy(voiceRoom = room)))
        val ended = StatusVoiceRoom(id, StatusVoiceRoomState.ENDED, "Tea")
        assertEquals(LinkedPage.Room(id.toString(), "Tea", false), page(status.copy(voiceRoom = ended)))
    }

    @Test
    fun anEventKeepsItsTimeAndNamesNoOrganizerWhoIsUnavailable() {
        val event = StatusEvent(
            id,
            "Meetup",
            Instant.fromEpochMilliseconds(1_000),
            Instant.fromEpochMilliseconds(2_000),
            "Asia/Tokyo",
            EventState.CANCELED,
            author,
        )
        val shown =
            LinkedPage.Event(
                id.toString(),
                "Meetup",
                EventDate(1_000, 2_000),
                "Asia/Tokyo",
                "canceled",
                author.toAccount(),
            )
        assertEquals(shown, page(status.copy(event = event)))
        val hidden = event.copy(organizer = author.copy(unavailable = true))
        assertEquals(shown.copy(organizer = null), page(status.copy(event = hidden)))
    }

    @Test
    fun aPostKeepsWhatItsPreviewShows() {
        val post = StatusLinkedStatus(
            id,
            author,
            status.createdAt,
            title = "On tea",
            excerpt = "It is warm.",
            sensitive = false,
            image = LinkCardImage(URI("https://my.example/tea.webp"), 3, 2, description = "A cup"),
        )
        val shown = LinkedPage.Post(
            id.toString(),
            author.toAccount(),
            title = "On tea",
            excerpt = "It is warm.",
            image = "https://my.example/tea.webp",
            imageDescription = "A cup",
        )
        assertEquals(shown, page(status.copy(linkedStatus = post)))
        val warned = post.copy(contentWarning = "Caffeine", excerpt = "", sensitive = true, image = null)
        val closed = LinkedPage.Post(id.toString(), author.toAccount(), "On tea", "Caffeine", "", sensitive = true)
        assertEquals(closed, page(status.copy(linkedStatus = warned)))
    }

    @Test
    fun aProfileKeepsTheStartOfItsTextWithoutMarkup() {
        val account = author.copy(note = "<p>Tea <b>first</b>.</p><p>${"a".repeat(300)}</p>")
        val profile = page(status.copy(linkedAccount = account)) as LinkedPage.Profile
        assertEquals("Tea first.\n", profile.note.take(11))
        assertEquals(200, profile.note.length)
        assertEquals(author.toAccount(), profile.account)
    }

    @Test
    fun aPostThatLinksToNoPageHasNone() = assertNull(page(status))
}
