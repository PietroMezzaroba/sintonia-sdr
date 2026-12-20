package com.mantz_it.rfanalyzer.ui.tabs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.mantz_it.rfanalyzer.decoders.DecodedEntry
import com.mantz_it.rfanalyzer.decoders.DecodedPicture
import com.mantz_it.rfanalyzer.decoders.DecoderGroup
import com.mantz_it.rfanalyzer.decoders.DecoderMode
import com.mantz_it.rfanalyzer.decoders.DecoderPreset
import com.mantz_it.rfanalyzer.decoders.DecoderState
import com.mantz_it.rfanalyzer.decoders.DecoderStatus
import com.mantz_it.rfanalyzer.decoders.Decoders
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Decoder tab: the list of what can be decoded and, once one is chosen, what it receives.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
@Composable
fun DecoderTabComposable(onStart: (DecoderMode, DecoderPreset) -> Unit) {
    val state by Decoders.state.collectAsState()
    val mode = state.mode
    if (mode == null) ModeList(onStart) else Running(state, mode, onStart)
}

private val DecoderGroup.icon: ImageVector
    get() = when (this) {
        DecoderGroup.AIRCRAFT -> Icons.Filled.AirplanemodeActive
        DecoderGroup.SEA -> Icons.Filled.DirectionsBoat
        DecoderGroup.HAM -> Icons.Filled.Podcasts
        DecoderGroup.BROADCAST -> Icons.Filled.Radio
        DecoderGroup.SENSORS -> Icons.Filled.Sensors
    }

@Composable
private fun ModeList(onStart: (DecoderMode, DecoderPreset) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        DecoderGroup.entries.forEach { group ->
            item(group.name) {
                Row(Modifier.padding(start = 8.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(group.icon, contentDescription = null, tint = group.color, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(group.title, color = group.color, style = MaterialTheme.typography.titleSmall)
                }
            }
            items(DecoderMode.entries.filter { it.group == group }, key = { it.name }) { mode ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = "Avvia ${mode.title}") { onStart(mode, mode.presets.first()) }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                ) {
                    Text(mode.title, style = MaterialTheme.typography.titleMedium)
                    Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Running(state: DecoderState, mode: DecoderMode, onStart: (DecoderMode, DecoderPreset) -> Unit) {
    val context = LocalContext.current
    val preset = state.preset ?: mode.presets.first()
    val stopped = state.status == DecoderStatus.STOPPED
    val empty = state.received == 0 && state.text.isEmpty()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = Decoders::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Torna all'elenco") }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(mode.title, style = MaterialTheme.typography.titleMedium)
                    if (state.received > 0) Text("  ${state.received}", style = MaterialTheme.typography.titleMedium, color = mode.group.color)
                }
                StatusLine(state)
            }
            if (!empty) {
                IconButton(onClick = { copy(context, state) }) { Icon(Icons.Filled.ContentCopy, "Copia tutto") }
                IconButton(onClick = Decoders::clear) { Icon(Icons.Filled.DeleteSweep, "Svuota") }
            }
            IconButton(onClick = { if (stopped) onStart(mode, preset) else Decoders.stop() }) {
                if (stopped) Icon(Icons.Filled.PlayArrow, "Avvia") else Icon(Icons.Filled.Stop, "Ferma")
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (mode.reversible) FilterChip(
                selected = preset.reversed,
                onClick = { onStart(mode, preset.reversed(!preset.reversed)) },
                label = { Text("Inverti") },
            )
            mode.presets.forEach { p ->
                FilterChip(
                    selected = p.label == preset.label,
                    onClick = { onStart(mode, p) },
                    label = { Text(p.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = mode.group.color.copy(alpha = 0.25f), selectedLabelColor = MaterialTheme.colorScheme.onSurface),
                )
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            if (empty) item("hint") {
                Text(
                    listOf(mode.description + ".", mode.hint).filter { it.isNotEmpty() }.joinToString("\n"),
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(state.pictures, key = { "p${it.id}" }) { Picture(it) }
            if (state.text.isNotEmpty()) item("text") {
                SelectionContainer {
                    // the newest lines come first in everything else; here the end is what matters
                    Text(state.text.takeLast(4_000), Modifier.fillMaxWidth().padding(8.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(state.items, key = { "i${it.key}" }) { Entry(it, mode) }
            items(state.messages, key = { "m${it.key}" }) { Entry(it, mode) }
        }
    }
}

@Composable
private fun StatusLine(state: DecoderState) {
    val (color, text) = when (state.status) {
        DecoderStatus.STOPPED -> MaterialTheme.colorScheme.outline to "fermo"
        DecoderStatus.WAITING_FOR_RADIO -> Color(0xFFFFC145) to "radio ferma: attacca la chiavetta e tocca la frequenza"
        DecoderStatus.RUNNING -> Color(0xFF6FD66F) to "in ascolto"
        DecoderStatus.OUTSIDE_BAND -> Color(0xFFFF8A4C) to "la radio è sintonizzata altrove: tocca la frequenza"
        DecoderStatus.WRONG_SOURCE -> Color(0xFFFF6B6B) to "funziona solo con chiavette RTL-SDR"
        DecoderStatus.FAILED -> Color(0xFFFF6B6B) to "si è fermato per un errore: riavvialo"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        val lost = if (state.droppedSeconds >= 1f) "telefono in affanno: persi ${"%.0f".format(state.droppedSeconds)} s" else ""
        Text(
            listOf(text, state.note.takeIf { state.status == DecoderStatus.RUNNING }.orEmpty(), lost).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.ITALY)
private fun time(ms: Long) = timeFormat.format(Date(ms))

/** Red for a signal at the edge, green for a strong one. The scales differ: FT8 and its relatives measure in 2.5 kHz. */
private fun snrColor(snr: Float, mode: DecoderMode): Color {
    val (low, high) = if (mode == DecoderMode.FT8 || mode == DecoderMode.FT4 || mode == DecoderMode.WSPR || mode == DecoderMode.JS8) -24f to 5f else 3f to 30f
    val x = ((snr - low) / (high - low)).coerceIn(0f, 1f)
    val red = Color(0xFFFF6B6B); val yellow = Color(0xFFFFD34D); val green = Color(0xFF6FD66F)
    return if (x < 0.5f) lerp(red, yellow, x * 2) else lerp(yellow, green, x * 2 - 1)
}

@Composable
private fun Entry(e: DecodedEntry, mode: DecoderMode) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row {
                if (e.title.isNotEmpty()) {
                    Text(e.title, Modifier.weight(1f, fill = false), color = mode.group.color, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                }
                Text(time(e.atMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
                e.snr?.let {
                    Spacer(Modifier.width(8.dp))
                    Text("${"%.0f".format(it)} dB", style = MaterialTheme.typography.bodySmall, color = snrColor(it, mode), modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
            if (e.text.isNotEmpty()) SelectionContainer { Text(e.text, style = MaterialTheme.typography.bodyMedium) }
        }
        if (e.lat != null && e.lon != null) IconButton(onClick = { openMap(context, e) }) {
            Icon(Icons.Filled.Place, "Mostra sulla mappa", tint = mode.group.color)
        }
    }
}

@Composable
private fun Picture(p: DecodedPicture) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOf(p.title, time(p.atMs), if (p.complete) "completa" else "in arrivo: ${p.rows} righe").filter { it.isNotEmpty() }.joinToString(" · "),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            )
            if (p.rows > 0) IconButton(onClick = { save(context, p) }) { Icon(Icons.Filled.Save, "Salva nella galleria") }
        }
        if (p.rows > 0) {
            // a new painter for every row: the bitmap itself stays the same object
            val painter = remember(p) { BitmapPainter(p.bitmap.asImageBitmap(), IntOffset.Zero, IntSize(p.bitmap.width, p.rows), FilterQuality.Medium) }
            Image(painter, "Immagine ricevuta", Modifier.fillMaxWidth().aspectRatio(p.bitmap.width.toFloat() / p.rows), contentScale = ContentScale.FillBounds)
        }
    }
}

private fun openMap(context: Context, e: DecodedEntry) {
    val name = android.net.Uri.encode(e.title.ifEmpty { "Segnale" })
    val intent = Intent(Intent.ACTION_VIEW, String.format(Locale.ROOT, "geo:%.5f,%.5f?q=%.5f,%.5f(%s)", e.lat, e.lon, e.lat, e.lon, name).toUri())
    try { context.startActivity(intent) } catch (_: Exception) { toast(context, "Nessuna app di mappe installata") }
}

private fun copy(context: Context, s: DecoderState) {
    val lines = (s.items + s.messages).map { e ->
        listOf(time(e.atMs), e.title, e.text, e.snr?.let { "%.0f dB".format(it) }.orEmpty()).filter { it.isNotEmpty() }.joinToString("  ")
    }
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText(s.mode?.title, (lines + s.text).filter { it.isNotEmpty() }.joinToString("\n")))
}

private fun save(context: Context, p: DecodedPicture) {
    val name = "sintonia_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date(p.atMs)) + ".png"
    val ok = try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (android.os.Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Sintonia")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        uri != null && context.contentResolver.openOutputStream(uri)?.use {
            Bitmap.createBitmap(p.bitmap, 0, 0, p.bitmap.width, p.rows).compress(Bitmap.CompressFormat.PNG, 100, it)
        } == true
    } catch (_: Exception) { false }
    toast(context, if (ok) "Salvata in Immagini/Sintonia" else "Non sono riuscito a salvarla")
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
