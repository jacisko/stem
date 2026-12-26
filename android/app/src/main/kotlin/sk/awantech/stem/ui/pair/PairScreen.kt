package sk.awantech.stem.ui.pair

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import sk.awantech.stem.AppModel
import sk.awantech.stem.R
import sk.awantech.stem.core.net.PairLink
import sk.awantech.stem.ui.pairingWords

private const val CODE_LENGTH = 8

/** First run: scan the QR code the desktop shows, or type the address and code. */
@Composable
fun PairScreen(app: AppModel) {
    var serverUrl by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    // Filled in from a link: the address is shown for checking, not paired yet.
    var fromLink by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val shortCode = stringResource(R.string.pair_code_length)
    val notAPairingCode = stringResource(R.string.pair_not_a_pairing_code)
    val noScanner = stringResource(R.string.pair_scanner_unavailable)

    val link by app.pendingPairLink.collectAsStateWithLifecycle()
    LaunchedEffect(link) {
        link?.let { (linkUrl, linkCode) ->
            serverUrl = linkUrl
            code = linkCode
            error = null
            fromLink = true
            app.takePairLink()
        }
    }

    fun pair() {
        if (PairLink.normalizeCode(code).length != CODE_LENGTH) {
            error = shortCode
            return
        }
        busy = true
        scope.launch {
            error = app.pair(serverUrl, code)?.let { pairingWords(it).text(resources) }
            busy = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.stem_icon), contentDescription = null, Modifier.size(72.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        }
        Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.pair_instructions), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(
            onClick = {
                scanQrCode(
                    context,
                    onCode = { value ->
                        val scanned = PairLink.parse(value)
                        if (scanned == null) {
                            error = notAPairingCode
                        } else {
                            serverUrl = scanned.first
                            code = scanned.second
                            fromLink = false
                            pair()
                        }
                    },
                    onUnavailable = { error = noScanner },
                )
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        ) { Text(stringResource(R.string.pair_scan)) }

        Text(stringResource(R.string.pair_by_hand), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text(stringResource(R.string.pair_server_address)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text(stringResource(R.string.pair_code)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
            ),
        )

        val host = if (fromLink) PairLink.normalizeUrl(serverUrl).toHttpUrlOrNull()?.host else null
        if (host != null) {
            Text(stringResource(R.string.pair_from_link, host), style = MaterialTheme.typography.bodySmall)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = ::pair,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && serverUrl.isNotEmpty() && PairLink.normalizeCode(code).length == CODE_LENGTH,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(R.string.pair_action))
            }
        }
    }
}
