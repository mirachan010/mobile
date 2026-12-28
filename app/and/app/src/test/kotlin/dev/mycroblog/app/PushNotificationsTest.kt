package dev.mycroblog.app

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Bundle
import dev.mycroblog.core.data.ReceivedPush
import dev.mycroblog.core.data.notificationTypes
import dev.mycroblog.core.model.NotificationItem
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.social.noticeText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PushNotificationsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val shown get() = manager.activeNotifications.map { it.tag }.toSet()

    private fun show(tag: String, id: String?) = manager.notify(
        tag,
        1,
        Notification.Builder(app, "mentions").setSmallIcon(R.drawable.ic_push)
            .addExtras(Bundle().apply { putString(PushNotifications.NOTIFICATION, id) }).build(),
    )

    @Test
    fun whatWasReadLeavesAndTheSummaryGoesWithTheLastOne() {
        show("one/a", "a")
        show("one/b", "b")
        show("one/random", null)
        show("one/summary", null)
        show("two/a", "a")
        val notifications = PushNotifications(app)

        notifications.read("one") { it == "a" }
        assertEquals(setOf("one/b", "one/random", "one/summary", "two/a"), shown)

        manager.cancel("one/random", 1)
        notifications.read("one") { true }
        assertEquals(setOf("two/a"), shown)
    }

    @Test
    fun oneThatWasReadBeforeItCameGoesAwayOnceThatIsKnown() = runBlocking {
        show("one/a", "a")
        show("one/b", "b")
        val account = SignedInAccount("https://example.social", "me", "me", "Me")
        val item = NotificationItem("a", "follow", 0, read = true, account = null, post = null)
        PushNotifications(app).update("one", "one/a", account, item)
        assertEquals(setOf("one/b"), shown)
    }

    @Test
    fun aMessageOfAnUnknownTypeShowsNothing() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val account = SignedInAccount("https://example.social", "me", "me", "Me")
        PushNotifications(app).post("one", ReceivedPush(account, "a", "From the future", "made_up_type"))
        assertEquals(emptySet<String>(), shown)
    }

    /** A type that is not known is shown nowhere, so an import of the API must not bring one without its words. */
    @Test
    fun everyTypeOfTheServerHasItsWords() {
        assertEquals(emptyList<String>(), notificationTypes.filter { app.resources.noticeText(it, null).isEmpty() })
    }
}
