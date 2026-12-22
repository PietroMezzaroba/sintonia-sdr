package com.mantz_it.rfanalyzer.ui.composable

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mantz_it.rfanalyzer.ui.tabs.AnalyzerTabs

/** What the floating bar takes at the bottom, its margins included. */
val TAB_BAR_SPACE = 80.dp

private val FIRST = listOf(AnalyzerTabs.SCAN, AnalyzerTabs.DEMODULATION, AnalyzerTabs.SOURCE, AnalyzerTabs.DECODER, AnalyzerTabs.RECORDING)

/**
 * The floating bar with the tabs: the ones used while listening are always there, the others in the menu at its end.
 * [selected] is null while no tab is open.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
@Composable
fun TabBar(tabs: List<AnalyzerTabs>, selected: AnalyzerTabs?, onSelect: (AnalyzerTabs) -> Unit, modifier: Modifier = Modifier) {
    var more by remember { mutableStateOf(false) }
    val others = tabs - FIRST.toSet()
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 480.dp).fillMaxWidth().height(64.dp)
            .clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).pointerHitTestSink().padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FIRST.filter { it in tabs }.forEach { tab ->
            val on = tab == selected
            Slot(tab.icon, tab.displayName, on, if (on) Modifier else Modifier.weight(1f)) { onSelect(tab) }
        }
        val other = selected?.takeIf { it in others }
        Box(if (other != null) Modifier else Modifier.weight(1f)) {
            Slot(other?.icon ?: Icons.Rounded.MoreHoriz, other?.displayName ?: "Altre schede", other != null, if (other != null) Modifier else Modifier.fillMaxWidth()) { more = true }
            DropdownMenu(more, { more = false }, shape = RoundedCornerShape(28.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                others.forEach { tab ->
                    DropdownMenuItem(
                        text = { Text(tab.displayName, style = MaterialTheme.typography.titleMedium) },
                        leadingIcon = { Icon(tab.icon, null) },
                        onClick = { more = false; onSelect(tab) },
                        modifier = Modifier.height(56.dp).padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Slot(icon: ImageVector, label: String, on: Boolean, modifier: Modifier, click: () -> Unit) {
    val container by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.Transparent, label = "container")
    val ink by animateColorAsState(if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, label = "ink")
    Row(
        modifier.height(52.dp).clip(CircleShape).background(container).selectable(on, role = Role.Tab, onClick = click)
            .semantics { if (!on) contentDescription = label }.padding(horizontal = if (on) 16.dp else 0.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = ink)
        AnimatedVisibility(on) {
            Text(label, Modifier.padding(start = 8.dp), color = ink, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
        }
    }
}
