package dev.mycroblog.feature.search.impl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mycroblog.core.model.FoundPost
import dev.mycroblog.core.model.PostAddresses
import dev.mycroblog.core.model.ReaderContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** An address that the reader asked to open, and what was found there, or null while the server is asked. */
internal data class OpenedAddress(val address: String, val result: FoundPost? = null)

/** Looks up the address in the search field, once the reader asks for it. */
@HiltViewModel
internal class AddressViewModel @Inject constructor(private val posts: PostAddresses) : ViewModel() {
    var opened by mutableStateOf<OpenedAddress?>(null)
        private set
    private var job: Job? = null

    fun open(context: ReaderContext, address: String) {
        job?.cancel()
        opened = OpenedAddress(address)
        job = viewModelScope.launch { opened = OpenedAddress(address, posts.find(context, address)) }
    }

    /** The reader has gone on to the post, or changed what they look for. */
    fun clear() {
        job?.cancel()
        opened = null
    }
}
