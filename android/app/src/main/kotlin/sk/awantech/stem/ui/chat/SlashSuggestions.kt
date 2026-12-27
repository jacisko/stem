package sk.awantech.stem.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.compose.SlashCommand

/** The commands the typed `/` could become, each a row to tap. */
@Composable
fun SlashSuggestions(items: List<SlashCommand>, onPick: (SlashCommand) -> Unit) {
    if (items.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = colors.surfaceVariant) {
        Column {
            items.forEach { item ->
                val (icon, hint) = when (item) {
                    SlashCommand.Note -> R.drawable.ic_brain to R.string.slash_note_hint
                    SlashCommand.Learn -> R.drawable.ic_graduation_cap to R.string.slash_learn_hint
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(item) }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = colors.onSurface)
                    Text(item.command, fontFamily = FontFamily.Monospace, color = colors.onSurface)
                    Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}
