package dev.mycroblog.core.designsystem

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.mycroblog.core.designsystem.post.MediaGrid
import dev.mycroblog.core.model.Media
import dev.mycroblog.core.model.MediaType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What shows through the transparent parts of a picture: a plain surface, and nothing of its BlurHash (#306). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class TransparentPictureTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val folder = TemporaryFolder()

    private var covered by mutableStateOf(true)
    private var surface = Color.Unspecified

    /** A picture whose left half is red and whose right half is transparent. */
    private fun picture(): File {
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 100f, 100f, Paint().apply { color = Color.Red.toArgb() })
        return folder.newFile("picture.png").apply {
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun show(preview: String, blurhash: String?) = compose.setContent {
        MaterialTheme {
            surface = MaterialTheme.colorScheme.surfaceVariant
            Box(Modifier.width(400.dp).testTag("media")) {
                val media = Media(MediaType.IMAGE, null, preview = preview, blurhash = blurhash, aspectRatio = 2f)
                MediaGrid(listOf(media), sensitive = true, covered = covered, onToggle = { covered = !covered })
            }
        }
    }

    /** The color of the picture [x] from its left, away from the buttons. */
    private fun color(x: Int) = compose.onNodeWithTag("media").captureToImage().toPixelMap()[x, 180]

    private fun waitForThePicture() = compose.waitUntil(10_000) { color(100) == Color.Red }

    @Test
    fun theBlurhashShowsOnlyWhileThePictureIsHidden() {
        show(picture().toURI().toString(), "LEHV6nWB2yk8pyo0adR*.7kCMdnj")
        compose.waitUntil(10_000) { color(300) != surface }
        val blurred = color(300)
        covered = false
        waitForThePicture()
        assertEquals(surface, color(300))
        covered = true
        compose.waitForIdle()
        assertEquals(blurred, color(300))
    }

    @Test
    fun theIconOfAPictureWithoutABlurhashGoesToo() {
        covered = false
        show(picture().toURI().toString(), null)
        waitForThePicture()
        val pixels = compose.onNodeWithTag("media").captureToImage().toPixelMap()
        // The middle, where the icon was, inside the rounded corners.
        for (x in 201 until 380) for (y in 20 until 180) assertEquals(surface, pixels[x, y])
    }

    @Test
    fun theBlurhashStaysWhenThePictureDoesNotLoad() {
        covered = false
        show(File(folder.root, "missing.png").toURI().toString(), "LEHV6nWB2yk8pyo0adR*.7kCMdnj")
        compose.waitUntil(10_000) { color(300) != surface }
        assertNotEquals(surface, color(300))
    }
}
