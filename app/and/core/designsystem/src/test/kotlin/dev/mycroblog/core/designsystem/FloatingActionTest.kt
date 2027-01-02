package dev.mycroblog.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingActionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun aScreenReaderReadsTheNameOfTheMainAction() {
        compose.setContent { MaterialTheme { ComposeButton {} } }
        compose.onNode(hasClickAction()).assertHasClickAction().assertContentDescriptionEquals("New post")
    }
}
