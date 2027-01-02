package dev.mycroblog.feature.voice.impl

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.android.internal.builders.ViewModelComponentBuilder
import dagger.hilt.android.internal.lifecycle.HiltViewModelFactory
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import dev.mycroblog.core.model.ComposerSource
import dev.mycroblog.core.model.EmojiHabits
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.social.EmojiLibrary
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow

private object NoHabits : EmojiHabits {
    override val tone = MutableStateFlow(0)
    override suspend fun chooseTone(tone: Int) = Unit
    override suspend fun frequent(reader: ReaderContext) = emptyList<String>()
    override suspend fun used(reader: ReaderContext, code: String) = Unit
}

/** The activity of a form whose emoji field asks Hilt for its model, which has no emoji here. */
internal class EditorActivity :
    ComponentActivity(),
    GeneratedComponentManager<Any> {
    override val defaultViewModelProviderFactory = object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val library = EmojiLibrary(application, unused<ComposerSource>(), NoHabits)
            return modelClass.cast(modelClass.constructors.single().newInstance(library))!!
        }
    }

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
internal inline fun <reified T> unused(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("Unexpected ${method.name}") } as T
