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
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Headroom management for loud masters (research A-14) – the fix for the "suppressed" sound of 1.9.29.
 *
 * Measured offline on 1.9.29 ("Happy", headphones, loud master −8.7 LUFS / PLR 8.5): the final limiter worked 75 %
 * of the time and the vocal band dropped 2.7 dB. Three things fix it, all here and unit-tested:
 *  1. [Headroom] – how much room the song leaves (peak-to-loudness ratio on the dry input) sets γ, the share of
 *     every enhancement Audio+ adds (0.35 on squashed masters … 1.0 on dynamic ones); a limiter guard trims γ more
 *     when the final limiter still works too often.
 *  2. [VocalMatch] – level matching on the vocal band (500 Hz–3 kHz) instead of full-band K-weighting, so added
 *     bass never turns the voices down.
 *  3. [BassBandLimiter] – bass peaks are limited on their own, below 140 Hz.
 */
class Headroom(private val rate: Int) {
    companion object {
        const val GAMMA_MIN = 0.35
        const val COLD_GAMMA = 0.6
        const val PLR_LOW = 6.5
        const val PLR_HIGH = 13.0
        const val WINDOW_S = 3.0
        const val SMOOTH_S = 1.0
        const val REBUILD_DELTA = 0.05
        const val REBUILD_MIN_S = 2.0
        const val DUTY_GR_DB = -0.5
        const val DUTY_TRIM = 0.10
        const val DUTY_OK = 0.05
        const val HARD_GR_DB = -3.0
        /** −15 % over 500 ms while the limiter is too busy; +5 %/s back when it rests. */
        const val TRIM_PER_S = 0.15 / 0.5
        const val RECOVER_PER_S = 0.05
        /** The guard may lower the bass-band ceiling by up to 3.5 dB (3 dB/s), back at 1 dB/s. */
        const val BASS_GUARD_MIN_DB = -2.5
        const val BASS_GUARD_PER_S = 3.0
        const val BASS_RECOVER_PER_S = 1.0
        const val LIFT_PLR = 13.0
        const val MAKEUP_PLR = 10.0
        /** +1.5 dB */
        const val LIFT = 1.189f

        /** γ from the peak-to-loudness ratio: 0.35 at ≤ 6.5 dB, 1.0 at ≥ 13 dB. */
        fun gammaFor(plrDb: Double) = (GAMMA_MIN + (1 - GAMMA_MIN) * (plrDb - PLR_LOW) / (PLR_HIGH - PLR_LOW)).coerceIn(GAMMA_MIN, 1.0)
    }

    private val seg = (rate / 10).coerceAtLeast(1)              // 100 ms segments
    private val n = (WINDOW_S * 10).toInt()                     // 3 s of them
    private val segE = DoubleArray(n); private val segF = IntArray(n); private val segP = FloatArray(n)
    private val segDuty = IntArray(n); private val segGr = DoubleArray(n); private val segGf = IntArray(n)
    private var head = 0; private var filled = 0
    private var curE = 0.0; private var curF = 0; private var curP = 0f
    private var gHead = 0; private var gFilled = 0
    private var curDuty = 0; private var curGr = 0.0; private var curGf = 0

    /** Peak-to-loudness ratio of the last 3 s of the dry song (NaN until 3 s were heard). */
    var plrDb = Double.NaN; private set
    private var gammaPlr = COLD_GAMMA
    /** Limiter-guard factor (≤ 1). */
    var trim = 1.0; private set
    /** Share of the last 3 s the final limiter reduced more than 0.5 dB. */
    var duty = 0.0; private set
    /** Deepest final-limiter reduction of the last 3 s (dB, ≤ 0). */
    var worstGrDb = 0.0; private set
    private var sinceRebuild = Long.MAX_VALUE / 2
    /** How far the bass-band ceiling is lowered right now (dB, ≤ 0). */
    var bassGuardDb = 0.0; private set

    /** The share of every enhancement to apply now. */
    val gamma: Double get() = max(GAMMA_MIN, gammaPlr * trim)

    /** Extra loudness over the original: only on dynamic songs (PLR ≥ 13 dB). */
    val lift: Float get() = if (!plrDb.isNaN() && plrDb >= LIFT_PLR) LIFT else 1f
    /** Highest net gain of level matching over the original: 0 dB on loud masters (PLR < 10 dB), else +1.5 dB. */
    val maxMakeup: Float get() = if (!plrDb.isNaN() && plrDb >= MAKEUP_PLR) LIFT else 1f

    /** The dry song: [kEnergy] = Σ over the frames of the K-weighted (l² + r²), [peak] its sample peak. */
    fun dry(kEnergy: Double, peak: Float, frames: Int) {
        curE += kEnergy; curF += frames; curP = max(curP, peak)
        while (curF >= seg) {
            segE[head] = curE; segF[head] = curF; segP[head] = curP
            head = (head + 1) % n; filled = min(n, filled + 1)
            curE = 0.0; curF = 0; curP = 0f
        }
        if (filled >= n) {
            var e = 0.0; var f = 0L; var p = 0f
            for (i in 0 until n) { e += segE[i]; f += segF[i]; p = max(p, segP[i]) }
            if (e > 1e-10 && f > 0 && p > 1e-6f) {
                val lufs = -0.691 + 10 * log10(e / f)
                plrDb = 20 * log10(p.toDouble()) - lufs
            }
        }
    }

    /** The final limiter's gain reduction for these frames (dB, ≤ 0). */
    fun limiter(grDb: Double, frames: Int) {
        if (grDb < DUTY_GR_DB) curDuty += frames
        curGr = min(curGr, grDb); curGf += frames
        while (curGf >= seg) {
            segDuty[gHead] = min(curDuty, curGf); segGr[gHead] = curGr; segGf[gHead] = curGf
            gHead = (gHead + 1) % n; gFilled = min(n, gFilled + 1)
            curDuty = 0; curGr = 0.0; curGf = 0
        }
        var d = 0L; var f = 0L; var w = 0.0
        for (i in 0 until gFilled) { d += segDuty[i]; f += segGf[i]; w = min(w, segGr[i]) }
        duty = if (f > 0) d.toDouble() / f else 0.0
        // the hard condition looks at the last 0.5 s only, so one old peak doesn't keep trimming for 3 s
        var recent = 0.0
        for (k in 1..min(5, gFilled)) recent = min(recent, segGr[(gHead - k + n) % n])
        worstGrDb = min(recent, curGr)
    }

    /** Moves γ on by [frames] (smoothing ~1 s, limiter guard). Call once per block after [dry] and [limiter]. */
    fun advance(frames: Int) {
        val dt = frames / rate.toDouble()
        val target = if (plrDb.isNaN()) COLD_GAMMA else gammaFor(plrDb)
        gammaPlr += (target - gammaPlr) * (1 - exp(-dt / SMOOTH_S))
        if (duty > DUTY_TRIM || worstGrDb < HARD_GR_DB) {
            trim -= TRIM_PER_S * dt * trim
            bassGuardDb = (bassGuardDb - BASS_GUARD_PER_S * dt).coerceAtLeast(BASS_GUARD_MIN_DB)
        } else if (duty < DUTY_OK) {
            trim += RECOVER_PER_S * dt
            bassGuardDb = (bassGuardDb + BASS_RECOVER_PER_S * dt).coerceAtMost(0.0)
        }
        trim = trim.coerceIn(GAMMA_MIN / max(gammaPlr, GAMMA_MIN), 1.0)
        sinceRebuild += frames
    }

    /**
     * The final limiter is "busy" for level matching: a deep reduction now, or still too often although γ and the
     * bass ceiling are already at their floors – then the makeup yields (down to −2.5 dB) as the last step.
     */
    fun yieldFactor(grNowDb: Double): Float = when {
        grNowDb < -1.5 -> 0.98f                                   // deep reduction now: yield quickly
        duty > DUTY_TRIM && gamma <= GAMMA_MIN + 0.01 && bassGuardDb <= BASS_GUARD_MIN_DB + 0.01 -> 0.9985f   // gently (≈ −0.6 dB/s)
        else -> 1f
    }

    /** Rebuild the enhancement graph? Only when γ moved > 0.05 since [applied], and at most once per 2 s. */
    fun shouldRebuild(applied: Double): Boolean =
        !applied.isNaN() && abs(gamma - applied) > REBUILD_DELTA && sinceRebuild >= (REBUILD_MIN_S * rate).toLong()

    fun rebuilt() { sinceRebuild = 0 }
}

/** Dry-versus-wet loudness on the vocal band (2nd-order high-pass 500 Hz + low-pass 3 kHz), 3 s time constant. */
class VocalMatch(private val rate: Int) {
    companion object {
        const val LO_HZ = 500.0
        const val HI_HZ = 3000.0
        const val TAU_S = 3.0
        /** −2.5 dB */
        const val MIN_MAKEUP = 0.7499f
        /** Change per block towards the wanted makeup. */
        const val STEP = 0.03f
        /** Absolute safety limit of the makeup multiplier (+5 dB, as before). */
        const val MAX_ABS = 1.78f
    }
    private fun band() = Pair(
        BiquadFilter(2).apply { configure(BiquadType.HighPass, rate.toDouble(), LO_HZ, 0.7071067811865476, 0.0) },
        BiquadFilter(2).apply { configure(BiquadType.LowPass, rate.toDouble(), HI_HZ, 0.7071067811865476, 0.0) })
    private val dryBand = band()
    private val wetBand = band()
    var pIn = 0.0; private set
    var pOut = 0.0; private set
    private var eIn = 0.0
    private var eOut = 0.0

    private fun energy(b: Pair<BiquadFilter, BiquadFilter>, l: FloatArray, r: FloatArray, frames: Int): Double {
        var s = 0.0
        for (i in 0 until frames) {
            val a = b.second.processSample(0, b.first.processSample(0, l[i].toDouble()))
            val c = b.second.processSample(1, b.first.processSample(1, r[i].toDouble()))
            s += a * a + c * c
        }
        return s / frames.coerceAtLeast(1)
    }

    fun dry(l: FloatArray, r: FloatArray, frames: Int) { eIn = energy(dryBand, l, r, frames) }
    fun wet(l: FloatArray, r: FloatArray, frames: Int) { eOut = energy(wetBand, l, r, frames) }

    /**
     * Integrates the last [dry]/[wet] pair; returns the next makeup gain. The vocal band comes out at the dry level
     * × [lift] – never above [maxNet] (net gain over the original: 0 dB on loud masters, +1.5 dB on dynamic ones).
     */
    fun next(makeup: Float, frames: Int, maxNet: Float, lift: Float, yieldFactor: Float = 1f, absMax: Float = MAX_ABS): Float {
        if (eIn <= 1e-12) return makeup
        val a = 1 - exp(-frames / (TAU_S * rate))
        pIn += (eIn - pIn) * a; pOut += (eOut - pOut) * a
        // when the final limiter works hard, yield (down to −2.5 dB) instead of pushing into it
        if (yieldFactor < 1f) return (makeup * yieldFactor).coerceAtLeast(MIN_MAKEUP)
        if (pOut <= 1e-12) return makeup
        val want = (makeup * sqrt(pIn / pOut) * min(lift, maxNet)).toFloat().coerceIn(MIN_MAKEUP, max(absMax, MIN_MAKEUP))
        return makeup + (want - makeup) * STEP
    }

    fun reset() { pIn = 0.0; pOut = 0.0 }
}

/** How much of each enhancement Audio+ adds: γ from [Headroom], and the room no longer thins the bass. */
object Enhance {
    /**
     * Every enhancement × γ (low/high shelf dB, bassBoost, width − 1, melody, room wet). The room mixes the dry
     * sound down by (1 − wet) but adds almost no bass back, so the low shelf gets exactly that back.
     */
    fun scale(p: com.jslworks.soundengine.dsp.SoundPreset, gamma: Double): com.jslworks.soundengine.dsp.SoundPreset {
        val g = gamma.coerceIn(0.0, 1.0)
        val wet = (p.roomWet * g).coerceIn(0.0, 0.5)
        val roomBass = if (p.roomId != null && wet > 0) -20 * log10(1 - wet) else 0.0
        return com.jslworks.soundengine.dsp.SoundPreset(p.id, p.name, p.description,
            lowShelfDb = p.lowShelfDb * g + roomBass, highShelfDb = p.highShelfDb * g, bassBoost = p.bassBoost * g,
            width = 1.0 + (p.width - 1.0) * g, melody = p.melody * g, roomId = p.roomId, roomWet = wet)
    }
}

/** ITU-R BS.1770 K-weighting (high shelf +4 dB ≈ 1.7 kHz, high-pass 38 Hz), stereo. */
class KWeighting(rate: Int) {
    private val hs = BiquadFilter(2).apply { configure(BiquadType.HighShelf, rate.toDouble(), 1681.974450955533, 0.7071752369554196, 3.999843853973347) }
    private val hp = BiquadFilter(2).apply { configure(BiquadType.HighPass, rate.toDouble(), 38.13547087602444, 0.5003270373238773, 0.0) }
    fun weigh(ch: Int, x: Double) = hp.processSample(ch, hs.processSample(ch, x))

    /** Σ over [frames] of the K-weighted l² + r². */
    fun energy(l: FloatArray, r: FloatArray, frames: Int): Double {
        var s = 0.0
        for (i in 0 until frames) { val a = weigh(0, l[i].toDouble()); val b = weigh(1, r[i].toDouble()); s += a * a + b * b }
        return s
    }
}
