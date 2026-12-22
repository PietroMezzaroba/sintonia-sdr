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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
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

    /** The positions where somebody who comes and goes was heard within the last [ACTIVE_MS]. */
    fun activeSteps(now: Long): Set<Int> = entries.filter {
        val h = it.hit
        h.kind == HitClass.ACTIVE && shown(h) && now - h.lastMs <= ACTIVE_MS && !(h.bandwidth < 4_000 && fromTheDongle(h.identity.frequency))
    }.mapTo(HashSet()) { it.step }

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
        // a single faint look is most likely noise; it was never shown (see shown)
        entries.removeAll { !shown(it.hit) && it.hit.looks > 3 }
        while (entries.size > MAX_HITS) entries.remove(entries.filter { !shown(it.hit) }.minByOrNull { it.hit.lastMs } ?: entries.minBy { it.hit.lastMs })
        classify(now)
        return entries.map { it.hit }
    }

    private fun classify(now: Long) {
        fun steady(h: Hit) = h.looks >= 5 && now - h.firstMs >= STEADY_MS && h.seen >= 0.85 * h.looks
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
        private const val ACTIVE_MS = 60_000L
        /** Longer than most people talk without a pause: where somebody was heard the search looks often. */
        private const val STEADY_MS = 20_000L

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
    /** And how far it looks into the next one: a channel on the border would be cut in two. */
    private const val OVERLAP = 12_000L
    private const val WINDOW_BYTES = 262_144     // 55 ms
    private const val SETTLE_BYTES = 432_000     // 90 ms: if the delay can't be measured
    private const val MIN_SETTLE_BYTES = 144_000 // 30 ms: the tuner's own
    private const val MAX_SETTLE_BYTES = 4_800_000 // 1 s
    private const val START_GAIN_DB = 28f

    /** The radio's gain, behind the app's settings so they stay as they are. */
    interface Gain { val steps: IntArray; fun set(tenths: Int); fun restore() }

    private class Position(val center: Long, val from: Long, val to: Long)
    private class Window(val bytes: ByteArray, val center: Long, val generation: Int)

    /** After raising the gain by at least this much the position is listened to again. */
    private const val DEAF_DB = 6f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private var job: Job? = null
    // what the search changes, put back when it ends (see remember)
    private var restoreListening: (() -> Unit)? = null
    private var restoreSource: (() -> Unit)? = null
    private var restoreView: (() -> Unit)? = null

    /** From start to stop, also while it waits for the radio. */
    val searching: Boolean get() = job != null
    private val memory = ScanMemory()
    private var saveMemory: (() -> Unit)? = null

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
            List(n) { i -> (a + i * SPAN + SPAN / 2 + 4_000) to (maxOf(a, a + i * SPAN - OVERLAP)..minOf(b, a + (i + 1) * SPAN + OVERLAP)) }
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
        memory.load(asr.scanMemory.value)
        saveMemory = { asr.scanMemory.set(memory.save()) }
        val plan = ScanPlan(positions.size, memory.step(band))
        _state.value = ScanState(band, ScanStatus.WAITING_FOR_RADIO, list.hits(), positions[plan.step].first, round = if (old.band == band) old.round else 0, steps = positions.size)
        remember(asr, gain)
        asr.demodulationMode.set(DemodulationMode.OFF)
        asr.sourceSampleRate.set(RATE.toLong())
        asr.viewportSampleRate.set(RATE.toLong())
        wantedCenter = positions[plan.step].first
        goTo(asr, wantedCenter)
        usableSource = true
        startRadio()
        Log.i(TAG, "start ${band.name}: ${positions.size} positions, from ${positions[plan.step].first} Hz")
        job = scope.launch { search(band, positions, plan, asr, gain, list) }
    }

    /**
     * [restoreRadio] false: something else has tuned the radio meanwhile and it stays there.
     * [view] false: another source is shown. The gain and the mode come back in any case.
     */
    @Synchronized
    fun stop(restoreRadio: Boolean = true, view: Boolean = restoreRadio) {
        val j = job ?: return
        job = null
        j.cancel()
        collecting = false
        restoreListening?.invoke()
        if (restoreRadio) restoreSource?.invoke()
        if (view) restoreView?.invoke()
        restoreListening = null; restoreSource = null; restoreView = null
        saveMemory?.invoke()
        _state.update { it.copy(status = ScanStatus.STOPPED) }
        Log.i(TAG, "stop after round ${_state.value.round}: ${_state.value.hits.size} signals")
    }

    /** What each band found: kept when the search stops, moves to another band and comes back. */
    private val lists = HashMap<ScanBand, HitList>()

    @Synchronized
    fun clear(band: ScanBand) {
        if (job != null && _state.value.band == band) return
        lists.remove(band)
        memory.setStep(band, 0)
        saveMemory?.invoke()
        if (_state.value.band == band) _state.update { it.copy(hits = emptyList(), round = 0, roundMs = 0) }
    }

    private fun remember(asr: AppStateRepository, gain: () -> Gain?) {
        fun <T> keep(s: MutableState<T>): () -> Unit = s.value.let { v -> { s.set(v) } }
        // of the dongle, whatever source is chosen when the search ends
        val source = listOf(keep(asr.sourceSampleRates.getValue(SourceType.RTLSDR)), keep(asr.sourceFrequencies.getValue(SourceType.RTLSDR)))
        val view = listOf(keep(asr.viewportSampleRate), keep(asr.viewportFrequency), keep(asr.channelFrequency))
        val mode = asr.demodulationMode.value
        asr.beforeScan.set(listOf(asr.sourceSampleRate.value, asr.sourceFrequency.value, mode.name, asr.viewportSampleRate.value, asr.viewportFrequency.value, asr.channelFrequency.value).joinToString(","))
        restoreListening = {
            gain()?.restore()
            if (asr.demodulationMode.value == DemodulationMode.OFF) asr.demodulationMode.set(mode) // else chosen meanwhile
            asr.beforeScan.set("")
        }
        restoreSource = { source.forEach { it() } }
        restoreView = { view.forEach { it() } }
    }

    /** At the start of the app: puts back what a search had changed when the app was killed. */
    suspend fun recover(asr: AppStateRepository) {
        asr.beforeScan.awaitInitialized()
        val v = asr.beforeScan.value.split(",")
        val mode = DemodulationMode.entries.firstOrNull { it.name == v.getOrNull(2) }
        val numbers = v.filterIndexed { i, _ -> i != 2 }.mapNotNull { it.toLongOrNull() }
        if (v.size != 6 || mode == null || numbers.size != 5) return
        val rate = asr.sourceSampleRates.getValue(SourceType.RTLSDR); val frequency = asr.sourceFrequencies.getValue(SourceType.RTLSDR)
        listOf(rate, frequency, asr.demodulationMode, asr.viewportSampleRate, asr.viewportFrequency, asr.channelFrequency).forEach { it.awaitInitialized() }
        synchronized(this) {
            if (job != null) return
            rate.set(numbers[0]); frequency.set(numbers[1])
            asr.demodulationMode.set(mode)
            asr.viewportSampleRate.set(numbers[2]); asr.viewportFrequency.set(numbers[3]); asr.channelFrequency.set(numbers[4])
            asr.beforeScan.set("")
        }
        Log.i(TAG, "the app ended during a search: back to ${numbers[1]} Hz, $mode")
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
     * How many bytes to skip after a change: turns the gain down and counts what still comes at the
     * old level. Little over USB; over a network it can be much, and then signals would be taken for
     * ones of the next position. Null if the level doesn't follow the gain.
     */
    private suspend fun measureDelay(radio: Gain): Int? {
        val context = coroutineContext
        val gain = object : Gain by radio { override fun set(tenths: Int) = whileActive(context) { radio.set(tenths) } }
        val channel = Channel<Pair<Float, Int>>(Channel.UNLIMITED)
        var longest = 0
        levels = channel
        /** Counts the bytes until [until] says so of a level and the bytes so far; returns the last level. */
        suspend fun count(until: (Float, Int) -> Boolean): Pair<Float, Int>? {
            var bytes = 0
            while (true) {
                val (l, size) = withTimeoutOrNull(1_500) { channel.receive() } ?: return null
                bytes += size
                if (until(l, bytes)) return l to bytes
            }
        }
        try {
            // first both levels, waiting long enough for any gain to arrive
            gain.set(gain.steps.last())
            val loud = count { _, n -> n >= MAX_SETTLE_BYTES / 2 }?.first ?: return null
            gain.set(gain.steps.first())
            val seen = ArrayList<Pair<Float, Int>>()
            val quiet = count { l, n -> seen += l to n; n >= MAX_SETTLE_BYTES / 2 }?.first ?: return null
            if (loud < 1.25f * quiet) return null
            val middle = (loud + quiet) / 2
            longest = seen.first { it.first < middle }.second
            // then twice more, as fast as it goes
            repeat(2) {
                gain.set(gain.steps.last())
                val wait = (longest * 4).coerceIn(MIN_SETTLE_BYTES * 2, MAX_SETTLE_BYTES)
                count { _, n -> n >= wait } ?: return null
                gain.set(gain.steps.first())
                val (_, n) = count { l, n -> l < middle || n > MAX_SETTLE_BYTES } ?: return null
                longest = max(longest, n)
            }
        } finally { levels = null }
        return settleBytes(longest)
    }

    /** With half as much again and 15 ms to spare. */
    internal fun settleBytes(longest: Int) = (longest * 3 / 2 + MIN_SETTLE_BYTES / 2).coerceIn(MIN_SETTLE_BYTES, MAX_SETTLE_BYTES)

    /** What the search changes, it changes in here: once stop() has put everything back, nothing more is touched. */
    private inline fun <T> whileActive(context: CoroutineContext, change: () -> T): T = synchronized(this) { context.ensureActive(); change() }

    private fun discard(center: Long, bytes: Int) {
        wantedCenter = center; skipNext = bytes and 1.inv(); generation++ // whole samples: an odd byte would swap I and Q
        collecting = true
    }

    private suspend fun search(band: ScanBand, positions: List<Pair<Long, LongRange>>, plan: ScanPlan, asr: AppStateRepository, gainOf: () -> Gain?, list: HitList) {
        val finder = SignalFinder(RATE)
        var lastGain = -1                // what the radio is set to; -1: unknown
        var radio: Gain? = null
        var roundStart = 0L              // of this round, or when the search went on in the middle of it
        var roundLooks = 0               // since then, extra ones not counted
        var measurements = 0
        var previous: Pair<Long, List<FoundSignal>>? = null // the last look at another position
        var suspects = emptyList<FoundSignal>()           // may be left over from there
        var checks = 0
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

        with(CoroutineScope(coroutineContext)) {
            while (isActive) {
                val step = plan.step
                val (center, range) = positions[step]
                if (moved) {
                    if (tunedElsewhere(asr)) return
                    val g = gainOf()
                    if (g == null || g.steps.size < 2) { radio = null } else {
                        if (radio == null) {
                            lastGain = -1
                            settle = 0; measurements = 0
                        }
                        if (settle == 0 && measurements < 2) { // where nothing is received the gain makes no difference: again at the next position
                            measurements++
                            whileActive(coroutineContext) { wantedCenter = center; collecting = true; goTo(asr, center) }
                            lastGain = -1
                            settle = measureDelay(g) ?: 0
                            Log.i(TAG, if (settle > 0) "a change takes up to ${settle / (2 * RATE / 1000)} ms to arrive" else "the delay can't be measured at $center Hz")
                            roundStart = 0; roundLooks = 0 // that took time a round doesn't
                        }
                        radio = g
                        val want = memory.gain(center)?.let { t -> g.steps.indexOfLast { it <= t }.coerceAtLeast(0) } ?: if (lastGain >= 0) lastGain else g.steps.indexOfLast { it <= START_GAIN_DB * 10 }.coerceAtLeast(0)
                        if (want != lastGain) { whileActive(coroutineContext) { g.set(g.steps[want]) }; lastGain = want }
                    }
                    // first the frequency: what is skipped is counted from there
                    val free = whileActive(coroutineContext) {
                        // looked at again: measuring takes seconds if the radio is off
                        if (tunedElsewhere(asr)) false else { goTo(asr, center); discard(center, if (settle > 0) settle else SETTLE_BYTES); true }
                    }
                    if (!free) return
                    if (roundStart == 0L) roundStart = System.currentTimeMillis()
                    moved = false
                }
                val w = window(center)
                if (w == null) {
                    if (!isActive || tunedElsewhere(asr)) return // also with the radio off, or it would take the setting back
                    whileActive(coroutineContext) {
                        _state.update { it.copy(status = if (usableSource) ScanStatus.WAITING_FOR_RADIO else ScanStatus.WRONG_SOURCE) }
                        collecting = false
                        if (asr.sourceSampleRate.value != RATE.toLong()) asr.sourceSampleRate.set(RATE.toLong())
                    }
                    // a radio that starts now begins with its own settings
                    radio = null; moved = true
                    roundStart = 0; roundLooks = 0
                    continue
                }
                if (radio == null && (gainOf()?.steps?.size ?: 0) >= 2) { moved = true; continue } // it runs only now: not with whatever gain it has
                val srd = center in 862_000_000..871_000_000
                val seen = finder.look(w.bytes, w.bytes.size, center, range.first, range.last, if (srd) 40_000 else merge, band == ScanBand.FM)
                // samples that came later than measured would show the last position's signals here
                if (suspects.isNotEmpty() && leftOver(center to suspects, center, seen.signals).isEmpty()) {
                    settle = ((if (settle > 0) settle else SETTLE_BYTES) * 5 / 4).coerceAtMost(MAX_SETTLE_BYTES)
                    Log.i(TAG, "samples came late at $center Hz: waiting ${settle / (2 * RATE / 1000)} ms from now on")
                }
                suspects = previous?.let { (c, signals) -> leftOver(c to signals, center, seen.signals) }.orEmpty()
                if (suspects.isNotEmpty() && checks < 2) { checks++; continue }
                val look = seen.copy(signals = seen.signals.map { if (SignalShape.worthLooking(it)) it.copy(shape = SignalShape.of(w.bytes, w.bytes.size, center, RATE, it)) else it })

                val r = radio
                val usedGain = r?.steps?.getOrNull(lastGain) ?: 0
                recorder?.add(w.bytes, center, usedGain, look, band, look.signals.map { it to BandPlan.identify(it.frequency, it.bandwidth, it.lora) }, _state.value.round)
                if (r != null) {
                    val better = betterGain(r.steps, lastGain, look)
                    val tries = gainTries
                    if (better != lastGain && tries < 4) {
                        gainTries++
                        whileActive(coroutineContext) { r.set(r.steps[better]); discard(center, if (settle > 0) settle else SETTLE_BYTES) }
                        lastGain = better
                        // distorted: what it shows may not be there; deaf: much isn't shown
                        if (look.clipped > 5e-4f || look.rms > 20f || r.steps[better] - usedGain >= DEAF_DB * 10) continue
                    } else gainTries = 0
                    memory.setGain(center, r.steps[lastGain])
                }

                val now = System.currentTimeMillis()
                // the list belongs to the band: the next search of it may have begun
                val last = whileActive(coroutineContext) {
                    val before = _state.value.hits.size
                    val hits = list.add(step, look.signals, usedGain, now)
                    if (hits.size > before) hits.filter { it.firstMs == now }.forEach {
                        Log.i(TAG, "new: ${it.identity.frequency} Hz ${it.identity.title} ${"%.0f".format(it.snr)} dB, ${it.bandwidth} Hz wide, gain ${it.gain / 10f} dB")
                    }
                    if (!plan.extra) roundLooks++
                    val last = plan.next(now, list.activeSteps(now))
                    memory.setStep(band, plan.sweep)
                    // a round that was begun before the search stopped: as long as a whole one would take
                    val roundMs = (now - roundStart) * positions.size / max(1, roundLooks)
                    _state.update { s ->
                        s.copy(status = ScanStatus.RUNNING, hits = hits, frequency = center,
                            round = if (last && positions.size > 1) s.round + 1 else s.round, roundMs = if (last && positions.size > 1) roundMs else s.roundMs)
                    }
                    last
                }
                if (positions.size > 1) {
                    if (last) { roundStart = now; roundLooks = 0; saveMemory?.invoke() }
                    moved = true
                    previous = center to seen.signals; suspects = emptyList(); checks = 0
                    gainTries = 0
                }
            }
        }
    }

    /** The user has chosen another frequency or source: the search ends and leaves it there. While it runs, the radio is always at [wantedCenter]. */
    private fun tunedElsewhere(asr: AppStateRepository): Boolean {
        val otherSource = asr.sourceType.value != SourceType.RTLSDR
        if (!otherSource && asr.sourceFrequency.value == wantedCenter) return false
        Log.i(TAG, if (otherSource) "another source was chosen" else "the radio was tuned elsewhere")
        val mine = job
        scope.launch { synchronized(Scanner) { if (job === mine) stop(restoreRadio = otherSource, view = false) } }
        return true
    }

    private var gainTries = 0

    /**
     * The [signals] around [center] that stand as far from it as one of the look [before] stood from its own
     * centre: they may be the same, arrived late. Stations don't do that (never in 2279 looks of 20/12 and 21/12/2026).
     */
    internal fun leftOver(before: Pair<Long, List<FoundSignal>>, center: Long, signals: List<FoundSignal>) =
        signals.filter { s -> before.second.any { abs((s.frequency - center) - (it.frequency - before.first)) <= 3_000 } }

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
