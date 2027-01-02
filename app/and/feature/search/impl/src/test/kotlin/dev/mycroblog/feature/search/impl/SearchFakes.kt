package dev.mycroblog.feature.search.impl

import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.FollowedResult
import dev.mycroblog.core.model.FoundPost
import dev.mycroblog.core.model.PendingAction
import dev.mycroblog.core.model.PostAddresses
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SearchOptions
import dev.mycroblog.core.model.SearchOptionsResult
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialActions
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.core.model.Socials
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.core.model.TimelineStore
import dev.mycroblog.core.social.SocialViewModel
import dev.mycroblog.core.social.Writes
import java.lang.reflect.Proxy
import java.util.Collections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal val READER = ReaderContext("https://my.example", "me")

/** A server that keeps which lists it was asked for. Its [pages] are empty until a test fills them. */
internal class RecordedSearch {
    val loaded: MutableList<SocialFeed> = Collections.synchronizedList(mutableListOf())
    val pages = MutableStateFlow(emptyMap<SocialFeed, SocialPage>())

    private val socials = object : Socials by unused() {
        override fun observe(context: ReaderContext, feed: SocialFeed) =
            pages.map { it[feed] ?: SocialPage(loaded = true) }

        override suspend fun load(context: ReaderContext, feed: SocialFeed, older: Boolean): TimelineLoad {
            loaded += feed
            return TimelineLoad.Loaded
        }

        override suspend fun searchOptions(context: ReaderContext) = SearchOptionsResult(SearchOptions(posts = true))
        override suspend fun followed(context: ReaderContext, ids: List<String>) =
            FollowedResult(ids.associateWith { false })
    }
    private val actions = object : SocialActions by unused() {
        override fun pending(context: ReaderContext) = flowOf(emptyList<PendingAction>())
    }
    private val accounts = object : Accounts by unused() {
        override val accounts = flowOf(listOf(SignedInAccount(READER.origin, "me", "me", "Me")))
    }

    fun model() = SocialViewModel(socials, actions, Writes(accounts), unused<TimelineStore>())
}

/** A server that answers [result] to every address, and keeps which ones it was [asked] for. */
internal class RecordedAddresses : PostAddresses {
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    var result: FoundPost = FoundPost.None

    override suspend fun find(context: ReaderContext, address: String): FoundPost {
        asked += address
        return result
    }
}

/** A dependency that the test does not expect to be asked. */
internal inline fun <reified T : Any> unused(): T = T::class.java.cast(
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        error("${method.name} is not expected")
    },
)!!
