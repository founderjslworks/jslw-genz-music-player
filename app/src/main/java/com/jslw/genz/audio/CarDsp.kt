/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import com.jslworks.soundengine.core.JslwAudioBuffer
import com.jslworks.soundengine.dsp.AudioPlusChain
import com.jslworks.soundengine.dsp.BiquadFilter
import com.jslworks.soundengine.dsp.BiquadType
import com.jslworks.soundengine.dsp.EqBand
import com.jslworks.soundengine.dsp.ParametricEqualizer
import com.jslworks.soundengine.dsp.PeakLimiter
import com.jslworks.soundengine.dsp.SoundPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Car Mode 2 – the sound rules for the car, built only from engine stages GEN-Z already ships (EQ, biquads,
 * virtual bass, limiter). Pure Kotlin, no Android: every rule here is covered by unit tests.
 *
 * One processing stage (the car adds its own): no 3D, crossfeed, Sound Stage, Separation, Instruments or room.
 * Headroom so the car's amplifier never pumps: pre-amp −max(3 dB, largest boost), no net gain from level matching,
 * true-peak ceiling −1.0 dBTP on Android Auto and −1.5 dBTP on Bluetooth, no boost below 50 Hz in any car preset.
 */
object CarDsp {
    enum class Path { AA, BT }

    const val AA_RATE = 48000
    const val AA_CEILING_DB = -1.0
    const val BT_CEILING_DB = -1.5
    const val MIN_PREAMP_DB = 3.0
    const val NO_BOOST_BELOW_HZ = 50.0

    const val MAGNITE = "magnite"
    const val COMET = "comet"
    const val OTHER = "any"

    fun ceilingDb(p: Path) = if (p == Path.AA) AA_CEILING_DB else BT_CEILING_DB

    /** Pre-amp for the car: always at least −3 dB, more when something boosts more. */
    fun preampDb(largestBoostDb: Double) = -max(MIN_PREAMP_DB, largestBoostDb)

    /** Android Auto renders at 48 kHz (we resample ourselves); Bluetooth and no car keep the song's rate. */
    fun renderRate(path: Path?, songRate: Int) = if (path == Path.AA && songRate > 0) AA_RATE else songRate

    /** A car EQ band. type: "peak", "lowshelf", "highshelf", "highpass", "lowpass". */
    data class Band(val type: String, val hz: Double, val db: Double, val q: Double) {
        fun toEq(): EqBand = EqBand(when (type) {
            "lowshelf" -> BiquadType.LowShelf; "highshelf" -> BiquadType.HighShelf
            "highpass" -> BiquadType.HighPass; "lowpass" -> BiquadType.LowPass; else -> BiquadType.Peaking
        }, hz, if (type == "highpass" || type == "lowpass") 0.0 else db, q)

        /** Keeps an edited band safe: −12…+6 dB, and never a boost that reaches below 50 Hz. */
        fun safe(): Band {
            var g = db.coerceIn(-12.0, 6.0)
            if (type == "lowshelf" || (type == "peak" && hz < 80.0)) g = min(g, 0.0)
            return copy(hz = hz.coerceIn(20.0, 20000.0), db = g, q = q.coerceIn(0.3, 8.0))
        }
    }

    /** 4th-order Butterworth = two 2nd-order sections with these Qs. */
    private const val BW4_Q1 = 0.5411961
    private const val BW4_Q2 = 1.3065630

    /** Starting values from research #8–#11 (editable per car). Cuts first; the only boosts are small and above 50 Hz. */
    fun defaults(model: String): List<Band> = when (model) {
        // dash tweeters at the windscreen base: glare at ~4 kHz; door/cabin boom at ~150 Hz
        MAGNITE -> listOf(Band("peak", 150.0, -3.0, 1.4), Band("peak", 4000.0, -2.0, 1.0))
        // 1.9.33: the door speakers take real bass (Soundbar + Bass sounded right): gentle 50 Hz high-pass
        // (12 dB/oct) for rumble only, +3 dB body at 90 Hz, no 200 Hz cut; the bass limiter guards the peaks
        COMET -> COMET_DEFAULTS
        else -> listOf(Band("peak", 150.0, -2.0, 1.4), Band("peak", 4000.0, -1.5, 1.0))
    }

    val COMET_DEFAULTS = listOf(Band("highpass", 50.0, 0.0, 0.7071), Band("peak", 90.0, COMET_BASS_DB, 0.9),
        Band("peak", 2500.0, 1.0, 1.0))
    const val COMET_BASS_DB = 3.0
    /** Most the user's bass shelf may add in the Comet (other cars: cut only). */
    const val COMET_SHELF_MAX_DB = 3.0

    /** The 1.9.23–1.9.32 Comet defaults (75 Hz 24 dB/oct high-pass + 200 Hz cut): replaced by [COMET_DEFAULTS]. */
    fun isOldCometDefault(l: List<Band>) =
        l.any { it.type == "highpass" && it.hz == 75.0 } && l.any { it.type == "peak" && it.hz == 200.0 && it.db == -2.0 }

    /** Magnite: up to +3 dB at 60–80 Hz, only at low volume; a 40 Hz subsonic high-pass makes sure nothing under 50 Hz is lifted. */
    const val MAGNITE_BASS_DB = 3.0
    fun magniteBass(factor: Double): List<Band> =
        if (factor <= 0.0) emptyList() else listOf(Band("peak", 70.0, MAGNITE_BASS_DB * factor.coerceIn(0.0, 1.0), 2.0), Band("highpass", 40.0, 0.0, 0.7071))

    /** Low-volume bass amount from the phone's music volume (dB below full): 1 at ≤ −24 dB, 0 at ≥ −12 dB, in half steps. */
    fun lowVolumeFactor(volumeDb: Double): Double {
        val f = ((-12.0 - volumeDb) / 12.0).coerceIn(0.0, 1.0)
        return (f * 2).roundToInt() / 2.0
    }

    /** Everything a car build needs – a snapshot, so the decoder thread never reads settings halfway. */
    data class Config(
        val path: Path,
        val model: String,
        val bands: List<Band>,
        val bassFactor: Double = 0.0,
        val road: Boolean = false,
        val driverMode: Int = DriverFocus.OFF,
        val driverMs: Double = DriverFocus.DEFAULT_MS,
    ) {
        val ceilingDb get() = ceilingDb(path)
        fun allBands(): List<Band> = bands.map { it.safe() } + (if (model == MAGNITE) magniteBass(bassFactor) else emptyList())
    }

    /** The preset as the car plays it: no width, no room; low shelf may boost only in the Comet (≤ +3 dB); virtual bass only for the Comet. */
    fun carPreset(p: SoundPreset, cfg: Config?): SoundPreset {
        if (cfg == null) return p
        return SoundPreset(p.id, p.name, p.description,
            lowShelfDb = min(p.lowShelfDb, if (cfg.model == COMET) COMET_SHELF_MAX_DB else 0.0), highShelfDb = p.highShelfDb,
            bassBoost = if (cfg.model == COMET) max(p.bassBoost, 0.4) else 0.0,
            width = 1.0, melody = p.melody, roomId = null, roomWet = 0.0)
    }

    /** User EQ in the car: bands below 50 Hz may cut but not boost. */
    fun carUserGain(hz: Int, db: Double) = if (hz < NO_BOOST_BELOW_HZ) min(db, 0.0) else db

    fun cabinEq(rate: Int, cfg: Config): ParametricEqualizer {
        val eq = ParametricEqualizer(2, rate)
        cfg.allBands().take(ParametricEqualizer.MAX_BANDS).forEachIndexed { i, b -> eq.setBand(i, b.toEq()) }
        return eq
    }

    /** Largest combined boost (dB) of these EQs, 20 Hz … 20 kHz, ignoring their pre-amps. */
    fun largestBoostDb(rate: Int, vararg eqs: ParametricEqualizer?): Double {
        val list = eqs.filterNotNull()
        if (list.isEmpty()) return 0.0
        val saved = list.map { it.preampDb }
        list.forEach { it.setPreampDb(0.0) }
        val top = min(20000.0, rate * 0.45)
        var best = 0.0
        val n = 160
        for (i in 0..n) {
            val f = 20.0 * (top / 20.0).pow(i / n.toDouble())
            best = max(best, list.sumOf { it.responseDb(f) })
        }
        list.forEachIndexed { i, e -> e.setPreampDb(saved[i]) }
        return best
    }

    /** Level matching in the car restores loudness but never adds net gain: at most the pre-amp back. */
    fun makeupCap(preampDb: Double): Float = 10.0.pow(-preampDb.coerceAtMost(0.0) / 20.0).toFloat()

    // ---------------------------------------------------------------- road noise (speed-aware, opt-in)
    /**
     * GPS speed → a smooth lift: bass 60–250 Hz up to +4 dB (Comet +2.5: no engine masking), presence 2–4 kHz up
     * to +2 dB; total ≤ +6 dB and ≤ +2 dB in the 0.7–1.6 kHz siren band. Starts at 30 km/h, full at 100 km/h;
     * speed hysteresis ±5 km/h; attack 2.5 s, release 10 s.
     */
    class RoadNoise(comet: Boolean) {
        companion object {
            const val START_KMH = 30.0; const val FULL_KMH = 100.0; const val HYSTERESIS_KMH = 5.0
            const val BASS_MAX_DB = 4.0; const val COMET_BASS_MAX_DB = 2.5; const val PRESENCE_MAX_DB = 2.0
            const val TOTAL_MAX_DB = 6.0; const val SIREN_MAX_DB = 2.0
            const val ATTACK_S = 2.5; const val RELEASE_S = 10.0
        }
        private val bassMax = if (comet) COMET_BASS_MAX_DB else BASS_MAX_DB
        var heldKmh = 0.0; private set
        /** 0…1, smoothed. */
        var level = 0.0; private set

        fun setSpeed(kmh: Double) { if (abs(kmh - heldKmh) > HYSTERESIS_KMH) heldKmh = kmh.coerceAtLeast(0.0) }
        fun target() = ((heldKmh - START_KMH) / (FULL_KMH - START_KMH)).coerceIn(0.0, 1.0)
        fun advance(dtSec: Double) {
            val t = target()
            val tau = if (t > level) ATTACK_S else RELEASE_S
            level += (t - level) * (1 - exp(-dtSec / tau))
        }
        val bassDb get() = level * bassMax
        val presenceDb get() = level * PRESENCE_MAX_DB
    }

    /** The road-noise lift as an EQ (two bands), updated only when it moves by ≥ 0.05 dB. */
    class RoadEq(rate: Int) {
        val eq = ParametricEqualizer(2, rate)
        private var bass = Double.NaN; private var pres = Double.NaN
        init { set(0.0, 0.0) }
        fun set(bassDb: Double, presenceDb: Double) {
            if (abs(bassDb - bass) < 0.05 && abs(presenceDb - pres) < 0.05) return
            bass = bassDb; pres = presenceDb
            eq.setBand(0, EqBand(BiquadType.Peaking, 125.0, bassDb, 0.8))     // ≈ 60–250 Hz
            eq.setBand(1, EqBand(BiquadType.Peaking, 2900.0, presenceDb, 1.2)) // ≈ 2–4 kHz
        }
        fun process(b: JslwAudioBuffer) { if (bass > 0.01 || pres > 0.01) eq.process(b) }
    }

    // ---------------------------------------------------------------- Bluetooth (SBC) conditioning
    /** Treble low-pass 16.8 kHz (4th order) – SBC smears what's above – and the side signal −2.5 dB above 8 kHz. */
    class BtConditioner(rate: Int) {
        private val lpf: ParametricEqualizer? = if (rate > 2 * 16800 * 1.05) ParametricEqualizer(2, rate).apply {
            setBand(0, EqBand(BiquadType.LowPass, 16800.0, 0.0, BW4_Q1)); setBand(1, EqBand(BiquadType.LowPass, 16800.0, 0.0, BW4_Q2))
        } else null
        private val side = BiquadFilter(1).apply { configure(BiquadType.HighShelf, rate.toDouble(), 8000.0, 0.7071, -2.5) }
        fun process(b: JslwAudioBuffer) {
            lpf?.process(b)
            val l = b.channel(0); val r = b.channel(1)
            for (i in 0 until b.frameCount) {
                val m = (l[i] + r[i]) * 0.5; val s = side.processSample(0, (l[i] - r[i]) * 0.5)
                l[i] = (m + s).toFloat(); r[i] = (m - s).toFloat()
            }
        }
    }

    // ---------------------------------------------------------------- Driver focus (India: right-hand drive)
    /**
     * Delays the RIGHT channel (the driver sits nearer the right speakers) or trims it −1.5 dB – only ABOVE 110 Hz
     * (Linkwitz-Riley 4th-order split), so both door woofers stay equal and the bass doesn't thin out.
     * "Driver + passenger" uses 0.45 × the delay. Both channels go through the same split, so below 110 Hz L = R.
     */
    class DriverFocus(private val rate: Int, val mode: Int, ms: Double = DEFAULT_MS) {
        companion object {
            const val OFF = 0; const val DELAY = 1; const val LEVEL = 2; const val BOTH = 3
            const val DEFAULT_MS = 1.2; const val MIN_MS = 0.8; const val MAX_MS = 1.6; const val TRIM_DB = -1.5
            const val SPLIT_HZ = 110.0
            const val BOTH_FACTOR = 0.45
            fun delaySamples(ms: Double, rate: Int) = (ms.coerceIn(MIN_MS, MAX_MS) * rate / 1000.0).roundToInt()
        }
        val samples = when (mode) {
            DELAY -> delaySamples(ms, rate)
            BOTH -> (ms.coerceIn(MIN_MS, MAX_MS) * BOTH_FACTOR * rate / 1000.0).roundToInt()
            else -> 0
        }
        private val ring = FloatArray(samples.coerceAtLeast(1))
        private var idx = 0
        private val trim = 10.0.pow(TRIM_DB / 20.0).toFloat()
        private fun f(t: BiquadType) = BiquadFilter(2).apply { configure(t, rate.toDouble(), SPLIT_HZ, 0.7071067811865476, 0.0) }
        private val lp1 = f(BiquadType.LowPass); private val lp2 = f(BiquadType.LowPass)
        private val hp1 = f(BiquadType.HighPass); private val hp2 = f(BiquadType.HighPass)

        fun process(b: JslwAudioBuffer) {
            if (mode == OFF) return
            val l = b.channel(0); val r = b.channel(1)
            for (i in 0 until b.frameCount) {
                val xl = l[i].toDouble(); val xr = r[i].toDouble()
                val lowL = lp2.processSample(0, lp1.processSample(0, xl)); val highL = hp2.processSample(0, hp1.processSample(0, xl))
                val lowR = lp2.processSample(1, lp1.processSample(1, xr)); var highR = hp2.processSample(1, hp1.processSample(1, xr))
                when (mode) {
                    DELAY, BOTH -> { val o = ring[idx]; ring[idx] = highR.toFloat(); highR = o.toDouble(); idx = (idx + 1) % samples }
                    LEVEL -> highR *= trim
                }
                l[i] = (lowL + highL).toFloat(); r[i] = (lowR + highR).toFloat()
            }
        }
        fun reset() { ring.fill(0f); idx = 0; lp1.reset(); lp2.reset(); hp1.reset(); hp2.reset() }
    }

    /**
     * Everything after the Audio+ graph in the car: road lift → Bluetooth conditioning → Driver focus → a safety
     * limiter at the path's ceiling (only when the C++ true-peak limiter isn't there to be the last stage).
     */
    class PostStages(private val rate: Int, val cfg: Config, nativeLimiter: Boolean) {
        val road: RoadNoise? = if (cfg.road) RoadNoise(cfg.model == COMET) else null
        private val roadEq: RoadEq? = if (cfg.road) RoadEq(rate) else null
        private val bt: BtConditioner? = if (cfg.path == Path.BT) BtConditioner(rate) else null
        private val driver: DriverFocus? = if (cfg.driverMode != DriverFocus.OFF) DriverFocus(rate, cfg.driverMode, cfg.driverMs) else null
        private val limiter: PeakLimiter? = if (nativeLimiter) null else AudioPlusChain(rate).limiter.apply { ceilingDb = cfg.ceilingDb }
        private var buf: JslwAudioBuffer? = null

        fun process(data: FloatArray, frames: Int, speedKmh: Double) {
            if (frames <= 0) return
            var b = buf
            if (b == null || b.frameCount != frames) { b = JslwAudioBuffer(2, frames, rate); buf = b }
            val l = b.channel(0); val r = b.channel(1)
            for (i in 0 until frames) { l[i] = data[2 * i]; r[i] = data[2 * i + 1] }
            road?.let { rn -> rn.setSpeed(speedKmh); rn.advance(frames / rate.toDouble()); roadEq!!.set(rn.bassDb, rn.presenceDb); roadEq.process(b) }
            bt?.process(b)
            driver?.process(b)
            limiter?.process(b)
            for (i in 0 until frames) { data[2 * i] = l[i]; data[2 * i + 1] = r[i] }
        }
        fun reset() { driver?.reset(); limiter?.reset() }
    }

    // ---------------------------------------------------------------- resampler (44.1 → 48 kHz for Android Auto)
    /** Polyphase windowed-sinc (Kaiser β 8.6, 32 taps per phase) rational resampler for interleaved stereo float. */
    class Resampler(val inRate: Int, val outRate: Int) {
        private val l: Int; private val m: Int
        private val taps = 32; private val half = taps / 2
        private val h: Array<FloatArray>
        private var hist = FloatArray(0)      // interleaved stereo input not yet fully used
        private var histFrames = 0
        private var i = 0                      // input frame (in hist) of the next output
        private var p = 0                      // its phase, 0 … l−1

        init {
            val g = gcd(inRate, outRate); l = outRate / g; m = inRate / g
            val fc = 0.94 * min(1.0, l.toDouble() / m)   // cut-off relative to the input Nyquist
            h = Array(l) { ph ->
                val c = FloatArray(taps)
                var sum = 0.0
                for (k in 0 until taps) {
                    val d = k - half + 1 - ph.toDouble() / l
                    val x = fc * d
                    val s = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                    val w = kaiser(d / half, 8.6)
                    val v = fc * s * w
                    c[k] = v.toFloat(); sum += v
                }
                for (k in 0 until taps) c[k] = (c[k] / sum).toFloat()
                c
            }
            reset()
        }

        fun reset() {
            // half − 1 frames of silence in front, so the first output lines up with the first input frame
            histFrames = half - 1; hist = FloatArray(maxOf(4096, histFrames * 2)); i = half - 1; p = 0
        }

        /** Most output frames [inFrames] can produce (size the output buffer with this). */
        fun maxOut(inFrames: Int) = ((inFrames + histFrames).toLong() * l / m + 2).toInt()

        /** Resamples [inFrames] stereo frames from [input] into [out]; returns the frames written. */
        fun process(input: FloatArray, inFrames: Int, out: FloatArray): Int {
            val need = (histFrames + inFrames) * 2
            if (hist.size < need) hist = hist.copyOf(maxOf(need, hist.size * 2))
            System.arraycopy(input, 0, hist, histFrames * 2, inFrames * 2)
            histFrames += inFrames
            var n = 0
            while (i + half < histFrames) {
                val c = h[p]
                var sl = 0.0; var sr = 0.0
                var base = (i - half + 1) * 2
                for (k in 0 until taps) { val ck = c[k]; sl += hist[base] * ck; sr += hist[base + 1] * ck; base += 2 }
                out[2 * n] = sl.toFloat(); out[2 * n + 1] = sr.toFloat(); n++
                p += m
                while (p >= l) { p -= l; i++ }
            }
            // drop what no future output needs
            val drop = (i - half + 1).coerceAtLeast(0)
            if (drop > 0) {
                System.arraycopy(hist, drop * 2, hist, 0, (histFrames - drop) * 2)
                histFrames -= drop; i -= drop
            }
            return n
        }

        private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        private fun kaiser(x: Double, beta: Double): Double {
            if (abs(x) > 1) return 0.0
            return bessel0(beta * sqrt(1 - x * x)) / bessel0(beta)
        }
        private fun bessel0(x: Double): Double {
            var sum = 1.0; var term = 1.0; var k = 1
            while (k < 50) { term *= (x / (2 * k)).let { it * it }; sum += term; if (term < 1e-12 * sum) break; k++ }
            return sum
        }
    }
}
