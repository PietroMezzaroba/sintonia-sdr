package com.mantz_it.rfanalyzer.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mantz_it.rfanalyzer.scan.BandPlan
import com.mantz_it.rfanalyzer.scan.Hit
import com.mantz_it.rfanalyzer.scan.HitClass
import com.mantz_it.rfanalyzer.scan.HitList
import com.mantz_it.rfanalyzer.scan.ScanBand
import com.mantz_it.rfanalyzer.scan.ScanState
import com.mantz_it.rfanalyzer.scan.ScanStatus
import com.mantz_it.rfanalyzer.scan.Scanner
import com.mantz_it.rfanalyzer.ui.Bad
import com.mantz_it.rfanalyzer.ui.Good
import com.mantz_it.rfanalyzer.ui.Night
import com.mantz_it.rfanalyzer.ui.Warn
import com.mantz_it.rfanalyzer.ui.composable.Cookie
import com.mantz_it.rfanalyzer.ui.composable.PickButton
import com.mantz_it.rfanalyzer.ui.composable.PillRow
import com.mantz_it.rfanalyzer.ui.composable.RoundButton
import com.mantz_it.rfanalyzer.ui.strengthColor
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * The search tab: choose a band, see who is there, tap to listen. [tuned]: the frequency being listened to.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
@Composable
fun ScanTabComposable(tuned: Long?, onStart: (ScanBand) -> Unit, onListen: (Hit) -> Unit, onDecode: (Hit) -> Unit) {
    val state by Scanner.state.collectAsState()
    var chosen by rememberSaveable { mutableStateOf(state.band ?: ScanBand.ALL) }
    var showInterference by rememberSaveable { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val stopped = state.status == ScanStatus.STOPPED || state.status == ScanStatus.WRONG_SOURCE
    val hits = if (state.band == chosen) state.hits else emptyList()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(if (stopped) Icons.Rounded.PlayArrow else Icons.Rounded.Stop, if (stopped) "Cerca" else "Ferma la ricerca",
                if (stopped) Good else Warn, Night) { if (stopped) onStart(chosen) else Scanner.stop() }
            ScanBand.entries.forEach { b -> PickButton(b.label, b == chosen) { chosen = b; onStart(b) } }
        }
        Row(Modifier.heightIn(min = 44.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusLine(state, chosen, hits.count { HitList.shown(it) && !HitList.foldedAway(it) }, Modifier.weight(1f))
            if (stopped && hits.isNotEmpty()) IconButton(onClick = { Scanner.clear(chosen) }) { Icon(Icons.Rounded.DeleteSweep, "Svuota la lista") }
        }
        // newest first, and nothing moves once there: what was caught stays where it is
        val list = hits.filter { HitList.shown(it) && !HitList.foldedAway(it) }.sortedByDescending { it.key }
        val folded = hits.filter { HitList.foldedAway(it) }.sortedBy { it.identity.frequency }
        val recent = maxOf(state.roundMs, 4_000L) + 2_000
        // The list keeps the row it shows in place, so a new one would come in unseen above it
        val scroll = rememberLazyListState()
        LaunchedEffect(list.firstOrNull()?.key) { if (scroll.firstVisibleItemIndex <= 1) scroll.animateScrollToItem(0) }
        LazyColumn(Modifier.fillMaxSize(), scroll, contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (list.isEmpty()) item("hint") {
                Text(
                    if (stopped) "${chosen.hint}.\nL'app cerca chi trasmette e ti dice che banda o canale è. Quello che trova resta in lista, il più nuovo in alto. Tocca un segnale per ascoltarlo."
                    else "Ancora niente. Chi parla a tratti può comparire dopo un po'.",
                    Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(list, key = { it.key }) { HitRow(it, now, now - it.lastMs < recent && !stopped, it.identity.frequency == tuned, onListen, onDecode, Modifier.animateItem()) }
            if (folded.isNotEmpty()) {
                item("interference") {
                    Row(
                        Modifier.fillMaxWidth().clip(CircleShape).clickable { showInterference = !showInterference }.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Righe fisse della chiavetta: ${folded.size}", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(if (showInterference) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (showInterference) "Nascondi" else "Mostra")
                    }
                }
                if (showInterference) items(folded, key = { it.key }) { HitRow(it, now, false, it.identity.frequency == tuned, onListen, onDecode, Modifier.animateItem()) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusLine(state: ScanState, chosen: ScanBand, found: Int, modifier: Modifier) {
    val status = if (state.band == chosen) state.status else ScanStatus.STOPPED
    val (color, text) = when (status) {
        ScanStatus.STOPPED -> null to "ferma"
        ScanStatus.WAITING_FOR_RADIO -> Warn to "radio ferma: attacca la chiavetta e premi play"
        ScanStatus.WRONG_SOURCE -> Bad to "funziona solo con chiavette RTL-SDR"
        ScanStatus.RUNNING -> Good to when {
            state.steps <= 1 -> "in ascolto continuo"
            state.roundMs > 0 -> "${mhz(state.frequency, 0)} MHz · giro ${state.round + 1}, uno ogni ${Math.round(state.roundMs / 1e3)} s"
            else -> "${mhz(state.frequency, 0)} MHz · primo giro"
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (status == ScanStatus.RUNNING) { LoadingIndicator(Modifier.size(28.dp), color = Good); Spacer(Modifier.width(8.dp)) }
        else if (color != null) { Box(Modifier.size(10.dp).background(color, CircleShape)); Spacer(Modifier.width(8.dp)) }
        if (found > 0) { Text("$found", style = MaterialTheme.typography.titleLarge); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

/** On the air: a full cookie in the colour of its strength. Gone: only the number keeps the colour. */
@Composable
private fun HitRow(hit: Hit, now: Long, onAir: Boolean, tuned: Boolean, onListen: (Hit) -> Unit, onDecode: (Hit) -> Unit, modifier: Modifier) {
    val id = hit.identity
    val color = if (hit.kind == HitClass.INTERFERENCE) MaterialTheme.colorScheme.outline else strengthColor(hit.snr)
    val (container, ink) = when {
        tuned -> Night to color
        onAir -> color to Night
        else -> MaterialTheme.colorScheme.surfaceContainerHigh to color
    }
    PillRow(if (tuned) color else null, "Ascolta", { onListen(hit) }, modifier) {
        Cookie(container, ink) { Text("%.0f".format(hit.snr), style = MaterialTheme.typography.titleLarge) }
        Column(Modifier.weight(1f)) {
            Text(hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(when (hit.kind) { HitClass.STEADY -> "sempre acceso"; HitClass.INTERFERENCE -> "probabile disturbo"; else -> if (onAir) "adesso" else ago(now - hit.lastMs) },
                    hit.detail, "largo ${BandPlan.width(hit.bandwidth)}".takeIf { "kHz" !in hit.detail }.orEmpty())
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = if (tuned) Night else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(mhz(id.frequency), Modifier.padding(end = if (id.decoder == null) 14.dp else 0.dp), style = MaterialTheme.typography.titleMedium)
        id.decoder?.let { (mode, _) -> IconButton(onClick = { onDecode(hit) }) { Icon(Icons.Rounded.Translate, "Decodifica ${mode.title}", tint = LocalContentColor.current) } }
    }
}
