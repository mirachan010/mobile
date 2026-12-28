package dev.mycroblog.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import dev.mycroblog.core.model.EventDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Where the clocks of a zone are, in the words of [locale], such as "Japan Standard Time". */
fun zoneName(zone: ZoneId, locale: Locale): String = zone.getDisplayName(TextStyle.FULL, locale).ifBlank { zone.id }

@Composable
fun EventDate.label(zone: String): String {
    val locale = LocalConfiguration.current.locales[0]
    val viewer = LocalTimeZone.current.toZoneId()
    return remember(this, zone, viewer, locale) { label(zone, viewer, locale) }
}

/**
 * The time as the viewer's clocks show it, and on a second line as those of the event do, when they differ.
 */
fun EventDate.label(zone: String, viewerZone: ZoneId, locale: Locale): String {
    val from = Instant.ofEpochMilli(start)
    val until = Instant.ofEpochMilli(end)
    val full = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    fun line(zone: ZoneId): String {
        val first = from.atZone(zone)
        val last = until.atZone(zone)
        val sameDay = first.toLocalDate() == last.toLocalDate()
        return full.format(first) + " – " + (if (sameDay) time else full).format(last)
    }
    val eventZone = runCatching { ZoneId.of(zone) }.getOrDefault(viewerZone)
    val same = listOf(from, until).all { eventZone.rules.getOffset(it) == viewerZone.rules.getOffset(it) }
    return if (same) {
        line(viewerZone)
    } else {
        line(viewerZone) + "\n" + line(eventZone) + " · " +
            zoneName(eventZone, locale)
    }
}
