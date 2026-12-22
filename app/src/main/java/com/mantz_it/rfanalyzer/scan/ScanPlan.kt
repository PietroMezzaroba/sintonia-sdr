package com.mantz_it.rfanalyzer.scan

/**
 * Where the search looks next: position after position, and in between again where somebody was heard,
 * so a short transmission there isn't missed. No Android in here: tested in TestScanPlan.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
class ScanPlan(private val size: Int, start: Int = 0) {
    companion object {
        /** After this many new positions one look goes to where somebody was heard. */
        const val SWEEP_LOOKS = 4
        /** But not sooner than this after the last look there. */
        const val PAUSE_MS = 1_500L
    }

    /** The next position of the round; the search goes on from here when it is started again. */
    var sweep = Math.floorMod(start, size)
        private set
    /** Where to look now. */
    var step = sweep
        private set
    /** Whether [step] is one of the looks in between. */
    var extra = false
        private set
    private var sinceExtra = 0
    private val lookedMs = LongArray(size) { Long.MIN_VALUE / 2 }

    /** [step] has been looked at; [active]: the positions where somebody was heard lately. True if that ended a round. */
    fun next(now: Long, active: Collection<Int>): Boolean {
        lookedMs[step] = now
        var ended = false
        if (!extra) {
            ended = sweep == size - 1
            sweep = (sweep + 1) % size
            sinceExtra++
        }
        val again = if (sinceExtra < SWEEP_LOOKS) null
            else active.filter { it != sweep && it in 0 until size && now - lookedMs[it] >= PAUSE_MS }.minByOrNull { lookedMs[it] }
        extra = again != null
        if (again != null) sinceExtra = 0
        step = again ?: sweep
        return ended
    }
}

/**
 * What the search remembers for the next time, also after the app was closed: the gain that suits each
 * position (in tenths of a dB, by its centre in MHz, so all bands share it) and where each band's round stopped.
 */
class ScanMemory {
    private val gains = java.util.TreeMap<Int, Int>()
    private val steps = java.util.EnumMap<ScanBand, Int>(ScanBand::class.java)

    private fun mhz(center: Long) = (center / 1_000_000).toInt()

    @Synchronized fun gain(center: Long): Int? = gains[mhz(center)]
    @Synchronized fun setGain(center: Long, tenths: Int) { gains[mhz(center)] = tenths }
    @Synchronized fun step(band: ScanBand): Int = steps[band] ?: 0
    @Synchronized fun setStep(band: ScanBand, step: Int) { steps[band] = step }

    @Synchronized fun save(): String =
        steps.entries.joinToString(",") { "${it.key.name}=${it.value}" } + "|" + gains.entries.joinToString(",") { "${it.key}=${it.value}" }

    /** Adds what [text] (from [save]) knows and this doesn't yet; what it can't read is left out. */
    @Synchronized fun load(text: String) {
        fun pairs(s: String) = s.split(',').mapNotNull { p -> p.split('=').takeIf { it.size == 2 }?.let { (k, v) -> v.toIntOrNull()?.takeIf { it >= 0 }?.let { k to it } } }
        for ((k, v) in pairs(text.substringBefore('|'))) ScanBand.entries.firstOrNull { it.name == k }?.let { steps.putIfAbsent(it, v) }
        for ((k, v) in pairs(text.substringAfter('|', ""))) k.toIntOrNull()?.let { gains.putIfAbsent(it, v) }
    }
}
