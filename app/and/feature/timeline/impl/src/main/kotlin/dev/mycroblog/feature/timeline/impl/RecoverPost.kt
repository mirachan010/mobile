package dev.mycroblog.feature.timeline.impl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mycroblog.core.model.ActionKind
import dev.mycroblog.core.model.ComposerSource
import dev.mycroblog.core.model.PostOutbox
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SocialAction
import dev.mycroblog.core.model.SocialActions
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.feature.timeline.api.ComposeKey
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@HiltViewModel
internal class RedraftModel @Inject constructor(
    private val composer: ComposerSource,
    private val outbox: PostOutbox,
    private val actions: SocialActions,
) : ViewModel() {
    suspend fun replace(reader: ReaderContext, id: String): ComposeKey {
        val (reply, draft) = composer.redraft(reader, id)
        val key = outbox.redraft(reader, reply, draft.copy(sharedAudience = draft.visibility))
        check(actions.act(reader, SocialAction(ActionKind.DELETE, id)) == TimelineLoad.Loaded)
        return ComposeKey(reader.origin, checkNotNull(reader.accountId), replyId = reply, recoveryId = key)
    }
}

@Composable
internal fun RedraftDialog(context: ReaderContext, id: String, edit: (ComposeKey) -> Unit, close: () -> Unit) {
    val model = hiltViewModel<RedraftModel>()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val label = stringResource(R.string.compose_redraft)
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.compose_redraft_confirm))
                if (failed) {
                    Text(stringResource(R.string.compose_redraft_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                failed = false
                // The deletion goes on when the screen of the deleted post closes.
                model.viewModelScope.launch {
                    try {
                        edit(model.replace(context, id))
                        close()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            }) { Text(label) }
        },
        dismissButton = {
            TextButton(onClick = close, enabled = !busy) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
