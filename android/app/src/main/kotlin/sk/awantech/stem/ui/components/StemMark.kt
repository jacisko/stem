package sk.awantech.stem.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import sk.awantech.stem.R

/** The sparkle; decoration only, so it has no description. */
@Composable
fun StemMark(size: Dp) {
    Icon(
        painterResource(R.drawable.ic_sparkles),
        contentDescription = null,
        modifier = Modifier.size(size),
        tint = MaterialTheme.colorScheme.primary,
    )
}
