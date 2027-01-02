package dev.mycroblog.feature.events.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.EventFeed
import dev.mycroblog.core.model.EventPage
import dev.mycroblog.core.model.EventSection
import dev.mycroblog.feature.events.api.EventKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The events that someone organizes: those ahead, and those that ended. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class EventListScreenTest {
    @get:Rule val compose = createComposeRule()

    private val server = RecordedEvents()
    private val opened = mutableListOf<NavKey>()
    private val all = EventFeed(EventSection.LIST)

    private fun page(id: String, title: String) = EventPage(loaded = true, events = listOf(event(id, title)))

    private fun show(content: @Composable EventScreen.() -> Unit) {
        val screen = EventScreen(READER, server.model(), null) { opened += it }
        compose.setContent { MaterialTheme { RowDialogHost { screen.content() } } }
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()

    @Test
    fun theEventsOfAnAccountAreThoseAheadAndThenThoseThatEnded() {
        val ahead = all.copy(organizer = "bob")
        val ended = ahead.copy(ended = true)
        server.pages.value = mapOf(ahead to page("next", "Picnic"), ended to page("last", "Reunion"))
        show { AccountEvents("bob", "@bob") }
        compose.onNodeWithText("@bob", substring = true).assertExists()
        compose.onNodeWithText("Picnic").assertExists()
        compose.runOnIdle { assertEquals(listOf(ahead), server.loaded) }
        tap("Past")
        compose.onNodeWithText("Picnic").assertDoesNotExist()
        tap("Reunion")
        compose.runOnIdle {
            assertEquals(listOf(ahead, ended), server.loaded)
            assertEquals(listOf<NavKey>(EventKey("last")), opened)
        }
    }

    @Test
    fun anAccountWithoutEventsIsSaidToHaveNone() {
        show { AccountEvents("bob", null) }
        compose.onNodeWithText("No upcoming events").assertExists()
        tap("Past")
        compose.onNodeWithText("No past events").assertExists()
    }

    @Test
    fun theReaderListsTheirOwnEventsThatEnded() {
        val mine = all.copy(organizer = "me")
        val ended = mine.copy(ended = true)
        server.pages.value = mapOf(mine to page("next", "Picnic"), ended to page("last", "Reunion"))
        show { EventList() }
        compose.onAllNodesWithText("Past events").assertCountEquals(0)
        tap("Organizing")
        compose.onNodeWithText("Picnic").assertExists()
        tap("Past events")
        compose.onNodeWithText("Reunion").assertExists()
        compose.onNodeWithText("Picnic").assertDoesNotExist()
        compose.runOnIdle { assertTrue("${server.loaded}", ended in server.loaded) }
        tap("Past events")
        compose.onNodeWithText("Picnic").assertExists()
    }
}
