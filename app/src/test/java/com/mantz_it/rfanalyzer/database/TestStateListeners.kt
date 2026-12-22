package com.mantz_it.rfanalyzer.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.concurrent.thread

/**
 * A state's listeners come and go on one thread (a screen, a derived state being built) while another one
 * (the DataStore loading, the FFT) sets it: neither may throw, and a listener that stays hears every change.
 */
class TestStateListeners {
    @Test
    fun listenersMayChangeWhileTheStateIsSet() {
        val state = AppStateRepository.MutableState(0)
        val changes = 200_000
        var heard = 0
        state.addOnChangedListener { heard++ }
        var error: Throwable? = null
        val setter = thread {
            try { for (i in 1..changes) state.set(i) } catch (e: Throwable) { error = e }
        }
        while (setter.isAlive) {
            val listener: (Int) -> Unit = { }
            state.addOnChangedListener(listener)
            state.removeOnChangedListener(listener)
        }
        setter.join()
        assertNull("$error", error)
        assertEquals(changes, heard)
    }

    @Test
    fun aListenerMayRemoveItself() {
        val state = AppStateRepository.MutableState(0)
        val heard = mutableListOf<String>()
        lateinit var once: (Int) -> Unit
        once = { heard += "once $it"; state.removeOnChangedListener(once) }
        state.addOnChangedListener(once)
        state.addOnChangedListener { heard += "always $it" }
        state.set(1)
        state.set(2)
        assertEquals(listOf("once 1", "always 1", "always 2"), heard)
    }
}
