package com.mantz_it.rfanalyzer.scan

import androidx.compose.ui.graphics.Color
import com.mantz_it.rfanalyzer.decoders.DecoderMode
import com.mantz_it.rfanalyzer.decoders.DecoderPreset
import com.mantz_it.rfanalyzer.ui.tabs.DemodulationMode
import java.util.Locale
import kotlin.math.abs

/**
 * What is heard where in Italy: turns a frequency and a bandwidth into "PMR446 canale 1".
 * A label says what the place is for, not who is transmitting.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
enum class SignalKind(val color: Color) {
    AIR(Color(0xFF6CC3FF)),
    SEA(Color(0xFF3FD9C0)),
    HAM(Color(0xFF9BE564)),
    FREE(Color(0xFFFFD34D)),
    NETWORK(Color(0xFFC9A6FF)),
    SENSOR(Color(0xFFFF8A73)),
    BROADCAST(Color(0xFFFFB44C)),
    SPACE(Color(0xFFE79BE0)),
    OTHER(Color(0xFFB8C0CC)),
}

data class Identity(
    val title: String,
    val detail: String,
    val kind: SignalKind,
    /** The channel's frequency where there is a raster, else what was measured. */
    val frequency: Long,
    val listen: DemodulationMode,
    val width: Int,
    val decoder: Pair<DecoderMode, DecoderPreset>? = null,
)

private class Segment(
    val range: ClosedFloatingPointRange<Double>, // MHz
    val name: String,
    val kind: SignalKind,
    val listen: DemodulationMode = DemodulationMode.NFM,
    val width: Int = 12_500,
    /** Channel spacing and the first channel, in Hz; 0: no raster. */
    val raster: Double = 0.0,
    val base: Double = 0.0,
    val detail: String = "",
    val channel: (Long) -> String? = { null },
)

private class Spot(
    val mhz: Double,
    val toleranceKhz: Double,
    val name: String,
    val detail: String = "",
    val kind: SignalKind? = null,
    /** The signal's bandwidth has to fit too. */
    val bandwidth: IntRange = 0..Int.MAX_VALUE,
    val decoder: (() -> Pair<DecoderMode, DecoderPreset>)? = null,
    val listen: DemodulationMode? = null,
    val width: Int? = null,
)

object BandPlan {
    private fun preset(mode: DecoderMode, index: Int = 0): () -> Pair<DecoderMode, DecoderPreset> = { mode to mode.presets[index] }

    private val CB = doubleArrayOf(
        26.965, 26.975, 26.985, 27.005, 27.015, 27.025, 27.035, 27.055, 27.065, 27.075, 27.085, 27.105, 27.115, 27.125, 27.135, 27.155, 27.165, 27.175, 27.185, 27.205,
        27.215, 27.225, 27.255, 27.235, 27.245, 27.265, 27.275, 27.285, 27.295, 27.305, 27.315, 27.325, 27.335, 27.345, 27.355, 27.365, 27.375, 27.385, 27.395, 27.405)

    /** "n" for a frequency on the raster first + (n-1)·spacing, n in 1..count. */
    private fun numbered(prefix: String, first: Long, spacing: Long, count: Int): (Long) -> String? = { f ->
        val n = Math.round((f - first).toDouble() / spacing).toInt()
        if (n in 0 until count) "$prefix ${n + 1}" else null
    }

    /** Marine VHF: channels 1-28 and 60-88 interleave in 25 kHz steps; coast stations of the duplex ones are 4.6 MHz higher. */
    internal fun marineChannel(f: Long): String? {
        fun ship(hz: Long): Int? {
            val n = Math.round((hz - 156_025_000L) / 25_000.0).toInt()
            return if (n !in 0..56) null else if (n % 2 == 0) 60 + n / 2 else 1 + n / 2
        }
        ship(f)?.let { return "Marina canale $it" }
        return ship(f - 4_600_000)?.let { "Marina canale $it, costiera" }
    }

    private val segments = listOf(
        Segment(26.960..27.410, "CB", SignalKind.FREE, width = 10_000, raster = 10_000.0, base = 26_965_000.0,
            channel = { f -> CB.indexOfFirst { abs(it * 1e6 - f) < 3_000 }.takeIf { it >= 0 }?.let { "CB canale ${it + 1}" } }),
        Segment(43.290..43.600, "Radio da lavoro 43 MHz", SignalKind.FREE, raster = 12_500.0, base = 43_300_000.0, channel = numbered("43 MHz canale", 43_300_000, 12_500, 24)),
        Segment(50.0..52.0, "Radioamatori 6 m", SignalKind.HAM),
        Segment(87.5..108.0, "Radio FM", SignalKind.BROADCAST, DemodulationMode.WFM, 95_000, 100_000.0, 87_500_000.0),
        Segment(108.0..117.975, "Radiofari per aerei", SignalKind.AIR, DemodulationMode.AM, 10_000, 50_000.0, 108_000_000.0, "VOR e ILS"),
        Segment(117.975..137.0, "Banda aerea", SignalKind.AIR, DemodulationMode.AM, 10_000, 25_000.0 / 3, 118_000_000.0, "torri, controllo e piloti"),
        Segment(137.0..138.0, "Satelliti meteo", SignalKind.SPACE, width = 25_000, detail = "Meteor e altri satelliti bassi"),
        Segment(138.0..144.0, "Militari", SignalKind.NETWORK, raster = 12_500.0, base = 138_000_000.0),
        Segment(144.0..144.4, "Radioamatori 2 m", SignalKind.HAM, DemodulationMode.USB, 3_000, detail = "telegrafia e SSB"),
        Segment(144.4..144.5, "Radiofari radioamatori 2 m", SignalKind.HAM, DemodulationMode.CW, 1_000),
        Segment(144.5..145.5745, "Radioamatori 2 m", SignalKind.HAM, raster = 12_500.0, base = 144_000_000.0),
        Segment(145.5745..145.794, "Ponte radioamatori 2 m", SignalKind.HAM, raster = 12_500.0, base = 144_000_000.0),
        Segment(145.794..146.0, "Radioamatori via satellite", SignalKind.HAM),
        Segment(146.0..156.0, "Reti radio VHF", SignalKind.NETWORK, raster = 12_500.0, base = 146_000_000.0, detail = "soccorso, servizi e aziende"),
        Segment(156.0..162.0376, "Marina e reti VHF", SignalKind.SEA, width = 25_000, raster = 25_000.0, base = 156_000_000.0, channel = ::marineChannel),
        Segment(162.0376..169.4, "Reti radio VHF", SignalKind.NETWORK, raster = 12_500.0, base = 162_000_000.0, detail = "soccorso, trasporti e aziende"),
        Segment(169.4..169.8125, "Contatori e sensori 169 MHz", SignalKind.SENSOR, raster = 12_500.0, base = 169_406_250.0, detail = "anche i contatori del gas"),
        Segment(169.8125..174.0, "Reti radio VHF", SignalKind.NETWORK, raster = 12_500.0, base = 162_000_000.0, detail = "soccorso, trasporti e aziende"),
        Segment(174.0..230.0, "Radio digitale DAB+", SignalKind.BROADCAST),
        Segment(230.0..380.0, "Aerei militari", SignalKind.AIR, DemodulationMode.AM, 12_500, 25_000.0, 230_000_000.0),
        Segment(380.0..400.0, "TETRA dei servizi d'emergenza", SignalKind.NETWORK, width = 25_000, raster = 25_000.0, base = 380_012_500.0, detail = "digitale cifrato, non si ascolta"),
        Segment(400.0..406.0, "Radiosonde meteo", SignalKind.SPACE, width = 12_500, raster = 10_000.0, base = 400_000_000.0, detail = "i palloni sonda"),
        Segment(406.0..406.1, "Boe di soccorso", SignalKind.SEA),
        Segment(406.1..430.0, "Reti radio UHF", SignalKind.NETWORK, raster = 12_500.0, base = 406_100_000.0, detail = "anche TETRA digitale"),
        Segment(430.0..433.05, "Radioamatori 70 cm", SignalKind.HAM, raster = 12_500.0, base = 430_000_000.0),
        Segment(433.05..434.79, "433 MHz", SignalKind.SENSOR, raster = 25_000.0, base = 433_075_000.0, detail = "telecomandi, sensori, radioline", channel = { f ->
            numbered("LPD433 canale", 433_075_000, 25_000, 69)(f) }),
        Segment(434.79..440.0, "Radioamatori 70 cm", SignalKind.HAM, raster = 12_500.0, base = 430_000_000.0),
        Segment(440.0..446.0, "Reti radio UHF", SignalKind.NETWORK, raster = 12_500.0, base = 440_000_000.0, detail = "servizi e aziende"),
        Segment(446.0..446.2, "PMR446", SignalKind.FREE, raster = 12_500.0, base = 446_006_250.0, detail = "radioline libere", channel = numbered("PMR446 canale", 446_006_250, 12_500, 16)),
        Segment(446.2..470.0, "Reti radio UHF", SignalKind.NETWORK, raster = 12_500.0, base = 440_000_000.0, detail = "servizi e aziende"),
        Segment(470.0..694.0, "TV digitale", SignalKind.BROADCAST),
        Segment(694.0..862.0, "Telefonia mobile", SignalKind.NETWORK),
        Segment(862.0..865.0, "Microfoni e cuffie senza fili", SignalKind.SENSOR, width = 25_000),
        Segment(865.0..868.0, "Sensori e RFID 865 MHz", SignalKind.SENSOR, width = 25_000),
        Segment(868.0..868.6, "868 MHz", SignalKind.SENSOR, width = 25_000, detail = "sensori, allarmi, domotica, LoRa"),
        Segment(868.6..868.7, "Allarmi 868 MHz", SignalKind.SENSOR, width = 25_000),
        Segment(868.7..869.2, "868 MHz", SignalKind.SENSOR, width = 25_000, detail = "sensori, allarmi, domotica"),
        Segment(869.2..869.25, "Telesoccorso", SignalKind.SENSOR, width = 25_000),
        Segment(869.25..869.4, "Allarmi 869 MHz", SignalKind.SENSOR, width = 25_000),
        Segment(869.4..869.65, "869 MHz ad alta potenza", SignalKind.SENSOR, width = 25_000, detail = "reti LoRa, sensori"),
        Segment(869.65..870.0, "869 MHz", SignalKind.SENSOR, width = 25_000, detail = "allarmi, domotica"),
        Segment(1_089.0..1_091.0, "Transponder degli aerei", SignalKind.AIR, detail = "ADS-B: usa Aerei Radar"),
    )

    private val WIDE = 80_000..400_000
    private val spots = listOf(
        Spot(121.5, 3.0, "Emergenza aerea"),
        Spot(131.525, 3.0, "ACARS", "messaggi degli aerei", decoder = preset(DecoderMode.ACARS, 1)),
        Spot(131.55, 3.0, "ACARS", "messaggi degli aerei", decoder = preset(DecoderMode.ACARS, 3)),
        Spot(131.725, 3.0, "ACARS", "messaggi degli aerei", decoder = preset(DecoderMode.ACARS, 0)),
        Spot(131.825, 3.0, "ACARS", "messaggi degli aerei", decoder = preset(DecoderMode.ACARS, 2)),
        Spot(136.725, 9.0, "VDL2", "dati degli aerei", bandwidth = 6_000..40_000, decoder = preset(DecoderMode.VDL2)),
        Spot(136.775, 9.0, "VDL2", "dati degli aerei", bandwidth = 6_000..40_000, decoder = preset(DecoderMode.VDL2)),
        Spot(136.825, 9.0, "VDL2", "dati degli aerei", bandwidth = 6_000..40_000, decoder = preset(DecoderMode.VDL2)),
        Spot(136.875, 9.0, "VDL2", "dati degli aerei", bandwidth = 6_000..40_000, decoder = preset(DecoderMode.VDL2)),
        Spot(136.975, 9.0, "VDL2", "dati degli aerei", bandwidth = 6_000..40_000, decoder = preset(DecoderMode.VDL2)),
        Spot(137.1, 70.0, "Satellite Meteor", "immagini meteo", bandwidth = 50_000..200_000),
        Spot(137.9, 70.0, "Satellite Meteor", "immagini meteo", bandwidth = 50_000..200_000),
        Spot(144.174, 4.0, "FT8 in 2 m", decoder = preset(DecoderMode.FT8, 9), listen = DemodulationMode.USB, width = 3_000),
        Spot(144.8, 6.0, "APRS", "posizioni dei radioamatori", decoder = preset(DecoderMode.APRS)),
        Spot(145.5, 5.0, "Chiamata radioamatori 2 m"),
        Spot(145.8, 6.0, "Stazione spaziale", "voce e immagini", SignalKind.SPACE, decoder = preset(DecoderMode.SSTV, 4)),
        Spot(145.825, 6.0, "APRS dallo spazio", "", SignalKind.SPACE, decoder = preset(DecoderMode.APRS, 1)),
        Spot(156.525, 8.0, "Marina canale 70", "chiamate digitali"),
        Spot(156.8, 8.0, "Marina canale 16", "chiamata e soccorso"),
        Spot(156.425, 8.0, "Marina canale 68", "bollettino Meteomar"),
        Spot(161.975, 10.0, "AIS", "posizioni delle navi", decoder = preset(DecoderMode.AIS)),
        Spot(162.025, 10.0, "AIS", "posizioni delle navi", decoder = preset(DecoderMode.AIS)),
        Spot(433.5, 5.0, "Chiamata radioamatori 70 cm", "o LPD433 canale 18", SignalKind.HAM, bandwidth = 0..20_000),
        Spot(433.775, 40.0, "LoRa APRS", "posizioni dei radioamatori", SignalKind.HAM, WIDE),
        Spot(433.92, 120.0, "Telecomandi e sensori 433", "cancelli, termometri, pneumatici", decoder = preset(DecoderMode.ISM, 0)),
        Spot(868.1, 35.0, "LoRaWAN", "canale 868,1", bandwidth = WIDE),
        Spot(868.3, 35.0, "LoRaWAN o sensori", "canale 868,3", bandwidth = WIDE, decoder = preset(DecoderMode.ISM, 1)),
        Spot(868.5, 35.0, "LoRaWAN", "canale 868,5", bandwidth = WIDE),
        Spot(868.3, 60.0, "Sensori 868", "termometri, allarmi, domotica", decoder = preset(DecoderMode.ISM, 1)),
        Spot(868.42, 35.0, "Z-Wave", "domotica"),
        Spot(869.85, 35.0, "Z-Wave", "domotica"),
        Spot(868.95, 90.0, "Contatori", "acqua, gas, calore (wM-Bus)"),
        Spot(869.618, 20.0, "MeshCore", "rete LoRa stretta", bandwidth = 35_000..95_000),
        Spot(869.525, 60.0, "Meshtastic o LoRaWAN", "rete LoRa", bandwidth = WIDE),
    )

    /** [looksLikeLora]: the bandwidth of a signal that looks like LoRa, else 0. */
    fun identify(measured: Long, bandwidth: Int, looksLikeLora: Int = 0): Identity {
        val mhz = measured / 1e6
        val lora = if (mhz in 433.0..434.8 || mhz in 863.0..870.0) looksLikeLora else 0
        val s = segments.firstOrNull { mhz >= it.range.start && mhz < it.range.endInclusive }
            ?: return Identity("Segnale sconosciuto", width(bandwidth), SignalKind.OTHER, measured, DemodulationMode.NFM, 12_500)
        val spot = spots.filter { abs(it.mhz - mhz) * 1e3 <= it.toleranceKhz && bandwidth in it.bandwidth }
            .minByOrNull { abs(it.mhz - mhz) * 1e3 / it.toleranceKhz }
        val onRaster = if (s.raster > 0) Math.round(s.base + Math.round((measured - s.base) / s.raster) * s.raster) else measured
        // a wide signal in a band of narrow channels is something else: leave it where it was measured
        val fits = s.raster > 0 && bandwidth <= maxOf(2.2 * s.raster, 30_000.0) && lora == 0
        val frequency = when {
            spot != null && spot.toleranceKhz <= 10 -> Math.round(spot.mhz * 1e6)
            fits -> onRaster
            else -> Math.round(measured / 1_000.0) * 1_000
        }
        val title = spot?.name ?: (if (fits) s.channel(onRaster) else null) ?: s.name
        val extra = when {
            lora > 0 -> "sembra LoRa, ${width(lora)}"
            spot != null && spot.detail.isNotEmpty() -> spot.detail
            title != s.name && s.detail.isEmpty() -> ""
            else -> s.detail
        }
        val listenWidth = spot?.width ?: s.width
        val decoder = spot?.decoder?.invoke()
            ?: if (s.kind == SignalKind.BROADCAST && s.listen == DemodulationMode.WFM) DecoderMode.RDS.let { it to it.presets[0].copy(frequency = frequency) } else null
        return Identity(title, extra, spot?.kind ?: s.kind, frequency, spot?.listen ?: s.listen, listenWidth, decoder)
    }

    fun width(hz: Int): String = if (hz >= 1_000) String.format(Locale.ITALY, if (hz % 1_000 == 0 || hz >= 100_000) "%.0f kHz" else "%.1f kHz", hz / 1e3) else "$hz Hz"
}

/** What can be searched. Up to 2 MHz the radio stays put and misses nothing; more means going round. */
enum class ScanBand(val label: String, val hint: String, vararg val ranges: ClosedFloatingPointRange<Double>) {
    ALL("VHF + UHF", "Tutto il giro: 118–174, 400–470 e 863–870 MHz", 118.0..174.0, 400.0..470.0, 863.0..870.0),
    AIR("Aerei", "Voce in AM, 118–137 MHz", 118.0..137.0),
    HAM_2M("2 metri", "Radioamatori, 144–146 MHz", 144.0..146.0),
    SEA("Marina", "Canali nautici e AIS, 156–162 MHz", 156.0..162.05),
    PMR("PMR446", "Le radioline libere, 16 canali", 446.0..446.2),
    ISM433("433", "Telecomandi, sensori, LPD433", 433.0..434.8),
    SRD868("868", "LoRa, sensori, contatori, allarmi", 867.95..869.95),
    HAM_70CM("70 cm", "Radioamatori, 430–440 MHz", 430.0..440.0),
    VHF_NET("Reti VHF", "Soccorso, trasporti, aziende, 146–174 MHz", 146.0..156.0, 162.0..174.0),
    UHF_NET("Reti UHF", "Servizi e aziende, 406–430 e 440–470 MHz", 406.0..430.0, 440.0..470.0),
    SONDE("Radiosonde", "Palloni meteo, 400–406 MHz", 400.0..406.0),
    AIR_MIL("Aerei militari", "Voce in AM, 230–380 MHz", 230.0..380.0),
    CB("CB e 43", "CB a 27 MHz e radio da lavoro a 43 MHz", 26.96..27.41, 43.29..43.6),
    FM("Radio FM", "Le stazioni che arrivano da te", 87.5..108.0),
}
