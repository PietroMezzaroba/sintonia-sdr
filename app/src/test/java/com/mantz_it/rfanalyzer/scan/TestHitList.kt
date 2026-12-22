package com.mantz_it.rfanalyzer.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TestHitList {
    private fun s(mhz: Double, snr: Float = 20f, bw: Int = 10_000) = FoundSignal(Math.round(mhz * 1e6), bw, snr)

    @Test fun steadyAndComingAndGoing() {
        val list = HitList(); var hits = emptyList<Hit>()
        for (i in 0 until 12) hits = list.add(0, listOfNotNull(s(446.00625), s(446.1, bw = 1_000), s(446.5).takeIf { i % 3 == 0 }), 280, i * 2_000L)
        assertEquals(3, hits.size)
        assertEquals(HitClass.STEADY, hits.first { it.identity.frequency == 446_006_250L }.kind)
        hits.first { it.identity.frequency == 446_500_000L }.let { assertEquals(HitClass.ACTIVE, it.kind); assertEquals(4, it.seen); assertEquals(12, it.looks) }
    }

    @Test fun oneSignalStaysOneEntry() {
        val list = HitList(); var hits = emptyList<Hit>()
        for (i in 0 until 20) hits = list.add(0, listOf(s(433.92 + (i % 5 - 2) * 0.004, 15f + i, 30_000)), 0, i * 1_000L)
        assertEquals("$hits", 1, hits.size)
        assertEquals(20, hits[0].seen)
    }

    @Test fun aFaintSingleLookIsForgotten() {
        val list = HitList()
        assertEquals(1, list.add(0, listOf(s(150.0, 10f)), 0, 0).size)
        var hits = emptyList<Hit>(); for (i in 1..4) hits = list.add(0, emptyList(), 0, i * 1_000L)
        assertTrue(hits.isEmpty())
    }

    @Test fun interferenceIsSetApart() {
        val list = HitList(); var hits = emptyList<Hit>()
        val comb = listOf(118.041, 118.523, 119.014, 119.508, 120.000, 120.492, 120.981, 121.477, 121.964).map { s(it, 14f, 33_000) }
        for (i in 0 until 8) hits = list.add(0, comb + s(120.205, 25f, 6_000) + s(460.8, 28f, 2_000) + s(462.5, 30f, 24_000), 0, i * 3_000L)
        assertEquals("$hits", 10, hits.count { it.kind == HitClass.INTERFERENCE })
        assertEquals(setOf(120_208_333L, 462_500_000L), hits.filter { it.kind == HitClass.STEADY }.map { it.identity.frequency }.toSet())
    }

    @Test fun whatWasShownStays() {
        val list = HitList()
        list.add(0, listOf(s(446.00625, 25f)), 0, 0)
        var hits = emptyList<Hit>(); for (i in 1..50) hits = list.add(0, if (i % 2 == 0) listOf(s(446.1, 11f)) else emptyList(), 0, i * 1_000L)
        assertTrue(hits.any { it.identity.frequency == 446_006_250L && HitList.shown(it) })
        assertTrue(hits.filter { it.identity.frequency == 446_100_000L }.all { HitList.shown(it) })
        assertEquals(hits.map { it.key }.sorted(), list.hits().map { it.key }.sorted())
    }

    @Test fun dongleLinesAreFoldedAtOnce() {
        val list = HitList()
        val hits = list.add(0, listOf(s(446.4, 25f, 1_500), s(446.5, 25f, 1_500)), 0, 0)
        assertEquals(listOf(446_400_000L), hits.filter { HitList.foldedAway(it) }.map { it.identity.frequency })
    }

    @Test fun positionsCoverTheBands() {
        for (b in ScanBand.entries) {
            val p = Scanner.positions(b)
            // 1.02 MHz: what SignalFinder looks at
            for ((center, range) in p) assertTrue("$b $center $range", range.first >= center - 1_020_000 && range.last <= center + 1_020_000)
            // the whole band and nothing outside; neighbours overlap, for the channels on the border
            for (r in b.ranges) {
                val from = Math.round(r.start * 1e6); val to = Math.round(r.endInclusive * 1e6)
                val own = p.map { it.second }.filter { it.first >= from && it.last <= to }
                assertEquals(from, own.first().first); assertEquals(to, own.last().last)
                own.zipWithNext { x, y -> assertEquals("$b", 24_000L, x.last - y.first) }
            }
            assertEquals(p.size, b.ranges.sumOf { r -> p.count { it.second.first >= Math.round(r.start * 1e6) && it.second.last <= Math.round(r.endInclusive * 1e6) } })
        }
        val (center, range) = Scanner.positions(ScanBand.PMR).single()
        assertTrue("$center", center !in range)
    }

    @Test fun gainFollowsTheLevel() {
        val steps = intArrayOf(0, 87, 144, 197, 229, 280, 328, 372, 421, 496)
        fun g(now: Int, rms: Float, clipped: Float = 0f) = steps[Scanner.betterGain(steps, now, Look(emptyList(), rms, clipped))]
        assertEquals(280, g(5, 8f)); assertEquals(496, g(9, 1.5f)); assertTrue(g(9, 60f, 0.08f) <= 280); assertTrue(g(5, 1f) >= 421); assertEquals(0, g(0, 90f, 0.2f))
    }
}
