package dev.mycroblog.core.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException

private val HEIC_TYPE = Regex("image/hei[cf](-sequence)?", RegexOption.IGNORE_CASE)
private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx")
private const val HEADER_BYTES = 64
private const val QUALITY = 90

/** What an ordinary server takes of a picture: its longer side, and its pixels. */
private const val MAX_SIDE = 8192
private const val MAX_PIXELS = 7680L * 4320

/** Whether a file said to be [mime] is a HEIC picture. Its first bytes tell, since a provider may not know its type. */
internal fun BufferedInputStream.isHeic(mime: String?): Boolean {
    mark(HEADER_BYTES)
    val header = ByteArray(HEADER_BYTES)
    var length = 0
    while (length < header.size) {
        val count = read(header, length, header.size - length)
        if (count < 0) break
        length += count
    }
    reset()
    return mime?.matches(HEIC_TYPE) == true || isHeic(header.copyOf(length))
}

/** The brands of the file type box at the start of [header]: the major one, its version, and the compatible ones. */
private fun isHeic(header: ByteArray): Boolean {
    fun text(at: Int) = String(header, at, 4, Charsets.ISO_8859_1)
    if (header.size < 16 || text(4) != "ftyp") return false
    val box = header.take(4).fold(0L) { size, byte -> size * 256 + (byte.toInt() and 0xFF) }
    val end = minOf(box, header.size.toLong()).toInt()
    return (listOf(8) + (16..end - 4 step 4)).any { text(it) in HEIC_BRANDS }
}

/** Writes the picture in [source] to [target] as an upright JPEG without its metadata. */
internal fun heicToJpeg(source: File, target: File) {
    val bitmap = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height))
        }
    } catch (e: OutOfMemoryError) {
        throw IOException(e)
    }
    try {
        val written = target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (!written) throw IOException("The picture could not be written")
    } finally {
        bitmap.recycle()
    }
}

/** By how much each side of a picture is divided, so that a server takes it. */
internal fun sampleSize(width: Int, height: Int): Int = generateSequence(1) { it + 1 }.first { size ->
    val sides = listOf(width, height).map { (it + size - 1) / size }
    sides.max() <= MAX_SIDE && sides[0].toLong() * sides[1] <= MAX_PIXELS
}
