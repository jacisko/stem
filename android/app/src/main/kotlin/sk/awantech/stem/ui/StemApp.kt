package sk.awantech.stem.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import sk.awantech.stem.AppModel
import sk.awantech.stem.R
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.PairLink
import sk.awantech.stem.ui.chat.ChatScreen
import sk.awantech.stem.ui.chats.ChatListScreen
import sk.awantech.stem.ui.pair.PairScreen
import sk.awantech.stem.ui.settings.SettingsScreen

/** Pairing, the main screens, or the notice that the server dropped this phone. */
@Composable
fun StemApp(app: AppModel) {
    val session by app.session.collectAsStateWithLifecycle()
    when (val current = session) {
        null -> PairScreen(app)
        // A new pairing starts its screens afresh.
        else -> key(current) { Paired(app, current) }
    }
}

@Composable
private fun Paired(app: AppModel, session: Session) {
    val status by session.connection.status.collectAsStateWithLifecycle()
    if (status == ConnectionStatus.Unauthorized) {
        Unpaired(onPairAgain = app::unpair)
    } else {
        NavDisplay(
            backStack = app.backStack,
            onBack = { app.backStack.removeLastOrNull() },
            entryProvider = { route -> NavEntry(route) { Screen(app, session, route) } },
        )
    }
    SwitchServerDialogs(app)
}

@Composable
private fun Screen(app: AppModel, session: Session, route: Route) {
    // A screen is on the stack once: a reply can link back to a chat further down.
    val open: (Route) -> Unit = {
        app.backStack.remove(it)
        app.backStack.add(it)
    }
    when (route) {
        Route.Chats -> ChatListScreen(session, folderId = null, open)
        is Route.Folder -> ChatListScreen(session, route.id, open)
        Route.Settings -> SettingsScreen(app, session)
        is Route.Chat, is Route.NewChat ->
            ChatScreen(session, route, app.drafts, open, onBack = { app.backStack.remove(route) })
        Route.DictationLanguages -> Placeholder(R.string.dictation_languages_title)
    }
}

@Composable
private fun Placeholder(@StringRes title: Int) {
    val background = MaterialTheme.colorScheme.background
    Column(Modifier.fillMaxSize().background(background).safeDrawingPadding().padding(16.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
private fun Unpaired(onPairAgain: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.unpaired_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(stringResource(R.string.unpaired_message), textAlign = TextAlign.Center)
        Button(onClick = onPairAgain) { Text(stringResource(R.string.pair_again)) }
    }
}

/** A pair link opened while paired is only followed once the user agrees. */
@Composable
private fun SwitchServerDialogs(app: AppModel) {
    val link by app.pendingPairLink.collectAsStateWithLifecycle()
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var switching by remember { mutableStateOf(false) }
    val resources = LocalResources.current

    link?.takeUnless { switching }?.let { (serverUrl, code) ->
        val host = PairLink.normalizeUrl(serverUrl).toHttpUrlOrNull()?.host
            ?: stringResource(R.string.another_server)
        AlertDialog(
            onDismissRequest = app::takePairLink,
            title = { Text(stringResource(R.string.switch_title)) },
            text = { Text(stringResource(R.string.switch_message, host)) },
            confirmButton = {
                TextButton(onClick = {
                    app.takePairLink()
                    switching = true
                    scope.launch {
                        error = app.switchServer(serverUrl, code)?.let { pairingWords(it).text(resources) }
                        switching = false
                    }
                }) { Text(stringResource(R.string.switch_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = app::takePairLink) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    error?.let {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.switch_failed_title)) },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
}
