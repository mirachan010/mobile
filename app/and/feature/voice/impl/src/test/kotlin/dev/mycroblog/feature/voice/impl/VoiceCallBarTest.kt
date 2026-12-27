package dev.mycroblog.feature.voice.impl

import android.app.Application
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.Room
import dev.mycroblog.core.model.RoomEvent
import dev.mycroblog.core.model.RoomExit
import dev.mycroblog.core.model.ShownContext
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.VoicePreferences
import dev.mycroblog.core.model.VoiceProcessing
import dev.mycroblog.core.social.Writes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Leaving from the bar of the call, over the other screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceCallBarTest {
    @get:Rule
    val compose = createComposeRule()

    private val user = SignedInAccount("https://example.social", "user", "user", "User")
    private val signedIn = object : Accounts {
        override val accounts = MutableStateFlow(listOf(user))
        override val shown = emptyFlow<ShownContext>()
        override suspend fun signOut(account: SignedInAccount) = Unit
        override suspend fun show(account: SignedInAccount) = Unit
        override suspend fun showGuest(context: ReaderContext) = Unit
    }
    private val preferences = object : VoicePreferences {
        override val processing = MutableStateFlow(VoiceProcessing())
        override suspend fun choose(processing: VoiceProcessing) = Unit
    }
    private val api = VoiceSessionTest.Rooms()
    private val active =
        ActiveVoice(api, { VoiceSessionTest.Audio() }, signedIn, VoiceSessionTest.Host(), preferences)
    private var returned by mutableStateOf(false)

    @After
    fun tearDown() {
        active.current?.finish(false, RoomExit.LEFT)
    }

    /** Presses Leave in the bar of a call in [room]; the bar gives way to the controls of the room it returns to. */
    private fun leaveFromTheBar(room: Room): VoiceSession {
        val session = active.start(user.context, "room", null)
        compose.waitForIdle()
        runBlocking { api.emit(RoomEvent.State(room)) }
        val model = VoiceRoomViewModel(user.context, "room", api, active, Writes(signedIn))
        compose.setContent {
            if (returned) {
                session.room?.let { CallControls(user.context, model, session, it) }
            } else {
                VoiceCallBar(session, WindowInsets(0)) { returned = true }
            }
        }
        compose.onNodeWithContentDescription("Leave").performClick()
        compose.waitForIdle()
        return session
    }

    @Test
    fun aHostWithOthersIsAskedInTheRoom() {
        val session = leaveFromTheBar(api.hosted(api.guest("listener")))
        assertFalse(session.closed)
        assertTrue(returned)
        compose.onNodeWithText("Choose a new host and leave").assertIsDisplayed()
        compose.onNodeWithText("End room").assertIsDisplayed()
    }

    @Test
    fun anyoneElseHangsUpAtOnce() {
        val session = leaveFromTheBar(api.hosted(api.guest("host"), hosting = false))
        assertTrue(session.closed)
        assertFalse(returned)
        assertEquals(VoiceSessionTest.Leave("room"), api.left())
    }

    @Test
    fun aHostAloneHangsUpAtOnce() {
        val session = leaveFromTheBar(api.hosted())
        assertTrue(session.closed)
        assertFalse(returned)
        assertEquals(VoiceSessionTest.Leave("room"), api.left())
    }
}
