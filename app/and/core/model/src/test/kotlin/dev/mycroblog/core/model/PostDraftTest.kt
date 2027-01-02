package dev.mycroblog.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a draft says of the post that it edits. */
class PostDraftTest {
    private val bob = person("@bob")
    private val quote = PostQuote("accepted", "quoted", bob, "Words", visibility = PostVisibility.PUBLIC)
    private val before = PostDraft("Old", editedPostId = "post", quote = quote)
    private val edit = before.copy(editedFrom = before)

    private fun person(handle: String?) = Account("bob", emptyList(), handle, null, emptyList(), null)

    @Test
    fun onlyAnEditThatHadAQuoteTakesOneAway() {
        assertFalse(edit.removesQuote)
        assertTrue(edit.copy(quote = null).removesQuote)
        assertFalse(edit.copy(text = "New").removesQuote)
        assertFalse(PostDraft("New").removesQuote)
        val plain = before.copy(quote = null)
        assertFalse(plain.copy(editedFrom = plain).removesQuote)
    }

    @Test
    fun aCopyOfAnEditIsANewPostThatQuotesTheSame() {
        val copy = edit.copy(serverDraftId = "draft", serverVersion = "v1").asCopy()
        assertNull(copy.editedPostId)
        assertNull(copy.editedFrom)
        assertNull(copy.serverDraftId)
        assertNull(copy.serverVersion)
        assertNull(copy.quote)
        assertEquals("quoted", copy.quotedStatusId)
        assertEquals(PostVisibility.PUBLIC, copy.quoteVisibility)
        assertEquals(false, copy.quoteRemote)
        assertTrue(copy.validQuote)
        val remote = edit.copy(quote = quote.copy(author = person("@bob@two.example")))
        assertEquals(true, remote.asCopy().quoteRemote)
    }

    @Test
    fun aCopyQuotesNothingWhenTheQuoteIsGoneOrWasTakenAway() {
        assertNull(edit.copy(quote = PostQuote("deleted")).asCopy().quotedStatusId)
        assertNull(edit.copy(quote = null).asCopy().quotedStatusId)
    }

    @Test
    fun aPostChangedOnlyWhereItsAuthorChangedIt() {
        assertTrue(before.matches(before.copy(quote = PostQuote("deleted"))))
        assertFalse(before.matches(before.copy(quote = null)))
        val media = DraftMedia("m", "image/png", "A cat", "m")
        val one = before.copy(media = listOf(media))
        assertTrue(one.matches(before.copy(media = listOf(media.copy(attached = true, preview = "https://a.example")))))
        assertFalse(one.matches(before.copy(media = listOf(media.copy(description = "A dog")))))
    }

    @Test
    fun anArticleOfSpacesIsEmpty() {
        assertTrue(ArticleDraft(" ", "\n", " , ").isEmpty)
        for (written in listOf(ArticleDraft("a"), ArticleDraft(summary = "a"), ArticleDraft(tags = "a"))) {
            assertFalse(written.isEmpty)
        }
    }
}
