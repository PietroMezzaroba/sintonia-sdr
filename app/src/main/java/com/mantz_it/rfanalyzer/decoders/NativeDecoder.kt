package com.mantz_it.rfanalyzer.decoders

/**
 * The decoders of no-sdr, compiled from /decoders (Rust). A handle belongs to one running decoder;
 * the caller makes sure that nothing uses it after [stop].
 *
 * Copyright (C) 2026 the authors of this modified version of RF Analyzer
 * License: GPL version 3 or higher
 */
object NativeDecoder {
    init { System.loadLibrary("sintonia_decoders") }

    /** Returns 0 if the decoder couldn't be started. */
    @JvmStatic external fun start(mode: String, frequency: Long, bandwidth: Int, settings: String): Long
    /** [iq]: unsigned 8 bit I/Q received around [center] Hz. Never blocks; false if it was dropped. */
    @JvmStatic external fun push(handle: Long, iq: ByteArray, length: Int, center: Long, rate: Int): Boolean
    /** The events since the last call, a JSON array. */
    @JvmStatic external fun poll(handle: Long): String
    @JvmStatic external fun dropped(handle: Long): Long
    /** Waits for the decoder's thread. */
    @JvmStatic external fun stop(handle: Long)
}
