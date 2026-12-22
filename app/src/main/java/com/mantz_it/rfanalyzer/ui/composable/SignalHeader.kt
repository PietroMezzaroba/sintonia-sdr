package com.mantz_it.rfanalyzer.ui.composable

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mantz_it.rfanalyzer.database.AppStateRepository
import com.mantz_it.rfanalyzer.scan.BandPlan
import com.mantz_it.rfanalyzer.scan.ScanStatus
import com.mantz_it.rfanalyzer.scan.Scanner
import com.mantz_it.rfanalyzer.ui.FigureStyle
import com.mantz_it.rfanalyzer.ui.Quiet
import com.mantz_it.rfanalyzer.ui.Raised
import com.mantz_it.rfanalyzer.ui.strengthColor
import com.mantz_it.rfanalyzer.ui.tabs.DemodulationMode
import java.util.Locale

/** The meter's right end, in dB above the noise. */
private const val METER_DB = 40f

/**
 * What the radio is on: the name of the place, the frequency as big as it fits and how strong it is, all in the
 * colour of the signal's strength. Always on black, like the spectrum below it.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
@Composable
fun SignalHeader(state: AppStateRepository, compact: Boolean, modifier: Modifier = Modifier) {
    val running by state.analyzerRunning.stateFlow.collectAsState()
    val listening by state.demodulationEnabled.stateFlow.collectAsState()
    val channel by state.channelFrequency.stateFlow.collectAsState()
    val center by state.sourceFrequency.stateFlow.collectAsState()
    val rate by state.sourceSampleRate.stateFlow.collectAsState()
    val width by state.channelWidth.stateFlow.collectAsState()
    val mode by state.demodulationMode.stateFlow.collectAsState()
    val source by state.sourceName.stateFlow.collectAsState()
    val snr by state.channelSnr.stateFlow.collectAsState()
    val open by state.squelchSatisfied.stateFlow.collectAsState()
    val squelched by state.effectiveSquelchEnabled.stateFlow.collectAsState()
    val scan by Scanner.state.collectAsState()
    val margin by state.effectiveSquelchMargin.stateFlow.collectAsState()

    val measured = running && listening && !snr.isNaN()
    val smooth by animateFloatAsState(if (measured) snr.coerceAtLeast(0f) else 0f, label = "snr")
    val color by animateColorAsState(if (!running) Quiet else if (measured) strengthColor(snr) else Color.White, label = "strength")
    val frequency = if (listening) channel else center
    val name = when {
        scan.status == ScanStatus.RUNNING -> "Cerco: ${scan.band?.label.orEmpty()}"
        listening -> remember(channel, width) { BandPlan.identify(channel, width).title }
        else -> "Solo spettro"
    }
    val how = listOf(
        if (compact) "" else "MHz",
        if (listening) "${modeName(mode)}, largo ${BandPlan.width(width)}" else "largo " + String.format(Locale.ITALY, "%.1f MHz", rate / 1e6),
        if (!running) "radio ferma" else if (listening && !open) "silenziato" else source,
    ).filter { it.isNotEmpty() }.joinToString(" · ")
    val level = if (measured) String.format(Locale.ITALY, "%.0f dB", smooth) else ""

    Column(modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 6.dp, bottom = 10.dp)) {
        if (compact) Row(verticalAlignment = Alignment.CenterVertically) {
            Frequency(frequency, color, 56, Modifier.width(196.dp).height(52.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) { Name(name); How(how) }
            Text(level, color = color, style = MaterialTheme.typography.titleLarge)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Name(name, Modifier.weight(1f))
                Text(level, color = color, style = MaterialTheme.typography.titleLarge)
            }
            Frequency(frequency, color, 130, Modifier.fillMaxWidth().height(106.dp))
            How(how)
        }
        Spacer(Modifier.height(8.dp))
        Meter(smooth, color, if (squelched && listening) margin else null)
    }
}

@Composable
private fun Name(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun How(text: String) =
    Text(text, color = Quiet, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** "145,700" as big as it fits; the hertz beside it have a place of their own, so tuning doesn't change the size. */
@Composable
private fun Frequency(hz: Long, color: Color, largest: Int, modifier: Modifier) {
    val main = String.format(Locale.ITALY, "%d,%03d", hz / 1_000_000, hz / 1_000 % 1_000)
    val rest = hz % 1_000
    Row(
        modifier.clearAndSetSemantics { contentDescription = "$main MHz" + if (rest > 0) " e $rest hertz" else "" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            Text(main, color = color, style = FigureStyle, maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = largest.sp, stepSize = 1.sp))
        }
        Text(if (rest > 0) "%03d".format(rest) else "", Modifier.width(if (largest > 60) 46.dp else 28.dp), color = color,
            style = FigureStyle.copy(fontSize = if (largest > 60) 30.sp else 20.sp), maxLines = 1, softWrap = false)
    }
}

/** How far the signal stands above the noise, and where the squelch opens. */
@Composable
private fun Meter(snr: Float, color: Color, squelch: Float?) = Canvas(Modifier.fillMaxWidth().height(12.dp)) {
    val h = 6.dp.toPx()
    val y = (size.height - h) / 2
    val round = CornerRadius(h / 2)
    drawRoundRect(Raised, Offset(0f, y), Size(size.width, h), round)
    val w = (snr / METER_DB).coerceIn(0f, 1f) * size.width
    if (w > h) drawRoundRect(color, Offset(0f, y), Size(w, h), round)
    if (squelch != null) {
        val x = (squelch / METER_DB).coerceIn(0f, 1f) * (size.width - 3.dp.toPx())
        drawRoundRect(Color.White, Offset(x, 0f), Size(3.dp.toPx(), size.height), CornerRadius(1.5.dp.toPx()))
    }
}

private fun modeName(mode: DemodulationMode) = when (mode) {
    DemodulationMode.NFM -> "FM stretta"
    DemodulationMode.WFM -> "FM larga"
    else -> mode.displayName
}
