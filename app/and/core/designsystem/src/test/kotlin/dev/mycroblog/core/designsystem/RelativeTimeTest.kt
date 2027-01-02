package dev.mycroblog.core.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The time of a post on a device whose clock is not that of the server (#365). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelativeTimeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun aTimeALittleAheadOfTheClockIsNow() {
        val now = System.currentTimeMillis()
        compose.setContent {
            Column {
                Text(relativeTime(now + 20_000), Modifier.testTag("behind"))
                Text(relativeTime(now), Modifier.testTag("same"))
                Text(relativeTime(now + 3_600_000), Modifier.testTag("later"))
            }
        }
        compose.onNodeWithTag("behind").assertTextEquals("now")
        compose.onNodeWithTag("same").assertTextEquals("now")
        compose.onNodeWithTag("later").assert(!hasText("now"))
    }
}
