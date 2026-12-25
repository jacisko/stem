package sk.awantech.stem.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sk.awantech.stem.AppModel
import sk.awantech.stem.BuildConfig
import sk.awantech.stem.R
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.ui.components.StatusDot
import sk.awantech.stem.ui.components.connectionDot
import sk.awantech.stem.ui.theme.LocalStemColors
import java.io.File
import java.io.IOException

@Composable
fun SettingsScreen(app: AppModel, session: Session) {
    val status by session.connection.status.collectAsStateWithLifecycle()
    var confirmUnpair by rememberSaveable { mutableStateOf(false) }
    var exportFailed by rememberSaveable { mutableStateOf(false) }
    var showLicences by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.surfaceDim

    Column(
        Modifier
            .fillMaxSize()
            .background(background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium)

        Group(R.string.settings_server) {
            SettingsRow(
                stringResource(R.string.settings_address),
                leading = { RowIcon(R.drawable.ic_server) },
                supporting = { Text(session.creds.serverUrl) },
            )
            RowDivider()
            SettingsRow(
                stringResource(R.string.settings_status),
                // Keeps the headline in line with the rows that have an icon.
                leading = { Spacer(Modifier.size(20.dp)) },
                supporting = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusDot(connectionDot(status), decorative = true)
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
                },
            )
        }

        Group(R.string.settings_group_log) {
            SettingsRow(
                stringResource(R.string.export_log),
                modifier = Modifier.clickable(role = Role.Button) {
                    exportFailed = try {
                        share(context, app.exportLog())
                        false
                    } catch (_: IOException) {
                        true
                    } catch (_: ActivityNotFoundException) {
                        true
                    }
                },
                leading = { RowIcon(R.drawable.ic_share) },
                supporting = if (exportFailed) {
                    { Text(stringResource(R.string.export_log_failed), color = MaterialTheme.colorScheme.error) }
                } else {
                    null
                },
            )
        }

        Group(R.string.settings_group_phone) {
            SettingsRow(
                stringResource(R.string.unpair_phone),
                modifier = Modifier.clickable(role = Role.Button) { confirmUnpair = true },
                leading = { RowIcon(R.drawable.ic_log_out, tint = MaterialTheme.colorScheme.error) },
                color = MaterialTheme.colorScheme.error,
            )
        }

        Group(R.string.settings_group_about) {
            SettingsRow(
                stringResource(R.string.settings_version),
                leading = { RowIcon(R.drawable.ic_tag) },
                supporting = { Text(BuildConfig.VERSION_NAME) },
            )
            RowDivider()
            SettingsRow(
                stringResource(R.string.licences),
                modifier = Modifier.clickable(role = Role.Button) { showLicences = true },
                leading = { RowIcon(R.drawable.ic_scale) },
            )
            if (BuildConfig.DEBUG) {
                RowDivider()
                SettingsRow(
                    stringResource(R.string.mdx_gallery),
                    // The gallery is built into debug builds only, so it is named, not linked.
                    modifier = Modifier.clickable(role = Role.Button) {
                        context.startActivity(Intent().setClassName(context, "sk.awantech.stem.ui.mdx.MdxGalleryActivity"))
                    },
                    leading = { RowIcon(R.drawable.ic_sparkles) },
                )
            }
        }
    }

    if (showLicences) {
        LicencesDialog(onDismiss = { showLicences = false })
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
private fun Group(@StringRes label: Int, rows: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(label),
            Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) { Column(content = rows) }
    }
}

@Composable
private fun SettingsRow(
    headline: String,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
    supporting: (@Composable () -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    ListItem(
        modifier = modifier,
        supportingContent = supporting,
        leadingContent = leading,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent, contentColor = color),
    ) { Text(headline) }
}

@Composable
private fun RowIcon(@DrawableRes icon: Int, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = tint)
}

@Composable
private fun RowDivider() {
    HorizontalDivider(thickness = 0.5.dp, color = LocalStemColors.current.hair)
}

/** The licence texts of the bundled libraries, shown one after another. */
internal val LICENCES = listOf(
    R.raw.lucide_license,
    R.raw.vico_license,
    R.raw.pele_license,
    R.raw.dompurify_license,
)

@Composable
private fun LicencesDialog(onDismiss: () -> Unit) {
    val resources = LocalResources.current
    val licenceText = remember {
        LICENCES.joinToString("\n\n") { id -> unwrapLines(resources.openRawResource(id).bufferedReader().use { it.readText() }) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.licences)) },
        text = {
            Text(
                licenceText,
                Modifier.verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall,
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
    )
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

/** Joins hard-wrapped lines into paragraphs so the dialog wraps text to its own width. */
internal fun unwrapLines(text: String): String =
    text.replace("\r\n", "\n").replace(Regex("(?<!\n)\n(?!\n)"), " ").trim()
