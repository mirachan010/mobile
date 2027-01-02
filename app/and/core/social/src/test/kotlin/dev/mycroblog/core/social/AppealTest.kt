package dev.mycroblog.core.social

import dev.mycroblog.core.model.ArticleDraft
import dev.mycroblog.core.model.PostDraft
import org.junit.Assert.assertEquals
import org.junit.Test

class AppealTest {
    @Test
    fun anArticleIsCopiedWithItsTitleAndSummary() {
        val article = ArticleDraft("Title", "Summary", "tag")
        assertEquals("Title\n\nSummary\n\nBody", refusedText(PostDraft("Body", article = article)))
        assertEquals("Title\n\nBody", refusedText(PostDraft("Body", article = article.copy(summary = ""))))
    }
}
