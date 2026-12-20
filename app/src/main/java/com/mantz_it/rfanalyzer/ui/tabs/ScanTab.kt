package com.mantz_it.rfanalyzer.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mantz_it.rfanalyzer.scan.BandPlan
import com.mantz_it.rfanalyzer.scan.Hit
import com.mantz_it.rfanalyzer.scan.HitClass
import com.mantz_it.rfanalyzer.scan.HitList
import com.mantz_it.rfanalyzer.scan.ScanBand
import com.mantz_it.rfanalyzer.scan.Shape
import com.mantz_it.rfanalyzer.scan.ScanState
import com.mantz_it.rfanalyzer.scan.ScanStatus
import com.mantz_it.rfanalyzer.scan.Scanner
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * The search tab: choose a band, see who is there, tap to listen.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
@Composable
fun ScanTabComposable(onStart: (ScanBand) -> Unit, onListen: (Hit) -> Unit, onDecode: (Hit) -> Unit) {
    val state by Scanner.state.collectAsState()
    var chosen by rememberSaveable { mutableStateOf(state.band ?: ScanBand.ALL) }
    var showInterference by rememberSaveable { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val stopped = state.status == ScanStatus.STOPPED || state.status == ScanStatus.WRONG_SOURCE
    val hits = if (state.band == chosen) state.hits else emptyList()

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(hits.count { HitList.shown(it) && !HitList.foldedAway(it) }.let { if (it == 0) chosen.label else "${chosen.label}  $it" }, style = MaterialTheme.typography.titleMedium)
                StatusLine(state, chosen)
            }
            if (stopped && hits.isNotEmpty()) IconButton(onClick = { Scanner.clear(chosen) }) { Icon(Icons.Filled.DeleteSweep, "Svuota la lista") }
            IconButton(onClick = { if (stopped) onStart(chosen) else Scanner.stop() }) {
                if (stopped) Icon(Icons.Filled.PlayArrow, "Cerca") else Icon(Icons.Filled.Stop, "Ferma la ricerca")
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ScanBand.entries.forEach { b ->
                FilterChip(
                    selected = b == chosen,
                    onClick = { chosen = b; onStart(b) },
                    label = { Text(b.label) },
                    colors = FilterChipDefaults.filterChipColors(selectedLabelColor = MaterialTheme.colorScheme.onSurface),
                )
            }
        }
        HorizontalDivider()
        // newest first, and nothing moves once there: what was caught stays where it is
        val list = hits.filter { HitList.shown(it) && !HitList.foldedAway(it) }.sortedByDescending { it.key }
        val folded = hits.filter { HitList.foldedAway(it) }.sortedBy { it.identity.frequency }
        val recent = maxOf(state.roundMs, 4_000L) + 2_000
        LazyColumn(Modifier.fillMaxSize()) {
            if (list.isEmpty()) item("hint") {
                Text(
                    if (stopped) "${chosen.hint}.\nL'app cerca chi trasmette e ti dice che banda o canale è. Quello che trova resta in lista, il più nuovo in alto. Tocca un segnale per ascoltarlo."
                    else "Ancora niente. Chi parla a tratti può comparire dopo un po'.",
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(list, key = { it.key }) { HitRow(it, now, now - it.lastMs < recent && !stopped, onListen, onDecode) }
            if (folded.isNotEmpty()) {
                item("interference") {
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { showInterference = !showInterference }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Righe fisse della chiavetta: ${folded.size}", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(if (showInterference) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (showInterference) "Nascondi" else "Mostra")
                    }
                }
                if (showInterference) items(folded, key = { it.key }) { HitRow(it, now, false, onListen, onDecode) }
            }
        }
    }
}

@Composable
private fun StatusLine(state: ScanState, chosen: ScanBand) {
    val here = state.band == chosen
    val (color, text) = when (if (here) state.status else ScanStatus.STOPPED) {
        ScanStatus.STOPPED -> MaterialTheme.colorScheme.outline to "ferma"
        ScanStatus.WAITING_FOR_RADIO -> Color(0xFFFFC145) to "radio ferma: attacca la chiavetta e premi play"
        ScanStatus.WRONG_SOURCE -> Color(0xFFFF6B6B) to "funziona solo con chiavette RTL-SDR"
        ScanStatus.RUNNING -> Color(0xFF6FD66F) to when {
            state.steps <= 1 -> "in ascolto continuo"
            state.roundMs > 0 -> "${mhz(state.frequency, 0)} MHz · giro ${state.round + 1}, uno ogni ${Math.round(state.roundMs / 1e3)} s"
            else -> "${mhz(state.frequency, 0)} MHz · primo giro"
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun mhz(f: Long, digits: Int) = String.format(Locale.ITALY, "%.${digits}f", f / 1e6)

/** 446,00625 but 121,500: as many digits as the channel needs, three at least. */
private fun mhz(f: Long) = mhz(f, 5).let { if (it.endsWith("00")) it.dropLast(2) else if (it.endsWith("0")) it.dropLast(1) else it }

private fun ago(ms: Long) = when {
    ms < 3_000 -> "adesso"
    ms < 60_000 -> "${ms / 1_000} s fa"
    else -> "${ms / 60_000} min fa"
}

private fun strength(snr: Float): Color {
    val x = ((snr - 9f) / 25f).coerceIn(0f, 1f)
    val red = Color(0xFFFF6B6B); val yellow = Color(0xFFFFD34D); val green = Color(0xFF6FD66F)
    return if (x < 0.5f) lerp(red, yellow, x * 2) else lerp(yellow, green, x * 2 - 1)
}

@Composable
private fun HitRow(hit: Hit, now: Long, onAir: Boolean, onListen: (Hit) -> Unit, onDecode: (Hit) -> Unit) {
    val id = hit.identity
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Ascolta") { onListen(hit) }.heightIn(min = 56.dp).padding(start = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(((hit.snr - 5f) / 35f).coerceIn(0.1f, 1f)).background(strength(hit.snr)))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val noise = hit.kind == HitClass.INTERFERENCE
                Text(hit.title, Modifier.weight(1f, fill = false), color = if (noise) MaterialTheme.colorScheme.outline else if (hit.shape != Shape.UNKNOWN) Color(0xFFFFB86B) else id.kind.color, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                if (onAir) { Box(Modifier.size(7.dp).background(Color(0xFF6FD66F), CircleShape)); Spacer(Modifier.width(6.dp)) }
                Text("${"%.0f".format(hit.snr)} dB", style = MaterialTheme.typography.bodySmall, color = strength(hit.snr))
            }
            Text(
                listOf("${mhz(id.frequency)} MHz",
                    when (hit.kind) { HitClass.STEADY -> "sempre acceso"; HitClass.INTERFERENCE -> "probabile disturbo"; else -> if (onAir) "adesso" else ago(now - hit.lastMs) },
                    hit.detail, "largo ${BandPlan.width(hit.bandwidth)}".takeIf { "kHz" !in hit.detail }.orEmpty())
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        id.decoder?.let { (mode, _) -> IconButton(onClick = { onDecode(hit) }) { Icon(Icons.Filled.Translate, "Decodifica ${mode.title}", tint = mode.group.color) } }
    }
}
