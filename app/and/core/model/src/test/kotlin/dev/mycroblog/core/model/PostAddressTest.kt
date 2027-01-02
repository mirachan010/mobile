package dev.mycroblog.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostAddressTest {
    @Test
    fun theAddressOfAPageIsTakenAsItWasPastedWithoutTheSpaceAroundIt() {
        for (address in listOf(
            "https://two.example/@bob/1",
            "http://two.example:8080/notice/9?page=1#reply",
            "HTTPS://Two.example/p/1",
            "https://例え.example/@猫/1",
        )) {
            assertEquals(address, webAddress(" $address\n"))
        }
    }

    @Test
    fun whatIsNoAddressOfAPageIsSearchedFor() {
        for (text in listOf(
            "", "cats", "#cats", "@bob@two.example", "two.example/@bob/1", "https://", "https:two.example",
            "https://two.example is down", "ftp://two.example/1", "mailto:bob@two.example",
            "https://me:pw@two.example/1",
        )) {
            assertNull(text, webAddress(text))
        }
    }

    @Test
    fun anAddressIsNoLongerThanTheServerTakes() {
        val longest = "https://two.example/".padEnd(2048, 'a')
        assertEquals(longest, webAddress(longest))
        assertNull(webAddress(longest + "a"))
    }

    @Test
    fun theListsOfAProfileWithAndWithoutBoostsAreKeptApart() {
        val posts = SocialFeed(SocialKind.PROFILE, "bob")
        assertNotEquals(posts.key, posts.copy(withoutBoosts = true).key)
        for (scope in listOf(ProfileScope.POSTS, ProfileScope.REPLIES, ProfileScope.MEDIA, ProfileScope.LINKS)) {
            assertTrue(scope.name, scope.hasBoosts)
        }
        for (scope in listOf(ProfileScope.ARTICLES, ProfileScope.TAGGED)) assertFalse(scope.name, scope.hasBoosts)
    }
}
