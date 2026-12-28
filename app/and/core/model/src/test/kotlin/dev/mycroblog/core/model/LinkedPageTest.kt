package dev.mycroblog.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page that a post links to, and the link that its card stands for (shared/fixtures/own-pages/cases.json). */
class LinkedPageTest {
    private val fixture = Json.parseToJsonElement(Fixtures.read("own-pages/cases.json")).jsonObject
    private val origin = fixture.text("origin")
    private val cases = fixture.getValue("cases").jsonArray.map { it.jsonObject }
    private val hour = EventDate(0, 3_600_000)

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun person(handle: String) = Account("1", emptyList(), handle, null, emptyList(), null)

    private fun event(id: String, state: String = "scheduled") =
        LinkedPage.Event(id, "Meetup", hour, "Asia/Tokyo", state, null)

    private fun page(page: JsonObject): LinkedPage = when (page.text("kind")) {
        "room" -> LinkedPage.Room(page.text("id"), "Tea", open = true)
        "event" -> event(page.text("id"))
        "post" -> LinkedPage.Post(page.text("id"), person("@alice"), excerpt = "")
        else -> LinkedPage.Profile(person(page.text("handle")), "")
    }

    private fun left(html: String, page: LinkedPage) =
        PostContentParser.parseHtml(html, emptyList()).leavingOut(page, origin)

    @Test
    fun theCardStandsForTheLinkThatEndsTheText() {
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val page = page(case.getValue("page").jsonObject)
            val text = left(case.text("html"), page).joinToString("\n") { it.plainText }
            assertEquals(case.text("name"), case.text("text"), text)
            // The address of the page is one that names it.
            assertEquals(emptyList<ContentBlock>(), left("<p><a href=\"${page.address(origin)}\">page</a></p>", page))
        }
    }

    @Test
    fun onlyAnEventThatTookPlaceHasEnded() {
        assertTrue(event("1").ended(hour.end))
        assertFalse(event("1").ended(hour.start))
        assertFalse(event("1", "canceled").ended(hour.end))
        assertFalse(event("1", "unscheduled").ended(hour.end))
    }
}
