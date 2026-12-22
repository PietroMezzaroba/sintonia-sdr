package com.mantz_it.rfanalyzer.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One signal in one look at the spectrum. [bandwidth] is what stands out of the noise; [lora] its LoRa bandwidth if it looks like one. */
data class FoundSignal(val frequency: Long, val bandwidth: Int, val snr: Float, val lora: Int = 0, val shape: Shape = Shape.UNKNOWN)

data class Look(val signals: List<FoundSignal>, /** RMS of the 8 bit samples, full scale 127.5. */ val rms: Float, /** Share of samples at full scale. */ val clipped: Float)

/**
 * Finds the signals in a stretch of unsigned 8 bit I/Q. Pure computation, tested on recordings (TestSignalFinder).
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
class SignalFinder(private val rate: Int) {
    companion object {
        const val N = 4096
        private const val BLOCKS = 8          // a burst of a few ms is compared with its own block's noise
        private const val AVERAGE_DB = 9f
        private const val BLOCK_DB = 12f
        // a weak LoRa signal stands out only over many bins together
        private const val WIDE_BINS = 15
        private const val WIDE_FROM_HZ = 40_000
        private const val WIDE_AVERAGE_DB = 4f
        private const val WIDE_BLOCK_DB = 7f
        private const val SEGMENT_HZ = 250_000
        private const val DC_BINS = 3
        private const val IMAGE_DB = 30f
    }

    private val window = FloatArray(N) { (0.42 - 0.5 * cos(2 * PI * it / N) + 0.08 * cos(4 * PI * it / N)).toFloat() }
    private val scale = 1f / (window.sumOf { (it * it).toDouble() } * N * 127.5 * 127.5).toFloat()
    private val twiddleCos = FloatArray(N / 2) { cos(2 * PI * it / N).toFloat() }
    private val twiddleSin = FloatArray(N / 2) { -sin(2 * PI * it / N).toFloat() }
    private val reversed = IntArray(N) { Integer.reverse(it) ushr (32 - 12) }
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val binHz = rate.toDouble() / N

    /** [from]..[to]: only signals in there; [fmStations]: look for broadcast stations on their 100 kHz raster instead. */
    fun look(iq: ByteArray, length: Int, center: Long, from: Long, to: Long, mergeHz: Int, fmStations: Boolean = false): Look {
        var sum = 0.0; var sumSq = 0.0; var full = 0
        for (i in 0 until length) {
            val v = iq[i].toInt() and 255
            if (v == 0 || v == 255) full++
            val x = v - 127.5
            sum += x; sumSq += x * x
        }
        val mean = sum / length
        val rms = sqrt(max(0.0, sumSq / length - mean * mean)).toFloat()
        val clipped = full.toFloat() / length

        val samples = length / 2
        val frames = if (samples < N) 0 else (samples - N) / (N / 2) + 1
        if (frames == 0) return Look(emptyList(), rms, clipped)
        val blocks = min(BLOCKS, max(1, frames / 4))
        val block = Array(blocks) { FloatArray(N) }
        val count = IntArray(blocks)
        for (frame in 0 until frames) {
            val b = frame * blocks / frames
            count[b]++
            spectrum(iq, frame * (N / 2), block[b])
        }
        val average = FloatArray(N)
        val strongest = FloatArray(N)
        for (b in 0 until blocks) for (i in 0 until N) {
            average[i] += block[b][i] / frames
            strongest[i] = max(strongest[i], block[b][i] / count[b])
        }
        val avg = FloatArray(N) { db(average[it]) }
        val top = FloatArray(N) { db(strongest[it]) }
        hideDc(avg); hideDc(top)

        fun bin(f: Long) = (N / 2 + (f - center) / binHz).toInt()
        val lo = bin(max(from, center - rate * 5L / 12 - 20_000)).coerceIn(0, N - 1)
        val hi = bin(min(to, center + rate * 5L / 12 + 20_000)).coerceIn(0, N - 1)
        if (hi - lo < 8) return Look(emptyList(), rms, clipped)
        val found = if (fmStations) stations(avg, center, lo, hi) else signals(avg, top, center, lo, hi, mergeHz)
        return Look(found, rms, clipped)
    }

    private fun db(p: Float) = 10f * log10(p + 1e-14f)

    private fun spectrum(iq: ByteArray, first: Int, into: FloatArray) {
        for (i in 0 until N) {
            val j = reversed[i]; val k = 2 * (first + i); val w = window[i]
            re[j] = ((iq[k].toInt() and 255) - 127.5f) * w
            im[j] = ((iq[k + 1].toInt() and 255) - 127.5f) * w
        }
        var half = 1
        while (half < N) {
            val step = N / (2 * half)
            var start = 0
            while (start < N) {
                var t = 0
                for (a in start until start + half) {
                    val b = a + half; val c = twiddleCos[t]; val s = twiddleSin[t]
                    val x = re[b] * c - im[b] * s; val y = re[b] * s + im[b] * c
                    re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
                    t += step
                }
                start += 2 * half
            }
            half *= 2
        }
        for (i in 0 until N) into[(i + N / 2) and (N - 1)] += (re[i] * re[i] + im[i] * im[i]) * scale
    }

    /** The receiver's own line at its centre is no signal. */
    private fun hideDc(x: FloatArray) {
        val a = x[N / 2 - DC_BINS - 1]; val b = x[N / 2 + DC_BINS + 1]
        for (i in -DC_BINS..DC_BINS) x[N / 2 + i] = min(x[N / 2 + i], (a + b) / 2)
    }

    /** Per bin: the noise level around it, low percentiles of stretches that may hold wide signals. */
    private fun floor(x: FloatArray, lo: Int, hi: Int, start: Int = 0, end: Int = N): FloatArray {
        // judged over the whole received band, not only the searched part: a PMR band full of signals has no noise
        val a = max(start, (N / 12)); val b = min(end, N - N / 12)
        val whole = percentile(x, a, b, 0.3f)
        val size = (SEGMENT_HZ / binHz).toInt()
        val segments = max(1, (b - a) / size)
        val levels = FloatArray(segments) { s -> percentile(x, a + s * (b - a) / segments, a + (s + 1) * (b - a) / segments, 0.3f).coerceIn(whole - 8f, whole + 3f) }
        return FloatArray(N) { i ->
            val p = ((i - a).toFloat() / (b - a) * segments - 0.5f).coerceIn(0f, segments - 1f)
            val s = min(p.toInt(), max(0, segments - 2)); val t = p - s
            if (segments == 1) levels[0] else levels[s] * (1 - t) + levels[s + 1] * t
        }
    }

    private fun percentile(x: FloatArray, from: Int, to: Int, p: Float): Float = x.copyOfRange(from, to).also { it.sort() }.let { it[((it.size - 1) * p).toInt()] }

    private fun signals(avg: FloatArray, top: FloatArray, center: Long, lo: Int, hi: Int, mergeHz: Int): List<FoundSignal> {
        val avgFloor = floor(avg, lo, hi)
        val topFloor = floor(top, lo, hi)
        // how far each bin stands out, in dB over its threshold
        val wide = mergeHz >= WIDE_FROM_HZ
        val avgWide = if (wide) runningMean(avg) else avg
        val topWide = if (wide) runningMean(top) else top
        fun over(i: Int): Float {
            val narrow = max(avg[i] - avgFloor[i] - AVERAGE_DB, top[i] - topFloor[i] - BLOCK_DB)
            return if (!wide) narrow else max(narrow, max(avgWide[i] - avgFloor[i] - WIDE_AVERAGE_DB, topWide[i] - topFloor[i] - WIDE_BLOCK_DB))
        }
        val gap = max(2, (mergeHz / binHz).toInt())
        val found = ArrayList<FoundSignal>()
        var i = lo
        while (i <= hi) {
            if (over(i) <= 0) { i++; continue }
            var last = i
            var j = i + 1
            while (j <= hi && j - last <= gap) { if (over(j) > 0) last = j; j++ }
            measure(avg, avgFloor, top, topFloor, center, i, last)?.let { found += it }
            i = last + 1
        }
        // the mirror image of a much stronger signal
        return found.filter { s ->
            val mirror = 2 * center - s.frequency
            found.none { abs(it.frequency - mirror) < max(4_000, it.bandwidth / 2) && it.snr > s.snr + IMAGE_DB }
        }
    }

    private fun runningMean(x: FloatArray): FloatArray {
        val half = WIDE_BINS / 2
        var sum = 0f; for (i in 0 until WIDE_BINS) sum += x[i]
        return FloatArray(N) { i ->
            if (i > half && i < N - half) sum += x[i + half] - x[i - half - 1]
            sum / WIDE_BINS
        }
    }

    private fun measure(avg: FloatArray, avgFloor: FloatArray, top: FloatArray, topFloor: FloatArray, center: Long, first: Int, last: Int): FoundSignal? {
        val range = first..last
        val inAverage = range.maxOf { avg[it] - avgFloor[it] }
        val inBlock = range.maxOf { top[it] - topFloor[it] }
        val burst = inAverage < AVERAGE_DB + 3 && inBlock > BLOCK_DB
        val x = if (burst) top else avg
        val noise = if (burst) topFloor else avgFloor
        val peak = range.maxBy { x[it] - noise[it] }
        val snr = x[peak] - noise[peak]
        if (last == first && snr < 12f) return null // one bin alone, barely: noise
        // a window's skirt and the splatter beside a strong signal don't belong to it
        val limit = max(5f, snr - 26f)
        var a = first; while (a < peak && x[a] - noise[a] < limit) a++
        var b = last; while (b > peak && x[b] - noise[b] < limit) b--
        var weight = 0.0; var moment = 0.0
        for (k in a..b) { val p = Math.pow(10.0, (x[k] / 10).toDouble()); weight += p; moment += p * k }
        val width = ((b - a + 1) * binHz).toInt()
        // AM and beacons: the carrier says where the channel is. FM and data: the middle of it
        val inside = (a..b).map { x[it] }.sorted()
        val carrier = width < 3_000 || x[peak] - inside[inside.size / 2] > 14f
        val position = if (carrier) interpolate(x, peak) else if (width > 40_000) (a + b) / 2.0 else moment / weight
        return FoundSignal(center + Math.round((position - N / 2) * binHz), width, snr, loraBandwidth(x, noise, a, b))
    }

    private fun interpolate(x: FloatArray, i: Int): Double {
        if (i <= 0 || i >= N - 1) return i.toDouble()
        val d = 2 * x[i] - x[i - 1] - x[i + 1]
        return i + if (d <= 0f) 0.0 else (0.5 * (x[i + 1] - x[i - 1]) / d).coerceIn(-0.5, 0.5)
    }

    /** LoRa fills 62.5, 125 or 250 kHz evenly and ends abruptly; frequency-shift data has humps and slopes. */
    private fun loraBandwidth(x: FloatArray, noise: FloatArray, a: Int, b: Int): Int {
        if (b - a < 60) return 0
        val inner = (a + (b - a) / 10..b - (b - a) / 10).map { x[it] - noise[it] }.sorted()
        val middle = inner[inner.size / 2]
        if (middle < 6f || inner[inner.size * 9 / 10] - inner[inner.size / 10] > 7f) return 0
        // the edges, at half of what it has in the middle
        val edge = middle - min(6f, middle / 2)
        var l = a; while (l < b && smooth(x, noise, l) < edge) l++
        var r = b; while (r > a && smooth(x, noise, r) < edge) r--
        val width = (r - l + 1) * binHz
        return listOf(62_500, 125_000, 250_000).firstOrNull { abs(width - it) < it * 0.13 } ?: 0
    }

    private fun smooth(x: FloatArray, noise: FloatArray, i: Int) =
        (max(0, i - 2)..min(N - 1, i + 2)).let { r -> r.sumOf { (x[it] - noise[it]).toDouble() } / r.count() }

    /** Broadcast FM: the stations overlap, so the band has hardly any noise to compare with; the raster helps. */
    private fun stations(avg: FloatArray, center: Long, lo: Int, hi: Int): List<FoundSignal> {
        val noise = percentile(avg, N / 12, N - N / 12, 0.05f)
        fun level(f: Long): Float? {
            val a = (N / 2 + (f - 60_000 - center) / binHz).toInt(); val b = (N / 2 + (f + 60_000 - center) / binHz).toInt()
            if (a < N / 24 || b > N - N / 24) return null
            var p = 0.0; for (k in a..b) p += Math.pow(10.0, (avg[k] / 10).toDouble())
            return (10 * log10(p / (b - a + 1))).toFloat() - noise
        }
        val result = ArrayList<FoundSignal>()
        var f = Math.ceil((center + (lo - N / 2) * binHz) / 100_000).toLong() * 100_000
        while (f <= center + (hi - N / 2) * binHz) {
            val here = level(f)
            if (here != null && here > 10f) {
                val beside = listOf(f - 100_000, f + 100_000).map { level(it) ?: -99f }
                val further = listOf(f - 200_000, f + 200_000).map { level(it) ?: -99f }
                if (here > beside[0] && here >= beside[1] && further.all { it < here + 12f }) result += FoundSignal(f, 180_000, here)
            }
            f += 100_000
        }
        return result
    }
}
