package dev.mycroblog.core.data

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.ByteArrayOutputStream
import java.io.File

/** The longest side of a poster: the large rendition of a post's picture needs no more on a phone. */
private const val POSTER_SIDE = 1920
private const val POSTER_QUALITY = 85

/**
 * The first frame of the video [file], upright, as a JPEG; null for a file this device cannot read, which is sent
 * without a poster.
 */
internal fun videoPoster(file: File): ByteArray? = try {
    MediaMetadataRetriever().use { reader ->
        reader.setDataSource(file.path)
        val side = listOf(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
        ).maxOf { reader.extractMetadata(it)?.toIntOrNull() ?: 0 }
        // The frame is scaled to fill the box, so a box larger than the video would enlarge it.
        val box = if (side > 0) minOf(side, POSTER_SIDE) else POSTER_SIDE
        val options = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
        reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, box, box, options)?.let { frame ->
            val output = ByteArrayOutputStream()
            val written = frame.compress(Bitmap.CompressFormat.JPEG, POSTER_QUALITY, output)
            frame.recycle()
            if (written) output.toByteArray() else null
        }
    }
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}
