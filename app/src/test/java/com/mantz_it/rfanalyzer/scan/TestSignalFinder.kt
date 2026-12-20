package com.mantz_it.rfanalyzer.scan

import com.mantz_it.rfanalyzer.decoders.DecoderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class TestSignalFinder {
    private val rate = 2_400_000
    private val samples = 131_072
    private val center = 446_404_000L
    private val finder = SignalFinder(rate)

    /** Adds signals, as phase per sample and amplitude, to noise of [noise] (8 bit units). */
    private fun recording(seed: Long, noise: Double = 5.0, vararg signals: (Int) -> Pair<Double, Double>): ByteArray {
        val random = Random(seed)
        val out = ByteArray(2 * samples)
        for (n in 0 until samples) {
            var i = random.nextGaussian() * noise; var q = random.nextGaussian() * noise
            for (s in signals) { val (phase, a) = s(n); i += a * cos(phase); q += a * sin(phase) }
            out[2 * n] = Math.round(i + 127.5).coerceIn(0, 255).toInt().toByte()
            out[2 * n + 1] = Math.round(q + 127.5).coerceIn(0, 255).toInt().toByte()
        }
        return out
    }
    private fun carrier(f: Long, a: Double) = { n: Int -> 2 * PI * ((f - center) * n.toDouble() / rate % 1.0) to a }
    private fun voice(f: Long, a: Double): (Int) -> Pair<Double, Double> = { n ->
        2 * PI * ((f - center) * n.toDouble() / rate % 1.0) + 2.5 / 1.0 * sin(2 * PI * 1_000.0 * n / rate) + 1.2 * sin(2 * PI * 430.0 * n / rate) to a }
    /** Up-chirps with random symbols, from sample [start] for [length]. */
    private fun lora(f: Long, bw: Int, sf: Int, a: Double, start: Int, length: Int, seed: Long): (Int) -> Pair<Double, Double> {
        val symbol = (1 shl sf).toDouble() / bw * rate
        val random = Random(seed); val shifts = IntArray(5_000) { random.nextInt(1 shl sf) }
        var phase = 0.0
        return { n ->
            if (n < start || n >= start + length) 0.0 to 0.0
            else {
                val k = ((n - start) / symbol).toInt(); val x = ((n - start) / symbol - k + shifts[k % shifts.size].toDouble() / (1 shl sf)) % 1.0
                phase += 2 * PI * (f - center + bw * (x - 0.5)) / rate
                phase to a
            }
        }
    }
    private fun look(iq: ByteArray, merge: Int = 8_000) = finder.look(iq, iq.size, center, center - 1_000_000, center + 1_000_000, merge)

    @Test fun noiseAloneIsEmpty() {
        val n = (1L..60L).sumOf { look(recording(it)).signals.size }
        assertTrue("$n false signals in 60 looks", n <= 1)
    }

    @Test fun pmrVoiceIsNamed() {
        for (channel in 1..16) {
            val f = 446_006_250L + (channel - 1) * 12_500
            val found = look(recording(channel.toLong(), 5.0, voice(f, 3.0))).signals
            assertEquals("channel $channel: $found", 1, found.size)
            val id = BandPlan.identify(found[0].frequency, found[0].bandwidth, found[0].lora)
            assertEquals("PMR446 canale $channel", id.title)
            assertEquals(f, id.frequency)
        }
    }

    @Test fun neighbouringCarriersStaySeparate() {
        val found = look(recording(3, 5.0, carrier(446_500_000, 2.0), carrier(446_525_000, 2.0))).signals
        assertEquals("$found", 2, found.size)
        assertTrue(found.all { abs(it.frequency - 446_500_000) < 200 || abs(it.frequency - 446_525_000) < 200 })
    }

    @Test fun loraIsRecognised() {
        for ((bw, sf) in listOf(62_500 to 8, 125_000 to 7, 125_000 to 9, 250_000 to 11)) for (seed in 1L..4L) {
            val found = look(recording(seed, 5.0, lora(446_800_000, bw, sf, 8.0, 0, samples, seed)), 60_000).signals
            assertEquals("SF$sf/$bw: $found", 1, found.size)
            assertEquals("SF$sf/$bw: $found", bw, found[0].lora)
            assertTrue("$found", abs(found[0].frequency - 446_800_000) < bw / 8)
        }
    }

    @Test fun wideSearchIsQuietOnNoise() {
        val n = (101L..160L).sumOf { look(recording(it), 40_000).signals.size }
        assertTrue("$n false signals in 60 looks", n <= 1)
    }

    @Test fun shortBurstIsFound() {
        // 6 ms out of 55
        val found = look(recording(5, 5.0, lora(446_800_000, 125_000, 7, 8.0, 60_000, 14_400, 5)), 60_000).signals
        assertEquals("$found", 1, found.size)
    }

    @Test fun voiceIsNotLora() = assertTrue(look(recording(8, 5.0, voice(446_100_000, 20.0))).signals.all { it.lora == 0 })

    @Test fun ownCentreLineIsIgnored() = assertTrue(look(recording(9, 5.0, carrier(center, 6.0))).signals.isEmpty())

    @Test fun channelNames() {
        fun title(mhz: Double, bw: Int = 10_000, lora: Int = 0) = BandPlan.identify(Math.round(mhz * 1e6), bw, lora).title
        assertEquals("PMR446 canale 1", title(446.00625)); assertEquals("PMR446 canale 16", title(446.19375))
        assertEquals("Marina canale 16", title(156.8)); assertEquals("Marina canale 70", title(156.525))
        assertEquals("Marina canale 6", title(156.3)); assertEquals("Marina canale 72", title(156.625)); assertEquals("Marina canale 88", title(157.425))
        assertEquals("Marina canale 20, costiera", title(161.6)); assertEquals("AIS", title(161.975))
        assertEquals("LPD433 canale 1", title(433.075)); assertEquals("LPD433 canale 69", title(434.775))
        assertEquals("CB canale 23", title(27.255, 6_000)); assertEquals("CB canale 24", title(27.235, 6_000)); assertEquals("CB canale 40", title(27.405, 6_000))
        assertEquals("43 MHz canale 24", title(43.5875))
        assertEquals("APRS", title(144.8)); assertEquals("ACARS", title(131.7251)); assertEquals("Emergenza aerea", title(121.5, 6_000))
        assertEquals("MeshCore", title(869.618, 62_000, 62_500)); assertEquals("Meshtastic o LoRaWAN", title(869.525, 250_000, 250_000))
        assertEquals("LoRaWAN", title(868.1, 125_000, 125_000)); assertEquals("Z-Wave", title(868.42, 40_000)); assertEquals("Contatori", title(868.95, 150_000))
        assertEquals(118_008_333L, BandPlan.identify(118_008_100, 6_000).frequency)
        assertEquals(DecoderMode.RDS, BandPlan.identify(99_700_000, 180_000).decoder!!.first)
        assertEquals(99_700_000L, BandPlan.identify(99_700_000, 180_000).decoder!!.second.frequency)
        assertNull(BandPlan.identify(446_006_250, 10_000).decoder); assertNotNull(BandPlan.identify(433_920_000, 30_000).decoder)
        for (b in ScanBand.entries) for (r in b.ranges) { // no hole in the plan where the search goes
            var f = r.start; while (f < r.endInclusive - 0.001) { assertTrue("$f", title(f) != "Segnale sconosciuto"); f += 0.01 }
        }
    }

    /** Recordings of a real round, if there are any: prints what is found (SINTONIA_IQ=folder with round.cu8 and round.json). */
    @Test fun realRecordings() {
        val dir = System.getenv("SINTONIA_IQ")?.let(::File)
        assumeTrue(dir != null && dir.exists())
        val steps = Regex("""\[(\d+), (\d+), (\d+), ([\d.]+), ([\d.]+)]""").findAll(File(dir, "round.json").readText()).map { m -> m.groupValues.drop(1).map { it.toDouble() } }.toList()
        val seen = sortedMapOf<Long, MutableList<String>>()
        File(dir, "round.cu8").inputStream().buffered(1 shl 20).use { input ->
            for (s in steps) {
                val iq = input.readNBytes(s[2].toInt()); val c = s[1].toLong()
                val found = finder.look(iq, iq.size, c, c - 1_004_000, c + 996_000, if (c > 860_000_000) 40_000 else 8_000)
                for (f in found.signals) {
                    val id = BandPlan.identify(f.frequency, f.bandwidth, f.lora)
                    seen.getOrPut(id.frequency) { mutableListOf(id.title) } += "${s[0].toInt()}:${f.snr.toInt()}dB/${f.bandwidth / 1000}k${if (f.lora > 0) "L" else ""}"
                }
            }
        }
        seen.forEach { (f, v) -> println("REAL ${f / 1e6} ${v.joinToString(" ")}") }
    }
}
