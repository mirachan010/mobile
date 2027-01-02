package dev.mycroblog.core.social

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import dev.mycroblog.core.designsystem.MenuAction
import dev.mycroblog.core.designsystem.RowDialog
import dev.mycroblog.core.designsystem.rowDialogKind
import dev.mycroblog.core.designsystem.rowDialogs
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.ReaderContext

private val AppealQuestion = rowDialogKind<String>("appeal")

/** Appeals the decision by which the server's review refused [post]; null without one. */
@Composable
fun appealAction(post: OutgoingPost): MenuAction? {
    if (post.draft.refusalId == null) return null
    val dialogs = rowDialogs()
    return MenuAction(stringResource(R.string.unsent_appeal), Icons.Outlined.Gavel) {
        dialogs.open(AppealQuestion, post.id)
    }
}

/** What the [appealAction] of a row opens. The screen of the rows shows it, and finds their posts by ID with [find]. */
@Composable
fun AppealDialogs(context: ReaderContext, find: @Composable (id: String) -> OutgoingPost?) =
    RowDialog(AppealQuestion) { id, close ->
        val draft = find(id)?.draft
        val decision = draft?.refusalId
        if (decision != null) AppealDialog(context, draft, decision, close)
    }

/** The page of the server on which the author appeals a [decision] of its review. */
internal fun appealPage(origin: String, decision: String) =
    "$origin/settings/account/status/refused-posts/${Uri.encode(decision)}"

/** The words of a refused post, which the server did not keep and asks for in an appeal. */
internal fun refusedText(draft: PostDraft): String {
    // An article has no content warning.
    val opening = draft.article?.let { listOf(it.title, it.summary) } ?: listOf(draft.spoilerText)
    return (opening + draft.text).filter { it.isNotBlank() }.joinToString("\n\n")
}

/** Says what the page of an appeal asks for before it opens. */
@Composable
private fun AppealDialog(context: ReaderContext, draft: PostDraft, decision: String, close: () -> Unit) {
    val browser = LocalUriHandler.current
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val text = refusedText(draft)
    val open = {
        close()
        browser.openUri(appealPage(context.origin, decision))
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.unsent_appeal_title)) },
        text = { Text(stringResource(R.string.unsent_appeal_message)) },
        confirmButton = {
            if (text.isNotEmpty()) {
                TextButton({
                    clipboard?.setPrimaryClip(ClipData.newPlainText(null, text))
                    open()
                }) { Text(stringResource(R.string.unsent_appeal_copy)) }
            }
        },
        dismissButton = {
            TextButton(close) { Text(stringResource(android.R.string.cancel)) }
            TextButton(open) { Text(stringResource(R.string.unsent_appeal_open)) }
        },
    )
}
