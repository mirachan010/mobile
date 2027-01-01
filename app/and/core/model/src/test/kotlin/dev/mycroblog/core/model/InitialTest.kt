package dev.mycroblog.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** What stands in for a missing avatar (#344). */
class InitialTest {
    @Test
    fun theInitialIsTheFirstLetterOrDigitOfTheName() {
        val initials = mapOf(
            "taro" to "T",
            "  (élan)" to "É",
            "🍣 sushi" to "S",
            "山田" to "山",
            "か\u3099く" to "か\u3099",
            "7th" to "7",
            ":blobcat:" to "B",
            "🍣" to "",
            "" to "",
        )
        assertEquals(initials, initials.mapValues { (name, _) -> initialOf(name) })
    }
}
