package sk.awantech.stem.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import sk.awantech.stem.core.net.ConnectionStatus

internal val RunningColor = Color(0xFF34A853)

/** Only a colour; the text beside it says the same in words. */
@Composable
fun ConnectionDot(status: ConnectionStatus) {
    val color = when (status) {
        ConnectionStatus.Live -> RunningColor
        ConnectionStatus.Connecting -> MaterialTheme.colorScheme.outline
        ConnectionStatus.Offline, ConnectionStatus.Unauthorized -> MaterialTheme.colorScheme.error
    }
    Box(Modifier.size(9.dp).background(color, CircleShape))
}
