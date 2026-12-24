package sk.awantech.stem.ui.chat

import androidx.annotation.DrawableRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sk.awantech.stem.R
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.compose.ComposerSettings
import sk.awantech.stem.core.compose.currentModel
import sk.awantech.stem.core.wire.ModelSummary

/**
 * The model the next message goes with. It takes [choices] and [models] as values, so that
 * the caller observes them and is drawn again after a pick.
 */
@Composable
internal fun shownModel(settings: ComposerSettings, choices: ComposerChoices, models: List<ModelSummary>): ModelSummary? {
    val server by settings.serverSettings.collectAsStateWithLifecycle()
    return currentModel(choices, models, server?.defaults?.model)
}

/** The effort the next message goes with: the picked one if [model] offers it, else the model's own. */
internal fun shownEffort(choices: ComposerChoices, model: ModelSummary): String? =
    choices.effort?.takeIf { it in model.supportedEfforts } ?: model.defaultEffort

@Composable
internal fun effortLabel(effort: String): String = when (effort) {
    "off" -> stringResource(R.string.effort_off)
    "minimal" -> stringResource(R.string.effort_minimal)
    "low" -> stringResource(R.string.effort_low)
    "medium" -> stringResource(R.string.effort_medium)
    "high" -> stringResource(R.string.effort_high)
    "xhigh" -> stringResource(R.string.effort_xhigh)
    // One this app does not know yet, under the server's name for it.
    else -> effort.replaceFirstChar { it.uppercase() }
}

/**
 * The model chip, which opens the model sheet, and the Fast, Web and MDX switches.
 * [chatFormat] is the open chat's own format, which [setChatFormat] switches; while
 * there is none, the MDX switch sets the format of new chats.
 */
@Composable
fun ComposerControls(
    settings: ComposerSettings,
    busy: Boolean,
    chatFormat: String? = null,
    setChatFormat: (String) -> Unit = {},
) {
    val models by settings.models.collectAsStateWithLifecycle()
    val choices by settings.choices.collectAsStateWithLifecycle()
    val webSearch by settings.webSearch.collectAsStateWithLifecycle()
    val model = shownModel(settings, choices, models)
    var sheet by rememberSaveable { mutableStateOf(false) }

    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistChip(
            onClick = { sheet = true },
            enabled = !busy,
            label = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val effort = model?.takeIf { it.supportedEfforts.isNotEmpty() }?.let { shownEffort(choices, it) }
                    if (effort != null) {
                        Text(effortLabel(effort), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.effort_separator), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        model?.displayName ?: stringResource(R.string.model),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            trailingIcon = { ChipIcon(R.drawable.ic_chevron_down) },
            shape = CircleShape,
            colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = null,
        )
        if (model?.hasFast == true) {
            SwitchChip(R.string.fast, R.drawable.ic_zap, choices.fast, settings::setFast, enabled = !busy)
        }
        SwitchChip(R.string.web, R.drawable.ic_globe, webSearch, settings::setWebSearch)
        SwitchChip(
            R.string.mdx,
            icon = null,
            on = (chatFormat ?: choices.newChatFormat) == "mdx",
            set = { on ->
                val next = if (on) "mdx" else "md"
                if (chatFormat != null) setChatFormat(next) else settings.setNewChatFormat(next)
            },
            enabled = !busy,
        )
    }
    if (sheet) ModelSheet(settings, onDismiss = { sheet = false })
}

@Composable
private fun SwitchChip(
    label: Int,
    @DrawableRes icon: Int?,
    on: Boolean,
    set: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = on,
        onClick = { set(!on) },
        label = { Text(stringResource(label)) },
        enabled = enabled,
        leadingIcon = icon?.let { { ChipIcon(it) } },
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceVariant,
            labelColor = colors.onSurface,
            iconColor = colors.onSurface,
            selectedContainerColor = colors.primary,
            selectedLabelColor = colors.onPrimary,
            selectedLeadingIconColor = colors.onPrimary,
        ),
        border = null,
    )
}

@Composable
private fun ChipIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(14.dp))
}
