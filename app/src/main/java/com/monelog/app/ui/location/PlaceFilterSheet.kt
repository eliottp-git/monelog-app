package com.monelog.app.ui.location

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.location.PlaceNode
import com.monelog.app.ui.theme.*

private fun PlaceNode.inside(): List<String> = children.flatMap { listOf(it.key) + it.inside() }

/** Taps [node], whose countries and regions around it are [above]. */
internal fun togglePlace(selected: Set<String>, node: PlaceNode, above: List<String>): Set<String> = when {
    // Inside something chosen as a whole: narrow it down to this one.
    above.any { it in selected } -> selected - above.toSet() + node.key
    node.key in selected -> selected - node.key
    else -> selected - node.inside().toSet() + node.key
}

/** Countries, with their regions and cities inside. Nothing chosen means anywhere. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceFilterSheet(tree: List<PlaceNode>, current: Set<String>, onDismiss: () -> Unit, onApply: (Set<String>) -> Unit) {
    var selected by remember { mutableStateOf(current) }
    var open by remember { mutableStateOf(tree.filter { n -> tree.count { it.children.isNotEmpty() } == 1 || n.inside().any { it in current } }.map { it.key }.toSet() +
        tree.flatMap { it.children }.filter { n -> n.inside().any { it in current } }.map { it.key }) }
    val done = { onApply(selected); onDismiss() }
    ModalBottomSheet(onDismissRequest = done, containerColor = Surface1, contentColor = Color(0xFFF2F2F7)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Places", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { selected = emptySet() }, enabled = selected.isNotEmpty()) { Text("Anywhere") }
            Spacer(Modifier.width(4.dp))
            Button(onClick = done) { Text("Done") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp)) {
            if (tree.isEmpty()) Text("No records here.", Modifier.padding(horizontal = 20.dp, vertical = 16.dp), color = Muted)
            @Composable
            fun rows(nodes: List<PlaceNode>, above: List<String>) {
                nodes.forEach { n ->
                    PlaceRow(n, above.size, when {
                        n.key in selected || above.any { it in selected } -> ToggleableState.On
                        n.inside().any { it in selected } -> ToggleableState.Indeterminate
                        else -> ToggleableState.Off
                    }, open = n.key in open, onOpen = { open = if (n.key in open) open - n.key else open + n.key }) { selected = togglePlace(selected, n, above) }
                    if (n.key in open) rows(n.children, above + n.key)
                }
            }
            rows(tree, emptyList())
        }
    }
}

@Composable
private fun PlaceRow(n: PlaceNode, depth: Int, state: ToggleableState, open: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().triStateToggleable(state, role = Role.Checkbox, onClick = onToggle).heightIn(min = 48.dp).padding(start = (20 + depth * 22).dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(n.name, Modifier.weight(1f, fill = false), fontWeight = if (depth == 0) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Text(n.count.toString(), color = Muted, fontSize = 13.sp)
            if (n.children.isNotEmpty()) IconButton(onClick = onOpen) { Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Hide places in ${n.name}" else "Show places in ${n.name}", tint = Muted) }
        }
        TriStateCheckbox(state, onClick = null, modifier = Modifier.padding(12.dp))
    }
}
