package dev.mycroblog.core.designsystem

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The initial stands in for an avatar, and nothing of it shows through one that loaded (#344). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class AvatarTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val folder = TemporaryFolder()

    private var circle = Color.Unspecified

    private fun show(url: String?) = compose.setContent {
        MaterialTheme {
            circle = MaterialTheme.colorScheme.secondaryContainer
            Box(Modifier.testTag("avatar")) { Avatar(url, "hana", size = 100.dp) }
        }
    }

    private fun pixels(): PixelMap = compose.onNodeWithTag("avatar").captureToImage().toPixelMap()

    /** The colors in the middle, where the initial is. */
    private fun middle() = pixels().let { map ->
        (30 until 70).flatMap { x -> (30 until 70).map { map[x, it] } }
    }.toSet()

    @Test
    fun theInitialStandsInWithoutAnAvatarAndIsNotRead() {
        show(null)
        assertEquals(circle, pixels()[50, 10])
        assertTrue(middle().size > 1)
        compose.onAllNodesWithText("H").assertCountEquals(0)
    }

    @Test
    fun theInitialStaysWhenTheAvatarDoesNotLoad() {
        show(File(folder.root, "missing.png").toURI().toString())
        compose.waitForIdle()
        assertEquals(circle, pixels()[50, 10])
        assertTrue(middle().size > 1)
    }

    @Test
    fun nothingShowsThroughATransparentAvatar() {
        // Red at the top, transparent below.
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 100f, 20f, Paint().apply { color = Color.Red.toArgb() })
        val file = folder.newFile("avatar.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        show(file.toURI().toString())
        compose.waitUntil(10_000) { pixels()[50, 10] == Color.Red }
        assertEquals(1, middle().size)
        assertNotEquals(circle, middle().single())
    }
}
