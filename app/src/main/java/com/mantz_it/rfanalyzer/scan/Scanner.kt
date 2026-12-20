package com.mantz_it.rfanalyzer.scan

import android.util.Log
import com.mantz_it.rfanalyzer.database.AppStateRepository
import com.mantz_it.rfanalyzer.database.AppStateRepository.MutableState
import com.mantz_it.rfanalyzer.ui.tabs.DemodulationMode
import com.mantz_it.rfanalyzer.ui.tabs.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Goes round a band, or listens to a narrow one without moving, and collects the signals found.
 * While it runs it steers the radio's frequency and gain; afterwards the radio is as before.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
enum class ScanStatus { STOPPED, WAITING_FOR_RADIO, RUNNING, WRONG_SOURCE }

/** ACTIVE: comes and goes, somebody is talking. STEADY: always there. INTERFERENCE: made by the dongle or by electronics nearby. */
enum class HitClass { ACTIVE, STEADY, INTERFERENCE }

data class Hit(
    val key: Long,
    val identity: Identity,
    val bandwidth: Int,
    val snr: Float,
    val bestSnr: Float,
    val firstMs: Long,
    val lastMs: Long,
    /** How often it was there, of how often the radio looked since it was first seen. */
    val seen: Int,
    val looks: Int,
    val kind: HitClass,
    /** The gain it was heard with, in tenths of a dB. */
    val gain: Int,
    /** What its samples say it is, by the looks that could tell (SignalShape). */
    val shape: Shape = Shape.UNKNOWN,
) {
    val title get() = if (shape == Shape.UNKNOWN) identity.title else shape.title
    val detail get() = if (shape == Shape.UNKNOWN) identity.detail else listOf(identity.title, shape.detail).joinToString(" · ")
}

data class ScanState(
    val band: ScanBand? = null,
    val status: ScanStatus = ScanStatus.STOPPED,
    val hits: List<Hit> = emptyList(),
    val frequency: Long = 0,
    val round: Int = 0,
    val roundMs: Long = 0,
    val steps: Int = 0,
)

/** What has been found so far. No Android in here: tested in TestHitList. */
class HitList {
    private class Entry(var hit: Hit, /** As measured, not moved to the raster. */ var measured: Long, val step: Int, val looksBefore: Int) {
        val votes = IntArray(Shape.entries.size)
        fun vote(s: FoundSignal) {
            if (!SignalShape.worthLooking(s)) return
            votes[s.shape.ordinal]++
            // the kind most looks agree on; at least two, and at least 40 % of the looks that could tell
            val tellers = votes.sum()
            val best = Shape.entries.filter { it != Shape.UNKNOWN }.maxBy { votes[it.ordinal] }
            val shape = if (votes[best.ordinal] >= 2 && votes[best.ordinal] * 5 >= tellers * 2) best else Shape.UNKNOWN
            if (shape != hit.shape) hit = hit.copy(shape = shape)
        }
    }
    private val entries = ArrayList<Entry>()
    private val looks = HashMap<Int, Int>()
    private var nextKey = 0L

    fun hits(): List<Hit> = entries.map { it.hit }

    fun add(step: Int, signals: List<FoundSignal>, gain: Int, now: Long): List<Hit> {
        val look = (looks[step] ?: 0) + 1
        looks[step] = look
        val matched = HashSet<Entry>()
        for (s in signals.sortedByDescending { it.snr }) {
            val id = BandPlan.identify(s.frequency, s.bandwidth, s.lora)
            val old = entries.filter { it !in matched && abs(it.measured - s.frequency) <= max(4_000, max(it.hit.bandwidth, s.bandwidth) * 3 / 4) }
                .minByOrNull { abs(it.measured - s.frequency) }
            if (old != null) {
                val h = old.hit
                // the strongest look knows best what and where it is
                val better = s.snr > h.bestSnr + 1f
                old.hit = h.copy(identity = if (better) id else h.identity, bandwidth = if (better) s.bandwidth else h.bandwidth, snr = s.snr, bestSnr = max(s.snr, h.bestSnr),
                    lastMs = now, seen = h.seen + if (old.step == step) 1 else 0, gain = gain)
                if (better) old.measured = s.frequency
                old.vote(s)
                matched += old
            } else if (entries.none { it in matched && abs(it.hit.identity.frequency - id.frequency) < 4_000 }) {
                Entry(Hit(nextKey++, id, s.bandwidth, s.snr, s.snr, now, now, 1, 1, HitClass.ACTIVE, gain), s.frequency, step, look - 1).let { it.vote(s); entries += it; matched += it }
            }
        }
        for (e in entries) if (e.step == step) e.hit = e.hit.copy(looks = look - e.looksBefore)
        // a single faint look is most likely noise
        // a single faint look is most likely noise; it was never shown (see shown)
        entries.removeAll { !shown(it.hit) && it.hit.looks > 3 }
        while (entries.size > MAX_HITS) entries.remove(entries.filter { !shown(it.hit) }.minByOrNull { it.hit.lastMs } ?: entries.minBy { it.hit.lastMs })
        classify(now)
        return entries.map { it.hit }
    }

    private fun classify(now: Long) {
        fun steady(h: Hit) = h.looks >= 5 && now - h.firstMs >= 8_000 && h.seen >= 0.85 * h.looks
        val steady = entries.filter { steady(it.hit) }
        val comb = comb(steady.map { it.hit.identity.frequency }.sorted())
        for (e in entries) {
            val h = e.hit
            val kind = when {
                // what is there from the first look on needn't wait to be told apart
                h.bandwidth < 4_000 && h.seen == h.looks && h.identity.kind != SignalKind.AIR && fromTheDongle(h.identity.frequency) -> HitClass.INTERFERENCE
                !steady(h) -> HitClass.ACTIVE
                h.identity.kind == SignalKind.BROADCAST -> HitClass.STEADY
                h.bandwidth < 4_000 && fromTheDongle(h.identity.frequency) || h.identity.frequency in comb -> HitClass.INTERFERENCE
                else -> HitClass.STEADY
            }
            if (kind != h.kind) e.hit = h.copy(kind = kind)
        }
    }

    companion object {
        private const val MAX_HITS = 1_000

        /** What the list shows: once shown, a signal stays there until the list is cleared. */
        fun shown(h: Hit) = h.bestSnr >= 12f || h.seen >= 2

        /** The dongle's own lines, told apart at first sight: they go to the folded part of the list, not among the signals. */
        fun foldedAway(h: Hit) = h.kind == HitClass.INTERFERENCE && h.bandwidth < 4_000 && h.seen == h.looks && fromTheDongle(h.identity.frequency)
        private const val COMB_TEETH = 6

        /** The dongle's clock (28.8 MHz) and sample rate leak in at multiples of 2.4 MHz. */
        internal fun fromTheDongle(f: Long) = Math.floorMod(f + 1_200_000, 2_400_000L).let { abs(it - 1_200_000) } < 3_000

        /** Power supplies and displays make lines at equal distances; stations don't stand like that. */
        internal fun comb(sorted: List<Long>): Set<Long> {
            val result = HashSet<Long>()
            for (i in sorted.indices) for (j in i + 1 until sorted.size) {
                val spacing = sorted[j] - sorted[i]
                if (spacing < 150_000) continue
                if (spacing > 1_500_000) break
                val teeth = arrayListOf(sorted[i], sorted[j])
                while (true) {
                    val expected = teeth.last() + (teeth.last() - teeth.first()) / (teeth.size - 1)
                    teeth += sorted.filter { abs(it - expected) <= 16_000 }.minByOrNull { abs(it - expected) } ?: break
                }
                // and what stands close to a tooth belongs to it
                if (teeth.size >= COMB_TEETH) result += sorted.filter { f -> teeth.any { abs(it - f) <= 45_000 } }
            }
            return result
        }
    }
}

object Scanner {
    private const val TAG = "Scanner"
    const val RATE = 2_400_000
    /** What one position covers: the edges of the received band are weaker. */
    private const val SPAN = 2_000_000L
    private const val WINDOW_BYTES = 262_144     // 55 ms
    private const val SETTLE_BYTES = 432_000     // 90 ms: the tuner's, and what was still on its way
    private const val MAX_SETTLE_BYTES = 4_800_000 // 1 s
    private const val START_GAIN_DB = 28f

    /** The radio's gain, behind the app's settings so they stay as they are. */
    interface Gain { val steps: IntArray; fun set(tenths: Int); fun restore() }

    private class Position(val center: Long, val from: Long, val to: Long)
    private class Window(val bytes: ByteArray, val center: Long, val generation: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private var job: Job? = null
    private var restore: (() -> Unit)? = null

    // between the radio's thread (feed) and the search
    private val windows = Channel<Window>(2, BufferOverflow.DROP_OLDEST)
    /** Set in debug builds: keeps every window for analysis on a computer. */
    var recorder: ScanRecorder? = null
    @Volatile private var collecting = false
    @Volatile private var wantedCenter = 0L
    @Volatile private var generation = 0
    @Volatile private var usableSource = true
    private var feedGeneration = -1
    private var skip = 0
    private var buffer = ByteArray(WINDOW_BYTES)
    private var filled = 0
    @Volatile private var skipNext = SETTLE_BYTES
    /** While the delay is measured: the level of every packet, and its length. */
    @Volatile private var levels: Channel<Pair<Float, Int>>? = null

    internal fun positions(band: ScanBand): List<Pair<Long, LongRange>> = band.ranges.flatMap { r ->
        val a = Math.round(r.start * 1e6); val b = Math.round(r.endInclusive * 1e6)
        if (b - a <= SPAN) {
            // the receiver's own line goes beside the band if there is room
            val aside = minOf((SPAN - (b - a)) / 2, (b - a) / 2 + 100_000)
            listOf((a + b) / 2 + (if (aside > (b - a) / 2) aside else 0) + 4_000 to a..b)
        } else {
            val n = ceil((b - a) / SPAN.toDouble()).toInt()
            List(n) { i -> (a + i * SPAN + SPAN / 2 + 4_000) to (a + i * SPAN..minOf(b, a + (i + 1) * SPAN)) }
        }
    }

    /** [startRadio] starts it if it can; [gain] gives access to the running source's gain. */
    @Synchronized
    fun start(band: ScanBand, asr: AppStateRepository, gain: () -> Gain?, startRadio: () -> Unit) {
        stop()
        if (asr.sourceType.value != SourceType.RTLSDR) {
            _state.value = ScanState(band, ScanStatus.WRONG_SOURCE)
            return
        }
        val positions = positions(band)
        val old = _state.value
        val list = lists.getOrPut(band) { HitList() }
        _state.value = ScanState(band, ScanStatus.WAITING_FOR_RADIO, list.hits(), positions.first().first, round = if (old.band == band) old.round else 0, steps = positions.size)
        restore = remember(asr, gain)
        asr.demodulationMode.set(DemodulationMode.OFF)
        asr.sourceSampleRate.set(RATE.toLong())
        asr.viewportSampleRate.set(RATE.toLong())
        goTo(asr, positions.first().first)
        usableSource = true
        startRadio()
        Log.i(TAG, "start ${band.name}: ${positions.size} positions")
        job = scope.launch { search(band, positions, asr, gain, list) }
    }

    /** [restoreRadio] false: something else has tuned the radio meanwhile and it stays there. */
    @Synchronized
    fun stop(restoreRadio: Boolean = true) {
        val j = job ?: return
        job = null
        j.cancel()
        collecting = false
        if (restoreRadio) restore?.invoke()
        restore = null
        _state.update { it.copy(status = ScanStatus.STOPPED) }
        Log.i(TAG, "stop after round ${_state.value.round}: ${_state.value.hits.size} signals")
    }

    /** What each band found: kept when the search stops, moves to another band and comes back. */
    private val lists = HashMap<ScanBand, HitList>()

    @Synchronized
    fun clear(band: ScanBand) {
        if (job != null && _state.value.band == band) return
        lists.remove(band)
        if (_state.value.band == band) _state.update { it.copy(hits = emptyList(), round = 0, roundMs = 0) }
    }

    private fun remember(asr: AppStateRepository, gain: () -> Gain?): () -> Unit {
        fun <T> keep(s: MutableState<T>): () -> Unit = s.value.let { v -> { s.set(v) } }
        val mode = keep(asr.demodulationMode)
        val all = listOf(keep(asr.sourceSampleRate), keep(asr.sourceFrequency), mode, keep(asr.viewportSampleRate), keep(asr.viewportFrequency), keep(asr.channelFrequency))
        return { gain()?.restore(); all.forEach { it() } }
    }

    private fun goTo(asr: AppStateRepository, center: Long) {
        asr.sourceFrequency.set(center)
        asr.viewportFrequency.set(center)
        asr.channelFrequency.set(center)
    }

    /** Called by the Scheduler for every packet. */
    fun feed(packet: ByteArray, length: Int, center: Long, rate: Int, usable: Boolean) {
        if (!collecting) return
        usableSource = usable
        if (!usable || rate != RATE || center != wantedCenter) return
        levels?.let { it.trySend(level(packet, length) to length); return }
        val g = generation
        if (g != feedGeneration) { feedGeneration = g; skip = skipNext; filled = 0 }
        var at = 0
        if (skip > 0) { at = minOf(skip, length); skip -= at }
        while (at < length) {
            val n = minOf(length - at, WINDOW_BYTES - filled)
            System.arraycopy(packet, at, buffer, filled, n)
            at += n; filled += n
            if (filled == WINDOW_BYTES) {
                windows.trySend(Window(buffer, center, g))
                buffer = ByteArray(WINDOW_BYTES); filled = 0
            }
        }
    }

    private fun level(packet: ByteArray, length: Int): Float {
        var sum = 0L; var n = 0; var i = 0
        while (i < length) { val x = 2 * (packet[i].toInt() and 0xff) - 255; sum += x * x; n++; i += 7 }
        return sqrt(sum / 4f / max(1, n))
    }

    /**
     * How many bytes still come from before a change: turns the gain down and waits for the level to
     * follow. Little over USB; over a network it can be much, and then signals would be taken for
     * ones of the next position.
     */
    private suspend fun measureDelay(gain: Gain): Int {
        val channel = Channel<Pair<Float, Int>>(Channel.UNLIMITED)
        var longest = 0
        levels = channel
        try {
            repeat(3) {
                gain.set(gain.steps.last())
                var bytes = 0; var loud = 0f
                while (bytes < MAX_SETTLE_BYTES / 2) { val (l, n) = withTimeoutOrNull(1_500) { channel.receive() } ?: return SETTLE_BYTES; bytes += n; loud = l }
                gain.set(gain.steps.first())
                bytes = 0
                while (bytes < MAX_SETTLE_BYTES) {
                    val (l, n) = withTimeoutOrNull(1_500) { channel.receive() } ?: return SETTLE_BYTES
                    bytes += n
                    if (l < 0.6f * loud) break
                }
                longest = max(longest, bytes)
            }
        } finally { levels = null }
        return (longest * 3 / 2 + SETTLE_BYTES / 2).coerceIn(SETTLE_BYTES, MAX_SETTLE_BYTES)
    }

    private fun discard(center: Long, bytes: Int) {
        wantedCenter = center; skipNext = bytes; generation++
        collecting = true
    }

    private suspend fun search(band: ScanBand, positions: List<Pair<Long, LongRange>>, asr: AppStateRepository, gainOf: () -> Gain?, list: HitList) {
        val finder = SignalFinder(RATE)
        val gains = HashMap<Int, Int>()  // position to index of its gain
        var lastGain = -1                // what the radio is set to; -1: unknown
        var radio: Gain? = null
        var roundStart = System.currentTimeMillis()
        var step = 0
        var moved = true
        var settle = 0                   // bytes to skip after a change; 0: not measured yet
        val merge = when (band) { ScanBand.SRD868, ScanBand.ISM433 -> 40_000; else -> 8_000 }

        suspend fun CoroutineScope.window(center: Long): Window? {
            while (isActive) {
                val w = withTimeoutOrNull(1_500) { windows.receive() }
                if (w == null) return null
                if (w.generation == generation && w.center == center) return w
            }
            return null
        }

        with(CoroutineScope(kotlin.coroutines.coroutineContext)) {
            while (isActive) {
                val (center, range) = positions[step]
                if (moved) {
                    if (asr.sourceFrequency.value != wantedCenter && wantedCenter != 0L && collecting) { // the user tuned
                        Log.i(TAG, "the radio was tuned elsewhere")
                        scope.launch { stop(restoreRadio = false) }
                        return
                    }
                    val g = gainOf()
                    if (g == null || g.steps.size < 2) { radio = null } else {
                        if (radio == null) {
                            lastGain = -1
                            wantedCenter = center; collecting = true
                            goTo(asr, center)
                            settle = measureDelay(g)
                            Log.i(TAG, "a change takes up to ${settle / (2 * RATE / 1000)} ms to arrive")
                        }
                        radio = g
                        val want = gains[step] ?: if (lastGain >= 0) lastGain else g.steps.indexOfLast { it <= START_GAIN_DB * 10 }.coerceAtLeast(0)
                        if (want != lastGain) { g.set(g.steps[want]); lastGain = want }
                        gains[step] = want
                    }
                    // first the frequency: what is skipped is counted from there
                    goTo(asr, center)
                    discard(center, max(settle, SETTLE_BYTES))
                    moved = false
                }
                val w = window(center)
                if (w == null) {
                    if (!isActive) return
                    _state.update { it.copy(status = if (usableSource) ScanStatus.WAITING_FOR_RADIO else ScanStatus.WRONG_SOURCE) }
                    // a radio that starts now begins with its own settings
                    radio = null; moved = true; collecting = false
                    if (asr.sourceSampleRate.value != RATE.toLong()) asr.sourceSampleRate.set(RATE.toLong())
                    continue
                }
                val srd = center in 862_000_000..871_000_000
                val seen = finder.look(w.bytes, w.bytes.size, center, range.first, range.last, if (srd) 40_000 else merge, band == ScanBand.FM)
                val look = seen.copy(signals = seen.signals.map { if (SignalShape.worthLooking(it)) it.copy(shape = SignalShape.of(w.bytes, w.bytes.size, center, RATE, it)) else it })

                val r = radio
                val usedGain = r?.steps?.getOrNull(lastGain) ?: 0
                recorder?.add(w.bytes, center, usedGain, look, band, look.signals.map { it to BandPlan.identify(it.frequency, it.bandwidth, it.lora) }, _state.value.round)
                if (r != null) {
                    val better = betterGain(r.steps, lastGain, look)
                    val tries = gainTries
                    if (better != lastGain && tries < 4) {
                        gainTries++
                        r.set(r.steps[better]); lastGain = better; gains[step] = better
                        discard(center, max(settle, SETTLE_BYTES))
                        // distorted: what it shows may not be there
                        if (look.clipped > 5e-4f || look.rms > 20f) continue
                    } else gainTries = 0
                }

                val now = System.currentTimeMillis()
                val before = _state.value.hits.size
                val hits = list.add(step, look.signals, r?.steps?.getOrNull(lastGain) ?: 0, now)
                if (hits.size > before) hits.filter { it.firstMs == now }.forEach {
                    Log.i(TAG, "new: ${it.identity.frequency} Hz ${it.identity.title} ${"%.0f".format(it.snr)} dB, ${it.bandwidth} Hz wide, gain ${it.gain / 10f} dB")
                }
                val last = step == positions.size - 1
                _state.update { s ->
                    s.copy(status = ScanStatus.RUNNING, hits = hits, frequency = center,
                        round = if (last && positions.size > 1) s.round + 1 else s.round, roundMs = if (last && positions.size > 1) now - roundStart else s.roundMs)
                }
                if (positions.size > 1) {
                    if (last) roundStart = now
                    step = (step + 1) % positions.size
                    moved = true
                    gainTries = 0
                }
            }
        }
    }

    private var gainTries = 0

    /** The index of a gain that uses the converter well without overloading it, or [now] if that one does. */
    internal fun betterGain(steps: IntArray, now: Int, look: Look): Int {
        if (now !in steps.indices) return now
        val tooMuch = look.clipped > 5e-4f || look.rms > 16f
        val tooLittle = look.rms < 4f && now < steps.size - 1
        if (!tooMuch && !tooLittle) return now
        val change = 20 * log10(8f / max(0.6f, look.rms)) - if (look.clipped > 0.01f) 6 else 0
        val target = steps.indexOfLast { it / 10f <= steps[now] / 10f + change }.coerceAtLeast(0)
        return if (tooMuch) minOf(target, now - 1).coerceAtLeast(0) else max(target, now)
    }
}
