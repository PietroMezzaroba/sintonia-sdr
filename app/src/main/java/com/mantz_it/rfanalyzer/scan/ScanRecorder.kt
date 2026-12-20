package com.mantz_it.rfanalyzer.scan

import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Keeps what the search saw, to improve it on a computer: every window of samples (round.cu8), a line
 * per window in round.json in the form the tests read, and what was found in it (looks.txt). Only in
 * debug builds. Two folders of [LIMIT] bytes each: the newest one and the one before.
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
class ScanRecorder(private val dir: File) {
    private class Item(val bytes: ByteArray, val line: String, val look: String)

    private val queue = ArrayBlockingQueue<Item>(16)
    @Volatile private var dropped = 0
    private var round = 0

    private val thread = Thread({ run() }, "ScanRecorder").apply { isDaemon = true; start() }

    fun add(bytes: ByteArray, center: Long, gain: Int, look: Look, band: ScanBand, found: List<Pair<FoundSignal, Identity>>, round: Int) {
        val now = System.currentTimeMillis()
        val line = String.format(Locale.ROOT, "[%d, %d, %d, %.1f, %.2f]", round, center, bytes.size, gain / 10f, look.rms)
        val text = buildString {
            append(String.format(Locale.ROOT, "%tT.%<tL %s %d gain %.1f rms %.2f clip %.5f", now, band.name, center, gain / 10f, look.rms, look.clipped))
            for ((s, id) in found) append(String.format(Locale.ROOT, "\n  %d %d Hz %.1f dB%s | %s", s.frequency, s.bandwidth, s.snr, if (s.lora > 0) " lora ${s.lora}" else "", id.title + if (s.shape != Shape.UNKNOWN) " | ${s.shape.name}" else ""))
        }
        if (!queue.offer(Item(bytes, line, text))) dropped++
    }

    private fun run() {
        var cu8: BufferedOutputStream? = null
        var json: PrintWriter? = null
        var looks: PrintWriter? = null
        var size = 0L
        fun open() {
            val current = File(dir, "current"); val previous = File(dir, "previous")
            if (current.exists()) { previous.deleteRecursively(); current.renameTo(previous) }
            current.mkdirs()
            cu8 = BufferedOutputStream(FileOutputStream(File(current, "round.cu8")), 1 shl 20)
            json = PrintWriter(File(current, "round.json")).apply { println("[") }
            looks = PrintWriter(File(current, "looks.txt"))
            size = 0
            Log.i(TAG, "recording the search to $current")
        }
        while (true) {
            val item = queue.poll(2, TimeUnit.SECONDS)
            if (item == null) { cu8?.flush(); json?.flush(); looks?.flush(); continue }
            try {
                if (cu8 == null || size > LIMIT) {
                    json?.apply { println("]"); close() }; cu8?.close(); looks?.close()
                    open()
                } else json!!.println(",")
                cu8!!.write(item.bytes); size += item.bytes.size
                json!!.print(item.line)
                looks!!.println(item.look)
                if (dropped > 0) { looks!!.println("  ($dropped windows not saved: the phone was too slow)"); dropped = 0 }
            } catch (e: Exception) {
                Log.e(TAG, "cannot record: $e")
                cu8 = null
                Thread.sleep(5_000)
            }
        }
    }

    companion object {
        private const val TAG = "ScanRecorder"
        private const val LIMIT = 300L shl 20
    }
}
