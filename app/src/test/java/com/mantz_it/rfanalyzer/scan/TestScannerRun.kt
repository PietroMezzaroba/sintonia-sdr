package com.mantz_it.rfanalyzer.scan

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Job
import com.mantz_it.rfanalyzer.ui.tabs.DemodulationMode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mantz_it.rfanalyzer.database.AppStateRepository
import com.mantz_it.rfanalyzer.ui.tabs.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** The whole search against a radio made here, in real time: noise and some stations, and what is received shows a change of frequency or gain only later. */
class TestScannerRun {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = true
    private var radioThread: Thread? = null
    private var radio: Radio? = null

    @After fun tearDown() { Scanner.stop(); running = false; radioThread?.join(); Scanner.clear(ScanBand.SEA); Scanner.clear(ScanBand.AIR); Scanner.clear(ScanBand.SRD868); scope.cancel() }

    private class Station(val frequency: Long, /** Above the noise of one FFT bin, at any gain. */ val snr: Float)
    private inner class Radio(val asr: AppStateRepository, val packet: Int, val usualDelayMs: Int, val stations: List<Station>, /** Noise at the top gain, in steps of the converter. */ val noise: Double) : Scanner.Gain {
        override val steps = intArrayOf(0, 87, 144, 197, 229, 280, 328, 372, 421, 496)
        private inner class Change(val ns: Long, val frequency: Long, val gain: Int)
        private val changes = ConcurrentLinkedDeque<Change>()
        @Volatile private var gain = 0
        private var delayMs = usualDelayMs
        private var tunes = 0
        /** Every third change of frequency takes this much longer than one of the gain. */
        @Volatile var lateMs = 0
        val looks = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Int>>() // frequency and gain, when they changed
        private fun changed() { changes += Change(System.nanoTime() + delayMs * 1_000_000L, asr.sourceFrequency.value, gain); looks += asr.sourceFrequency.value to gain }
        override fun set(tenths: Int) { gain = tenths; changed() }
        @Volatile var restores = 0
        override fun restore() { restores++ }
        /** How far this radio was behind the time at worst, in ns. */
        @Volatile var late = 0L
        private val noises = FloatArray(2 * LOOP).also { val r = Random(3); for (i in it.indices) it[i] = r.nextGaussian().toFloat() }
        private val loops = HashMap<Pair<Long, Int>, ByteArray>()
        /** 0.1 s of what comes in at a frequency and gain; the stations go round in it without a jump. */
        private fun received(c: Change) = loops.getOrPut(c.frequency to c.gain) {
            val a = (noise * 10.0.pow((c.gain - 496) / 200.0)).toFloat()
            val x = FloatArray(2 * LOOP) { noises[it] * a + 128f }
            for (s in stations) {
                val turns = Math.round((s.frequency - c.frequency) * LOOP.toDouble() / Scanner.RATE)
                if (abs(turns) >= LOOP / 2) continue
                val level = a * 1.4 * 10.0.pow((s.snr - 10 * log10(SignalFinder.N / 1.73)) / 20)
                val stepRe = cos(2 * PI * turns / LOOP); val stepIm = sin(2 * PI * turns / LOOP); var re = level; var im = 0.0
                for (i in 0 until LOOP) { x[2 * i] += re.toFloat(); x[2 * i + 1] += im.toFloat(); val r = re * stepRe - im * stepIm; im = re * stepIm + im * stepRe; re = r }
            }
            ByteArray(2 * LOOP) { x[it].toInt().coerceIn(0, 255).toByte() }
        }

        init {
            changes += Change(0, asr.sourceFrequency.value, 0)
            asr.sourceFrequency.addOnChangedListener { delayMs = usualDelayMs + if (++tunes % 3 == 0) lateMs else 0; changed(); delayMs = usualDelayMs }
            radioThread = thread {
                val bytes = ByteArray(packet); var n = 0L
                val start = System.nanoTime()
                while (running) {
                    val length = packet / 2
                    val firstNs = start + n * 1_000_000_000L / Scanner.RATE
                    val endNs = start + (n + length) * 1_000_000_000L / Scanner.RATE
                    (endNs - System.nanoTime()).let { if (it > 0) Thread.sleep(it / 1_000_000, (it % 1_000_000).toInt()) }
                    late = maxOf(late, System.nanoTime() - endNs)
                    var i = 0
                    while (i < length) {
                        val t = firstNs + i * 1_000_000_000L / Scanner.RATE
                        while (changes.size > 1 && changes.elementAt(1).ns <= t) changes.pollFirst()
                        val from = ((n + i) % LOOP).toInt()
                        System.arraycopy(received(changes.peekFirst()!!), 2 * from, bytes, 2 * i, 2 * CHUNK)
                        i += CHUNK
                    }
                    n += length
                    Scanner.feed(bytes, packet, asr.sourceFrequency.value, asr.sourceSampleRate.value.toInt(), true)
                }
            }
        }
    }

    private companion object { const val LOOP = 1 shl 18; const val CHUNK = 512 }

    private fun newRadio(asr: AppStateRepository, packet: Int, delayMs: Int, stations: List<Station>, noise: Double) = Radio(asr, packet, delayMs, stations, noise).also { radio = it }

    private fun repository() = AppStateRepository(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("${System.nanoTime()}.preferences_pb").also { it.delete() } })
        .also { runBlocking { loaded(it) }; it.sourceType.set(SourceType.RTLSDR) }

    /** A computer too busy to play the radio in real time proves nothing: skipped then. */
    private fun inTime() = assumeTrue("the computer is too busy", (radio?.late ?: 0) < 40_000_000)

    private fun waitFor(what: String, ms: Long, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!condition()) { inTime(); assertTrue("$what: ${Scanner.state.value}", System.currentTimeMillis() < end); Thread.sleep(5) }
    }

    @Test fun aRoundIsShortAndEverySignalIsWhereItBelongs() {
        val stations = listOf(Station(121_500_000, 30f), Station(128_100_000, 25f), Station(135_300_000, 20f))
        // A change that arrives early in a packet of 55 ms costs one packet of waiting, a few ms later two, and the
        // window then ends one later: 164 or 301-328 ms, as the computer's timer happens to be. The dongle sends 32768.
        for ((packet, longest) in listOf(262_144 to 350L, 32_768 to 150L)) {
            val asr = repository(); val radio = newRadio(asr, packet, 8, stations, 9.0)
            Scanner.start(ScanBand.AIR, asr, { radio }) {}
            waitFor("two rounds", 20_000) { Scanner.state.value.round >= 2 }
            val s = Scanner.state.value
            println("packets of $packet: a round of ${s.steps} positions in ${s.roundMs} ms, ${s.roundMs / s.steps} ms each; the radio was at most ${radio.late / 1_000_000} ms late")
            assertTrue("${s.roundMs}", s.roundMs / s.steps < longest)
            assertEquals(stations.map { it.frequency }, s.hits.filter { HitList.shown(it) }.map { it.identity.frequency }.sorted())
            Scanner.stop(); running = false; radioThread!!.join(); running = true; Scanner.clear(ScanBand.AIR)
        }
    }

    @Test fun aNetworkThatIsLateMovesNoSignal() {
        val asr = repository(); val radio = newRadio(asr, 16_384, 180, listOf(Station(121_500_000, 30f)), 9.0)
        Scanner.start(ScanBand.AIR, asr, { radio }) {}
        waitFor("a round", 20_000) { Scanner.state.value.round >= 1 }
        assertEquals(listOf(121_500_000L), Scanner.state.value.hits.filter { HitList.shown(it) }.map { it.identity.frequency })
    }

    @Test fun whatComesLateIsNoSignalOfTheNextPosition() {
        val stations = listOf(Station(121_500_000, 30f), Station(128_100_000, 30f), Station(129_700_000, 30f), Station(135_300_000, 30f))
        val asr = repository(); val radio = newRadio(asr, 32_768, 8, stations, 9.0); radio.lateMs = 70
        Scanner.start(ScanBand.AIR, asr, { radio }) {}
        waitFor("four rounds", 20_000) { Scanner.state.value.round >= 4 }
        assertEquals(stations.map { it.frequency }, Scanner.state.value.hits.map { it.identity.frequency }.sorted())
    }

    @Test fun goesOnWhereItStoppedAndListensAgainWhereItWasDeaf() {
        // at the gain it starts with the noise is less than one step of the converter
        val asr = repository(); val radio = newRadio(asr, 32_768, 8, listOf(Station(156_800_000, 14f)), 3.0)
        Scanner.start(ScanBand.SEA, asr, { radio }) {}
        waitFor("the first position", 20_000) { Scanner.state.value.hits.isNotEmpty() }
        assertEquals("found in the first round", 0, Scanner.state.value.round)
        assertEquals(496, Scanner.state.value.hits.first().gain)
        waitFor("the second position", 20_000) { asr.sourceFrequency.value > 158_000_000 }
        val next = asr.sourceFrequency.value
        Scanner.stop()
        assertTrue(asr.scanMemory.value, asr.scanMemory.value.contains("SEA="))
        radio.looks.clear()
        Scanner.start(ScanBand.SEA, asr, { radio }) {}
        waitFor("going on", 20_000) { Scanner.state.value.status == ScanStatus.RUNNING }
        assertEquals(next, radio.looks.first { it.first > 150_000_000 }.first)
    }

    /** What is set before it is loaded is lost. */
    private suspend fun loaded(asr: AppStateRepository) = (listOf(asr.sourceType, asr.demodulationMode, asr.viewportSampleRate, asr.viewportFrequency, asr.channelFrequency, asr.beforeScan, asr.scanMemory) +
        asr.sourceFrequencies.values + asr.sourceSampleRates.values).forEach { it.awaitInitialized() }

    private fun running() = waitFor("running", 20_000) { Scanner.state.value.status == ScanStatus.RUNNING }

    @Test fun afterStopNothingIsTouchedAnyMore() {
        val asr = repository(); val radio = newRadio(asr, 32_768, 8, listOf(Station(868_300_000, 30f)), 9.0); val r = Random(1)
        asr.sourceFrequency.set(98_000_000)
        repeat(20) {
            Scanner.start(ScanBand.SRD868, asr, { radio }) {}
            running(); Thread.sleep(r.nextInt(120).toLong())
            Scanner.stop(); val looks = radio.looks.size
            Thread.sleep(80)
            assertEquals(ScanStatus.STOPPED, Scanner.state.value.status)
            assertEquals(98_000_000L, asr.sourceFrequency.value)
            assertEquals("changes after stop", looks, radio.looks.size)
        }
        assertEquals(20, radio.restores)
    }

    @Test fun whoTunesDuringASearchKeepsTheRadio() {
        val asr = repository(); val radio = newRadio(asr, 32_768, 8, listOf(Station(121_500_000, 30f)), 9.0)
        asr.demodulationMode.set(DemodulationMode.WFM)
        for (band in listOf(ScanBand.AIR, ScanBand.SRD868)) repeat(3) {
            Scanner.start(band, asr, { radio }) {}
            running(); Thread.sleep(300L + 70 * it)
            asr.sourceFrequency.set(100_000_000)
            waitFor("the end of the search", 4_000) { Scanner.state.value.status == ScanStatus.STOPPED }
            assertEquals(100_000_000L, asr.sourceFrequency.value)
            assertEquals("heard again", DemodulationMode.WFM, asr.demodulationMode.value)
        }
        assertEquals(6, radio.restores)
    }

    @Test fun aFileOpenedWithTheRadioOffKeepsItsSettings() {
        // off at any moment, also while the search measures the delay
        for (wait in listOf(0L, 40L, 150L, 400L, 700L, 1_000L)) {
            running = true
            val asr = repository(); val radio = newRadio(asr, 32_768, 8, listOf(Station(121_500_000, 30f)), 9.0)
            asr.sourceFrequency.set(98_000_000); asr.sourceSampleRate.set(1_000_000)
            Scanner.start(ScanBand.AIR, asr, { if (running) radio else null }) {}
            Thread.sleep(wait)
            running = false; radioThread!!.join()
            asr.sourceType.set(SourceType.FILESOURCE); asr.sourceFrequency.set(7_100_000); asr.sourceSampleRate.set(500_000); asr.viewportFrequency.set(7_100_000)
            waitFor("the end of the search", 5_000) { Scanner.state.value.status == ScanStatus.STOPPED }
            assertEquals(listOf(7_100_000L, 500_000L, 7_100_000L), listOf(asr.sourceFrequency.value, asr.sourceSampleRate.value, asr.viewportFrequency.value))
            asr.sourceType.set(SourceType.RTLSDR)
            assertEquals("the dongle's own", listOf(98_000_000L, 1_000_000L), listOf(asr.sourceFrequency.value, asr.sourceSampleRate.value))
        }
    }

    @Test fun anAppKilledDuringASearchComesBackAsItWas() {
        val file = folder.newFile("killed.preferences_pb").also { it.delete() }
        val first = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val asr = AppStateRepository(PreferenceDataStoreFactory.create(scope = first) { file })
        runBlocking { loaded(asr); Scanner.recover(asr) }
        asr.sourceType.set(SourceType.RTLSDR); asr.demodulationMode.set(DemodulationMode.WFM); asr.sourceFrequency.set(98_000_000); asr.sourceSampleRate.set(1_000_000)
        val radio = newRadio(asr, 32_768, 8, emptyList(), 9.0)
        Scanner.start(ScanBand.SRD868, asr, { radio }) {}
        running(); Thread.sleep(1_000)
        runBlocking { first.coroutineContext[Job]!!.cancelAndJoin() } // nothing is saved any more, not even by stop()
        Scanner.stop()
        val again = AppStateRepository(PreferenceDataStoreFactory.create(scope = scope) { file })
        runBlocking { loaded(again) }
        assertTrue("the search had changed it", again.sourceFrequency.value > 800_000_000)
        runBlocking { Scanner.recover(again) }
        assertEquals(listOf(98_000_000L, 1_000_000L, DemodulationMode.WFM), listOf(again.sourceFrequency.value, again.sourceSampleRate.value, again.demodulationMode.value))
        assertEquals("", again.beforeScan.value)
    }

    @Test fun aChannelBetweenTwoPositionsIsOneSignal() {
        val finder = SignalFinder(Scanner.RATE); val random = Random(5); val f = 450_000_000L; val n = 131_072
        fun iq(center: Long, seed: Int) = ByteArray(2 * n).also { out ->
            val level = 9 * 1.4 * 10.0.pow((40 - 10 * log10(SignalFinder.N / 1.73)) / 20); var turn = 0.0
            for (i in 0 until n) {
                val t = i / 2.4e6 + seed
                turn += 2 * PI * (f - center + 1_500 * sin(2 * PI * 700 * t) + 1_000 * sin(2 * PI * 1_130 * t + 1)) / 2.4e6 // a voice
                out[2 * i] = (128 + 9 * random.nextGaussian() + level * cos(turn)).toInt().coerceIn(0, 255).toByte()
                out[2 * i + 1] = (128 + 9 * random.nextGaussian() + level * sin(turn)).toInt().coerceIn(0, 255).toByte()
            }
        }
        val list = HitList(); var now = 0L
        repeat(4) { round -> Scanner.positions(ScanBand.UHF_NET).forEachIndexed { step, (center, range) ->
            if (abs(center - f) < 1_200_000) list.add(step, finder.look(iq(center, round), 2 * n, center, range.first, range.last, 8_000).signals, 280, now)
            now += 100
        } }
        val hits = list.hits().filter { HitList.shown(it) }
        assertEquals(hits.map { "${it.identity.frequency} ${it.bandwidth} ${it.snr}" }.toString(), 1, hits.size)
        assertTrue("${hits[0].bandwidth}", hits[0].bandwidth > 7_000)
    }
}
