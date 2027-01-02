package dev.mycroblog.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the server would refuse, so that no control offers it. */
class OfferedControlsTest {
    @Test
    fun aHashtagHasALetterAndNoPunctuation() {
        val most = "a".repeat(257)
        for (name in listOf(
            "cats",
            "猫",
            "année",
            "2026_goals",
            "ｃａｔｓ",
            "हिन्दी",
            most,
        )) {
            assertTrue(name, isHashtag(name))
        }
        for (name in listOf("", "2026", "_", "#cats", "two words", "a-b", "a,b", "🐈", most + "a")) {
            assertFalse(name, isHashtag(name))
        }
    }

    @Test
    fun aServerOfOnePersonHasNoLocalDefault() {
        val many = listOf(PostVisibility.PUBLIC, PostVisibility.LOCAL, PostVisibility.UNLISTED, PostVisibility.PRIVATE)
        assertEquals(many, defaultAudiences(singleUser = false))
        assertEquals(many - PostVisibility.LOCAL, defaultAudiences(singleUser = true))
    }

    @Test
    fun anAccountIsRemoteWhenItsHandleNamesAServer() {
        fun account(handle: String?) = Account("bob", emptyList(), handle, null, emptyList(), null)
        assertTrue(account("@bob@two.example").remote)
        assertFalse(account("@bob").remote)
        assertFalse(account(null).remote)
    }

    @Test
    fun thePostsOfARemoteAccountAreToldOfOnlyWithAFollow() {
        val strangers = SocialRelation()
        assertFalse(strangers.offersSubscription(remote = true))
        assertTrue(strangers.offersSubscription(remote = false))
        for (relation in listOf(strangers.copy(following = true), strangers.copy(requested = true))) {
            assertTrue(relation.offersSubscription(remote = true))
            assertTrue(relation.offersSubscription(remote = false))
            assertFalse(relation.copy(blocking = true).offersSubscription(remote = false))
        }
    }
}
