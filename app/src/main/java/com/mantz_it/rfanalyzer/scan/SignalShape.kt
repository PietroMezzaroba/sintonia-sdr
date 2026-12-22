package com.mantz_it.rfanalyzer.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What kind of transmission a signal is, from its samples: digital voice and TETRA are recognised by
 * their symbol rate, so the list can say that FM won't make them speak. Rules and thresholds come
 * from real recordings (20/12/2026, 480 + 1711 looks: TETRA at 462 MHz, 4FSK repeaters at 172, 420, 460 MHz,
 * analog FM with and without tones).
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
enum class Shape(val title: String, val detail: String) {
    /** Not looked at, or nothing to say. */
    UNKNOWN("", ""),
    /** π/4-DQPSK at 18 000 symbols/s, 25 kHz wide. */
    TETRA("TETRA", "radio digitale di servizi: in FM si sente solo rumore"),
    /** Four frequency levels at 4800 symbols/s, 12.5 kHz: DMR, also P25, NXDN or C4FM. */
    DIGITAL_4800("Voce digitale (DMR o simili)", "in FM si sente solo un ronzio"),
}

object SignalShape {
    private const val OUT_RATE = 48_000
    private const val MIN_SNR = 15f
    private const val TETRA_LINE = 0.12
    private const val FSK_LINE = 0.07
    /** How well the symbols stand apart when looked at 4800 times a second at the best moment. */
    private const val EYE = 1.6
    /** An analog transmission with a steady tone also gives a line at 4800 Hz, but one sharp peak in its audio. */
    private const val TONE_PEAK = 40.0

    /** Whether [of] has anything to say about a signal this wide and strong. */
    fun worthLooking(s: FoundSignal) = s.snr >= MIN_SNR && s.bandwidth >= 5_000 && s.lora == 0 && s.bandwidth < 40_000

    fun of(iq: ByteArray, length: Int, center: Long, rate: Int, s: FoundSignal): Shape {
        val wide = s.bandwidth >= 14_000
        val (i, q) = baseband(iq, length, center, rate, s.frequency) ?: return Shape.UNKNOWN
        val (fi, fq) = lowpass(i, q, if (wide) 13_000.0 else 6_000.0)
        val n = fi.size
        val power = DoubleArray(n) { fi[it] * fi[it] + fq[it] * fq[it] }
        // only where it transmits: bursts of TDMA, a transmission that ends
        val ms = n / 48
        if (ms < 10) return Shape.UNKNOWN
        val profile = DoubleArray(ms) { m -> var a = 0.0; for (k in m * 48 until m * 48 + 48) a += power[k]; a / 48 }
        val loud = profile.max() / 4
        val keep = (0 until ms * 48).filter { profile[it / 48] > loud }
        if (keep.size < 960) return Shape.UNKNOWN
        if (wide) return if (line(DoubleArray(keep.size) { power[keep[it]] }, 18_000.0) > TETRA_LINE) Shape.TETRA else Shape.UNKNOWN
        // instantaneous frequency
        val d = DoubleArray(keep.size - 1) { k ->
            val a = keep[k]; val b = keep[k + 1]
            atan2(fq[b] * fi[a] - fi[b] * fq[a], fi[b] * fi[a] + fq[b] * fq[a]) * OUT_RATE / (2 * PI)
        }
        // second look at the recordings of 20/12 (1711 looks): with the audio smoothed to 3 kHz the
        // symbol rate shows also on weaker repeaters, and the eye keeps analog voice out
        val change = DoubleArray(d.size - 1) { val x = d[it + 1] - d[it]; x * x }
        val smooth = lowpass(d, 3_000.0)
        val smoothChange = DoubleArray(smooth.size - 1) { val x = smooth[it + 1] - smooth[it]; x * x }
        if (maxOf(line(change, 4_800.0), line(smoothChange, 4_800.0)) <= FSK_LINE) return Shape.UNKNOWN
        if (eye(smooth) <= EYE) return Shape.UNKNOWN
        return if (tonePeak(d) < TONE_PEAK) Shape.DIGITAL_4800 else Shape.UNKNOWN
    }

    /** Mixed down and brought to 48 kS/s with three stages of running sums (CIC). */
    private fun baseband(iq: ByteArray, length: Int, center: Long, rate: Int, f: Long): Pair<DoubleArray, DoubleArray>? {
        val r = rate / OUT_RATE
        if (r < 2 || rate % OUT_RATE != 0) return null
        val samples = length / 2
        val out = samples / r - 4
        if (out < 500) return null
        val step = -2 * PI * (f - center) / rate
        val cs = cos(step); val sn = sin(step)
        var pr = 1.0; var pi = 0.0
        val i3 = DoubleArray(samples / r); val q3 = DoubleArray(samples / r)
        var a1 = 0.0; var a2 = 0.0; var a3 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0
        for (n in 0 until samples / r * r) {
            val x = ((iq[2 * n].toInt() and 0xff) - 127.5) / 128; val y = ((iq[2 * n + 1].toInt() and 0xff) - 127.5) / 128
            val re = x * pr - y * pi; val im = x * pi + y * pr
            a1 += re; a2 += a1; a3 += a2; b1 += im; b2 += b1; b3 += b2
            if (n % r == r - 1) { i3[n / r] = a3; q3[n / r] = b3 }
            val t = pr * cs - pi * sn; pi = pr * sn + pi * cs; pr = t
            if (n and 1023 == 0) { val m = hypot(pr, pi); pr /= m; pi /= m }
        }
        fun comb(x: DoubleArray): DoubleArray {
            var y = x
            repeat(3) { y = DoubleArray(y.size) { k -> y[k] - if (k > 0) y[k - 1] else 0.0 } }
            val g = r.toDouble() * r * r
            return DoubleArray(out) { y[it + 4] / g }
        }
        return comb(i3) to comb(q3)
    }

    private fun lowpass(i: DoubleArray, q: DoubleArray, cut: Double): Pair<DoubleArray, DoubleArray> = lowpass(i, cut) to lowpass(q, cut)

    /** 48 kS/s at 4800 symbols/s: every 10th sample is a symbol; the best of the 10 moments, as the
     *  mean of the magnitudes over their spread (high when the levels stand apart). */
    private fun eye(signal: DoubleArray): Double {
        // without the slow part (a frequency offset, an FM that drifts): only the symbols' own swing
        val x = withoutDrift(signal, 480)
        var best = 0.0
        for (k in 0 until OUT_RATE / 4_800) {
            val v = (k until x.size step OUT_RATE / 4_800).map { abs(x[it]) }
            if (v.size < 50) continue
            val mean = v.average(); val spread = kotlin.math.sqrt(v.sumOf { (it - mean) * (it - mean) } / v.size)
            if (spread > 0) best = maxOf(best, mean / spread)
        }
        return best
    }

    private fun withoutDrift(x: DoubleArray, window: Int): DoubleArray {
        if (x.size < window) { val m = x.average(); return DoubleArray(x.size) { x[it] - m } }
        val prefix = DoubleArray(x.size + 1); for (i in x.indices) prefix[i + 1] = prefix[i] + x[i]
        return DoubleArray(x.size) { i ->
            val a = (i - window / 2).coerceIn(0, x.size - window)
            x[i] - (prefix[a + window] - prefix[a]) / window
        }
    }

    private fun lowpass(x: DoubleArray, cut: Double): DoubleArray {
        val taps = 63
        val h = DoubleArray(taps) { k ->
            val t = k - (taps - 1) / 2.0
            val sinc = if (t == 0.0) 1.0 else sin(2 * PI * cut / OUT_RATE * t) / (2 * PI * cut / OUT_RATE * t)
            sinc * (0.54 - 0.46 * cos(2 * PI * k / (taps - 1)))
        }
        val sum = h.sum(); for (k in h.indices) h[k] /= sum
        return DoubleArray(x.size) { n ->
            var a = 0.0
            for (k in 0 until taps) { val m = n + k - (taps - 1) / 2; if (m in x.indices) a += h[k] * x[m] }
            a
        }
    }

    /** How strongly [x] repeats at [hz]: 0 not at all, towards 1 only that. */
    internal fun line(x: DoubleArray, hz: Double): Double {
        val mean = x.average()
        var re = 0.0; var im = 0.0; var total = 0.0
        val w = 2 * PI * hz / OUT_RATE
        for (n in x.indices) { val v = x[n] - mean; re += v * cos(w * n); im += v * sin(w * n); total += abs(v) }
        return if (total == 0.0) 0.0 else hypot(re, im) / total
    }

    /** The highest peak of the audio between 200 and 4000 Hz over its average. */
    private fun tonePeak(d: DoubleArray): Double {
        val mean = d.average()
        val win = DoubleArray(d.size) { (d[it] - mean) * (0.5 - 0.5 * cos(2 * PI * it / (d.size - 1))) }
        val resolution = OUT_RATE.toDouble() / d.size
        var peak = 0.0; var sum = 0.0; var count = 0
        var f = 200.0
        while (f < 4_000) {
            val w = 2 * PI * f / OUT_RATE
            var re = 0.0; var im = 0.0
            for (n in win.indices) { re += win[n] * cos(w * n); im += win[n] * sin(w * n) }
            val p = re * re + im * im
            if (p > peak) peak = p
            sum += p; count++
            f += resolution
        }
        return if (sum == 0.0) 0.0 else peak / (sum / count)
    }

}
