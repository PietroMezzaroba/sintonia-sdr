package com.mantz_it.rfanalyzer.ui.composable

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.mantz_it.rfanalyzer.ui.Night

/*
 * The pieces of the search and the decoder lists.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */

/** A list entry as a pill. With [selected] it takes that colour as a whole and the text turns dark. */
@Composable
fun PillRow(selected: Color?, onClickLabel: String?, onClick: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val container by animateColorAsState(selected ?: MaterialTheme.colorScheme.surfaceContainer, label = "row")
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(34.dp)).background(container)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick) else Modifier)
            .heightIn(min = 68.dp).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected != null) Night else MaterialTheme.colorScheme.onSurface) { content() }
    }
}

/** The cookie at the start of a [PillRow]: a number or an icon on the colour it stands for. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Cookie(container: Color, ink: Color, content: @Composable () -> Unit) {
    val shown by animateColorAsState(container, label = "cookie")
    Box(Modifier.size(56.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(shown), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides ink, content = content)
    }
}

/** One of several: the chosen one is white (black in the light theme) and round. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PickButton(label: String, selected: Boolean, onClick: () -> Unit) = ToggleButton(
    selected, { onClick() }, Modifier.height(48.dp),
    shapes = ToggleButtonShapes(RoundedCornerShape(16.dp), RoundedCornerShape(10.dp), RoundedCornerShape(24.dp)),
    colors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface,
        checkedContainerColor = MaterialTheme.colorScheme.primary, checkedContentColor = MaterialTheme.colorScheme.onPrimary,
    ),
) { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RoundButton(icon: ImageVector, label: String, container: Color, ink: Color, onClick: () -> Unit) = FilledIconButton(
    onClick, IconButtonDefaults.shapes(), Modifier.size(48.dp),
    colors = IconButtonDefaults.filledIconButtonColors(containerColor = container, contentColor = ink),
) { Icon(icon, label) }
