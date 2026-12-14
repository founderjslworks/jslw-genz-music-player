/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import com.jslw.genz.audio.CarDsp.Config
import com.jslw.genz.audio.CarDsp.DriverFocus
import com.jslw.genz.audio.CarDsp.Path
import com.jslw.genz.audio.CarDsp.RoadNoise
import com.jslworks.soundengine.core.JslwAudioBuffer
import com.jslworks.soundengine.dsp.AudioPlusChain
import com.jslworks.soundengine.dsp.SoundPreset
import com.jslworks.soundengine.dsp.SoundPresets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Car Mode 2 rules (handoff §10): pre-amp/ceilings per path, speed curve, Driver focus, bypass identity. */
class CarDspTest {
    private val models = listOf(CarDsp.MAGNITE, CarDsp.COMET, CarDsp.OTHER)

    private fun cfg(path: Path, model: String, bass: Double = 0.0) = Config(path, model, CarDsp.defaults(model), bassFactor = bass)

    // ---------------------------------------------------------------- headroom
    @Test fun preampIsAtLeastMinus3AndCoversTheLargestBoost() {
        assertEquals(-3.0, CarDsp.preampDb(0.0), 0.0)
        assertEquals(-3.0, CarDsp.preampDb(2.0), 0.0)
        assertEquals(-5.5, CarDsp.preampDb(5.5), 0.0)
        for (path in Path.values()) for (m in models) for (bass in listOf(0.0, 0.5, 1.0)) {
            val c = cfg(path, m, bass)
            val eq = CarDsp.cabinEq(48000, c)
            val boost = CarDsp.largestBoostDb(48000, eq)
            eq.setPreampDb(CarDsp.preampDb(boost))
            // with the pre-amp in place, no frequency comes out louder than it went in
            for (f in logFreqs()) assertTrue("$path $m $bass $f Hz", gainWithPreamp(eq, f) <= 1e-6)
            assertTrue(eq.preampDb <= -3.0)
        }
    }

    @Test fun ceilingsPerPath() {
        assertEquals(-1.0, CarDsp.ceilingDb(Path.AA), 0.0)
        assertEquals(-1.5, CarDsp.ceilingDb(Path.BT), 0.0)
        assertEquals(-1.0, cfg(Path.AA, CarDsp.MAGNITE).ceilingDb, 0.0)
        assertEquals(-1.5, cfg(Path.BT, CarDsp.COMET).ceilingDb, 0.0)
    }

    @Test fun safetyLimiterHoldsTheCeilingOnBothPaths() {
        for (path in Path.values()) {
            val rate = 48000
            val post = CarDsp.PostStages(rate, Config(path, CarDsp.OTHER, CarDsp.defaults(CarDsp.OTHER)), nativeLimiter = false)
            val frames = 4800
            var peak = 0f
            repeat(20) { blk ->
                // +6 dBFS sine – far over full scale
                val d = FloatArray(frames * 2) { j -> (2.0 * sin(2 * PI * 997 * ((blk * frames) + j / 2) / rate)).toFloat() }
                post.process(d, frames, 0.0)
                if (blk >= 2) d.forEach { peak = maxOf(peak, abs(it)) }
            }
            val ceil = 10.0.pow(CarDsp.ceilingDb(path) / 20.0)
            assertTrue("$path peak ${20 * log10(peak.toDouble())} dBFS", peak <= ceil + 1e-4)
        }
    }

    @Test fun noCarPresetBoostsBelow50Hz() {
        for (m in models) for (bass in listOf(0.0, 0.5, 1.0)) {
            val eq = CarDsp.cabinEq(48000, cfg(Path.AA, m, bass))
            eq.setPreampDb(0.0)
            var f = 10.0
            while (f <= 50.0) { assertTrue("$m bass=$bass $f Hz: ${eq.responseDb(f)}", eq.responseDb(f) <= 0.01); f += 1.0 }
        }
        // the Magnite low-volume bass stays within +3 dB at 60–80 Hz
        val mb = CarDsp.cabinEq(48000, cfg(Path.AA, CarDsp.MAGNITE, 1.0)).apply { setPreampDb(0.0) }
        for (f in listOf(60.0, 70.0, 80.0)) assertTrue(mb.responseDb(f) <= 3.0 + 1e-6)
    }

    @Test fun lowVolumeBassOnlyAtLowVolume() {
        assertEquals(0.0, CarDsp.lowVolumeFactor(0.0), 0.0)
        assertEquals(0.0, CarDsp.lowVolumeFactor(-10.0), 0.0)
        assertEquals(0.5, CarDsp.lowVolumeFactor(-18.0), 0.0)
        assertEquals(1.0, CarDsp.lowVolumeFactor(-30.0), 0.0)
    }

    @Test fun editedBandsStaySafe() {
        val b = CarDsp.Band("lowshelf", 100.0, 5.0, 0.7).safe()
        assertEquals(0.0, b.db, 0.0)
        assertEquals(6.0, CarDsp.Band("peak", 1000.0, 20.0, 1.0).safe().db, 0.0)
        assertEquals(0.0, CarDsp.Band("peak", 60.0, 3.0, 1.0).safe().db, 0.0)
        assertEquals(-4.0, CarDsp.carUserGain(31, -4.0), 0.0)
        assertEquals(0.0, CarDsp.carUserGain(31, 4.0), 0.0)
        assertEquals(4.0, CarDsp.carUserGain(62, 4.0), 0.0)
    }

    @Test fun levelMatchingNeverAddsNetGain() {
        assertEquals(10.0.pow(3.0 / 20).toFloat(), CarDsp.makeupCap(-3.0), 1e-6f)
        assertEquals(1f, CarDsp.makeupCap(0.0), 0f)
    }

    // ---------------------------------------------------------------- road noise
    @Test fun speedCurveStartsAt30FullAt100() {
        val r = RoadNoise(false)
        r.setSpeed(25.0); assertEquals(0.0, r.target(), 0.0)
        r.setSpeed(65.0); assertEquals(0.5, r.target(), 1e-9)
        r.setSpeed(120.0); assertEquals(1.0, r.target(), 0.0)
    }

    @Test fun speedHysteresis5Kmh() {
        val r = RoadNoise(false)
        r.setSpeed(60.0); assertEquals(60.0, r.heldKmh, 0.0)
        r.setSpeed(64.0); assertEquals(60.0, r.heldKmh, 0.0)
        r.setSpeed(56.0); assertEquals(60.0, r.heldKmh, 0.0)
        r.setSpeed(66.0); assertEquals(66.0, r.heldKmh, 0.0)
    }

    @Test fun attackAndReleaseSmoothing() {
        val r = RoadNoise(false)
        r.setSpeed(100.0)
        r.advance(RoadNoise.ATTACK_S)
        assertEquals(1 - 1 / Math.E, r.level, 1e-9)          // one attack time constant
        assertTrue(RoadNoise.ATTACK_S in 2.0..3.0 && RoadNoise.RELEASE_S in 8.0..12.0)
        repeat(1000) { r.advance(0.02) }                     // settle
        r.setSpeed(0.0)
        r.advance(RoadNoise.RELEASE_S)
        assertEquals(1 / Math.E, r.level, 1e-3)             // one release time constant
        // block-by-block equals one big step (no dependence on the buffer size)
        val a = RoadNoise(false).apply { setSpeed(80.0) }; val b = RoadNoise(false).apply { setSpeed(80.0) }
        repeat(100) { a.advance(0.01) }; b.advance(1.0)
        assertEquals(b.level, a.level, 1e-9)
    }

    @Test fun roadLiftCaps() {
        for (comet in listOf(false, true)) {
            val r = RoadNoise(comet).apply { setSpeed(200.0) }
            repeat(5000) { r.advance(0.02) }
            assertTrue(r.bassDb <= (if (comet) RoadNoise.COMET_BASS_MAX_DB else RoadNoise.BASS_MAX_DB) + 1e-9)
            assertTrue(r.presenceDb <= RoadNoise.PRESENCE_MAX_DB + 1e-9)
            val eq = CarDsp.RoadEq(48000).apply { set(r.bassDb, r.presenceDb) }.eq
            var total = 0.0; var siren = 0.0
            for (f in logFreqs()) {
                val db = eq.responseDb(f)
                total = maxOf(total, db)
                if (f in 700.0..1600.0) siren = maxOf(siren, db)
            }
            assertTrue("total $total", total <= RoadNoise.TOTAL_MAX_DB + 1e-6)
            assertTrue("siren band $siren", siren <= RoadNoise.SIREN_MAX_DB + 1e-6)
        }
        assertTrue(RoadNoise.COMET_BASS_MAX_DB < RoadNoise.BASS_MAX_DB)
    }

    // ---------------------------------------------------------------- Driver focus
    @Test fun driverFocusDelayIsExactInSamplesAt48k() {
        val rate = 48000
        for (ms in listOf(0.8, 1.0, 1.2, 1.5, 1.6)) {
            assertEquals(Math.round(ms * 48.0).toInt(), DriverFocus.delaySamples(ms, rate))
            assertEquals(Math.round(ms * 48.0).toInt(), DriverFocus(rate, DriverFocus.DELAY, ms).samples)
        }
        assertEquals(58, DriverFocus.delaySamples(1.2, rate))
        assertEquals(38, DriverFocus.delaySamples(0.5, rate))   // clamped to 0.8 ms
    }

    @Test fun driverFocusLevelTrimAbove110Hz() {
        val rate = 48000; val n = rate
        val f = DriverFocus(rate, DriverFocus.LEVEL)
        val b = JslwAudioBuffer(2, n, rate)
        for (i in 0 until n) { val v = (0.5 * sin(2 * PI * 2000.0 * i / rate)).toFloat(); b.channel(0)[i] = v; b.channel(1)[i] = v }
        f.process(b)
        var sl = 0.0; var sr = 0.0
        for (i in n / 2 until n) { sl += b.channel(0)[i] * b.channel(0)[i]; sr += b.channel(1)[i] * b.channel(1)[i] }
        assertEquals(-1.5, 10 * log10(sr / sl), 0.05)
    }

    // ---------------------------------------------------------------- Car Mode off = previous chain
    @Test fun carModeOffIsBitIdentical() {
        val p = SoundPresets.mood("happy")
        assertSame(p, CarDsp.carPreset(p, null))
        val rate = 44100; val frames = 2048
        val noise = java.util.Random(7).let { r -> FloatArray(frames * 2) { (r.nextGaussian() * 0.2).toFloat() } }
        fun run(preset: com.jslworks.soundengine.dsp.SoundPreset): FloatArray {
            val c = AudioPlusChain(rate); c.applyPreset(preset)
            val b = JslwAudioBuffer.fromInterleavedFloat(noise.copyOf(), 2, rate)
            c.process(b); return b.toInterleavedFloat()
        }
        assertArrayEquals(run(p), run(CarDsp.carPreset(p, null)), 0f)
        // the render rate is the song's own rate unless Android Auto is the path
        assertEquals(44100, CarDsp.renderRate(null, 44100))
        assertEquals(44100, CarDsp.renderRate(Path.BT, 44100))
        assertEquals(48000, CarDsp.renderRate(Path.AA, 44100))
    }

    @Test fun carPresetDropsSpatialStages() {
        val p = SoundPresets.mood("happy")
        val c = CarDsp.carPreset(p, cfg(Path.AA, CarDsp.MAGNITE))
        assertEquals(1.0, c.width, 0.0); assertEquals(null, c.roomId); assertEquals(0.0, c.roomWet, 0.0)
        assertTrue(c.lowShelfDb <= 0.0); assertEquals(0.0, c.bassBoost, 0.0)
        val big = SoundPreset("b", "b", "", 6.0, 0.0, 1.0, 1.0, 0.0, null, 0.0)
        assertEquals(CarDsp.COMET_SHELF_MAX_DB, CarDsp.carPreset(big, cfg(Path.AA, CarDsp.COMET)).lowShelfDb, 0.0)
        assertTrue(CarDsp.carPreset(p, cfg(Path.AA, CarDsp.COMET)).bassBoost > 0.0)   // virtual bass instead of boost
    }

    // ---------------------------------------------------------------- resampler
    @Test fun resampler441to48KeepsPitchAndLevel() {
        val rs = CarDsp.Resampler(44100, 48000)
        val inFrames = 44100
        val x = FloatArray(inFrames * 2) { j -> (0.5 * sin(2 * PI * 1000 * (j / 2) / 44100.0)).toFloat() }
        val out = FloatArray(rs.maxOut(inFrames) * 2)
        var n = 0
        var off = 0
        val chunk = 1000
        while (off < inFrames) {
            val c = minOf(chunk, inFrames - off)
            val part = x.copyOfRange(off * 2, (off + c) * 2)
            val tmp = FloatArray(rs.maxOut(c) * 2)
            val k = rs.process(part, c, tmp)
            System.arraycopy(tmp, 0, out, n * 2, k * 2); n += k; off += c
        }
        assertTrue("frames $n", abs(n - 48000) <= 20)
        // level and frequency in the steady part
        var sum = 0.0; var zc = 0
        for (i in 2000 until 46000) {
            sum += out[2 * i] * out[2 * i]
            if (out[2 * (i - 1)] < 0 && out[2 * i] >= 0) zc++
        }
        val rms = sqrt(sum / 44000)
        assertEquals(0.5 / sqrt(2.0), rms, 0.005)
        assertEquals(1000.0 * 44000 / 48000, zc.toDouble(), 2.0)
        // stereo channels stay apart
        assertEquals(out[2 * 30000], out[2 * 30000 + 1], 1e-6f)
    }

    @Test fun cometHasRealBass() {
        val eq = CarDsp.cabinEq(48000, cfg(Path.AA, CarDsp.COMET)).apply { setPreampDb(0.0) }
        val ref = eq.responseDb(1000.0)
        assertTrue("90 Hz ${eq.responseDb(90.0)}", eq.responseDb(90.0) - ref >= 2.0)
        assertTrue("70 Hz ${eq.responseDb(70.0)}", eq.responseDb(70.0) - ref >= 1.0)
        assertTrue("200 Hz ${eq.responseDb(200.0)}", eq.responseDb(200.0) - ref >= 0.0)
        assertTrue("25 Hz ${eq.responseDb(25.0)}", eq.responseDb(25.0) <= -6.0)
        assertTrue(CarDsp.isOldCometDefault(listOf(CarDsp.Band("highpass", 75.0, 0.0, 0.54), CarDsp.Band("peak", 200.0, -2.0, 1.4))))
        assertTrue(!CarDsp.isOldCometDefault(CarDsp.COMET_DEFAULTS))
    }

    /** Measured with a sine, so it holds whether or not responseDb counts the pre-amp. */
    private fun gainWithPreamp(eq: com.jslworks.soundengine.dsp.ParametricEqualizer, f: Double): Double {
        eq.reset()
        val rate = 48000; val n = 48000
        val b = JslwAudioBuffer(2, n, rate)
        for (i in 0 until n) { val v = (0.25 * sin(2 * PI * f * i / rate)).toFloat(); b.channel(0)[i] = v; b.channel(1)[i] = v }
        eq.process(b)
        var pk = 0f; for (i in n / 2 until n) pk = maxOf(pk, abs(b.channel(0)[i]))
        return 20 * log10(pk / 0.25)
    }

    private fun logFreqs() = (0..200).map { 20.0 * 1000.0.pow(it / 200.0) }
}
