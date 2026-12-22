package com.mantz_it.rfanalyzer.ui.tabs

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import com.mantz_it.rfanalyzer.ui.Bad
import com.mantz_it.rfanalyzer.ui.Good
import com.mantz_it.rfanalyzer.ui.Night
import com.mantz_it.rfanalyzer.ui.Warn
import com.mantz_it.rfanalyzer.ui.composable.Cookie
import com.mantz_it.rfanalyzer.ui.composable.PickButton
import com.mantz_it.rfanalyzer.ui.composable.PillRow
import com.mantz_it.rfanalyzer.ui.composable.RoundButton
import com.mantz_it.rfanalyzer.ui.strengthScale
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Stop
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
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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
        DecoderGroup.AIRCRAFT -> Icons.Rounded.AirplanemodeActive
        DecoderGroup.SEA -> Icons.Rounded.DirectionsBoat
        DecoderGroup.HAM -> Icons.Rounded.Podcasts
        DecoderGroup.BROADCAST -> Icons.Rounded.Radio
        DecoderGroup.SENSORS -> Icons.Rounded.Sensors
    }

@Composable
private fun ModeList(onStart: (DecoderMode, DecoderPreset) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DecoderGroup.entries.forEachIndexed { i, group ->
            item(group.name) {
                Text(group.title, Modifier.padding(start = 8.dp, top = if (i == 0) 4.dp else 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge)
            }
            items(DecoderMode.entries.filter { it.group == group }, key = { it.name }) { mode ->
                PillRow(null, "Avvia ${mode.title}", { onStart(mode, mode.presets.first()) }) {
                    Cookie(group.color, Night) { Icon(group.icon, contentDescription = null) }
                    Column(Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(mode.title, style = MaterialTheme.typography.titleMedium)
                        Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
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
            IconButton(onClick = Decoders::close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Torna all'elenco") }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(mode.title, Modifier.weight(1f, fill = false).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (state.received > 0) Text("${state.received}", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleLarge, color = mode.group.color)
            }
            if (!empty) {
                IconButton(onClick = { copy(context, state) }) { Icon(Icons.Rounded.ContentCopy, "Copia tutto") }
                IconButton(onClick = Decoders::clear) { Icon(Icons.Rounded.DeleteSweep, "Svuota") }
            }
            RoundButton(if (stopped) Icons.Rounded.PlayArrow else Icons.Rounded.Stop, if (stopped) "Avvia" else "Ferma", if (stopped) Good else Warn, Night) {
                if (stopped) onStart(mode, preset) else Decoders.stop()
            }
        }
        StatusLine(state)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (mode.reversible) PickButton("Inverti", preset.reversed) { onStart(mode, preset.reversed(!preset.reversed)) }
            mode.presets.forEach { p -> PickButton(p.label, p.label == preset.label) { onStart(mode, p) } }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (empty) item("hint") {
                Text(
                    listOf(mode.description + ".", mode.hint).filter { it.isNotEmpty() }.joinToString("\n"),
                    Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusLine(state: DecoderState) {
    val (color, text) = when (state.status) {
        DecoderStatus.STOPPED -> null to "fermo"
        DecoderStatus.WAITING_FOR_RADIO -> Warn to "radio ferma: attacca la chiavetta e tocca la frequenza"
        DecoderStatus.RUNNING -> Good to "in ascolto"
        DecoderStatus.OUTSIDE_BAND -> Warn to "la radio è sintonizzata altrove: tocca la frequenza"
        DecoderStatus.WRONG_SOURCE -> Bad to "funziona solo con chiavette RTL-SDR"
        DecoderStatus.FAILED -> Bad to "si è fermato per un errore: riavvialo"
    }
    Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.status == DecoderStatus.RUNNING) { LoadingIndicator(Modifier.size(28.dp), color = Good); Spacer(Modifier.width(8.dp)) }
        else if (color != null) { Box(Modifier.size(10.dp).background(color, CircleShape)); Spacer(Modifier.width(8.dp)) }
        val lost = if (state.droppedSeconds >= 1f) "telefono in affanno: persi ${"%.0f".format(state.droppedSeconds)} s" else ""
        Text(
            listOf(text, state.note.takeIf { state.status == DecoderStatus.RUNNING }.orEmpty(), lost).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.ITALY)
private fun time(ms: Long) = timeFormat.format(Date(ms))

/** The colour of a signal's strength. The scales differ: FT8 and its relatives measure in 2.5 kHz. */
private fun snrColor(snr: Float, mode: DecoderMode): Color {
    val (low, high) = if (mode == DecoderMode.FT8 || mode == DecoderMode.FT4 || mode == DecoderMode.WSPR || mode == DecoderMode.JS8) -24f to 5f else 3f to 30f
    return strengthScale((snr - low) / (high - low))
}

@Composable
private fun Entry(e: DecodedEntry, mode: DecoderMode) {
    val context = LocalContext.current
    PillRow(null, null, null) {
        val snr = e.snr
        if (snr != null) Cookie(snrColor(snr, mode), Night) { Text("%.0f".format(snr), style = MaterialTheme.typography.titleLarge) }
        Column(Modifier.weight(1f).padding(start = if (snr == null) 16.dp else 0.dp, end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (e.title.isNotEmpty()) Text(e.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(time(e.atMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (e.text.isNotEmpty()) SelectionContainer { Text(e.text, style = MaterialTheme.typography.bodyMedium) }
        }
        if (e.lat != null && e.lon != null) IconButton(onClick = { openMap(context, e) }) { Icon(Icons.Rounded.Place, "Mostra sulla mappa") }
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
            if (p.rows > 0) IconButton(onClick = { save(context, p) }) { Icon(Icons.Rounded.Save, "Salva nella galleria") }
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
