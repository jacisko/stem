package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.core.mdx.ReplyNode
import sk.awantech.stem.ui.theme.LocalStemColors

// Callout, Steps, Tabs and Collapsible: the components whose content is prose. Their children are
// drawn with the reply's own context, so a form inside one is answered as anywhere else.

@Composable
internal fun MdxCallout(spec: ComponentSpec.Callout, context: ReplyContext) {
    val tint = LocalStemColors.current.callout(spec.type)
    val icon = when (spec.type) {
        "warn" -> R.drawable.ic_alert
        "success" -> R.drawable.ic_check
        "danger" -> R.drawable.ic_x
        else -> R.drawable.ic_info
    }
    val edge = tint.edge.copy(alpha = 0.7f)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(tint.fill)
            .drawBehind { drawRect(edge, size = Size(3.dp.toPx(), size.height)) }
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.padding(top = 2.dp).size(18.dp), tint = tint.edge)
        ReplyView(spec.children, context, spacing = 8.dp)
    }
}

@Composable
internal fun MdxSteps(spec: ComponentSpec.Steps, context: ReplyContext) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        var number = 0
        spec.children.forEach { node ->
            val step = ((node as? ReplyNode.Component)?.spec as? ComponentSpec.Children)?.takeIf { it.name == "Step" }
            if (step == null) {
                ReplyView(listOf(node), context)
            } else {
                number++
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StepNumber(number)
                    ReplyView(step.children, context, spacing = 8.dp)
                }
            }
        }
    }
}

@Composable
private fun StepNumber(n: Int) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(24.dp).background(color.copy(alpha = 0.14f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("$n", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = color)
    }
}

@Composable
internal fun MdxTabs(spec: ComponentSpec.Tabs, context: ReplyContext) {
    val tabs = spec.tabs
    // Saved with the row, so the open tab survives scrolling away and a rotation.
    var active by rememberSaveable { mutableIntStateOf(0) }
    val current = minOf(active, tabs.size - 1)
    @Composable
    fun label(i: Int) = tabs[i].label ?: stringResource(R.string.tab_number, i + 1)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (tabs.size <= 3) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                tabs.indices.forEach { i ->
                    SegmentedButton(
                        selected = i == current,
                        onClick = { active = i },
                        shape = SegmentedButtonDefaults.itemShape(i, tabs.size),
                        icon = {},
                    ) { Text(label(i), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.indices.forEach { i ->
                    FilterChip(selected = i == current, onClick = { active = i }, label = { Text(label(i)) })
                }
            }
        }
        key(current) { ReplyView(tabs[current].children, context) }
    }
}

@Composable
internal fun MdxCollapsible(spec: ComponentSpec.Collapsible, context: ReplyContext) {
    var open by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (open) R.string.expanded else R.string.collapsed)
    Column(Modifier.card()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = state },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                spec.title ?: stringResource(R.string.collapsible_details),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painterResource(if (open) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down),
                null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) Box(Modifier.padding(top = 8.dp)) { ReplyView(spec.children, context) }
    }
}
