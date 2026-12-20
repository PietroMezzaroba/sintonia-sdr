package com.mantz_it.rfanalyzer.decoders

import androidx.compose.ui.graphics.Color
import com.mantz_it.rfanalyzer.ui.tabs.DemodulationMode
import org.json.JSONObject

/**
 * What can be decoded, where to listen for it and how it sounds best meanwhile.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
enum class DecoderGroup(val title: String, val color: Color) {
    AIRCRAFT("Aerei", Color(0xFF6CC3FF)),
    SEA("Mare e meteo", Color(0xFF3FD9C0)),
    HAM("Radioamatori", Color(0xFF9BE564)),
    BROADCAST("Radio FM", Color(0xFFFFB44C)),
    SENSORS("Sensori e telecomandi", Color(0xFFFF8A73)),
}

/** [frequency] is what the radio's channel is set to (0: stay); [listen] overrides the mode's; [settings] go to the decoder. */
data class DecoderPreset(
    val label: String,
    val frequency: Long,
    val listen: DemodulationMode? = null,
    val settings: String = "{}",
) {
    val reversed get() = JSONObject(settings).optBoolean("reverse")
    fun reversed(on: Boolean) = copy(settings = JSONObject(settings).put("reverse", on).toString())
}

private fun p(label: String, khz: Double, listen: DemodulationMode? = null, settings: String = "{}") =
    DecoderPreset(label, Math.round(khz * 1000), listen, settings)

/** How a decoder's frequency follows from the radio's channel. */
enum class Follow {
    /** It receives its fixed channels wherever they lie in the received band. */
    BAND,
    /** It decodes the radio's channel and moves with it. */
    CHANNEL,
}

enum class DecoderMode(
    /** The decoder's name in the native library. */
    val id: String,
    val title: String,
    val description: String,
    val group: DecoderGroup,
    val listen: DemodulationMode,
    val width: Int,
    val viewportSpan: Long,
    val presets: List<DecoderPreset>,
    val follow: Follow = Follow.CHANNEL,
    /** Added to the channel: the decoder wants the upper-sideband dial frequency, while the channel sits on the signal. */
    val offset: Long = 0,
    val hint: String = "",
) {
    ACARS("acars", "ACARS", "Messaggi di testo fra aerei e compagnie", DecoderGroup.AIRCRAFT, DemodulationMode.AM, 10_000, 400_000,
        listOf(p("131,725 Europa", 131_725.0), p("131,525", 131_525.0), p("131,825", 131_825.0), p("131,550", 131_550.0))),
    VDL2("vdl2", "VDL2", "L'ACARS di oggi: piani di volo, meteo, posizioni", DecoderGroup.AIRCRAFT, DemodulationMode.AM, 20_000, 600_000,
        listOf(p("136,975", 136_975.0)), Follow.BAND),
    HFDL("hfdl", "HFDL", "Aerei lontani, sopra gli oceani, in onde corte", DecoderGroup.AIRCRAFT, DemodulationMode.USB, 3_000, 20_000,
        listOf(p("6,529 Canarie", 6_529.0), p("8,948 Canarie", 8_948.0), p("11,348 Canarie", 11_348.0), p("13,303 Canarie", 13_303.0),
            p("17,928 Canarie", 17_928.0), p("8,927 Bahrein", 8_927.0), p("11,306 Bahrein", 11_306.0))),
    AIS("ais", "AIS", "Navi: nome, rotta, velocità, destinazione", DecoderGroup.SEA, DemodulationMode.NFM, 25_000, 200_000,
        listOf(p("161,975 + 162,025", 161_975.0)), Follow.BAND, hint = "Serve vedere il mare, o quasi: antenna in alto."),
    NAVTEX("navtex", "NAVTEX", "Avvisi ai naviganti e bollettini del mare", DecoderGroup.SEA, DemodulationMode.CW, 600, 5_000,
        listOf(p("518 kHz internazionale", 518.0), p("490 kHz nazionale", 490.0), p("4209,5 kHz", 4_209.5)), offset = -1_700,
        hint = "Le stazioni trasmettono a turno, 10 minuti ogni 4 ore."),
    WEFAX("wefax", "Meteofax", "Carte meteo trasmesse via radio", DecoderGroup.SEA, DemodulationMode.USB, 3_000, 10_000,
        listOf(p("3,855 Germania", 3_853.1), p("7,880 Germania", 7_878.1), p("13,8825 Germania", 13_880.6)),
        hint = "L'immagine parte da sola al segnale d'inizio della carta; ognuna dura 10–20 minuti."),
    DWD_RTTY("rtty", "RTTY meteo", "Bollettini della Germania, quasi sempre in onda", DecoderGroup.SEA, DemodulationMode.CW, 600, 5_000,
        listOf(p("4,583", 4_583.0, settings = DWD), p("7,646", 7_646.0, settings = DWD), p("10,1008", 10_100.8, settings = DWD),
            p("11,039", 11_039.0, settings = DWD), p("14,4673", 14_467.3, settings = DWD)), offset = -1_500,
        hint = "Buono per provare: trasmette di continuo."),
    FT8("ft8", "FT8", "Collegamenti da tutto il mondo, ogni 15 secondi", DecoderGroup.HAM, DemodulationMode.USB, 3_000, 10_000,
        listOf(p("80 m", 3_573.0), p("40 m", 7_074.0), p("30 m", 10_136.0), p("20 m", 14_074.0), p("17 m", 18_100.0), p("15 m", 21_074.0),
            p("12 m", 24_915.0), p("10 m", 28_074.0), p("6 m", 50_313.0), p("2 m", 144_174.0), p("160 m", 1_840.0))),
    FT4("ft4", "FT4", "Come FT8, ma in turni di 7,5 secondi", DecoderGroup.HAM, DemodulationMode.USB, 3_000, 10_000,
        listOf(p("80 m", 3_575.0), p("40 m", 7_047.5), p("30 m", 10_140.0), p("20 m", 14_080.0), p("17 m", 18_104.0), p("15 m", 21_140.0), p("10 m", 28_180.0))),
    WSPR("wspr", "WSPR", "Fari debolissimi, per vedere fin dove arriva l'antenna", DecoderGroup.HAM, DemodulationMode.USB, 3_000, 10_000,
        listOf(p("80 m", 3_568.6), p("40 m", 7_038.6), p("30 m", 10_138.7), p("20 m", 14_095.6), p("17 m", 18_104.6), p("15 m", 21_094.6), p("10 m", 28_124.6)),
        hint = "Un turno dura 2 minuti: i primi risultati arrivano alla fine."),
    JS8("js8", "JS8", "Messaggi scritti a mano su segnali debolissimi", DecoderGroup.HAM, DemodulationMode.USB, 3_000, 10_000,
        listOf(p("80 m", 3_578.0), p("40 m", 7_078.0), p("30 m", 10_130.0), p("20 m", 14_078.0), p("17 m", 18_104.0), p("15 m", 21_078.0), p("10 m", 28_078.0))),
    APRS("aprs", "APRS", "Posizioni e messaggi di radioamatori", DecoderGroup.HAM, DemodulationMode.NFM, 12_500, 100_000,
        listOf(p("144,800 Europa", 144_800.0), p("145,825 Stazione spaziale", 145_825.0))),
    PACKET("packet", "Packet", "Pacchetti AX.25 a 1200 o 9600 baud", DecoderGroup.HAM, DemodulationMode.NFM, 12_500, 100_000,
        listOf(p("144,800 a 1200", 144_800.0), p("144,800 a 9600", 144_800.0, settings = """{"baud":9600}"""))),
    CW("cw", "Morse", "Scrive il testo della telegrafia", DecoderGroup.HAM, DemodulationMode.CW, 400, 5_000,
        listOf(p("80 m", 3_530.0), p("40 m", 7_020.0), p("30 m", 10_115.0), p("20 m", 14_030.0), p("15 m", 21_030.0), p("10 m", 28_030.0)),
        hint = "Tocca la riga del segnale nella cascata per centrarlo."),
    PSK31("psk31", "PSK31", "Chiacchiere da tastiera", DecoderGroup.HAM, DemodulationMode.CW, 200, 5_000,
        listOf(p("80 m", 3_580.5), p("40 m", 7_040.5), p("30 m", 10_142.5), p("20 m", 14_070.5), p("15 m", 21_070.5), p("10 m", 28_120.5)), offset = -1_500,
        hint = "Tocca la riga del segnale nella cascata per centrarlo."),
    RTTY("rtty", "RTTY", "Telescrivente dei radioamatori", DecoderGroup.HAM, DemodulationMode.CW, 400, 5_000,
        listOf(p("80 m", 3_585.0), p("40 m", 7_045.0), p("20 m", 14_085.0), p("15 m", 21_085.0), p("10 m", 28_085.0)), offset = -1_500,
        hint = "Centra le due righe del segnale nella cascata."),
    SSTV("sstv", "SSTV", "Immagini dei radioamatori e della stazione spaziale", DecoderGroup.HAM, DemodulationMode.USB, 3_000, 10_000,
        listOf(p("14,230", 14_230.0), p("21,340", 21_340.0), p("28,680", 28_680.0), p("144,500", 144_500.0, DemodulationMode.NFM, FM),
            p("145,800 Stazione spaziale", 145_800.0, DemodulationMode.NFM, FM))),
    RDS("rds", "RDS", "Nome della radio e titolo in onda", DecoderGroup.BROADCAST, DemodulationMode.WFM, 95_000, 1_000_000,
        listOf(DecoderPreset("Sulla stazione che ascolti", 0)), hint = "Sposta il canale su un'altra stazione: il nome cambia da solo."),
    ISM("ism", "Sensori 433 / 868", "Termometri, meteo da giardino, pneumatici, campanelli", DecoderGroup.SENSORS, DemodulationMode.NFM, 25_000, 1_000_000,
        listOf(p("433,92", 433_920.0), p("868,3", 868_300.0)), Follow.BAND, hint = "I sensori parlano ogni minuto circa: lascialo acceso un po'."),
    ;

    fun decoderFrequency(channel: Long) = channel + offset

    /** Mark and space may be exchanged; a signal read the wrong way round gives nonsense. */
    val reversible get() = id == "rtty"
}

private const val DWD = """{"baud":50,"shiftHz":450,"reverse":true}"""
private const val FM = """{"fm":true}"""
