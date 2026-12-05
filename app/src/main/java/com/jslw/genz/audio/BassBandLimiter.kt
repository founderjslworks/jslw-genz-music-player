/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import com.jslworks.soundengine.dsp.BiquadFilter
import com.jslworks.soundengine.dsp.BiquadType
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/**
 * Bass-band limiter (research A-14): keeps the bass below 140 Hz under −2.5 dBFS so kick drums and bass boosts can
 * never make the final limiter duck the vocals.
 *
 * Detector: the Linkwitz-Riley 4th-order low band at 140 Hz, 1.5 ms look-ahead, release 55 ms.
 * Gain: a 140 Hz low-shelf cut on the look-ahead-delayed music, only while the bass is over the ceiling.
 * Why not split-and-sum: the LR4 sum is an all-pass – it rotates the phase of the bass and raised the peaks of a
 * squashed master by 2–4 dB in our measurement, the opposite of what we want. Here the shelf sits at 0 dB (an exact
 * pass-through) whenever the bass is under the ceiling.
 * Pure Kotlin on engine 0.5.0 BiquadFilter – unit-tested.
 */
class BassBandLimiter(val rate: Int, splitHz: Double = SPLIT_HZ, private val ceilingDb: Double = CEILING_DB) {
    companion object {
        const val SPLIT_HZ = 140.0
        const val CEILING_DB = -2.5
        const val LOOKAHEAD_MS = 1.5
        const val RELEASE_MS = 55.0
        /** Butterworth Q: two cascaded sections = Linkwitz-Riley 4th order. */
        const val Q = 0.7071067811865476
        /** Coefficients are refreshed at most every this many frames while the gain moves. */
        private const val STEP = 16
        /** The shelf cuts a little more than the detector asks: its slope towards 140 Hz must still meet the ceiling. */
        private const val SHELF_MARGIN = 1.2
        private const val MAX_CUT_DB = -18.0
    }

    private val lp1 = BiquadFilter(2).apply { configure(BiquadType.LowPass, rate.toDouble(), splitHz, Q, 0.0) }
    private val lp2 = BiquadFilter(2).apply { configure(BiquadType.LowPass, rate.toDouble(), splitHz, Q, 0.0) }
    private val shelfHz = splitHz
    private val shelf = BiquadFilter(2).apply { configure(BiquadType.LowShelf, rate.toDouble(), shelfHz, Q, 0.0) }

    /** Frames the stage delays the music by (the look-ahead). */
    val latencyFrames: Int = (LOOKAHEAD_MS * rate / 1000.0).toInt().coerceAtLeast(1)
    private val ring = Array(2) { FloatArray(latencyFrames) }
    private val peakRing = FloatArray(latencyFrames)
    private var ri = 0
    private val release = exp(-1.0 / (RELEASE_MS / 1000.0 * rate))
    /** Extra lowering of the ceiling from the limiter guard (dB, ≤ 0): the room comes out of the bass, not the vocals. */
    var guardDb = 0.0

    private var gainDb = 0.0          // wanted cut (≤ 0)
    private var appliedDb = 0.0       // cut the shelf is set to
    private var countdown = 0

    /** Gain reduction on the bass band right now (dB, ≤ 0). */
    val gainReductionDb: Double get() = appliedDb

    /** Processes interleaved stereo [data] in place. */
    fun process(data: FloatArray, frames: Int) {
        val n = latencyFrames
        for (i in 0 until frames) {
            val xl = data[2 * i]; val xr = data[2 * i + 1]
            val lowL = lp2.processSample(0, lp1.processSample(0, xl.toDouble()))
            val lowR = lp2.processSample(1, lp1.processSample(1, xr.toDouble()))
            peakRing[ri] = max(abs(lowL), abs(lowR)).toFloat()
            // the music that comes out now is [n] frames old: the detector has already seen what's ahead of it
            val ol = ring[0][ri]; val or = ring[1][ri]
            ring[0][ri] = xl; ring[1][ri] = xr
            ri = (ri + 1) % n
            var ahead = 0f
            for (k in 0 until n) if (peakRing[k] > ahead) ahead = peakRing[k]
            val ceil = ceilingDb + guardDb
            val aheadDb = if (ahead > 1e-9f) 20 * log10(ahead.toDouble()) else -200.0
            val need = if (aheadDb > ceil) ((ceil - aheadDb) * SHELF_MARGIN).coerceAtLeast(MAX_CUT_DB) else 0.0
            gainDb = if (need < gainDb) need else need + (gainDb - need) * release
            if (--countdown <= 0) {
                countdown = STEP
                val want = if (gainDb > -0.02) 0.0 else gainDb
                if (abs(want - appliedDb) > 0.05 || (want == 0.0 && appliedDb != 0.0)) {
                    appliedDb = want
                    shelf.configure(BiquadType.LowShelf, rate.toDouble(), shelfHz, Q, appliedDb)
                }
            }
            data[2 * i] = shelf.processSample(0, ol.toDouble()).toFloat()
            data[2 * i + 1] = shelf.processSample(1, or.toDouble()).toFloat()
        }
    }

    fun reset() {
        lp1.reset(); lp2.reset(); shelf.reset()
        ring[0].fill(0f); ring[1].fill(0f); peakRing.fill(0f); ri = 0
        gainDb = 0.0; appliedDb = 0.0; countdown = 0
        shelf.configure(BiquadType.LowShelf, rate.toDouble(), shelfHz, Q, 0.0)
    }
}
