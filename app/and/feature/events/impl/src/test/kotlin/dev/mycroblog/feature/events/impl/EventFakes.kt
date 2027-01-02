package dev.mycroblog.feature.events.impl

import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.EventChange
import dev.mycroblog.core.model.EventDate
import dev.mycroblog.core.model.EventFeed
import dev.mycroblog.core.model.EventInfo
import dev.mycroblog.core.model.EventPage
import dev.mycroblog.core.model.EventPlaces
import dev.mycroblog.core.model.EventResult
import dev.mycroblog.core.model.EventSettings
import dev.mycroblog.core.model.Events
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PostOutbox
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.core.social.Writes
import java.lang.reflect.Proxy
import java.util.Collections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal val READER = ReaderContext("https://my.example", "me")

internal fun event(id: String, title: String) = EventInfo(
    id,
    EventSettings(title, "", "Asia/Tokyo", 0, "public", "viewers", "readers", "automatic", EventPlaces()),
    EventDate(1_800_000_000_000, 1_800_003_600_000), "scheduled", 0, false, false, false, false, null, true, true,
    emptyList(), null, null, null, null,
)

/** A server that takes every change, and keeps what it was asked for. Its [pages] are empty until a test fills them. */
internal class RecordedEvents : Events {
    val pages = MutableStateFlow(emptyMap<EventFeed, EventPage>())
    val loaded: MutableList<EventFeed> = Collections.synchronizedList(mutableListOf())
    val changes = mutableListOf<EventChange>()

    override fun observe(context: ReaderContext, feed: EventFeed) = pages.map { it[feed] ?: EventPage(loaded = true) }

    override suspend fun load(context: ReaderContext, feed: EventFeed, older: Boolean): TimelineLoad {
        loaded += feed
        return TimelineLoad.Loaded
    }

    override suspend fun change(context: ReaderContext, id: String?, change: EventChange, key: String): EventResult {
        changes += change
        return EventResult(TimelineLoad.Loaded, id)
    }

    override suspend fun calendar(context: ReaderContext, id: String): String? = null

    /** The model of the screens of events, with the posts that did not reach a board [unsent]. */
    fun model(unsent: List<OutgoingPost> = emptyList()): EventViewModel {
        val outbox = object : PostOutbox by unused() {
            override fun observe(context: ReaderContext) = flowOf(unsent)
        }
        return EventViewModel(READER, this, outbox, signedInWrites())
    }
}

internal fun signedInWrites() = Writes(
    object : Accounts by unused() {
        override val accounts = flowOf(listOf(SignedInAccount(READER.origin, "me", "me", "Me")))
    },
)

/** A dependency that the test does not expect to be asked. */
internal inline fun <reified T : Any> unused(): T = T::class.java.cast(
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        error("${method.name} is not expected")
    },
)!!
