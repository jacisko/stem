package sk.awantech.stem.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.wire.Persona

/**
 * What is chosen for a new chat: who it talks to, and whether it is private. The former is Stem,
 * which is no persona, or one of [personas], and is not asked while there are none. A [personaId]
 * that is not listed marks no chip.
 */
@Composable
fun NewChatRow(
    personas: List<Persona>,
    personaId: String?,
    onPersona: (String?) -> Unit,
    isPrivate: Boolean,
    onPrivate: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .background(colors.surfaceContainer, MaterialTheme.shapes.medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (personas.isNotEmpty()) PersonaChips(personas, personaId, onPersona)
        PrivateSwitch(isPrivate, onPrivate)
    }
}

@Composable
private fun PersonaChips(personas: List<Persona>, personaId: String?, onPersona: (String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.talk_to),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillChip(stringResource(R.string.persona_stem), selected = personaId == null, onClick = { onPersona(null) })
            personas.forEach {
                PillChip(it.name, selected = personaId == it.id, onClick = { onPersona(it.id) })
            }
        }
    }
}

/** The whole row turns the switch, so that it is read out with its label and state. */
@Composable
private fun PrivateSwitch(on: Boolean, set: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = set),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_eye_off), contentDescription = null, Modifier.size(16.dp))
                Text(stringResource(R.string.private_chat_switch), style = MaterialTheme.typography.bodyLarge)
            }
            Text(
                stringResource(R.string.private_chat_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = on, onCheckedChange = null)
    }
}
