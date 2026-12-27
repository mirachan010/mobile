package dev.mycroblog.app.navigation

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.mycroblog.app.PushTap
import dev.mycroblog.app.R
import dev.mycroblog.core.data.AlertTarget
import dev.mycroblog.core.designsystem.failureMessage
import dev.mycroblog.core.model.NotificationItem

/**
 * Opens the notification of a tapped alert, or says why it does not. The [tap] is [handled] only when the reader knows:
 * until then the list below does not count as visited, and reads nothing.
 */
@Composable
internal fun OpensAlert(
    tap: PushTap?,
    resolve: suspend (PushTap) -> AlertTarget?,
    isWaiting: (PushTap) -> Boolean,
    open: (PushTap, NotificationItem) -> Unit,
    handled: (PushTap) -> Unit,
) {
    var attempt by remember(tap) { mutableIntStateOf(0) }
    var problem by remember(tap) { mutableStateOf<AlertTarget?>(null) }
    val resolving by rememberUpdatedState(resolve)
    val waiting by rememberUpdatedState(isWaiting)
    val opening by rememberUpdatedState(open)
    val ending by rememberUpdatedState(handled)
    LaunchedEffect(tap, attempt) {
        if (tap == null) return@LaunchedEffect
        val target = resolving(tap)
        when {
            target == null || !waiting(tap) -> ending(tap)

            target is AlertTarget.Found -> {
                opening(tap, target.item)
                ending(tap)
            }

            else -> problem = target
        }
    }
    val told = problem ?: return
    if (tap == null) return
    AlertDialog(
        onDismissRequest = { handled(tap) },
        title = {
            Text(stringResource(if (told == AlertTarget.Gone) R.string.push_gone else R.string.push_open_failed))
        },
        text = if (told is AlertTarget.Failed) ({ Text(failureMessage(told.failure)) }) else null,
        confirmButton = {
            if (told is AlertTarget.Failed) {
                TextButton(onClick = {
                    problem = null
                    attempt++
                }) { Text(stringResource(R.string.sign_in_retry)) }
            }
        },
        dismissButton = { TextButton(onClick = { handled(tap) }) { Text(stringResource(R.string.share_close)) } },
    )
}
