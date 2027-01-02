package dev.mycroblog.feature.timeline.impl

import dev.mycroblog.core.model.ArticlePreview
import dev.mycroblog.core.model.ComposerSource
import dev.mycroblog.core.model.Delivery
import dev.mycroblog.core.model.DraftAction
import dev.mycroblog.core.model.DraftMedia
import dev.mycroblog.core.model.DraftPage
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PickerEmoji
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostOutbox
import dev.mycroblog.core.model.PostingDefaults
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.ServerDraft
import dev.mycroblog.core.model.ServerDrafts
import dev.mycroblog.core.model.TimelinePost
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal class FakeOutbox : PostOutbox {
    val drafts = mutableMapOf<String?, PostDraft>()
    val sent = mutableListOf<PostDraft>()
    val queue = mutableListOf<Pair<String, Delivery>>()
    var importing: suspend (String) -> DraftMedia = { DraftMedia(it, "image/png") }

    override suspend fun load(context: ReaderContext, draftId: String?) = drafts[draftId]
    override suspend fun save(context: ReaderContext, draftId: String?, draft: PostDraft) {
        drafts[draftId] = draft
    }

    override suspend fun discardDraft(context: ReaderContext, draftId: String?) {
        drafts -= draftId
    }

    override fun file(context: ReaderContext, media: DraftMedia): File? = null
    override suspend fun importMedia(context: ReaderContext, uriString: String) = importing(uriString)
    override suspend fun enqueue(
        context: ReaderContext,
        replyId: String?,
        draft: PostDraft,
        draftId: String?,
        delivery: Delivery,
    ): String {
        drafts -= draftId
        sent += draft
        queue += draft.text to delivery
        return "queued"
    }

    override fun observe(context: ReaderContext): Flow<List<OutgoingPost>> = emptyFlow()
    override suspend fun redraft(context: ReaderContext, replyId: String?, draft: PostDraft) = "redraft"
    override suspend fun retry(context: ReaderContext, id: String) = Unit
    override suspend fun cancel(context: ReaderContext, id: String) = Unit
    override suspend fun discard(context: ReaderContext, id: String) = Unit
}

internal class FakeServer : ServerDrafts {
    val saved = mutableListOf<PostDraft>()
    var read: suspend () -> ServerDraft = { throw IOException() }
    var source = PostDraft()
    var failure: Exception? = null

    override fun observe(reader: ReaderContext): Flow<DraftPage> = emptyFlow()
    override suspend fun refresh(reader: ReaderContext, older: Boolean) = Unit
    override suspend fun get(reader: ReaderContext, id: String) = read()
    override suspend fun save(reader: ReaderContext, draft: PostDraft, reply: String?, key: String): ServerDraft {
        failure?.let { throw it }
        saved += draft
        return ServerDraft("stored", draft.copy(serverVersion = "v${saved.size}"), reply, 0, null, null)
    }

    override suspend fun act(reader: ReaderContext, id: String, action: DraftAction, key: String) = Unit
    override suspend fun source(reader: ReaderContext, id: String) = source
    override suspend fun preview(reader: ReaderContext, draft: PostDraft): ArticlePreview = throw IOException()
    override suspend fun insertImage(reader: ReaderContext, media: DraftMedia) = "image"
}

internal class FakeComposer : ComposerSource {
    var answer = CompletableDeferred<PostingDefaults>()

    override suspend fun cached(reader: ReaderContext) = PostingDefaults(language = "en")
    override suspend fun defaults(reader: ReaderContext) = answer.await()
    override suspend fun emoji(reader: ReaderContext): List<PickerEmoji> = emptyList()
    override suspend fun target(reader: ReaderContext, id: String?, uri: String?): TimelinePost? = null
    override suspend fun redraft(reader: ReaderContext, id: String): Pair<String?, PostDraft> = null to PostDraft()
}

/** A dependency that the test does not expect to be asked. */
internal inline fun <reified T> unused(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("Unexpected ${method.name}") } as T
