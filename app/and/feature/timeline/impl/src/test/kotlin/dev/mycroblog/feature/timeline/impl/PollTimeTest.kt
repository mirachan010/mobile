package dev.mycroblog.feature.timeline.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import dev.mycroblog.core.model.EventPoll
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.feature.timeline.api.ComposeKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How long a poll stays open, as its author sets it in the composer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PollTimeTest {
    @get:Rule val compose = createComposeRule()

    private val outbox = FakeOutbox()
    private val period get() = compose.onNodeWithText("Voting period")
    private val number = compose.onNode(hasSetTextAction() and hasText("Number"))
    private val ok get() = compose.onNodeWithText("OK")

    private fun open(key: ComposeKey = ComposeKey("https://my.example", "me")): ComposeViewModel {
        val view = composer(key, outbox)
        compose.setContent { MaterialTheme { ComposeRoute(view, onClose = {}) } }
        compose.waitUntil(5_000) { view.draft != null }
        return view
    }

    private fun choose(time: String) {
        period.performScrollTo().performClick()
        compose.onNodeWithText(time).performScrollTo().performClick()
    }

    /** Writes a poll in the empty composer, and sends it with the time that [set] chooses. */
    private fun sent(key: ComposeKey = ComposeKey("https://my.example", "me"), set: () -> Unit): EventPoll? {
        val view = open(key)
        compose.onNodeWithContentDescription("Poll").performScrollTo().performClick()
        for ((option, text) in listOf("Option 1" to "Cats", "Option 2" to "Dogs")) {
            compose.onNode(hasSetTextAction() and hasText(option)).performScrollTo().performTextInput(text)
        }
        set()
        compose.runOnIdle { view.edit(checkNotNull(view.draft).copy(text = "Which?")) }
        compose.runOnIdle { view.send() }
        compose.waitUntil(5_000) { outbox.sent.isNotEmpty() }
        return outbox.sent.single().poll.also { assertEquals(listOf("Cats", "Dogs"), it?.options) }
    }

    private fun enter(count: String, unit: String) {
        number.performTextReplacement(count)
        compose.onNodeWithText(unit).performScrollTo().performClick()
    }

    @Test
    fun aUsualTimeIsOneTapAway() {
        assertEquals(7 * 86_400, sent { choose("7 days") }?.seconds)
    }

    @Test
    fun aPollStaysOpenForATimeThatTheMenuDoesNotOffer() {
        val poll = sent {
            choose("Custom…")
            enter("90", "Minutes")
            ok.performClick()
            period.assertTextContains("90 minutes")
        }
        assertEquals(90 * 60, poll?.seconds)
    }

    @Test
    fun soDoesAPollOnTheBoardOfAnEvent() {
        val poll = sent(ComposeKey("https://my.example", "me", eventId = "party")) {
            choose("Custom…")
            enter("12", "Days")
            ok.performClick()
        }
        assertEquals("party", outbox.sent.single().eventId)
        assertEquals(12 * 86_400, poll?.seconds)
    }

    @Test
    fun theTimeIsWithinWhatTheServerTakes() {
        val poll = sent {
            choose("Custom…")
            compose.onNodeWithText("5 minutes to 30 days").assertExists()
            for ((count, unit) in listOf("31" to "Days", "721" to "Hours", "4" to "Minutes")) {
                enter(count, unit)
                ok.assertIsNotEnabled()
            }
            enter("5", "Minutes")
            ok.performClick()
        }
        assertEquals(300, poll?.seconds)
    }

    @Test
    fun aDraftWithAnotherTimeShowsItAndStartsTheDialogWithIt() {
        val poll = EventPoll(listOf("Cats", "Dogs"), 36 * 3_600, multiple = false, hideTotals = false)
        outbox.drafts[null] = PostDraft("Which?", poll = poll)
        val view = open()
        period.performScrollTo().assertTextContains("36 hours")
        choose("Custom…")
        number.assertTextContains("36")
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(poll, view.draft?.poll) }
    }
}
