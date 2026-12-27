package dev.mycroblog.app.navigation

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.app.PushTap
import dev.mycroblog.core.data.AlertTarget
import dev.mycroblog.core.model.NotificationItem
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.TimelineFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** While a tap is not handled, the list below it reads nothing (NotificationVisitTest). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpensAlertTest {
    @get:Rule
    val compose = createComposeRule()

    private var tap by mutableStateOf<PushTap?>(PushTap(ReaderContext("https://example.social", "me"), "1"))
    private val item = NotificationItem("1", "follow", 0, read = false, account = null, post = null)
    private var answer: AlertTarget? = AlertTarget.Failed(TimelineFailure.NoAnswer)
    private var waits = true
    private val opened = mutableListOf<NotificationItem>()

    @Before
    fun open() = compose.setContent {
        OpensAlert(tap, { answer }, { waits }, { _, item -> opened += item }) { tap = null }
    }

    @Test
    fun aFailureIsToldAndTriedAgain() {
        compose.onNodeWithText("Could not open the notification").assertIsDisplayed()
        assertEquals("1", tap?.notificationId)
        answer = AlertTarget.Found(item)
        compose.onNodeWithText("Try again").performClick()
        compose.waitForIdle()
        assertEquals(listOf(item), opened)
        assertNull(tap)
        compose.onNodeWithText("Could not open the notification").assertDoesNotExist()
    }

    @Test
    fun theTapWaitsUntilTheFailureIsPutAway() {
        compose.waitForIdle()
        assertEquals("1", tap?.notificationId)
        compose.onNodeWithText("Close").performClick()
        compose.waitForIdle()
        assertNull(tap)
        assertEquals(emptyList<NotificationItem>(), opened)
    }

    @Test
    fun oneThatIsGoneSaysThatAndOffersNoOtherTry() {
        compose.waitForIdle()
        compose.runOnUiThread {
            answer = AlertTarget.Gone
            tap = PushTap(checkNotNull(tap).context, "2")
        }
        compose.onNodeWithText("This notification is no longer available").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        assertEquals("2", tap?.notificationId)
    }

    @Test
    fun aReaderWhoHasGoneElsewhereIsNotTold() {
        compose.waitForIdle()
        compose.runOnUiThread {
            waits = false
            tap = PushTap(checkNotNull(tap).context, "2")
        }
        compose.waitForIdle()
        assertNull(tap)
        compose.onNodeWithText("Could not open the notification").assertDoesNotExist()
    }
}
