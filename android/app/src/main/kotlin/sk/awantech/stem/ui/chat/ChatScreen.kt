package sk.awantech.stem.ui.chat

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sk.awantech.stem.R
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.chat.ActivityLabel
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.components.EmptyState
import sk.awantech.stem.ui.components.FloatingBar
import sk.awantech.stem.ui.components.RoundIconButton
import sk.awantech.stem.ui.components.StemMark
import sk.awantech.stem.ui.components.animationsEnabled
import sk.awantech.stem.ui.labelWords
import sk.awantech.stem.ui.markdown.rememberReplyUriHandler
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.text
import java.io.IOException

// A new chat keeps its route after the first send, so a known thread means it is no longer empty;
// without that check a failed reload (offline) would show the empty state in a chat with history.
internal fun showNewChatEmpty(
    isNewChat: Boolean,
    hasThread: Boolean,
    messageCount: Int,
    loading: Boolean,
    working: Boolean,
): Boolean = isNewChat && !hasThread && messageCount == 0 && !loading && !working

/** A chat, or a new one, which becomes a chat on its first send. */
@Composable
fun ChatScreen(session: Session, route: Route, drafts: DraftStore, open: (Route) -> Unit, onBack: () -> Unit) {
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
    val sends by session.sends.sends.collectAsStateWithLifecycle()
    val approvals by session.approvals.queue.collectAsStateWithLifecycle()
    val status by session.connection.status.collectAsStateWithLifecycle()
    val chats by session.chats.chats.collectAsStateWithLifecycle()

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
    val activity = showActivity(busy, state.activityLabel, notices)
    val listState = rememberLazyListState()
    var parsedReplies by remember { mutableIntStateOf(0) }
    val endIndex = state.messages.size + (if (state.loading) 1 else 0) + (if (activity) 1 else 0)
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
            Column(Modifier.weight(1f)) {
                val row = chats.find { it.threadId == threadId }
                Text(
                    // A listed chat without a title is a new one.
                    row?.displayTitle ?: stringResource(
                        if (row != null || threadId == null) R.string.new_chat_title else R.string.chat_title,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.isPrivate) {
                    Text(stringResource(R.string.private_chat), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        val uriHandler = rememberReplyUriHandler(open)
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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
                    items(state.messages, key = { it.id }) { message -> MessageRow(message, state.format) { parsedReplies++ } }
                    if (activity) item(key = "activity") { LiveActivity(state.activityLabel) }
                    // What the list scrolls to: a tall last message would otherwise show its top.
                    item(key = "end") { Spacer(Modifier.height(1.dp)) }
                }
                if (showNewChatEmpty(route is Route.NewChat, knownThread != null, state.messages.size, state.loading, working = activity)) {
                    EmptyState(null, Modifier.align(Alignment.Center))
                }
            }
        }

        // Capped, so that several cards cannot push the composer off the screen.
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            approvals.filter { it.threadId == threadId }.forEach {
                ApprovalCard(it, session.approvals, showOpen = false, open, session::launch)
            }
            notices.forEach { SendNotice(it, session.sends) }
            QueuedMessages(state.queue, busy)
        }
        var stopFailed by remember { mutableStateOf(false) }
        val error = if (stopFailed) stringResource(R.string.action_not_saved) else state.error?.let { problemWords(it).text() }
        error?.let {
            ErrorBanner(it) {
                stopFailed = false
                controller.dismissError()
            }
        }
        if (status == ConnectionStatus.Offline) {
            Text(
                stringResource(R.string.chat_offline),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        Composer(
            draftKey = draftKey,
            drafts = drafts,
            busy = busy,
            onSend = { draft ->
                controller.send(draftKey, draft)?.let { started = started + it }
            },
            onStop = {
                stopFailed = try {
                    controller.stop()
                    false
                } catch (_: IOException) {
                    true
                }
            },
            reloadOn = session.sends.sends,
            ownTurns = ownTurns,
        )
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
