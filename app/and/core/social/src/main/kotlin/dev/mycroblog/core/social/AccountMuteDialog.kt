package dev.mycroblog.core.social

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.mycroblog.core.designsystem.RadioRow
import dev.mycroblog.core.designsystem.readerDate
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.ActionKind
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SocialAction
import dev.mycroblog.core.model.SocialRelation

private val durations = listOf(
    0 to R.string.social_mute_forever,
    3600 to R.string.social_mute_hour,
    86400 to R.string.social_mute_day,
    604800 to R.string.social_mute_week,
    2592000 to R.string.social_mute_month,
)

/** The choice that leaves the end of a mute where it is. */
private const val KEEP = -1

/** Mutes [author]. A mute that there is already ([current]) starts from its settings, and this replaces them. */
@Composable
fun AccountMuteDialog(
    context: ReaderContext,
    author: Account,
    model: SocialViewModel,
    close: () -> Unit,
    current: SocialRelation? = null,
) {
    // As it was when the dialog opened: the mute can end meanwhile.
    val changes = rememberSaveable(author.id) { current?.muting == true }
    val until = rememberSaveable(author.id) { current?.mutedUntil?.takeIf { current.muting } ?: 0L }
    val end = until.takeIf { it > 0 }
    var hide by rememberSaveable(author.id) {
        mutableStateOf(current?.muting != true || current.mutesNotifications != false)
    }
    var duration by rememberSaveable(author.id) { mutableIntStateOf(if (end == null) 0 else KEEP) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.social_mute_for, author.handle.orEmpty())) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.selectableGroup()) {
                    if (end != null) {
                        RadioRow(stringResource(R.string.social_mute_until, readerDate(end)), duration == KEEP) {
                            duration = KEEP
                        }
                    }
                    for ((seconds, label) in durations) {
                        RadioRow(stringResource(label), duration == seconds) { duration = seconds }
                    }
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(hide, role = Role.Switch) { hide = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.social_mute_notifications), Modifier.weight(1f))
                    Switch(hide, null)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                close()
                // Zero would mute for good, so a mute that is about to end gets its last second.
                val seconds = if (duration == KEEP && end != null) {
                    ((end - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(1)
                } else {
                    duration
                }
                model.act(
                    context,
                    SocialAction(ActionKind.MUTE, author.id, muteSeconds = seconds, hideNotifications = hide),
                )
            }) { Text(stringResource(if (changes) R.string.social_mute_save else R.string.social_mute)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(android.R.string.cancel)) } },
    )
}
