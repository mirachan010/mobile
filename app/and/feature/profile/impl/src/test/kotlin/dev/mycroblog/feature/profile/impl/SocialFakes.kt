package dev.mycroblog.feature.profile.impl

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dagger.hilt.android.internal.builders.ViewModelComponentBuilder
import dagger.hilt.android.internal.lifecycle.HiltViewModelFactory
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.FollowedResult
import dev.mycroblog.core.model.PendingAction
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SearchOptions
import dev.mycroblog.core.model.SearchOptionsResult
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialAction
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

/** A server that takes every change, unless a test sets another [outcome], and keeps what it was asked for. Its [pages] are empty until a test fills them. */
internal class RecordedSocial {
    val managed = mutableListOf<CommunityAction>()
    val acted = mutableListOf<SocialAction>()
    val loaded: MutableList<SocialFeed> = Collections.synchronizedList(mutableListOf())

    /** What becomes of every change of the account tools. */
    var outcome: TimelineLoad = TimelineLoad.Loaded
    val pages = MutableStateFlow(emptyMap<SocialFeed, SocialPage>())

    private val socials = object : Socials by unused() {
        override fun observe(context: ReaderContext, feed: SocialFeed) =
            pages.map { it[feed] ?: SocialPage(loaded = true) }

        override suspend fun load(context: ReaderContext, feed: SocialFeed, older: Boolean): TimelineLoad {
            loaded += feed
            return TimelineLoad.Loaded
        }

        override suspend fun followed(context: ReaderContext, ids: List<String>) =
            FollowedResult(ids.associateWith { true })

        override suspend fun searchOptions(context: ReaderContext) = SearchOptionsResult(SearchOptions())
        override suspend fun manage(
            context: ReaderContext,
            feed: SocialFeed,
            action: CommunityAction,
            key: String,
        ): TimelineLoad {
            managed += action
            return outcome
        }
    }
    private val actions = object : SocialActions by unused() {
        override fun pending(context: ReaderContext) = flowOf(emptyList<PendingAction>())
        override suspend fun act(context: ReaderContext, action: SocialAction): TimelineLoad {
            acted += action
            return TimelineLoad.Loaded
        }
    }
    private val accounts = object : Accounts by unused() {
        override val accounts = flowOf(listOf(SignedInAccount(READER.origin, "me", "me", "Me")))
    }

    fun model() = SocialViewModel(socials, actions, Writes(accounts), unused<TimelineStore>())
}

/** The activity of a screen that asks Hilt for its model, which is that of [social]. Hilt itself makes none here. */
internal class SocialActivity :
    ComponentActivity(),
    GeneratedComponentManager<Any> {
    val social = RecordedSocial()

    override val defaultViewModelProviderFactory: ViewModelProvider.Factory =
        viewModelFactory { initializer { social.model() } }

    /** What Hilt asks an activity before it leaves a model that it does not know to the factory above. */
    override fun generatedComponent(): Any {
        val asked = Class.forName("${HiltViewModelFactory::class.java.name}\$ActivityCreatorEntryPoint")
        val kinds = arrayOf(GeneratedComponent::class.java, asked)
        return Proxy.newProxyInstance(asked.classLoader, kinds) { _, method, _ ->
            if (method.name == "getViewModelKeys") {
                emptyMap<Class<*>, Boolean>()
            } else {
                unused<ViewModelComponentBuilder>()
            }
        }
    }
}

/** A dependency that the test does not expect to be asked. */
internal inline fun <reified T : Any> unused(): T = T::class.java.cast(
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        error("${method.name} is not expected")
    },
)!!
