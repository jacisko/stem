package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.compose.ComposerSettings
import sk.awantech.stem.core.compose.currentModel
import sk.awantech.stem.core.wire.ModelSummary

/** The models that match [query], by provider, both in the order the server lists them. */
internal fun modelGroups(models: List<ModelSummary>, query: String): List<Pair<String, List<ModelSummary>>> =
    models
        .filter { model ->
            listOf(model.displayName, model.id, model.providerName.orEmpty()).any { it.contains(query, ignoreCase = true) }
        }
        .groupBy { it.providerName.orEmpty() }
        .toList()

/** Below this window height, as in Material's compact height class, the sheet skips its half-open stop. */
private const val COMPACT_HEIGHT_DP = 480

/** The reasoning effort of the current model, and every model to pick from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(settings: ComposerSettings, onDismiss: () -> Unit) {
    val models by settings.models.collectAsStateWithLifecycle()
    val choices by settings.choices.collectAsStateWithLifecycle()
    val current = currentModel(choices, models)
    var query by rememberSaveable { mutableStateOf("") }
    // A phone held sideways has too little height for a half-open sheet to reach the models, so
    // there it opens fully, as an iPhone sheet fills the screen in compact height.
    val compactHeight = LocalConfiguration.current.screenHeightDp < COMPACT_HEIGHT_DP
    // Keyed on the height class: a half-open state saved in a tall window must not be restored
    // into a short one, where it is not an allowed value and the sheet state would throw.
    val sheet = key(compactHeight) {
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = if (compactHeight) setOf(SheetValue.Hidden, SheetValue.Expanded) else SheetValue.entries.toSet(),
        )
    }
    val scope = rememberCoroutineScope()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.model), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() } }) {
                Text(stringResource(R.string.done))
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.search_models)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                // The keyboard would cover a half-open sheet, so typing opens it fully, as an iPhone sheet grows.
                .onFocusChanged { if (it.isFocused) scope.launch { sheet.expand() } },
        )
        LazyColumn(Modifier.fillMaxWidth()) {
            if (current != null && current.supportedEfforts.isNotEmpty()) {
                item(key = "effort") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        SectionTitle(stringResource(R.string.reasoning_effort))
                        EffortPicker(current.supportedEfforts, shownEffort(choices, current), settings::setEffort)
                    }
                }
            }
            modelGroups(models, query).forEach { (provider, listed) ->
                item(key = "provider:$provider") { SectionTitle(provider, Modifier.padding(horizontal = 16.dp)) }
                items(listed, key = { "model:${it.id}" }) { model ->
                    ModelRow(model, selected = model.id == current?.id) { settings.pickModel(model.id) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EffortPicker(efforts: List<String>, picked: String?, pick: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        efforts.forEachIndexed { index, effort ->
            SegmentedButton(
                selected = effort == picked,
                onClick = { pick(effort) },
                shape = SegmentedButtonDefaults.itemShape(index, efforts.size),
                // The check mark would crowd out the labels.
                icon = {},
                label = { Text(effortLabel(effort), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun ModelRow(model: ModelSummary, selected: Boolean, pick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = pick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.displayName, style = MaterialTheme.typography.bodyLarge)
            model.description?.takeIf { it.isNotEmpty() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
