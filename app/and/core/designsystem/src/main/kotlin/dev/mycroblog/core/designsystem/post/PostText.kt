package dev.mycroblog.core.designsystem.post

import android.content.res.Resources
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dev.mycroblog.core.designsystem.R
import dev.mycroblog.core.designsystem.playImages
import dev.mycroblog.core.model.BlockType
import dev.mycroblog.core.model.ContentBlock
import dev.mycroblog.core.model.ContentRun
import dev.mycroblog.core.model.CustomEmoji
import dev.mycroblog.core.model.EmojiRun
import dev.mycroblog.core.model.RunLink
import dev.mycroblog.core.model.RunStyle
import dev.mycroblog.core.model.TextRun
import kotlinx.coroutines.launch

/** What opens a link of the text below, when it is not simply the LocalUriHandler. */
internal val LocalOpenLink = compositionLocalOf<((RunLink) -> Unit)?> { null }

/** The colors a post's text uses for its links, quotes and code. */
internal data class PostTextColors(val link: Color, val quote: Color, val code: Color)

@Composable
internal fun postTextColors() = PostTextColors(
    link = MaterialTheme.colorScheme.primary,
    quote = MaterialTheme.colorScheme.onSurfaceVariant,
    code = MaterialTheme.colorScheme.surfaceContainerHighest,
)

/**
 * The text of [blocks] as one string: each block a paragraph of its own that takes the direction of its own words,
 * blocks apart by a blank line (those of a list by a line break), links as [LinkAnnotation.Url]s that open with
 * [openLink], or through the LocalUriHandler without it, each custom emoji as inline content, and what [BlockContent]
 * draws.
 */
internal fun postAnnotatedString(
    blocks: List<ContentBlock>,
    colors: PostTextColors,
    resources: Resources,
    openLink: ((RunLink) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    blocks.forEachIndexed { index, block ->
        withStyle(block.paragraphStyle()) {
            when (block.type) {
                BlockType.PARAGRAPH -> appendRuns(block.runs, colors, openLink)

                BlockType.LIST_ITEM -> {
                    val level = block.level ?: 1
                    if (level > 1) appendInlineContent(LEVEL_ID, resources.getString(R.string.post_list_level, level))
                    append(block.mark())
                    appendRuns(block.runs, colors, openLink)
                }

                BlockType.QUOTE -> withStyle(SpanStyle(color = colors.quote, fontStyle = FontStyle.Italic)) {
                    appendRuns(block.runs, colors, openLink)
                }

                BlockType.CODE -> withStyle(
                    SpanStyle(fontFamily = FontFamily.Monospace, background = colors.code),
                ) {
                    appendRuns(block.runs, colors, openLink)
                }

                BlockType.HEADING -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendRuns(block.runs, colors, openLink)
                }

                BlockType.IMAGE, BlockType.TABLE -> append(block.plainText)

                BlockType.RULE -> appendInlineContent(RULE_ID, resources.getString(R.string.post_rule))
            }
            // A blank line before the next block, except inside a list.
            val next = blocks.getOrNull(index + 1)
            if (next != null && !(block.inList && next.inList)) append("\n")
        }
    }
}

private val ContentBlock.inList: Boolean
    get() = type == BlockType.LIST_ITEM || (type == BlockType.PARAGRAPH && level != null)

/** The paragraph of a block. The lines of an item start after its mark, further in at each level of its list. */
private fun ContentBlock.paragraphStyle(): ParagraphStyle {
    if (type == BlockType.RULE) return ParagraphStyle(textAlign = TextAlign.Center)
    if (!inList) return ParagraphStyle(textDirection = TextDirection.Content)
    val start = ((level ?: 1).coerceIn(1, DEEPEST_INDENT) - 1).toFloat()
    val text = start + MARK_WIDTH
    return ParagraphStyle(
        textDirection = TextDirection.Content,
        textIndent = TextIndent(firstLine = (if (type == BlockType.LIST_ITEM) start else text).em, restLine = text.em),
    )
}

/** The number or the bullet of an item, which ends where a number of two digits does: a figure space is a digit wide. */
private fun ContentBlock.mark(): String = (ordinal?.let { "$it." } ?: "•").padStart(3, '\u2007') + "\u00A0"

/** The width of the mark of an item in em: two digits, a dot and a space, with the space between letters. */
private const val MARK_WIDTH = 1.75f

/** The level at which the indent, an em for each level, stops: the text needs the width, above all when it is large. */
private const val DEEPEST_INDENT = 4

private const val LEVEL_ID = "list-level"
private const val RULE_ID = "rule"

/**
 * What the text of blocks draws in the place of words that only accessibility services read: nothing for the level of
 * an item, which its indent shows, and a short line for a rule.
 */
internal val BlockContent: Map<String, InlineTextContent> = mapOf(
    LEVEL_ID to InlineTextContent(Placeholder(0.01.em, 0.01.em, PlaceholderVerticalAlign.TextCenter)) {},
    RULE_ID to InlineTextContent(Placeholder(6.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { HorizontalDivider() }
    },
)

/** The runs of a line such as a display name or a content warning. */
internal fun runsAnnotatedString(
    runs: List<ContentRun>,
    colors: PostTextColors,
    openLink: ((RunLink) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString { appendRuns(runs, colors, openLink) }

private fun AnnotatedString.Builder.appendRuns(
    runs: List<ContentRun>,
    colors: PostTextColors,
    openLink: ((RunLink) -> Unit)?,
) {
    runs.forEach { run ->
        val link = run.link
        if (link != null) {
            val styles = TextLinkStyles(style = SpanStyle(color = colors.link))
            val listener = openLink?.let { open -> LinkInteractionListener { open(link) } }
            withLink(LinkAnnotation.Url(link.href, styles, listener)) {
                appendRun(run)
            }
        } else {
            appendRun(run)
        }
    }
}

private fun AnnotatedString.Builder.appendRun(run: ContentRun) {
    when (run) {
        is TextRun -> withStyle(run.styles.toSpanStyle()) { append(run.text) }
        is EmojiRun -> appendInlineContent(emojiId(run.shortcode), ":${run.shortcode}:")
    }
}

private fun List<RunStyle>.toSpanStyle(): SpanStyle {
    val decorations = buildList {
        if (RunStyle.STRIKETHROUGH in this@toSpanStyle) add(TextDecoration.LineThrough)
        if (RunStyle.UNDERLINE in this@toSpanStyle) add(TextDecoration.Underline)
    }
    return SpanStyle(
        fontWeight = if (RunStyle.STRONG in this) FontWeight.Bold else null,
        fontStyle = if (RunStyle.EMPHASIS in this) FontStyle.Italic else null,
        fontFamily = if (RunStyle.CODE in this) FontFamily.Monospace else null,
        textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
    )
}

private fun emojiId(shortcode: String) = "emoji:$shortcode"

/**
 * The inline images of [emojis], at the size of the text, for those whose image has loaded: until it loads, and if it
 * cannot, the text shows the emoji's `:shortcode:`, the alternate text of its run. An animated emoji does not animate
 * while the system removes animations: its static image is shown instead.
 */
@Composable
internal fun rememberEmojiContent(emojis: List<CustomEmoji>): Map<String, InlineTextContent> {
    val animate = playImages
    val context = LocalPlatformContext.current
    val loaded = remember(emojis) { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(emojis, animate) {
        emojis.forEach { emoji ->
            launch {
                val request = ImageRequest.Builder(context).data(emoji.imageUrl(animate)).build()
                val result = SingletonImageLoader.get(context).execute(request)
                if (result is SuccessResult) loaded[emoji.shortcode] = true
            }
        }
    }
    return emojis.filter { loaded[it.shortcode] == true }.associate { emoji ->
        emojiId(emoji.shortcode) to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
            // The text's alternate ":shortcode:" describes the emoji to accessibility services.
            dev.mycroblog.core.designsystem.MotionImage(
                model = emoji.url,
                still = emoji.staticUrl,
                contentDescription = null,
            )
        }
    }
}

private fun CustomEmoji.imageUrl(animate: Boolean) = if (animate) url else staticUrl

/**
 * A line of runs with their emoji, such as a display name, cut to [maxLines]. Its links open with [openLink], and have
 * the color of the text around them when they are [plainLinks].
 */
@Composable
fun RunsText(
    runs: List<ContentRun>,
    emojis: List<CustomEmoji>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    plainLinks: Boolean = false,
    openLink: ((RunLink) -> Unit)? = LocalOpenLink.current,
) {
    val colors = postTextColors().let { if (plainLinks) it.copy(link = Color.Unspecified) else it }
    val text = remember(runs, colors, openLink) { runsAnnotatedString(runs, colors, openLink) }
    Text(
        text = text,
        modifier = modifier,
        // A name or a warning takes the direction of its own words.
        style = style.copy(textDirection = TextDirection.Content),
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        inlineContent = rememberEmojiContent(emojis),
    )
}
