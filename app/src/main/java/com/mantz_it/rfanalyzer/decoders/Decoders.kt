package com.mantz_it.rfanalyzer.decoders

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * The running decoder: gets the raw samples from the Scheduler and collects what it decodes for
 * the Decoder tab. One decoder at a time.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
data class DecodedEntry(
    val key: Long,
    /** Ships, sensors and radio stations are updated in place under their id; messages have none. */
    val id: String?,
    val title: String,
    val text: String,
    val atMs: Long,
    val snr: Float?,
    val lat: Double?,
    val lon: Double?,
)

class DecodedPicture(val id: Int, val title: String, val atMs: Long, val bitmap: Bitmap, val rows: Int, val complete: Boolean)

enum class DecoderStatus { STOPPED, WAITING_FOR_RADIO, RUNNING, OUTSIDE_BAND, WRONG_SOURCE, FAILED }

data class DecoderState(
    val mode: DecoderMode? = null,
    val preset: DecoderPreset? = null,
    val status: DecoderStatus = DecoderStatus.STOPPED,
    val items: List<DecodedEntry> = emptyList(),
    val messages: List<DecodedEntry> = emptyList(),
    val text: String = "",
    val pictures: List<DecodedPicture> = emptyList(),
    /** E.g. "ultimo turno: 12 segnali". */
    val note: String = "",
    val received: Int = 0,
    val droppedSeconds: Float = 0f,
)

object Decoders {
    private const val TAG = "Decoders"
    private const val MAX_MESSAGES = 500
    private const val MAX_TEXT = 20_000
    private const val MAX_PICTURES = 6
    private const val POLL_MS = 250L
    private const val RETUNE_DELAY_MS = 600L
    private const val NO_SAMPLES_MS = 1_500L

    private class Running(var handle: Long, val frequency: Long, /** Makes picture numbers unique: every decoder counts from 1. */ val pictures: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(DecoderState())
    val state: StateFlow<DecoderState> = _state.asStateFlow()

    @Volatile private var running: Running? = null
    @Volatile private var lastSamplesMs = 0L
    @Volatile private var lastRate = 1
    @Volatile private var wrongSource = false
    private var pollJob: Job? = null
    private var retuneJob: Job? = null
    private val nextKey = AtomicLong()
    private var starts = 0

    @Synchronized
    fun start(mode: DecoderMode, preset: DecoderPreset, channel: Long) {
        val old = _state.value
        _state.value = if (old.mode == mode) old.copy(preset = preset, status = DecoderStatus.WAITING_FOR_RADIO, note = "")
            else DecoderState(mode, preset, DecoderStatus.WAITING_FOR_RADIO)
        launchNative(mode, preset, channel)
    }

    @Synchronized
    fun stop() {
        stopNative()
        _state.update { it.copy(status = DecoderStatus.STOPPED, note = "") }
    }

    /** Back to the list of decoders. */
    fun close() {
        stop()
        _state.value = DecoderState()
    }

    fun clear() {
        // a picture still coming in returns with its next line
        cleared = _state.value.pictures.firstOrNull { !it.complete } ?: cleared
        _state.update { it.copy(items = emptyList(), messages = emptyList(), text = "", pictures = emptyList(), received = 0) }
    }
    @Volatile private var cleared: DecodedPicture? = null

    /** The user moved the channel: a decoder that listens to it moves too, once it stands still. */
    @Synchronized
    fun onChannelChanged(channel: Long) {
        retuneJob?.cancel()
        retuneJob = scope.launch {
            delay(RETUNE_DELAY_MS)
            synchronized(this@Decoders) {
                val s = _state.value
                val r = running
                if (!isActive || s.mode == null || s.preset == null || r == null || s.mode.follow != Follow.CHANNEL) return@launch
                if (s.mode.decoderFrequency(channel) == r.frequency) return@launch
                if (s.text.isNotEmpty()) appendText("\n")
                // what one station said is wrong for the next
                if (s.mode == DecoderMode.RDS) _state.update { it.copy(items = emptyList()) }
                launchNative(s.mode, s.preset, channel)
            }
        }
    }

    /** Called by the Scheduler for every packet; [usable] is false for a source of another sample format. */
    fun feed(packet: ByteArray, length: Int, center: Long, rate: Int, usable: Boolean) {
        val r = running ?: return
        wrongSource = !usable
        lastSamplesMs = System.currentTimeMillis()
        lastRate = rate
        if (usable) synchronized(r) { if (r.handle != 0L) NativeDecoder.push(r.handle, packet, length, center, rate) }
    }

    private fun launchNative(mode: DecoderMode, preset: DecoderPreset, channel: Long) {
        stopNative()
        val frequency = mode.decoderFrequency(channel)
        val handle = try {
            NativeDecoder.start(mode.id, frequency, mode.width, preset.settings)
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "native decoders missing: $e")
            0L
        }
        if (handle == 0L) {
            _state.update { it.copy(status = DecoderStatus.FAILED) }
            return
        }
        Log.i(TAG, "start ${mode.id} on $frequency Hz ${preset.settings}")
        val r = Running(handle, frequency, ++starts * 100_000)
        lastSamplesMs = 0
        running = r
        pollJob = scope.launch {
            var condition = DecoderStatus.RUNNING
            while (isActive) {
                val (events, dropped) = synchronized(r) {
                    if (r.handle == 0L) return@launch
                    NativeDecoder.poll(r.handle) to NativeDecoder.dropped(r.handle)
                }
                try {
                    condition = handle(JSONArray(events), condition, r.pictures)
                } catch (e: Exception) {
                    Log.e(TAG, "event not understood", e)
                }
                val status = when {
                    condition == DecoderStatus.FAILED -> condition
                    System.currentTimeMillis() - lastSamplesMs > NO_SAMPLES_MS -> DecoderStatus.WAITING_FOR_RADIO
                    wrongSource -> DecoderStatus.WRONG_SOURCE
                    else -> condition
                }
                if (running === r) _state.update { it.copy(status = status, droppedSeconds = dropped.toFloat() / lastRate) }
                delay(POLL_MS)
            }
        }
    }

    private fun stopNative() {
        pollJob?.cancel()
        val r = running ?: return
        running = null
        val handle = synchronized(r) { r.handle.also { r.handle = 0 } }
        // waits for the decoder's thread: not on the caller's
        if (handle != 0L) scope.launch(Dispatchers.IO) { NativeDecoder.stop(handle) }
    }

    private fun appendText(s: String) = _state.update { it.copy(text = (it.text + s).takeLast(MAX_TEXT)) }

    /** Returns whether the decoder can work with what it gets, as far as [events] tell; else [before]. */
    private fun handle(events: JSONArray, before: DecoderStatus, pictures: Int): DecoderStatus {
        var condition = before
        for (i in 0 until events.length()) {
            val e = events.getJSONObject(i)
            when (e.getString("k")) {
                "ready" -> condition = DecoderStatus.RUNNING
                "warn", "error" -> {
                    Log.w(TAG, "${e.optString("code")}: ${e.optString("text")}")
                    when (e.optString("code")) {
                        "outside" -> condition = DecoderStatus.OUTSIDE_BAND
                        "failed" -> condition = DecoderStatus.FAILED
                        "" -> if (condition == DecoderStatus.OUTSIDE_BAND) condition = DecoderStatus.RUNNING
                        "partial" -> _state.update { it.copy(note = "non tutti i canali sono nella banda ricevuta") }
                        "unsupported" -> _state.update { it.copy(note = "formato d'immagine non supportato") }
                    }
                }
                "msg" -> entry(e, null).let { m ->
                    _state.update { it.copy(messages = (listOf(m) + it.messages).take(MAX_MESSAGES), received = it.received + 1) }
                }
                "item" -> entry(e, e.getString("id")).let { m ->
                    _state.update { s ->
                        val old = s.items.firstOrNull { it.id == m.id }
                        val now = if (old == null) m else m.copy(key = old.key)
                        s.copy(items = (listOf(now) + s.items.filter { it.id != m.id }).take(MAX_MESSAGES), received = s.received + 1)
                    }
                }
                "text" -> appendText(e.getString("text"))
                "slot" -> e.optInt("count").let { n ->
                    _state.update { it.copy(note = if (n == 1) "ultimo turno: 1 segnale" else "ultimo turno: $n segnali") }
                }
                "img" -> {
                    val w = e.getInt("w").coerceIn(1, 4_000)
                    val h = e.optInt("h").let { if (it <= 0) 1_000 else it.coerceAtMost(4_000) }
                    val p = DecodedPicture(pictures + e.getInt("id"), e.optString("title"), System.currentTimeMillis(), Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565), 0, false)
                    _state.update { it.copy(pictures = (listOf(p) + it.pictures).take(MAX_PICTURES), received = it.received + 1) }
                }
                "row" -> row(e, pictures)
                "img_end" -> (pictures + e.getInt("id")).let { id ->
                    _state.update { s -> s.copy(pictures = s.pictures.map { if (it.id == id) DecodedPicture(it.id, it.title, it.atMs, it.bitmap, it.rows, true) else it }) }
                }
            }
        }
        return condition
    }

    private fun entry(e: JSONObject, id: String?): DecodedEntry {
        fun number(key: String) = if (e.has(key)) e.optDouble(key).takeIf { it.isFinite() } else null
        // Our clock, not the event's: a message is shown when it was heard
        return DecodedEntry(nextKey.getAndIncrement(), id, e.optString("title"), e.optString("text"), System.currentTimeMillis(),
            number("snr")?.toFloat(), number("lat"), number("lon"))
    }

    private fun row(e: JSONObject, pictures: Int) {
        val id = pictures + e.getInt("id")
        val y = e.getInt("y")
        val gray = e.isNull("rgb")
        val data = Base64.decode(e.optString(if (gray) "gray" else "rgb"), Base64.DEFAULT)
        val p = _state.value.pictures.firstOrNull { it.id == id }
            ?: cleared?.takeIf { it.id == id }?.also { c -> cleared = null; _state.update { s -> s.copy(pictures = (listOf(c) + s.pictures).take(MAX_PICTURES)) } }
            ?: return
        val w = minOf(p.bitmap.width, if (gray) data.size else data.size / 3)
        if (w == 0 || y !in 0 until 4_000) return
        var bitmap = p.bitmap
        if (y >= bitmap.height) { // a weather chart's height is only known at its end
            val larger = Bitmap.createBitmap(bitmap.width, minOf(4_000, maxOf(y + 1, bitmap.height * 2)), Bitmap.Config.RGB_565)
            android.graphics.Canvas(larger).drawBitmap(bitmap, 0f, 0f, null)
            bitmap = larger
        }
        fun b(i: Int) = data[i].toInt() and 255
        val pixels = IntArray(w) { x ->
            if (gray) 0xFF000000.toInt() or b(x) * 0x010101
            else 0xFF000000.toInt() or (b(3 * x) shl 16) or (b(3 * x + 1) shl 8) or b(3 * x + 2)
        }
        bitmap.setPixels(pixels, 0, w, 0, y, w, 1)
        val now = DecodedPicture(p.id, p.title, p.atMs, bitmap, maxOf(p.rows, y + 1), false)
        _state.update { s -> s.copy(pictures = s.pictures.map { if (it.id == id) now else it }) }
    }
}
