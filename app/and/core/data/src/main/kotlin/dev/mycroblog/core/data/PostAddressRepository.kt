package dev.mycroblog.core.data

import dev.mycroblog.core.api.RetryAfterRecorder
import dev.mycroblog.core.api.client.NetworkResult
import dev.mycroblog.core.api.client.StatusesClient
import dev.mycroblog.core.api.models.Status
import dev.mycroblog.core.api.queryValue
import dev.mycroblog.core.model.FoundPost
import dev.mycroblog.core.model.PostAddresses
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.TimelineFailure
import io.ktor.client.engine.HttpClientEngine
import java.net.URI
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PostAddressRepository @Inject constructor(
    private val engine: HttpClientEngine,
    private val accounts: AccountRepository,
) : PostAddresses {
    override suspend fun find(context: ReaderContext, address: String): FoundPost = withContext(Dispatchers.IO) {
        val session = accounts.session(context) ?: return@withContext FoundPost.Failed(TimelineFailure.Unexpected)
        val retry = RetryAfterRecorder()
        authorizedClient(engine, session, retry).use { client ->
            val statuses = StatusesClient(client)
            val parts = URI(address)
            if (!parts.rawAuthority.equals(context.origin.host(), ignoreCase = true)) {
                // The server takes only https, which every server of other people's posts speaks.
                val secure = "https:" + address.substringAfter(':')
                return@use statuses.lookupStatus(queryValue(secure)).found(retry)
            }
            // The lookup knows the posts of its own server by their ActivityPub ids and not by their pages. Both end
            // in the id of the post.
            val id = parts.rawPath.orEmpty().trimEnd('/').substringAfterLast('/').toUuid()
                ?: return@use FoundPost.None
            statuses.getStatus(id).found(retry)
        }
    }

    private fun NetworkResult<Status>.found(retry: RetryAfterRecorder): FoundPost = when (this) {
        is NetworkResult.Success -> FoundPost.Found((data.boost ?: data).id.toString())

        is NetworkResult.Failure -> when (val failure = error.toFailure(retry.value)) {
            TimelineFailure.NotOffered -> FoundPost.None
            else -> FoundPost.Failed(failure)
        }
    }

    private fun String.toUuid(): UUID? = takeIf { it.length == UUID_LENGTH }?.let {
        try {
            UUID.fromString(it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        const val UUID_LENGTH = 36
    }
}
