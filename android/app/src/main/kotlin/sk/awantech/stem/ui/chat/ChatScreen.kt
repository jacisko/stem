package sk.awantech.stem.ui.chat

import android.content.ActivityNotFoundException
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.attach.Imported
import sk.awantech.stem.attach.Importer
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.chat.RetractOutcome
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.AttachmentLimits
import sk.awantech.stem.core.attach.bytesToUpload
import sk.awantech.stem.core.attach.room
import sk.awantech.stem.core.chat.ActivityLabel
import sk.awantech.stem.core.mdx.MdxSubmission
import sk.awantech.stem.core.mdx.activeForm
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.components.FloatingBar
import sk.awantech.stem.ui.components.RoundIconButton
import sk.awantech.stem.ui.components.StemMark
import sk.awantech.stem.ui.components.animationsEnabled
import sk.awantech.stem.ui.labelWords
import sk.awantech.stem.ui.markdown.rememberReplyUriHandler
import sk.awantech.stem.ui.mdx.LiveFormDrafts
import sk.awantech.stem.ui.mdx.MdxAnswerBar
import sk.awantech.stem.ui.mdx.ReplyContext
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.text
import java.io.File

// A new chat keeps its route after the first send, so a known thread means it is no longer empty;
// without that check a failed reload (offline) would show the empty state in a chat with history.
internal fun showNewChatEmpty(
    isNewChat: Boolean,
    hasThread: Boolean,
    messageCount: Int,
    loading: Boolean,
    working: Boolean,
): Boolean = isNewChat && !hasThread && messageCount == 0 && !loading && !working

/**
 * A chat, or a new one, which becomes a chat on its first send. The top-level
 * new chat adds the files in [shared] to its draft and calls [takeShare] for each.
 */
@Composable
fun ChatScreen(
    session: Session,
    route: Route,
    drafts: DraftStore,
    formDrafts: FormDraftStore,
    importer: Importer,
    shared: StateFlow<List<Uri>>,
    takeShare: (Uri) -> Unit,
    open: (Route) -> Unit,
    onBack: () -> Unit,
) {
    // Counted up to replace a new chat that has become a chat with a fresh one.
    var generation by rememberSaveable { mutableIntStateOf(0) }
    key(generation) {
        ChatContent(session, route, drafts, formDrafts, importer, shared, takeShare, { generation++ }, open, onBack)
    }
}

@Composable
private fun ChatContent(
    session: Session,
    route: Route,
    drafts: DraftStore,
    formDrafts: FormDraftStore,
    importer: Importer,
    shared: StateFlow<List<Uri>>,
    takeShare: (Uri) -> Unit,
    startOver: () -> Unit,
    open: (Route) -> Unit,
    onBack: () -> Unit,
) {
    val folderId = (route as? Route.NewChat)?.folderId
    // Saved, so that a new chat that has become one opens as that chat again.
    var knownThread by rememberSaveable { mutableStateOf((route as? Route.Chat)?.threadId) }
    // Turn ids of the sends made here.
    var started by rememberSaveable(stateSaver = listSaver<List<String>, String>({ it }, { it })) {
        mutableStateOf(emptyList())
    }
    var resumed by remember { mutableIntStateOf(0) }
    val controller = remember(session, route, resumed) {
        session.chat(knownThread ?: acceptedThread(session.sends.sends.value, started), folderId)
    }
    DisposableEffect(controller) {
        controller.open()
        onDispose { controller.close() }
    }

    val state by controller.state.collectAsStateWithLifecycle()
    val busy by controller.busy.collectAsStateWithLifecycle()
    val canQueue by controller.canQueue.collectAsStateWithLifecycle()
    val canRetract by controller.canRetract.collectAsStateWithLifecycle()
    val retracting by controller.retracting.collectAsStateWithLifecycle()
    val sends by session.sends.sends.collectAsStateWithLifecycle()
    val approvals by session.approvals.queue.collectAsStateWithLifecycle()
    val status by session.connection.status.collectAsStateWithLifecycle()
    val chats by session.chats.chats.collectAsStateWithLifecycle()
    val chatPersonas by session.chatPersonas.collectAsStateWithLifecycle()
    val canShowGenerated by session.canShowGenerated.collectAsStateWithLifecycle()
    val canShowRemote by session.canShowRemote.collectAsStateWithLifecycle()

    val threadId = state.threadId
    val notices = noticesFor(sends, threadId, started)
    val ownTurns = remember { mutableSetOf<String>() }
    SideEffect {
        ownTurns.addAll(started)
        notices.forEach { ownTurns.add(it.turnId) }
    }
    LaunchedEffect(threadId) { threadId?.let { knownThread = it } }
    // A send made before this screen was rebuilt: its chat is not followed by this controller.
    LaunchedEffect(controller, sends) {
        if (controller.state.value.threadId != null) return@LaunchedEffect
        acceptedThread(sends, started)?.let {
            knownThread = it
            resumed++
        }
    }
    // A refusal is shown by its send notice; the banner would say it twice.
    LaunchedEffect(state.error, notices) {
        if (notices.any { it is SendStatus.Refused && it.problem == state.error }) controller.dismissError()
    }

    val draftKey = threadId?.let { "chat:$it" } ?: NEW_CHAT_DRAFT
    // One field for the screen, so that the pickers and the composer change the same draft.
    val field = rememberDraftField(draftKey, drafts)
    LaunchedEffect(field, draftKey) { field.moveTo(draftKey) }
    val resources = LocalResources.current
    val stopper = remember(controller, field) {
        StopOnce(session::launch, controller::stop) {
            field.appendStopped(it, resources.getString(R.string.draft_not_saved))
            session.draftReturned()
        }
    }
    // Nothing is taken up while a message is being pulled back: the chat may be about to be deleted,
    // and its field would take the new chat's draft. The flow is read directly, as the collected
    // state stands still while the app is in the background.
    val reloadOn = remember(session, controller) {
        merge(session.sends.sends, session.draftReturns).filter { !controller.retracting.value }
    }
    // Not tied to the lifecycle: a chat deleted while the app is away must still be left.
    LaunchedEffect(controller) {
        controller.retractOutcomes.collect { outcome ->
            if (outcome is RetractOutcome.Deleted) {
                field.retire()
                val newChat = Route.NewChat(outcome.folderId)
                if (route == newChat) {
                    startOver()
                } else {
                    onBack()
                    open(newChat)
                }
            } else {
                if (outcome is RetractOutcome.RolledBack) controller.reload()
                field.adoptRestored(ownTurns)
            }
        }
    }
    val scope = rememberCoroutineScope()
    val liveDrafts = remember(formDrafts) { LiveFormDrafts(formDrafts, scope) }
    // Typed answers still held are written before the app may be ended, and as the chat closes.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { liveDrafts.flush() }
    DisposableEffect(liveDrafts) { onDispose { liveDrafts.flush() } }
    // Remembered, so that rows whose reply has not changed skip recomposing.
    val sendComponent: (String) -> String? = remember(controller) {
        { text -> controller.sendComponent(text)?.also { if (it !in started) started = started + it } }
    }
    var askFocus by remember { mutableIntStateOf(0) }
    val ask: (String) -> Unit = remember(controller, field) {
        { label ->
            if (!controller.retracting.value) {
                field.prefix(MdxSubmission.askPrefix(label))
                askFocus++
            }
        }
    }
    val context = LocalContext.current
    val importAll: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            scope.launch { importInto(field, uris.map { uri -> suspend { importer.import(uri) } }, resources) }
        }
    }
    // Only the one route a share opens: another new chat can still be on screen as it leaves.
    if (route == Route.NewChat(folderId = null)) {
        val pending by shared.collectAsStateWithLifecycle()
        val started = knownThread != null
        LaunchedEffect(started, pending.isNotEmpty(), retracting) {
            // An import saves the whole draft, which would be over a message being given back.
            if (pending.isEmpty() || retracting) return@LaunchedEffect
            if (started) return@LaunchedEffect startOver()
            // Not restarted by a further share, which would cut this import short.
            shared.collect { uris ->
                if (uris.isEmpty()) return@collect
                // One by one, so that an import cut short does not start over with what is already added.
                importInto(field, uris.map { uri -> suspend { importer.import(uri) } }, resources) { takeShare(uris[it]) }
            }
        }
    }
    val photos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AttachmentLimits.MAX_ATTACHMENTS),
        importAll,
    )
    val pdfs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), importAll)
    val shot = importer.cameraShot
    // From opening the camera until its shot is handled, so that a screen built
    // again, after a turn or with the app back, imports a shot left in between.
    var shotPending by rememberSaveable { mutableStateOf(false) }
    // Both the camera's answer and a screen built again may bring the same shot.
    var shotImport by remember { mutableStateOf<Job?>(null) }
    fun takeShot(saved: Boolean) {
        if (shotImport?.isActive == true) return
        shotImport = scope.launch {
            takeCameraResult(saved, shot, importer, field, resources)
            shotPending = false
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), ::takeShot)
    LaunchedEffect(Unit) {
        if (shotPending && shot.length() > 0) takeShot(saved = true)
    }
    fun openCamera() {
        shot.parentFile?.mkdirs()
        shot.delete()
        try {
            shotPending = true
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.logs", shot))
        } catch (_: ActivityNotFoundException) {
            shotPending = false
            field.note = resources.getString(R.string.no_camera_app)
        }
    }
    // The message as it was when Edit was tapped: its row can leave the queue while the sheet is open.
    var editing by rememberSaveable(stateSaver = QueuedMessageSaver) { mutableStateOf<QueuedChatMessage?>(null) }
    var meteredAsk by remember { mutableStateOf<MeteredAsk?>(null) }
    fun confirmMetered(bytes: Long, proceed: () -> Unit) {
        val metered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true
        if (asksMetered(bytes, metered)) meteredAsk = MeteredAsk(bytes, proceed) else proceed()
    }
    val activity = showActivity(busy, state.activityLabel, notices)
    val listState = rememberLazyListState()
    val messages = state.messages
    // Only replies that name a form are parsed here; the rows parse the rest as they show.
    val forms by produceState(emptyList<ChatForm>(), threadId, messages) {
        if (threadId == null) {
            value = emptyList()
            return@produceState
        }
        val nodes = parsedAll(messages.filter { "<Form" in it.content }.mapTo(mutableSetOf()) { it.content })
        value = formsInChat(threadId, messages) { nodes[it.content].orEmpty() }
    }
    // Draft keys of the forms drawn so far, kept with the screen: a form in a closed section or
    // another tab joins the answer bar once opened, also when it has since scrolled away.
    var shownForms by rememberSaveable(stateSaver = listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })) {
        mutableStateOf(emptySet())
    }
    val formShown: (String) -> Unit = remember { { key -> if (key !in shownForms) shownForms = shownForms + key } }
    val active = activeForm(barForms(forms, shownForms).map { it.form }) { liveDrafts.load(it) }
    var flashed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(flashed) {
        if (flashed == null) return@LaunchedEffect
        delay(FLASH_MS)
        flashed = null
    }
    var parsedReplies by remember { mutableIntStateOf(0) }
    // Not while a first message is pulled back: the row's choices would save the field over it.
    val newChatRow = threadId == null && state.messages.isEmpty() && !retracting
    val endIndex = state.messages.size +
        (if (newChatRow) 1 else 0) + (if (state.loading) 1 else 0) + (if (activity) 1 else 0)
    FollowEnd(
        listState,
        endIndex,
        userMessages = state.messages.count { it.role == "user" },
        // Whatever changes the end of the list.
        tail = listOf(endIndex, state.messages.lastOrNull(), state.activityLabel, parsedReplies),
    )

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FloatingBar {
                RoundIconButton(R.drawable.ic_chevron_left, stringResource(R.string.back), onBack)
            }
            val (words, listed) = chatTitle(chats.find { it.threadId == threadId }, threadId, field.draft.isPrivate)
            ChatHeaderTitle(listed ?: stringResource(words), state.isPrivate, Modifier.weight(1f))
        }
        val uriHandler = rememberReplyUriHandler(open)
        val latest = latestReplyId(state.messages, busy)
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (newChatRow) {
                        item(key = NEW_CHAT_ROW_KEY) {
                            fun noteSaved(saved: Boolean) {
                                field.note = if (saved) null else resources.getString(R.string.draft_not_saved)
                            }
                            NewChatRow(
                                chatPersonas,
                                field.draft.personaId,
                                onPersona = { noteSaved(field.setPersona(it)) },
                                isPrivate = field.draft.isPrivate,
                                onPrivate = { noteSaved(field.setPrivate(it)) },
                            )
                        }
                    }
                    if (state.loading) {
                        item(key = "loading") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                val loading = stringResource(R.string.chat_loading)
                                CircularProgressIndicator(
                                    Modifier.semantics { contentDescription = loading },
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    messageRows(state.messages) { message ->
                        val context = ReplyContext(
                            threadId,
                            isLatest = message.id == latest,
                            busy = busy,
                            onSend = sendComponent,
                            formDrafts = liveDrafts,
                            messageKey = stableMessageId(message),
                            onAsk = ask,
                            flashed = flashed,
                            onFormShown = formShown,
                            images = session.images,
                            canShowGenerated = canShowGenerated,
                            canShowRemote = canShowRemote,
                        )
                        MessageRow(message, context) { parsedReplies++ }
                    }
                    if (activity) item(key = "activity") { LiveActivity(state.activityLabel) }
                    // What the list scrolls to: a tall last message would otherwise show its top.
                    item(key = "end") { Spacer(Modifier.height(1.dp)) }
                }
                if (showNewChatEmpty(route is Route.NewChat, knownThread != null, state.messages.size, state.loading, working = activity)) {
                    NewChatEmpty(listState, Modifier.fillMaxSize())
                }
            }
        }

        // Capped, so that several cards cannot push the composer off the screen.
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            approvals.filter { it.threadId == threadId }.forEach {
                key(it.key) { ApprovalCard(it, session.approvals, showOpen = false, open, session::launch) }
            }
            notices.forEach { SendNotice(it, session.sends, ::confirmMetered) }
            QueuedMessages(
                state.queue,
                busy,
                onSteer = { session.launch { controller.steerQueued(it) } },
                onEdit = { editing = it },
                onRemove = { session.launch { controller.removeQueued(it) } },
                onSendNow = { session.launch { controller.sendQueued() } },
            )
        }
        state.error?.let { problemWords(it).text() }?.let {
            ErrorBanner(it) { controller.dismissError() }
        }
        if (status == ConnectionStatus.Offline) {
            Text(
                stringResource(R.string.chat_offline),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        MdxAnswerBar(active, liveDrafts, busy, sendComponent) {
            val form = active ?: return@MdxAnswerBar
            val row = forms.firstOrNull { it.form == form }?.row ?: return@MdxAnswerBar
            scope.launch { listState.animateScrollToItem(row + if (state.loading) 1 else 0) }
            flashed = form.draftKey
        }
        Composer(
            field = field,
            busy = busy,
            onSend = { draft ->
                controller.send(draftKey, draft)?.let { started = started + it }
            },
            onStop = stopper::tap,
            onAttach = { kind ->
                when (kind) {
                    AttachKind.Photos ->
                        photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    AttachKind.Pdf -> pdfs.launch(arrayOf("application/pdf"))
                    AttachKind.Camera -> openCamera()
                }
            },
            confirmSend = { draft, proceed ->
                // A new chat that has just got its thread sends under that chat's key.
                field.moveTo(draftKey)
                // Nothing of a draft is uploaded yet.
                confirmMetered(bytesToUpload(draft.files, emptyMap(), nowMs = 0), proceed)
            },
            reloadOn = reloadOn,
            ownTurns = ownTurns,
            onPages = { pdf -> scope.launch { pagesInto(field, importer, pdf, resources) } },
            preview = importer::copyOf,
            controls = { ComposerControls(session.composer, busy, state.format, controller::setFormat) },
            focusRequests = askFocus,
            canQueue = canQueue,
            hasThread = threadId != null,
            launch = session::launch,
            enqueue = controller::enqueue,
            onDraftReturned = session::draftReturned,
            notes = session.notes,
            learns = session.learns,
            onLearn = controller::learn,
            // An import saves the whole draft as it finishes, which would be over a message given back.
            canRetract = canRetract && field.importing == 0,
            retracting = retracting,
            onStopAndEdit = { controller.retract(draftKey, NEW_CHAT_DRAFT) },
        )
    }
    editing?.let { message ->
        QueuedEditSheet(
            message,
            onSave = { text -> session.launch { controller.updateQueued(message.id, text) } },
            onDismiss = { editing = null },
        )
    }
    meteredAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { meteredAsk = null },
            text = {
                val size = stringResource(R.string.size_mb, wholeMegabytes(ask.bytes))
                Text(stringResource(R.string.metered_question, size))
            },
            confirmButton = {
                TextButton(onClick = {
                    meteredAsk = null
                    ask.proceed()
                }) { Text(stringResource(R.string.send)) }
            },
            dismissButton = {
                TextButton(onClick = { meteredAsk = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** A chat's title, with the crossed-out eye after it for a private chat. */
@Composable
internal fun ChatHeaderTitle(title: String, isPrivate: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isPrivate) {
            Icon(
                painterResource(R.drawable.ic_eye_off),
                contentDescription = stringResource(R.string.private_chat_switch),
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** How long the answer bar's reveal outlines its form. */
private const val FLASH_MS = 1200L

/** A send waiting for the user to agree to upload [bytes] on a metered network. */
private class MeteredAsk(val bytes: Long, val proceed: () -> Unit)

/** Puts the queued text Stop took back after the draft, and notes [notSaved] if that could not be saved. */
internal fun DraftField.appendStopped(text: String, notSaved: String) {
    if (!appendAfter(text)) note = notSaved
}

/**
 * Adds what [imports] copy to [field]'s draft while there is room, and notes what was refused or left out.
 * [handled] gets the index of each import that is done with, before anything can cancel this.
 */
private suspend fun importInto(
    field: DraftField,
    imports: List<suspend () -> Imported>,
    resources: Resources,
    handled: (Int) -> Unit = {},
) {
    field.note = null
    field.importing++
    val notes = mutableListOf<String>()
    var leftOut = 0
    try {
        for ((index, copy) in imports.withIndex()) {
            val room = room(field.draft.files)
            if (room.attachments == 0 || room.uploadFiles == 0) {
                leftOut++
                handled(index)
                continue
            }
            when (val imported = copy()) {
                is Imported.Added ->
                    if (!field.add(listOf(imported.file))) notes += resources.getString(R.string.draft_not_saved)
                is Imported.Refused -> notes += resources.getString(refusalWords(imported.reason))
            }
            handled(index)
        }
    } finally {
        field.importing--
    }
    if (leftOut > 0) notes += resources.getQuantityString(R.plurals.files_left_out, leftOut, leftOut)
    field.note = notes.distinct().joinToString("\n").ifEmpty { null }
}

/**
 * Adds the camera's shot in [pending] to [field]'s draft, if one was [saved] there, and removes the file.
 * An import cut short keeps the file, the only copy of the photo, for the next try.
 */
internal suspend fun takeCameraResult(
    saved: Boolean,
    pending: File,
    importer: Importer,
    field: DraftField,
    resources: Resources,
) {
    if (saved && pending.length() > 0) {
        importInto(field, listOf(suspend { importer.importPhoto(pending, "photo.jpg") }), resources)
    }
    pending.delete()
}

/** Puts [pdf] into page mode with as many pages as there is room for. */
private suspend fun pagesInto(field: DraftField, importer: Importer, pdf: AttachedFile, resources: Resources) {
    field.note = null
    field.importing++
    field.note = try {
        val count = importer.pageCount(pdf)
        // The PDF's own place is taken by its pages.
        val limit = minOf(count, room(field.draft.files.filterNot { it.id == pdf.id }).uploadFiles)
        when {
            count == 0 -> resources.getString(R.string.pdf_no_images)
            limit == 0 -> resources.getQuantityString(R.plurals.pages_left_out, count, count)
            else -> {
                val pages = importer.pages(pdf, limit)
                val leftOut = count - pages.size
                when {
                    !field.setPages(pdf.id, pages) -> resources.getString(R.string.draft_not_saved)
                    leftOut > 0 -> resources.getQuantityString(R.plurals.pages_left_out, leftOut, leftOut)
                    else -> null
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // PdfRenderer also throws runtime exceptions for files it cannot read.
        resources.getString(R.string.pdf_no_images)
    } finally {
        field.importing--
    }
}

/**
 * Keeps the list at its end as things arrive there, unless the user has
 * scrolled away. A message of the user's own always brings the end into view.
 */
@Composable
private fun FollowEnd(list: LazyListState, endIndex: Int, userMessages: Int, tail: Any) {
    val slack = with(LocalDensity.current) { 80.dp.roundToPx() }
    val follow = remember { booleanArrayOf(true) }
    val seenUserMessages = remember { intArrayOf(0) }
    LaunchedEffect(list) {
        var wasScrolling = false
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            list.isScrollInProgress to nearEnd(
                last?.index ?: -1,
                last?.let { it.offset + it.size } ?: 0,
                info.totalItemsCount,
                info.viewportEndOffset,
                slack,
            )
        }.collect { (scrolling, atEnd) ->
            // And once as it stops: a fling can arrive in the same frame as its end.
            if (scrolling || wasScrolling) follow[0] = atEnd
            wasScrolling = scrolling
        }
    }
    // The height too: the keyboard takes room from the end of the list.
    val height by remember(list) { derivedStateOf { list.layoutInfo.viewportSize.height } }
    LaunchedEffect(tail, height) {
        if (userMessages > seenUserMessages[0]) follow[0] = true
        seenUserMessages[0] = userMessages
        if (follow[0]) list.scrollToItem(endIndex)
    }
}

/** "Thinking" or the tool running right now. */
@Composable
private fun LiveActivity(label: ActivityLabel?) {
    val alpha = if (animationsEnabled()) {
        rememberInfiniteTransition().animateFloat(
            initialValue = 0.5f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        )
    } else {
        null
    }
    Row(
        Modifier.graphicsLayer { this.alpha = alpha?.value ?: 1f },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StemMark(16.dp)
        Text(
            label?.let { labelWords(it).text() } ?: stringResource(R.string.chat_working),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ErrorBanner(text: String, dismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp)
            .background(colors.errorContainer, MaterialTheme.shapes.small)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_alert), null, Modifier.size(16.dp), tint = colors.onErrorContainer)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onErrorContainer,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = dismiss,
            colors = ButtonDefaults.textButtonColors(contentColor = colors.onErrorContainer),
        ) { Text(stringResource(R.string.chat_error_dismiss)) }
    }
}

/**
 * The rows of [messages], each under its [rowKeys] key. The keys come from the same list as the rows:
 * the list re-reads its content when the messages change, before the screen around it is composed
 * again, so keys worked out outside it may belong to an older list.
 */
internal fun LazyListScope.messageRows(messages: List<ChatMessage>, row: @Composable (ChatMessage) -> Unit) {
    val keys = rowKeys(messages)
    itemsIndexed(messages, key = { i, _ -> keys[i] }) { _, message -> row(message) }
}
