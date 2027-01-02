package dev.mycroblog.feature.notifications.impl

import android.app.Application
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.NotificationItem
import dev.mycroblog.core.model.NotificationRequests
import dev.mycroblog.core.model.Notifications
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.Socials
import dev.mycroblog.core.model.StoredNotifications
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.core.social.Writes
import dev.mycroblog.feature.notifications.api.NotificationNoticeKey
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Where a notification of a decision on the account leads: only the page of the server shows and appeals them. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DecisionNoticeTest(private val type: String) {
    @get:Rule val compose = createComposeRule()

    private val context = ReaderContext("https://my.example", "me")
    private val item = NotificationItem("notice", type, 0, true, account = null, post = null)

    private inline fun <reified T : Any> unused(): T = T::class.java.cast(
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("${method.name} is not expected")
        },
    )!!

    private val source = object : Notifications by unused() {
        override fun items(context: ReaderContext) = flowOf(listOf(item))
        override fun state(context: ReaderContext) = flowOf(StoredNotifications(loaded = true))
        override fun requests(context: ReaderContext) = flowOf(NotificationRequests())
        override suspend fun refresh(context: ReaderContext) = TimelineLoad.Loaded
        override suspend fun refreshRequests(context: ReaderContext) = Unit
    }
    private val accounts = object : Accounts by unused() {
        override val accounts = flowOf(listOf(SignedInAccount("https://my.example", "me", "me", "Me")))
    }

    @Test
    fun itLeadsToTheStatusOfTheAccountInTheBrowser() {
        assertEquals(NotificationNoticeKey("notice"), item.destination(context))
        val model = NotificationsViewModel(source, unused<Socials>(), Writes(accounts))
        compose.setContent { MaterialTheme { NotificationNotice(context, "notice", model, null) {} } }
        compose.onNodeWithText("Account status and appeals").performClick()
        val opened = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("https://my.example/settings/account/status", opened.dataString)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun types() = listOf("moderation_notice", "appeal_decided", "hook_appeal_decided")
    }
}
