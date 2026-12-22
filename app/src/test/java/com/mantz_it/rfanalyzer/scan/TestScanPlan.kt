package com.mantz_it.rfanalyzer.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TestScanPlan {
    @Test fun goesRoundAndSaysWhenARoundEnds() {
        val plan = ScanPlan(5); val steps = ArrayList<Int>(); val ends = ArrayList<Int>()
        for (i in 0 until 12) { steps += plan.step; if (plan.next(i * 100L, emptySet())) ends += i }
        assertEquals(listOf(0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1), steps)
        assertEquals(listOf(4, 9), ends)
    }

    @Test fun goesOnWhereItStopped() {
        val plan = ScanPlan(67, 41)
        assertEquals(41, plan.step)
        repeat(25) { assertEquals(false, plan.next(it * 100L, emptySet())) }
        assertTrue(plan.next(2_600, emptySet())); assertEquals(0, plan.step)
        assertEquals(1, ScanPlan(5, 11).step) // a band that got smaller
    }

    @Test fun looksMoreOftenWhereSomebodyWasHeard() {
        val plan = ScanPlan(67); val at = HashMap<Int, MutableList<Long>>(); var rounds = 0
        val order = ArrayList<Int>()
        for (i in 0 until 1_000) {
            val now = i * 110L
            at.getOrPut(plan.step) { ArrayList() } += now
            if (!plan.extra) order += plan.step
            if (plan.next(now, setOf(10, 50))) rounds++
        }
        for (s in listOf(10, 50)) assertTrue("$s: ${at[s]!!.zipWithNext { a, b -> b - a }.drop(1).max()}", at[s]!!.zipWithNext { a, b -> b - a }.drop(1).max() <= 2_800)
        assertTrue(at[10]!!.zipWithNext { a, b -> b - a }.all { it >= 110 })
        // nothing of the round is left out, and it takes a quarter longer at most
        assertEquals(List(order.size) { it % 67 }, order)
        assertTrue("$rounds", rounds >= 1_000 / (67 * 5 / 4 + 1))
    }

    @Test fun aSingleActivePositionIsNotHammered() {
        val plan = ScanPlan(67); var last = -10_000L
        for (i in 0 until 500) {
            val now = i * 110L
            if (plan.step == 3) { if (plan.extra) assertTrue("${now - last}", now - last >= ScanPlan.PAUSE_MS); last = now }
            plan.next(now, setOf(3))
        }
    }

    @Test fun memorySurvivesTheApp() {
        val m = ScanMemory(); m.setGain(119_004_000, 496); m.setGain(161_004_000, 328); m.setStep(ScanBand.ALL, 41)
        val n = ScanMemory(); n.load(m.save())
        assertEquals(496, n.gain(119_004_000)); assertEquals(328, n.gain(161_004_000)); assertNull(n.gain(121_004_000)); assertEquals(41, n.step(ScanBand.ALL)); assertEquals(0, n.step(ScanBand.AIR))
        n.setStep(ScanBand.ALL, 50); n.load(m.save()); assertEquals(50, n.step(ScanBand.ALL)) // what is known already is newer
        for (rubbish in listOf("", "|", "x", "ALL=a,FOO=3|12=,=4,7=-1,a=b", "ALL=1=2|1=2=3")) ScanMemory().let { it.load(rubbish); assertEquals(0, it.step(ScanBand.ALL)) }
    }
}
