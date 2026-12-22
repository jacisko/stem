package sk.awantech.stem.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sk.awantech.stem.AppModel
import sk.awantech.stem.BuildConfig
import sk.awantech.stem.R
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.ui.chats.ConnectionDot
import java.io.File
import java.io.IOException

@Composable
fun SettingsScreen(app: AppModel, session: Session) {
    val status by session.connection.status.collectAsStateWithLifecycle()
    var confirmUnpair by rememberSaveable { mutableStateOf(false) }
    var exportFailed by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium)

        Text(stringResource(R.string.settings_server), style = MaterialTheme.typography.titleMedium)
        Labelled(stringResource(R.string.settings_address)) { Text(session.creds.serverUrl) }
        Labelled(stringResource(R.string.settings_status)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ConnectionDot(status)
                Text(
                    stringResource(
                        when (status) {
                            ConnectionStatus.Live -> R.string.status_connected
                            ConnectionStatus.Connecting -> R.string.status_connecting
                            ConnectionStatus.Offline -> R.string.status_offline
                            ConnectionStatus.Unauthorized -> R.string.status_unpaired
                        },
                    ),
                )
            }
        }
        HorizontalDivider()

        OutlinedButton(
            onClick = {
                exportFailed = try {
                    share(context, app.exportLog())
                    false
                } catch (_: IOException) {
                    true
                } catch (_: ActivityNotFoundException) {
                    true
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.export_log)) }
        if (exportFailed) {
            Text(stringResource(R.string.export_log_failed), color = MaterialTheme.colorScheme.error)
        }
        HorizontalDivider()

        TextButton(onClick = { confirmUnpair = true }) {
            Text(stringResource(R.string.unpair_phone), color = MaterialTheme.colorScheme.error)
        }
        HorizontalDivider()

        Labelled(stringResource(R.string.settings_version)) { Text(BuildConfig.VERSION_NAME) }
    }

    if (confirmUnpair) {
        AlertDialog(
            onDismissRequest = { confirmUnpair = false },
            title = { Text(stringResource(R.string.unpair_title)) },
            text = { Text(stringResource(R.string.unpair_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpair = false
                    app.unpair()
                }) { Text(stringResource(R.string.unpair_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpair = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Labelled(label: String, value: @Composable () -> Unit) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        value()
    }
}

private fun share(context: Context, log: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.logs", log)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser passes the read permission on only for what the clip data names.
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}
