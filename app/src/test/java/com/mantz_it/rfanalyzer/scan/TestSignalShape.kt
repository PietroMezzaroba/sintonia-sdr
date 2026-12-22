package com.mantz_it.rfanalyzer.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

class TestSignalShape {
    private val rate = 2_400_000
    private val n = 131_072
    private val center = 460_004_000L

    /** 8 bit samples of a signal at [offset] Hz given as phase and amplitude per sample, in noise. */
    private fun iq(seed: Long, offset: Double, snrAmp: Double, signal: (Int) -> Pair<Double, Double>): ByteArray {
        val r = Random(seed); val out = ByteArray(2 * n); var carrier = 0.0
        for (k in 0 until n) {
            val (ph, a) = signal(k)
            carrier += 2 * PI * offset / rate
            val i = a * snrAmp * cos(carrier + ph) + r.nextGaussian() * 4; val q = a * snrAmp * sin(carrier + ph) + r.nextGaussian() * 4
            out[2 * k] = Math.round(i + 127.5).coerceIn(0, 255).toInt().toByte(); out[2 * k + 1] = Math.round(q + 127.5).coerceIn(0, 255).toInt().toByte()
        }
        return out
    }

    /** Frequency levels at [baud], Gaussian-smoothed, integrated to phase. */
    private fun fsk(seed: Long, baud: Int, levels: DoubleArray): (Int) -> Pair<Double, Double> {
        val r = Random(seed); val sps = rate.toDouble() / baud
        val syms = DoubleArray(n / sps.toInt() + 4) { levels[r.nextInt(levels.size)] }
        val smooth = DoubleArray(n); val span = (sps / 2).toInt()
        var phase = 0.0; val ph = DoubleArray(n)
        for (k in 0 until n) {
            var a = 0.0; var w = 0.0
            for (j in -span..span step 25) { val s = syms[((k + j).coerceIn(0, n - 1) / sps).toInt()]; val g = exp(-(j.toDouble() / span) * (j.toDouble() / span) * 2); a += s * g; w += g }
            smooth[k] = a / w; phase += 2 * PI * smooth[k] / rate; ph[k] = phase
        }
        return { k -> ph[k] to 1.0 }
    }

    /** π/4-DQPSK at 18 ksym/s with raised-cosine-ish amplitude dips between symbols. */
    private fun tetra(seed: Long): (Int) -> Pair<Double, Double> {
        val r = Random(seed); val sps = rate / 18_000.0
        val steps = doubleArrayOf(PI / 4, 3 * PI / 4, -PI / 4, -3 * PI / 4)
        val phases = DoubleArray(n / sps.toInt() + 2); for (s in 1 until phases.size) phases[s] = phases[s - 1] + steps[r.nextInt(4)]
        return { k ->
            val t = k / sps; val s = t.toInt(); val frac = t - s
            val p = phases[s] + (phases[s + 1] - phases[s]) * (if (frac < 0.5) 0.0 else (frac - 0.5) * 2)
            p to (0.55 + 0.45 * cos(2 * PI * frac).let { it * it })
        }
    }

    private fun shape(b: ByteArray, offset: Long, bw: Int) = SignalShape.of(b, b.size, center, rate, FoundSignal(center + offset, bw, 30f))

    @Test fun dmrLikeFourLevels() {
        for (seed in 1L..4L) assertEquals(Shape.DIGITAL_4800, shape(iq(seed, 150_000.0, 30.0, fsk(seed, 4_800, doubleArrayOf(-1944.0, -648.0, 648.0, 1944.0))), 150_000, 9_000))
    }

    @Test fun tetraLike() {
        for (seed in 1L..4L) assertEquals(Shape.TETRA, shape(iq(seed, -200_000.0, 30.0, tetra(seed)), -200_000, 22_000))
    }

    @Test fun analogIsNotDigital() {
        val tone = { f: Double, dev: Double -> { k: Int -> dev / f * sin(2 * PI * f * k / rate) to 1.0 } }
        for (f in listOf(1_000.0, 1_600.0, 1_750.0, 2_400.0)) assertEquals("tone $f", Shape.UNKNOWN, shape(iq(7, 100_000.0, 30.0, tone(f, 2_500.0)), 100_000, 8_000))
        val r = Random(3); var v = 0.0
        val voice = DoubleArray(n) { v = 0.999 * v + r.nextGaussian() * 60; v }
        var acc = 0.0; val ph = DoubleArray(n) { acc += 2 * PI * voice[it] / rate; acc }
        assertEquals(Shape.UNKNOWN, shape(iq(3, 100_000.0, 30.0) { k -> ph[k] to 1.0 }, 100_000, 8_000))
        assertEquals(Shape.UNKNOWN, shape(iq(4, 100_000.0, 0.0) { 0.0 to 0.0 }, 100_000, 8_000))
        // speech-like audio: many tones from 300 to 3000 Hz, ±2.5 kHz deviation, with a frequency offset
        for (seed in 1L..6L) {
            val rr = Random(seed); val f = DoubleArray(40) { 300.0 + rr.nextDouble() * 2_700 }; val p0 = DoubleArray(40) { rr.nextDouble() * 2 * PI }; val a = DoubleArray(40) { 1 / (1 + f[it] / 800) }
            val norm = a.sum() / 2_500.0
            var ac = 0.0
            val speech = DoubleArray(n) { k -> var v = 0.0; for (j in 0 until 40) v += a[j] * sin(2 * PI * f[j] * k / rate + p0[j]); ac += 2 * PI * (v / norm / 2 + 400) / rate; ac }
            assertEquals("speech $seed", Shape.UNKNOWN, shape(iq(seed, 100_000.0, 30.0) { k -> speech[k] to 1.0 }, 100_000, 8_000))
        }
    }

    /** The recording of 20/12/2026 (SINTONIA_SCAN=folder with round.cu8, round.json, looks.txt). */
    @Test fun realRecording() {
        val base = System.getenv("SINTONIA_SCAN")?.let(::File)
        assumeTrue(base != null && File(base, "looks.txt").exists())
        val dirs = listOf(base!!) + (System.getenv("SINTONIA_SCAN_MORE")?.split(":")?.map(::File)?.filter { File(it, "looks.txt").exists() } ?: emptyList())
        val votes = HashMap<Long, MutableList<Shape>>()
        for (dir in dirs) readRecording(dir, votes)
        votes.toSortedMap().forEach { (f, v) -> println("SHAPE ${f / 1e6} ${v.groupingBy { it }.eachCount()}") }
        fun share(f: Long, s: Shape) = votes[f]!!.count { it == s }.toDouble() / votes[f]!!.size
        check(::share)
    }

    private fun readRecording(dir: File, votes: HashMap<Long, MutableList<Shape>>) {
        val rows = Regex("""\[(\d+), (\d+), (\d+), ([\d.]+), ([\d.]+)]""").findAll(File(dir, "round.json").readText()).map { it.groupValues[2].toLong() to it.groupValues[3].toInt() }.toList()
        val looks = File(dir, "looks.txt").readText().trim().split(Regex("\n(?=\\d\\d:\\d\\d:\\d\\d)"))
        RandomAccessFile(File(dir, "round.cu8"), "r").use { file ->
            var at = 0L
            for ((i, row) in rows.withIndex()) {
                val (c, size) = row
                val found = Regex("""\n\s+(\d+) (\d+) Hz ([\d.]+) dB""").findAll(looks[i]).map { FoundSignal(it.groupValues[1].toLong(), it.groupValues[2].toInt(), it.groupValues[3].toFloat()) }.filter(SignalShape::worthLooking).toList()
                if (found.isNotEmpty()) {
                    val b = ByteArray(size); file.seek(at); file.readFully(b)
                    for (s in found) votes.getOrPut(Math.round(s.frequency / 12_500.0) * 12_500) { mutableListOf() } += SignalShape.of(b, size, c, rate, s)
                }
                at += size
            }
        }
    }

    private fun check(share: (Long, Shape) -> Double) {
        assertTrue(share(462_500_000, Shape.TETRA) >= 0.8)
        assertTrue(share(462_650_000, Shape.TETRA) >= 0.6)
        assertTrue(share(172_125_000, Shape.DIGITAL_4800) == 1.0)
        assertTrue(share(460_125_000, Shape.DIGITAL_4800) >= 0.5)
        assertTrue(share(420_450_000, Shape.DIGITAL_4800) >= 0.8)
        assertEquals(0.0, share(160_700_000, Shape.DIGITAL_4800), 0.0)
        for (analog in listOf(455_950_000L, 145_700_000L, 465_950_000L)) assertEquals(analog.toString(), 0.0, share(analog, Shape.DIGITAL_4800), 0.0)
    }
}
