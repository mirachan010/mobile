package dev.mycroblog.feature.timeline.impl

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Poll
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.mycroblog.feature.timeline.api.ComposeKey
import dev.mycroblog.core.designsystem.ConfirmDialog
import dev.mycroblog.core.designsystem.LoadingState
import dev.mycroblog.core.designsystem.MenuAction
import dev.mycroblog.core.designsystem.OverflowMenu
import dev.mycroblog.core.designsystem.StateMessage
import dev.mycroblog.core.designsystem.pick
import dev.mycroblog.core.designsystem.post.ArticleBlocks
import dev.mycroblog.core.designsystem.post.QuotePreview
import dev.mycroblog.core.designsystem.readingColumn
import dev.mycroblog.core.model.EventPoll
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostQuote
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.core.social.EmojiDialog
import dev.mycroblog.core.social.rememberEmojiCatalog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComposeRoute(viewModel: ComposeViewModel, onClose: () -> Unit, onDrafts: (() -> Unit)? = null) {
    val takePhoto = rememberPhotoCapture(viewModel)
    BackHandler { viewModel.close() }
    LaunchedEffect(viewModel.closed) { if (viewModel.closed) onClose() }
    val snackbar = remember { SnackbarHostState() }
    val notice = viewModel.notice?.let { stringResource(it) }
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            viewModel.noticeShown()
        }
    }
    val draft = viewModel.draft
    val enabled = !viewModel.finishing && !viewModel.closed
    val body = remember { FocusRequester() }
    val compact = LocalTimelineComposerPane.current
    // Opened by its tool. A draft that has a warning shows the field without it.
    var warning by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = { ComposeBar(viewModel, draft, enabled, onDrafts) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (draft !=
                null
            ) {
                Toolbar(viewModel, draft, enabled, body, warning, { warning = it }, takePhoto)
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val failure = viewModel.failure
            when {
                draft != null -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).readingColumn()
                        .padding(if (compact) 8.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp),
                ) { ComposeFields(viewModel, draft, enabled, body, warning, { warning = it }) }

                failure != null -> StateMessage(
                    stringResource(failure),
                    action = stringResource(R.string.compose_retry),
                    onAction = viewModel::load,
                )

                else -> LoadingState()
            }
        }
    }
    LeavingDialog(viewModel)
    viewModel.preview?.let { ArticlePreviewSheet(it, viewModel::previewShown) }
}

/** A single editor shared by all of the signed-in account's top-level timelines. No focus on launch. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun InlinePostEditor(key: ComposeKey, onDrafts: () -> Unit, modifier: Modifier = Modifier) {
    val view = hiltViewModel<ComposeViewModel, ComposeViewModel.Factory>(
        key = "mira-quick-post",
        creationCallback = { factory -> factory.create(key) },
    )
    InlinePostEditorContent(view, onDrafts, modifier)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun InlinePostEditorContent(view: ComposeViewModel, onDrafts: () -> Unit, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var warning by rememberSaveable { mutableStateOf(false) }
    val body = remember { FocusRequester() }
    val takePhoto = rememberPhotoCapture(view)
    LaunchedEffect(view.closed, view.finishing) {
        if (view.closed && !view.finishing) {
            expanded = false
            warning = false
            view.restartInline()
        }
    }

    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            val draft = view.draft
            val enabled = !view.finishing && !view.closed
            if (draft == null) {
                val failure = view.failure
                if (failure == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.compose_new))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(failure), Modifier.weight(1f))
                        TextButton(view::load) { Text(stringResource(R.string.compose_retry)) }
                    }
                }
            } else {
                // Never hide content warnings, attachments, schedules, articles or a recovered edited post.
                val hasExtras = warning || draft.spoilerText.isNotEmpty() || draft.media.isNotEmpty() ||
                    draft.poll != null || draft.article != null || draft.scheduledAt != null ||
                    draft.quotedStatusId != null || draft.missingTarget || view.editing || view.conflict
                val details = expanded || hasExtras
                val sendLabel = stringResource(
                    when {
                        view.editing -> R.string.drafts_save
                        draft.scheduledAt != null -> R.string.drafts_schedule
                        else -> R.string.compose_send
                    },
                )
                val canSend = enabled && view.work == null && draft.hasContent && !view.conflict
                if (details) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconToggleButton(
                            checked = true,
                            enabled = !hasExtras,
                            onCheckedChange = { expanded = it },
                        ) { Icon(Icons.Outlined.Tune, stringResource(R.string.compose_options)) }
                        TextButton(onDrafts, enabled = enabled, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.drafts_title_list))
                        }
                    }
                    CompositionLocalProvider(LocalTimelineComposerPane provides true) {
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) { ComposeFields(view, draft, enabled, body, warning, { warning = it }, autoFocus = false) }
                        Toolbar(view, draft, enabled, body, warning, { warning = it }, takePhoto)
                        if (!view.editing && !view.board) {
                            TextButton({ view.saveRemote() }, enabled = canSend) {
                                Text(stringResource(R.string.drafts_upload))
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            AudienceButton(view.handle, draft.visibility, view.audiences, enabled) {
                                view.edit(draft.copy(visibility = it))
                            }
                        }
                        IconToggleButton(checked = false, onCheckedChange = { expanded = it }) {
                            Icon(Icons.Outlined.Tune, stringResource(R.string.compose_options))
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            state = view.body,
                            label = { Text(stringResource(R.string.compose_body)) },
                            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 3),
                            isError = (view.defaults.remaining(draft) ?: 0) < 0,
                            modifier = Modifier.weight(1f).focusRequester(body)
                                .contentReceiver(rememberImageReceiver(view::paste)),
                            enabled = enabled,
                        )
                        Button(view::send, enabled = canSend) { Text(sendLabel) }
                    }
                    if (draft.visibility == PostVisibility.DIRECT) Hint(stringResource(R.string.compose_direct_hint))
                }
            }
            view.notice?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(it), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    IconButton(view::noticeShown) { Icon(Icons.Filled.Close, stringResource(R.string.compose_close)) }
                }
            }
        }
    }
    view.preview?.let { ArticlePreviewSheet(it, view::previewShown) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposeBar(view: ComposeViewModel, draft: PostDraft?, enabled: Boolean, onDrafts: (() -> Unit)?) {
    TopAppBar(
        expandedHeight = if (LocalTimelineComposerPane.current) 48.dp else 64.dp,
        navigationIcon = {
            IconButton(view::close) {
                Icon(Icons.Filled.Close, stringResource(R.string.compose_close))
            }
        },
        title = {
            val article = draft?.article != null
            Text(
                stringResource(
                    when {
                        view.editing -> if (article) R.string.drafts_edit_article else R.string.compose_edit_title
                        article -> R.string.compose_article_title
                        view.remote -> R.string.compose_draft_title
                        view.direct -> R.string.compose_direct_title
                        view.replying -> R.string.compose_reply
                        view.board -> R.string.compose_board_title
                        draft?.quotedStatusId != null -> R.string.compose_quote_title
                        else -> R.string.compose_new
                    },
                ),
                maxLines = 1,
            )
        },
        actions = {
            if (!view.editing && !view.board) {
                OverflowMenu(
                    listOfNotNull(
                        MenuAction(
                            stringResource(if (view.remote) R.string.drafts_save else R.string.drafts_upload),
                            Icons.Outlined.CloudUpload,
                            enabled = enabled && draft?.hasContent == true && !view.conflict,
                        ) { view.saveRemote() },
                        onDrafts?.takeIf { !view.remote }?.let {
                            MenuAction(stringResource(R.string.drafts_title_list), Icons.Outlined.Drafts, onClick = it)
                        },
                    ),
                )
            }
        },
    )
}

@Composable
private fun LeavingDialog(view: ComposeViewModel) {
    when (view.leaving) {
        null -> return

        Leaving.CHANGES -> ConfirmDialog(
            title = stringResource(R.string.compose_discard_title),
            confirm = stringResource(R.string.compose_discard),
            dismiss = stringResource(R.string.compose_keep_editing),
            destructive = true,
            onConfirm = { view.leave(keep = false) },
            onDismiss = view::stay,
        )

        else -> {
            val remote = view.leaving == Leaving.SERVER_DRAFT
            // Neither answer is "cancel": a tap outside or Back goes on editing.
            AlertDialog(
                onDismissRequest = view::stay,
                title = {
                    Text(stringResource(if (remote) R.string.compose_save_changes else R.string.compose_save_title))
                },
                confirmButton = {
                    TextButton(onClick = { view.leave(keep = true) }) {
                        Text(stringResource(if (remote) R.string.drafts_save else R.string.compose_save_draft))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { view.leave(keep = false) }) {
                        Text(
                            stringResource(if (remote) R.string.compose_discard else R.string.compose_delete_draft),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun ComposeFields(
    view: ComposeViewModel,
    draft: PostDraft,
    enabled: Boolean,
    body: FocusRequester,
    warning: Boolean,
    warn: (Boolean) -> Unit,
    autoFocus: Boolean = true,
) {
    val article = draft.article
    if (view.conflict) Conflict(view, draft, enabled)
    if (view.board) {
        Hint(stringResource(R.string.compose_board_hint))
    } else if (!view.editing) {
        AudienceButton(
            view.handle,
            draft.visibility,
            view.audiences.filter { article == null || it != PostVisibility.DIRECT },
            enabled,
        ) { view.edit(draft.copy(visibility = it)) }
    }
    draft.scheduledAt?.let { ScheduleChip(view, draft, it, enabled) }
    if (view.direct && !view.replying) {
        Recipients(view, draft, enabled)
    } else {
        view.recipient?.let { Hint(stringResource(R.string.compose_reply_to, it)) }
    }
    if (draft.visibility == PostVisibility.DIRECT && !view.editing) Hint(stringResource(R.string.compose_direct_hint))
    if (view.needsApproval) Hint(stringResource(R.string.compose_approval))
    if (draft.missingTarget) Hint(stringResource(R.string.compose_missing_target))
    if (article != null) ArticleFields(article, enabled) { view.edit(draft.copy(article = it)) }
    if (article == null &&
        (warning || draft.spoilerText.isNotEmpty())
    ) {
        WarningField(view, draft, enabled, warning, warn)
    }
    BodyFields(view, draft, enabled, body, autoFocus)
    if (view.work != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(Modifier.weight(1f))
            TextButton(view::cancelWork) { Text(stringResource(android.R.string.cancel)) }
        }
    }
    val cover = stringResource(R.string.attachment_cover).takeIf { article != null }
    Attachments(draft.media, view::file, view.defaults.requireDescriptions, enabled, cover) { items ->
        view.edit(draft.copy(media = items, sensitive = draft.sensitive && (items.isNotEmpty() || article != null)))
    }
    if (view.defaults.requiresAlt(draft)) Problem(stringResource(R.string.compose_alt_required))
    draft.poll?.let { poll -> PollEditor(poll, enabled) { view.edit(draft.copy(poll = it)) } }
    QuotedPost(view, draft, enabled)
    draft.quote?.let { KeptQuote(it, enabled) { view.edit(draft.copy(quote = null)) } }
    if (view.autoSaved) Hint(stringResource(R.string.compose_autosaved))
}

/** What readers see before they open the post. It takes the cursor when its tool opens it. */
@Composable
private fun WarningField(
    view: ComposeViewModel,
    draft: PostDraft,
    enabled: Boolean,
    opened: Boolean,
    warn: (Boolean) -> Unit,
) {
    val requester = remember { FocusRequester() }
    val whole = remember { BringIntoViewRequester() }
    var focused by rememberSaveable { mutableStateOf(!opened) }
    LaunchedEffect(Unit) {
        if (!focused) {
            requester.requestFocus()
            focused = true
            // The cursor alone would leave the label under the top bar.
            whole.bringIntoView()
        }
    }
    OutlinedTextField(
        value = draft.spoilerText,
        onValueChange = {
            // The field stays while it is being emptied.
            warn(true)
            view.edit(draft.copy(spoilerText = it))
        },
        label = { Text(stringResource(R.string.compose_warning)) },
        trailingIcon = {
            IconButton({
                warn(false)
                view.edit(draft.copy(spoilerText = ""))
            }) { Icon(Icons.Filled.Close, stringResource(R.string.compose_warning_remove)) }
        },
        modifier = Modifier.bringIntoViewRequester(whole).padding(top = 8.dp).fillMaxWidth().focusRequester(requester),
        enabled = enabled,
        singleLine = true,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BodyFields(
    view: ComposeViewModel,
    draft: PostDraft,
    enabled: Boolean,
    requester: FocusRequester,
    autoFocus: Boolean = true,
) {
    var focused by rememberSaveable { mutableStateOf(false) }
    val focus = autoFocus && (!view.direct || view.replying) && draft.article == null
    LaunchedEffect(focus) {
        if (focus && !focused) {
            requester.requestFocus()
            focused = true
        }
    }
    val remaining = view.defaults.remaining(draft)
    OutlinedTextField(
        state = view.body,
        label = {
            Text(stringResource(if (draft.article == null) R.string.compose_body else R.string.compose_article_body))
        },
        lineLimits = if (LocalTimelineComposerPane.current && draft.article == null) {
            TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 4)
        } else {
            TextFieldLineLimits.MultiLine(minHeightInLines = if (draft.article == null) 5 else 12)
        },
        supportingText = {
            when {
                draft.article != null -> Text(stringResource(R.string.drafts_markdown))
                remaining != null -> Text(stringResource(R.string.compose_remaining, remaining))
            }
        },
        isError = remaining != null && remaining < 0,
        modifier = Modifier.fillMaxWidth().focusRequester(requester)
            .contentReceiver(rememberImageReceiver(view::paste)),
        enabled = enabled,
    )
}

/** What the toolbar adds. The tools of an article format its text, those of a post add to it. */
@Composable
private fun Toolbar(
    view: ComposeViewModel,
    draft: PostDraft,
    enabled: Boolean,
    body: FocusRequester,
    warning: Boolean,
    warn: (Boolean) -> Unit,
    takePhoto: () -> Unit,
) {
    val article = draft.article != null
    val limit = if (article) 1 else MEDIA_LIMIT
    val attach = enabled && view.work == null && draft.poll == null && draft.media.size < limit
    // The picker of several needs a maximum above one, and its contract belongs to the launcher.
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MEDIA_LIMIT)) {
        view.attach(it.map { uri -> uri.toString() })
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { view.attach(listOf(it.toString())) }
    }
    val inline = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { view.insertImages(listOf(it.toString())) }
    }
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { view.attach(listOf(it.toString())) }
    }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    var emoji by rememberSaveable { mutableStateOf(false) }
    var options by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (article) {
                    Tool(Icons.Outlined.FormatBold, R.string.compose_bold, enabled) {
                        view.wrap("**", "**")
                    }
                    Tool(Icons.Outlined.Link, R.string.compose_link, enabled) {
                        view.wrap("[", "](https://)")
                    }
                    Tool(Icons.Outlined.Image, R.string.drafts_image, enabled && view.work == null) {
                        inline.launch(images)
                    }
                    Tool(
                        Icons.Outlined.Preview,
                        R.string.drafts_preview,
                        enabled && view.work == null && draft.text.isNotBlank(),
                        onClick = view::previewArticle,
                    )
                    Tool(Icons.Outlined.AddPhotoAlternate, R.string.drafts_cover, attach) { photo.launch(images) }
                } else {
                    Tool(Icons.Outlined.AddPhotoAlternate, R.string.compose_attach, attach) {
                        photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }
                }
                PhotoButton(attach, takePhoto)
                if (!article) {
                    Tool(Icons.Outlined.AudioFile, R.string.compose_audio, attach) { audio.pick(arrayOf("audio/*")) }
                    if (!view.editing) {
                        IconToggleButton(
                            checked = draft.poll != null,
                            enabled = enabled && draft.media.isEmpty(),
                            onCheckedChange = {
                                view.edit(
                                    draft.copy(poll = if (it) EventPoll(listOf("", ""), 86400, false, false) else null),
                                )
                            },
                        ) { Icon(Icons.Outlined.Poll, stringResource(R.string.drafts_poll)) }
                    }
                }
                if (!article) {
                    val warned = warning || draft.spoilerText.isNotEmpty()
                    IconToggleButton(
                        checked = warned,
                        enabled = enabled,
                        onCheckedChange = {
                            warn(it)
                            if (!it) view.edit(draft.copy(spoilerText = ""))
                        },
                    ) { Icon(Icons.Outlined.VisibilityOff, stringResource(R.string.compose_warning)) }
                }
                Tool(Icons.Outlined.EmojiEmotions, R.string.compose_emoji, enabled) { emoji = true }
            }
            VerticalDivider(Modifier.height(24.dp))
            Tool(Icons.Outlined.Tune, R.string.compose_options, enabled) { options = true }
            SendButton(view, draft, enabled)
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    var chosen by remember { mutableIntStateOf(0) }
    LaunchedEffect(chosen) {
        // The reader goes on typing where the emoji went in.
        if (chosen > 0) {
            body.requestFocus()
            keyboard?.show()
        }
    }
    if (emoji) {
        EmojiDialog(rememberEmojiCatalog(view.context), { emoji = false }) {
            view.insertEmoji(it)
            chosen++
        }
    }
    if (options) ComposerOptions(view, draft) { options = false }
}

/** Above the keyboard and not in the top bar, within reach of the thumb that types. */
@Composable
private fun SendButton(view: ComposeViewModel, draft: PostDraft, enabled: Boolean) {
    Button(
        onClick = view::send,
        enabled = enabled && view.work == null && draft.hasContent && !view.conflict,
        modifier = Modifier.padding(start = 4.dp),
    ) {
        Text(
            stringResource(
                when {
                    view.editing -> R.string.drafts_save
                    draft.scheduledAt != null -> R.string.drafts_schedule
                    else -> R.string.compose_send
                },
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun Tool(icon: ImageVector, label: Int, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) { Icon(icon, stringResource(label)) }
}

@Composable
private fun Conflict(view: ComposeViewModel, draft: PostDraft, enabled: Boolean) {
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Warning, null)
                Text(stringResource(view.conflictText))
            }
            Row(Modifier.align(Alignment.End)) {
                TextButton(view::reload, enabled = enabled && view.work == null) {
                    Text(stringResource(R.string.drafts_reload))
                }
                TextButton({ view.saveRemote(copy = true) }, enabled = enabled && draft.asCopy().validQuote) {
                    Text(stringResource(R.string.drafts_copy))
                }
            }
        }
    }
}

@Composable
private fun ScheduleChip(view: ComposeViewModel, draft: PostDraft, time: Long, enabled: Boolean) {
    var changing by rememberSaveable { mutableStateOf(false) }
    val zone = view.defaults.scheduleZone
    InputChip(
        selected = true,
        enabled = enabled,
        onClick = { changing = true },
        label = { Text(stringResource(R.string.compose_scheduled_for, scheduleTime(time, zone))) },
        leadingIcon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)) },
        // A draft that the server already has scheduled keeps its schedule until the list of drafts cancels it.
        trailingIcon = if (view.scheduledOnServer) {
            null
        } else {
            {
                IconButton({ view.edit(draft.copy(scheduledAt = null)) }, enabled = enabled) {
                    Icon(Icons.Filled.Close, stringResource(R.string.drafts_unschedule))
                }
            }
        },
        border = InputChipDefaults.inputChipBorder(enabled, selected = true),
    )
    if (!view.defaults.canSchedule(time, System.currentTimeMillis())) {
        Problem(stringResource(R.string.compose_invalid_time))
    }
    if (changing) {
        ScheduleDialog(view.defaults, time, { view.edit(draft.copy(scheduledAt = it)) }) { changing = false }
    }
}

@Composable
private fun QuotedPost(view: ComposeViewModel, draft: PostDraft, enabled: Boolean) {
    if (draft.quotedStatusId == null) return
    val preview = view.quotePreview
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            preview != null -> {
                QuotePreview(preview)
                if (view.quoteApproval) Hint(stringResource(R.string.quote_approval))
                if (draft.quoteRemote == true) Hint(stringResource(R.string.quote_remote))
                if (!draft.validQuote) Problem(stringResource(R.string.quote_change_audience))
            }

            view.quoteLoading -> LinearProgressIndicator(Modifier.fillMaxWidth())

            else -> {
                Problem(stringResource(R.string.quote_missing))
                TextButton(view::findQuote, enabled = enabled) { Text(stringResource(R.string.compose_retry)) }
            }
        }
        TextButton(enabled = enabled, onClick = {
            view.edit(draft.copy(quotedStatusId = null, quoteVisibility = null, quoteRemote = null))
        }) { Text(stringResource(R.string.drafts_unquote)) }
    }
}

/** The quote of an edited post, which the edit keeps or takes away for good. */
@Composable
private fun KeptQuote(quote: PostQuote, enabled: Boolean, remove: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuotePreview(quote)
        TextButton({ asking = true }, enabled = enabled) { Text(stringResource(R.string.drafts_unquote)) }
    }
    if (asking) {
        ConfirmDialog(
            title = stringResource(R.string.quote_remove_title),
            message = stringResource(R.string.quote_remove_message),
            confirm = stringResource(R.string.drafts_unquote),
            destructive = true,
            onConfirm = {
                asking = false
                remove()
            },
            onDismiss = { asking = false },
        )
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Problem(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArticlePreviewSheet(preview: dev.mycroblog.core.model.ArticlePreview, close: () -> Unit) {
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Hint(
                stringResource(
                    R.string.drafts_limits,
                    preview.bytes,
                    preview.maxBytes,
                    preview.images,
                    preview.maxImages,
                ),
            )
            ArticleBlocks(preview.body, emptyList())
        }
    }
}
