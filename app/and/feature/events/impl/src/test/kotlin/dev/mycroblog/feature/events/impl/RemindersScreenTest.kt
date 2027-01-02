package dev.mycroblog.feature.events.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import dev.mycroblog.core.model.EventChange
import dev.mycroblog.core.model.EventFeed
import dev.mycroblog.core.model.EventPage
import dev.mycroblog.core.model.EventReminderSettings
import dev.mycroblog.core.model.EventSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How long before an event the reader is reminded, as they set it in the list of their reminders. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemindersScreenTest {
    @get:Rule val compose = createComposeRule()

    private val server = RecordedEvents()
    private val number = compose.onNode(hasSetTextAction() and hasText("Number"))
    private val ok get() = compose.onNodeWithText("OK")

    private fun open(vararg minutes: Int) {
        val set = EventReminderSettings(minutes.toList())
        server.pages.value = mapOf(EventFeed(EventSection.REMINDERS) to EventPage(loaded = true, reminders = set))
        val model = RemindersViewModel(READER, server, SavedStateHandle(), signedInWrites())
        compose.setContent { MaterialTheme { Reminders(model) {} } }
    }

    private fun reminder(index: Int) = compose.onNodeWithText("Reminder $index").performScrollTo()

    private fun choose(index: Int, time: String) {
        reminder(index).performClick()
        compose.onNodeWithText(time).performScrollTo().performClick()
    }

    private fun enter(count: String, unit: String) {
        number.performTextReplacement(count)
        compose.onNodeWithText(unit).performScrollTo().performClick()
    }

    private fun assertSaved(vararg minutes: Int) {
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            val sent = (server.changes.single() as EventChange.Reminders).settings
            assertEquals(minutes.toSet(), sent.minutes.toSet())
            assertEquals(minutes.size, sent.minutes.size)
            assertTrue(!sent.defaults)
        }
    }

    @Test
    fun aUsualTimeIsOneTapAway() {
        open(45)
        choose(1, "1 day before")
        assertSaved(1_440)
    }

    @Test
    fun aReminderComesAtATimeThatTheMenuDoesNotOffer() {
        open(60, 1_440)
        choose(1, "Custom…")
        enter("95", "Minutes")
        ok.performClick()
        compose.onNode(hasText("95 minutes before")).assertExists()
        assertSaved(95, 1_440)
    }

    @Test
    fun aReminderOfAnotherTimeIsShownAndChangedFromThere() {
        open(95)
        reminder(1).assertTextContains("95 minutes before")
        choose(1, "Custom…")
        number.assertTextContains("95")
        enter("3", "Days")
        ok.performClick()
        assertSaved(3 * 1_440)
    }

    @Test
    fun theTimeIsWithinWhatTheServerTakes() {
        open(60)
        choose(1, "Custom…")
        compose.onNodeWithText("5 minutes before to 1 week before").assertExists()
        for ((count, unit) in listOf("8" to "Days", "169" to "Hours", "4" to "Minutes")) {
            enter(count, unit)
            ok.assertIsNotEnabled()
        }
        enter("10080", "Minutes")
        ok.performClick()
        assertSaved(10_080)
    }

    @Test
    fun noTwoRemindersComeAtTheSameTime() {
        open(60, 1_440)
        choose(1, "Custom…")
        enter("24", "Hours")
        compose.onNodeWithText("Already chosen").assertExists()
        ok.assertIsNotEnabled()
        enter("23", "Hours")
        ok.performClick()
        assertSaved(23 * 60, 1_440)
    }
}
