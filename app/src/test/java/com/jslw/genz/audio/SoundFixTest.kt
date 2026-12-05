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
import com.jslworks.soundengine.dsp.PeakLimiter
import com.jslworks.soundengine.dsp.SoundPreset
import com.jslworks.soundengine.dsp.SoundPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 1.9.30 sound fix (handoff §F): a synthetic loud master through the real engine chain ("Happy" on headphones),
 * with the new headroom γ, vocal-band level matching and bass-band limiter, against 1.9.29's behaviour.
 * The final stage is the engine's PeakLimiter at −1 dBFS standing in for the C++ true-peak limiter (no JNI here).
 */
class SoundFixTest {
    private val rate = 48000

    // ---------------------------------------------------------------- the synthetic song
    /** Kick + bass + chords + vocal, 20 s stereo, mastered by [drive] (tanh) and scaled to [targetLufs]. */
    private fun song(drive: Double, targetLufs: Double, seconds: Int = 20, kickAmp: Double = 2.2): FloatArray {
        val n = rate * seconds
        val raw = DoubleArray(n * 2)
        val f1 = BiquadFilter(1).apply { configure(BiquadType.BandPass, rate.toDouble(), 800.0, 2.0, 0.0) }
        val f2 = BiquadFilter(1).apply { configure(BiquadType.BandPass, rate.toDouble(), 1400.0, 2.5, 0.0) }
        val f3 = BiquadFilter(1).apply { configure(BiquadType.BandPass, rate.toDouble(), 2600.0, 3.0, 0.0) }
        val roots = doubleArrayOf(55.0, 61.74, 65.41, 73.42)   // A1 B1 C2 D2 – a typical pop bass line
        var vph = 0.0
        for (i in 0 until n) {
            val t = i / rate.toDouble()
            val beat = t % 0.5
            val kick = sin(2 * PI * (55.0 * beat + 70.0 * 0.04 * (1 - exp(-beat / 0.04)))) * exp(-beat / 0.18)
            val bar = ((t / 2).toInt()) % 4
            val root = roots[bar]
            val bass = (sin(2 * PI * root * t) + 0.35 * sin(4 * PI * root * t)) * (0.55 + 0.45 * exp(-beat / 0.3))
            val ch = root * 4
            val chordL = sin(2 * PI * ch * t) + sin(2 * PI * ch * 1.26 * t) + sin(2 * PI * ch * 1.5 * t + 0.3)
            val chordR = sin(2 * PI * ch * t + 0.4) + sin(2 * PI * ch * 1.26 * t + 0.9) + sin(2 * PI * ch * 1.5 * t)
            val f0 = 220.0 * (1 + 0.01 * sin(2 * PI * 5.5 * t)) * (if (bar % 2 == 0) 1.0 else 1.122)
            vph += f0 / rate; vph -= kotlin.math.floor(vph)
            val saw = 2 * vph - 1
            val phrase = if ((t % 3.0) < 2.4) 1.0 else 0.15
            val v = (f1.processSample(0, saw) * 1.0 + f2.processSample(0, saw) * 0.7 + f3.processSample(0, saw) * 0.5) * phrase
            val mono = kickAmp * kick + 0.22 * bass + 0.9 * v
            raw[2 * i] = mono + 0.04 * chordL; raw[2 * i + 1] = mono + 0.04 * chordR
        }
        // master: drive into a soft clipper (loud, low PLR), then set the loudness
        val out = FloatArray(n * 2) { (tanh(raw[it] * drive) / tanh(drive.coerceAtLeast(1e-3))).toFloat() }
        val g = 10.0.pow((targetLufs - lufs(out)) / 20.0)
        for (i in out.indices) out[i] = (out[i] * g).toFloat()
        return out
    }

    private fun lufs(x: FloatArray): Double {
        val k = KWeighting(rate)
        val n = x.size / 2
        val l = FloatArray(n) { x[2 * it] }; val r = FloatArray(n) { x[2 * it + 1] }
        return -0.691 + 10 * log10(k.energy(l, r, n) / n)
    }
    private fun peakDb(x: FloatArray) = 20 * log10(x.maxOf { abs(it) }.toDouble())
    private fun plr(x: FloatArray) = peakDb(x) - lufs(x)

    /** Band level (4th-order Butterworth-squared edges, so neighbouring instruments don't leak in). */
    private fun bandDb(x: FloatArray, lo: Double, hi: Double): Double {
        fun f(t: BiquadType, hz: Double) = BiquadFilter(2).apply { configure(t, rate.toDouble(), hz, 0.7071, 0.0) }
        val hp1 = f(BiquadType.HighPass, lo); val hp2 = f(BiquadType.HighPass, lo)
        val lp1 = f(BiquadType.LowPass, hi); val lp2 = f(BiquadType.LowPass, hi)
        var s = 0.0
        for (i in 0 until x.size / 2) for (c in 0..1) {
            val y = lp2.processSample(c, lp1.processSample(c, hp2.processSample(c, hp1.processSample(c, x[2 * i + c].toDouble())))); s += y * y
        }
        return 10 * log10(s / (x.size / 2))
    }

    // ---------------------------------------------------------------- the chain, as AudioPlusProcessor runs it
    /** 1.9.29's preset: full enhancement, no γ, no room bass compensation. */
    private fun happyOld(): SoundPreset { val m = SoundPresets.mood("happy")
        return SoundPreset(m.id, m.name, m.description, lowShelfDb = m.lowShelfDb, highShelfDb = m.highShelfDb, bassBoost = m.bassBoost * 0.85,
            width = 1.0 + (m.width - 1.0) * 1.15, melody = m.melody, roomId = m.roomId, roomWet = m.roomWet) }

    private fun happy(g0: Double): SoundPreset {
        val gamma = if (forceGamma.isNaN()) g0 else forceGamma
        val m0 = SoundPresets.mood("happy")
        val m = SoundPreset(m0.id, m0.name, m0.description, lowShelfDb = if (zero == "low") 0.0 else m0.lowShelfDb, highShelfDb = if (zero == "high") 0.0 else m0.highShelfDb,
            bassBoost = if (zero == "bass") 0.0 else m0.bassBoost, width = if (zero == "width") 1.0 else m0.width, melody = if (zero == "melody") 0.0 else m0.melody,
            roomId = if (zero == "room") null else m0.roomId, roomWet = if (zero == "room") 0.0 else m0.roomWet)
        // headphones: GEN-Z's build() (intensity 100 %, bass × 0.85, width × 1.15), then Enhance.scale (× γ) as in build()
        val p = SoundPreset(m.id, m.name, m.description, lowShelfDb = m.lowShelfDb, highShelfDb = m.highShelfDb, bassBoost = m.bassBoost * 0.85,
            width = 1.0 + (m.width - 1.0) * 1.15, melody = m.melody, roomId = m.roomId, roomWet = m.roomWet)
        return Enhance.scale(p, gamma)
    }

    class Result(val duty: Double, val vocalDelta: Double, val plrIn: Double, val plrOut: Double, val bassDelta: Double, val maxGr: Double, val out: FloatArray)

    /** [fixed] = 1.9.30 (γ, vocal match, bass limiter); false = 1.9.29 (full enhancement, K-weighted +1.5 dB match). */
    var noChain = false; var noBass = false; var noYield = false; var forceGamma = Double.NaN; var zero: String? = null
    private fun run(input: FloatArray, fixed: Boolean): Result {
        val frames = 1024
        val total = input.size / 2
        val out = FloatArray(input.size)
        val head = Headroom(rate); val vocal = VocalMatch(rate); val bass = BassBandLimiter(rate)
        val kIn = KWeighting(rate); val kOut = KWeighting(rate)
        val final = PeakLimiter(2, rate, -1.0, 1.5, 40.0)
        var chain = AudioPlusChain(rate); chain.applyPreset(happyOld()); chain.limiter.ceilingDb = 12.0
        var applied = 1.0
        var makeup = 1f
        var pIn = 0.0; var pOut = 0.0
        var lastGr = 0.0
        var duty = 0; var counted = 0; var maxGr = 0.0
        val warm = rate * 6
        val x = JslwAudioBuffer(2, frames, rate)
        val fin = JslwAudioBuffer(2, frames, rate)
        var pos = 0
        if (fixed) { chain = AudioPlusChain(rate); chain.applyPreset(happy(head.gamma)); chain.limiter.ceilingDb = 12.0; applied = head.gamma }
        while (pos + frames <= total) {
            val xl = x.channel(0); val xr = x.channel(1)
            var peak = 0f
            for (i in 0 until frames) { xl[i] = input[2 * (pos + i)]; xr[i] = input[2 * (pos + i) + 1]; peak = max(peak, max(abs(xl[i]), abs(xr[i]))) }
            if (fixed) {
                head.dry(kIn.energy(xl, xr, frames), peak, frames)
                vocal.dry(xl, xr, frames)
                if (head.shouldRebuild(applied)) {
                    chain = AudioPlusChain(rate); chain.applyPreset(happy(head.gamma)); chain.limiter.ceilingDb = 12.0
                    applied = head.gamma; head.rebuilt()
                }
            }
            val sIn = if (fixed) 0.0 else kOut.let { kIn.energy(xl, xr, frames) }
            for (i in 0 until frames) { xl[i] *= makeup; xr[i] *= makeup }
            if (!noChain) chain.process(x)
            if (fixed) {
                vocal.wet(xl, xr, frames)
                makeup = vocal.next(makeup, frames, head.maxMakeup, head.lift, if (noYield) 1f else head.yieldFactor(lastGr))
            } else {
                // 1.9.29: K-weighted full-band matching, +1.5 dB lift, up to +5 dB, never below unity
                val sOut = kOut.energy(xl, xr, frames)
                pIn += (sIn / frames - pIn) * 0.02; pOut += (sOut / frames - pOut) * 0.02
                makeup = if (lastGr < -1.5) (makeup * 0.98f).coerceAtLeast(1f)
                    else makeup + ((makeup * sqrt(pIn / pOut) * 1.189).toFloat().coerceIn(0.89f, 1.78f) - makeup) * 0.03f
            }
            val inter = FloatArray(frames * 2) { j -> if (j % 2 == 0) xl[j / 2] else xr[j / 2] }
            if (fixed && !noBass) { bass.guardDb = head.bassGuardDb; bass.process(inter, frames) }
            val fl = fin.channel(0); val fr = fin.channel(1)
            for (i in 0 until frames) { fl[i] = inter[2 * i]; fr[i] = inter[2 * i + 1] }
            final.process(fin)
            lastGr = final.gainReductionDb
            if (fixed) { head.limiter(lastGr, frames); head.advance(frames) }
            for (i in 0 until frames) { out[2 * (pos + i)] = fl[i]; out[2 * (pos + i) + 1] = fr[i] }
            if (pos >= warm) { counted++; if (lastGr < -0.5) duty++; maxGr = minOf(maxGr, lastGr) }
            pos += frames
        }
        // compare the steady part (after 6 s), aligned for the stages' latency
        val lat = final.latencySamples + (if (fixed) bass.latencyFrames else 0)
        val from = warm; val to = pos - lat
        val inSeg = input.copyOfRange(2 * from, 2 * to)
        val outSeg = out.copyOfRange(2 * (from + lat), 2 * (to + lat))
        return Result(duty.toDouble() / counted, bandDb(outSeg, 500.0, 3000.0) - bandDb(inSeg, 500.0, 3000.0),
            plr(inSeg), plr(outSeg), (bandDb(outSeg, 40.0, 120.0) - bandDb(inSeg, 40.0, 120.0)) - (bandDb(outSeg, 500.0, 3000.0) - bandDb(inSeg, 500.0, 3000.0)),
            maxGr, out)
    }

    private fun loudMaster(): FloatArray {
        // find the drive that gives PLR ≈ 8.5 dB, then −8.7 LUFS
        var lo = 1.0; var hi = 40.0
        lo = 0.05
        repeat(16) { val mid = sqrt(lo * hi); if (plr(song(mid, -8.7, 8)) > 8.5) lo = mid else hi = mid }
        return song(sqrt(lo * hi), -8.7)
    }

    @Test fun loudMasterIsNoLongerSuppressed() {
        val m = loudMaster()
        println("loud master: %.1f LUFS, peak %.1f dBFS, PLR %.1f dB".format(lufs(m), peakDb(m), plr(m)))
        val old = run(m, fixed = false)
        val new = run(m, fixed = true)
        println("1.9.29: limiter duty %.0f %%, vocal %.2f dB, PLR %.1f → %.1f dB, max GR %.1f dB".format(old.duty * 100, old.vocalDelta, old.plrIn, old.plrOut, old.maxGr))
        println("1.9.30: limiter duty %.0f %%, vocal %.2f dB, PLR %.1f → %.1f dB, max GR %.1f dB".format(new.duty * 100, new.vocalDelta, new.plrIn, new.plrOut, new.maxGr))
        assertTrue("duty ${new.duty}", new.duty < 0.10)
        assertTrue("vocal ${new.vocalDelta}", abs(new.vocalDelta) <= 0.5)
        assertTrue("PLR ${new.plrIn} → ${new.plrOut}", abs(new.plrOut - new.plrIn) <= 1.0)
        assertTrue("1.9.29 really was suppressed (duty ${old.duty})", old.duty > new.duty)
    }

    @Test fun zzDyn() {
        if (System.getProperty("explore") == null) return
        val d = song(0.05, -14.7, kickAmp = 1.0)
        fun p(t: String, r: Result) = println("%-24s bass %+.2f vocal %+.2f".format(t, r.bassDelta + r.vocalDelta, r.vocalDelta))
        noChain = true; p("no chain", run(d, true)); noChain = false
        for (z in listOf("low", "high", "bass", "width", "melody", "room")) { zero = z; p("without $z", run(d, true)) }
        zero = null
    }

    @Test fun zzExplore() {
        if (System.getProperty("explore") == null) return
        val m = loudMaster()
        fun p(t: String, r: Result) = println("%-28s duty %3.0f %%  vocal %+.2f  PLR→%.1f  maxGR %.1f".format(t, r.duty * 100, r.vocalDelta, r.plrOut, r.maxGr))
        noChain = true; noBass = true; p("dry → limiter", run(m, true))
        noChain = true; noBass = false; p("dry → bass lim → limiter", run(m, true))
        noChain = false; noBass = true; p("fixed, no bass lim", run(m, true))
        noChain = false; noBass = false; noYield = true; p("fixed, no yield", run(m, true))
        noYield = false
        val m0 = SoundPresets.mood("happy")
        println("happy: low ${m0.lowShelfDb} high ${m0.highShelfDb} bass ${m0.bassBoost} width ${m0.width} melody ${m0.melody} room ${m0.roomId} ${m0.roomWet}")
        noBass = true
        forceGamma = 0.0; p("gamma 0 (neutral chain)", run(m, true))
        forceGamma = 1.0; for (z in listOf("low", "high", "bass", "width", "melody", "room")) { zero = z; p("gamma 1 without $z", run(m, true)) }
        zero = null; forceGamma = Double.NaN; noBass = false
        val d = song(0.05, -14.7, kickAmp = 1.0)
        val r1 = run(d, true); noBass = true; val r2 = run(d, true); noBass = false
        println("dyn: with bass lim bass+%.2f vocal %.2f | without bass+%.2f vocal %.2f | absolute bass %.2f".format(r1.bassDelta, r1.vocalDelta, r2.bassDelta, r2.vocalDelta, r1.bassDelta + r1.vocalDelta))
        println("dyn peaks: in %.1f dBFS".format(peakDb(d)))
        val o = run(d, false); println("dyn 1.9.29: bass vs vocal +%.2f vocal %.2f".format(o.bassDelta, o.vocalDelta))
        forceGamma = 1.0; val r3 = run(d, true); forceGamma = Double.NaN; println("dyn γ=1: bass vs vocal +%.2f".format(r3.bassDelta))
    }

    @Test fun dynamicSongKeepsItsBassLift() {
        val m = song(0.05, -14.7, kickAmp = 1.0)
        println("dynamic song: %.1f LUFS, PLR %.1f dB".format(lufs(m), plr(m)))
        val r = run(m, fixed = true)
        println("1.9.30 dynamic: duty %.0f %%, vocal %+.2f dB, bass %+.2f dB (vs vocal %+.2f dB)".format(r.duty * 100, r.vocalDelta, r.bassDelta + r.vocalDelta, r.bassDelta))
        // absolute bass level, out vs in (the enhancement is preserved on dynamic songs)
        assertTrue("PLR ${r.plrIn}", r.plrIn >= 13.0)
        assertTrue("bass lift ${r.bassDelta + r.vocalDelta}", r.bassDelta + r.vocalDelta >= 1.0)
    }

    // ---------------------------------------------------------------- headroom rules
    @Test fun gammaFromPlr() {
        assertEquals(0.35, Headroom.gammaFor(5.0), 1e-9)
        assertEquals(0.35, Headroom.gammaFor(6.5), 1e-9)
        assertEquals(1.0, Headroom.gammaFor(13.0), 1e-9)
        assertEquals(0.675, Headroom.gammaFor(9.75), 1e-9)
        val h = Headroom(rate)
        assertEquals(Headroom.COLD_GAMMA, h.gamma, 1e-9)       // first 3 s
        assertEquals(1f, h.lift, 0f); assertEquals(1f, h.maxMakeup, 0f)
    }

    @Test fun guardTrimsWhenTheLimiterIsBusyAndRecovers() {
        val h = Headroom(rate)
        // a dynamic song (PLR 14): γ → 1
        repeat(400) { h.dry(1e-3 * 1024 * 2, 0.5f, 1024); h.limiter(0.0, 1024); h.advance(1024) }
        val before = h.gamma
        assertTrue(before > 0.95)
        // the limiter now works all the time → γ comes down, but never below 0.35
        repeat(200) { h.dry(1e-3 * 1024 * 2, 0.5f, 1024); h.limiter(-2.0, 1024); h.advance(1024) }
        assertTrue("trimmed ${h.gamma}", h.gamma < before * 0.6)
        assertTrue(h.gamma >= Headroom.GAMMA_MIN - 1e-9)
        // calm again → recovers
        val low = h.gamma
        repeat(600) { h.dry(1e-3 * 1024 * 2, 0.5f, 1024); h.limiter(0.0, 1024); h.advance(1024) }
        assertTrue("recovered ${h.gamma}", h.gamma > low + 0.2)
    }

    @Test fun liftAndMakeupFollowPlr() {
        val loud = Headroom(rate); val dyn = Headroom(rate)
        // equal loudness, different peaks: PLR ≈ 8 dB vs ≈ 14 dB
        repeat(200) { loud.dry(0.003 * 1024 * 2, 0.15f, 1024); dyn.dry(0.003 * 1024 * 2, 0.7f, 1024) }
        assertTrue(loud.plrDb < 10.0 && dyn.plrDb >= 13.0)
        assertEquals(1f, loud.lift, 0f); assertEquals(1f, loud.maxMakeup, 0f)
        assertEquals(Headroom.LIFT, dyn.lift, 0f); assertEquals(Headroom.LIFT, dyn.maxMakeup, 0f)
    }

    @Test fun rebuildOnlyOnRealMovesAndNotTooOften() {
        val h = Headroom(rate)
        assertTrue(!h.shouldRebuild(h.gamma))
        repeat(200) { h.dry(0.03 * 1024 * 2, 0.7f, 1024); h.limiter(0.0, 1024); h.advance(1024) }
        assertTrue(h.shouldRebuild(0.6)); h.rebuilt()
        assertTrue(!h.shouldRebuild(0.0))                   // within 2 s of the last rebuild
    }

    // ---------------------------------------------------------------- bass-band limiter
    @Test fun bassBandSplitSumsFlat() {
        val bl = BassBandLimiter(rate)
        val lat = bl.latencyFrames
        assertEquals((BassBandLimiter.LOOKAHEAD_MS * rate / 1000).toDouble(), lat.toDouble(), 2.0)
        for (f in listOf(40.0, 100.0, 140.0, 200.0, 1000.0, 8000.0)) {
            val bl2 = BassBandLimiter(rate)
            val n = rate
            val x = FloatArray(n * 2) { j -> (0.1 * sin(2 * PI * f * (j / 2) / rate)).toFloat() }   // far below the ceiling
            bl2.process(x, n)
            var s = 0.0; for (i in n / 2 until n) s += x[2 * i] * x[2 * i]
            val db = 10 * log10(s / (n / 2)) - 10 * log10(0.01 / 2)
            assertTrue("$f Hz: $db dB", abs(db) <= 0.1)
        }
    }

    @Test fun bassBandNeverAboveCeilingAndHighBandUntouched() {
        val bl = BassBandLimiter(rate)
        val n = rate * 2
        // loud 60 Hz (+3 dBFS) plus a quiet 2 kHz
        val x = FloatArray(n * 2) { j -> val t = (j / 2) / rate.toDouble(); (1.4 * sin(2 * PI * 60 * t) + 0.1 * sin(2 * PI * 2000 * t)).toFloat() }
        val low = BassBandLimiter(rate)
        bl.process(x, n)
        // low band of the output stays ≤ −2.5 dBFS (+ the split's ripple)
        val lp = BiquadFilter(2).apply { configure(BiquadType.LowPass, rate.toDouble(), 140.0, 0.7071, 0.0) }
        val lp2 = BiquadFilter(2).apply { configure(BiquadType.LowPass, rate.toDouble(), 140.0, 0.7071, 0.0) }
        var pk = 0.0
        for (i in n / 2 until n) pk = max(pk, abs(lp2.processSample(0, lp.processSample(0, x[2 * i].toDouble()))))
        assertTrue("low band ${20 * log10(pk)} dBFS", 20 * log10(pk) <= BassBandLimiter.CEILING_DB + 0.3)
        // 2 kHz keeps its level
        val hp = BiquadFilter(2).apply { configure(BiquadType.HighPass, rate.toDouble(), 1000.0, 0.7071, 0.0) }
        var s = 0.0; for (i in n / 2 until n) { val y = hp.processSample(0, x[2 * i].toDouble()); s += y * y }
        assertEquals(20 * log10(0.1 / sqrt(2.0)), 10 * log10(s / (n / 2)), 0.3)
        low.reset()
    }

    // ---------------------------------------------------------------- headphone profiles
    @Test fun profileMatchingTable() {
        val P = HeadphoneProfiles
        data class Case(val name: String, val cls: Int?, val wired: Boolean, val form: HeadphoneProfiles.Form, val model: String?)
        val cases = listOf(
            Case("realme TechLife Studio H1", null, false, HeadphoneProfiles.Form.OVER_EAR, P.STUDIO_H1),
            Case("Studio H1 BLE", null, false, HeadphoneProfiles.Form.OVER_EAR, P.STUDIO_H1),
            Case("realme TechLife Studio H1 LDAC", null, false, HeadphoneProfiles.Form.OVER_EAR, P.STUDIO_H1),
            Case("Partho's Studio H1", null, false, HeadphoneProfiles.Form.OVER_EAR, P.STUDIO_H1),               // renamed alias
            Case("OnePlus Bullets Wireless Z2 ANC", null, false, HeadphoneProfiles.Form.IN_EAR, P.BULLETS_Z2_ANC),
            Case("OnePlus Bullets Wireless Z2 ANC (AAC)", null, false, HeadphoneProfiles.Form.IN_EAR, P.BULLETS_Z2_ANC),
            Case("Beats Studio Buds", null, false, HeadphoneProfiles.Form.IN_EAR, null),                          // "studio" ≠ over-ear
            Case("OPPO Enco Air3", null, false, HeadphoneProfiles.Form.IN_EAR, null),
            Case("OnePlus Nord Buds 2", null, false, HeadphoneProfiles.Form.IN_EAR, null),
            Case("boAt Rockerz 255 Pro+", null, false, HeadphoneProfiles.Form.IN_EAR, null),
            Case("boAt Rockerz 450", null, false, HeadphoneProfiles.Form.OVER_EAR, null),
            Case("Sony WH-1000XM5", null, false, HeadphoneProfiles.Form.OVER_EAR, null),
            Case("Soundcore Life Q30", null, false, HeadphoneProfiles.Form.OVER_EAR, null),
            Case("JBL Flip 6", null, false, HeadphoneProfiles.Form.NONE, null),
            Case("Partho's cans", HeadphoneProfiles.CLASS_HEADPHONES, false, HeadphoneProfiles.Form.OVER_EAR, null), // renamed: class decides
            Case("My neckband 2", HeadphoneProfiles.CLASS_WEARABLE_HEADSET, false, HeadphoneProfiles.Form.IN_EAR, null),
            Case("Headphones", null, true, HeadphoneProfiles.Form.WIRED, null),
        )
        assertTrue(cases.size >= 12)
        for (c in cases) {
            val m = P.match(c.name, c.cls, c.wired)
            assertEquals(c.name, c.form, m.form); assertEquals(c.name, c.model, m.model)
        }
        assertEquals("realme techlife studio h1", P.normalize("Realme TechLife Studio-H1 (LDAC) BLE"))
        assertEquals(null, P.match("Headphones", null, true).curve)          // wired → neutral
    }

    @Test fun correctionCurvesAndPreamp() {
        val warm = HeadphoneProfiles.bands(HeadphoneProfiles.WARM_U)
        assertEquals(4, warm.size); assertEquals(-3.5, HeadphoneProfiles.preampDb(warm), 1e-9)
        val v = HeadphoneProfiles.bands(HeadphoneProfiles.V_SHAPE)
        assertEquals(-1.5, v.first { it.hz == 5500.0 }.db, 1e-9)
        // the correction never lifts anything above unity once its pre-amp is in
        for (curve in listOf(HeadphoneProfiles.WARM_U, HeadphoneProfiles.V_SHAPE)) {
            val eq = HeadphoneProfiles.equalizer(rate, HeadphoneProfiles.bands(curve, 2.5, 3.0))!!
            val pre = eq.preampDb
            eq.setPreampDb(0.0)
            val top = (0..200).maxOf { eq.responseDb(20.0 * 1000.0.pow(it / 200.0)) }
            assertTrue("$curve top $top pre $pre", top + pre <= 0.0 + 1e-9)
        }
        assertEquals(0.0 to 0.2, HeadphoneProfiles.moodCaps(HeadphoneProfiles.WARM_U))
        assertEquals(1.0 to 0.4, HeadphoneProfiles.moodCaps(HeadphoneProfiles.V_SHAPE))
    }

    @Test fun headphoneFitLaw() {
        assertEquals(3.5, HeadphoneProfiles.fitGainDb(5.0), 1e-9)
        assertEquals(6.0, HeadphoneProfiles.fitGainDb(9.9), 1e-9)          // capped +6 up to 10 dB
        assertEquals(-5.0, HeadphoneProfiles.fitGainDb(-9.0), 1e-9)
        assertEquals(7.0 + 0.35 * 2, HeadphoneProfiles.fitGainDb(12.0), 1e-9)
        assertEquals(8.0, HeadphoneProfiles.fitGainDb(30.0), 1e-9)
        assertEquals(0.0, HeadphoneProfiles.fitLimit(125.0, 4.0), 1e-9)     // below 250 Hz: cut only
        assertEquals(-5.0, HeadphoneProfiles.fitLimit(125.0, -9.0), 1e-9)
        assertEquals(3.5, HeadphoneProfiles.fitLimit(250.0, 6.0), 1e-9)
        val fr = HeadphoneProfiles.fitFrequencies(doubleArrayOf(250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0), HeadphoneProfiles.Form.OVER_EAR)
        assertEquals(125.0, fr[0], 0.0)
        val l = doubleArrayOf(10.0, 0.0); val r = doubleArrayOf(0.0, 0.0)
        HeadphoneProfiles.limitAsymmetry(l, r); assertEquals(6.0, l[0] - r[0], 1e-9)
    }

    // ---------------------------------------------------------------- car: Driver focus above 110 Hz
    @Test fun driverFocusLeavesTheBassEqual() {
        for (mode in listOf(CarDsp.DriverFocus.DELAY, CarDsp.DriverFocus.BOTH, CarDsp.DriverFocus.LEVEL)) {
            val f = CarDsp.DriverFocus(rate, mode, 1.2)
            val n = rate
            val b = JslwAudioBuffer(2, n, rate)
            for (i in 0 until n) { val v = (0.5 * sin(2 * PI * 50.0 * i / rate)).toFloat(); b.channel(0)[i] = v; b.channel(1)[i] = v }
            f.process(b)
            var d = 0.0; var s = 0.0
            for (i in n / 2 until n) { val e = b.channel(0)[i] - b.channel(1)[i]; d += e * e; s += b.channel(0)[i] * b.channel(0)[i] }
            assertTrue("mode $mode: L−R at 50 Hz ${10 * log10(d / s)} dB", 10 * log10(d / s) < -30.0)
        }
    }

    @Test fun driverFocusDelaysTheHighBand() {
        val f = CarDsp.DriverFocus(rate, CarDsp.DriverFocus.DELAY, 1.2)
        val both = CarDsp.DriverFocus(rate, CarDsp.DriverFocus.BOTH, 1.2)
        assertEquals(58, f.samples)
        assertEquals(Math.round(1.2 * 0.45 * 48).toInt(), both.samples)
        // a 3 kHz burst: right lags left by exactly the delay
        val n = 4096
        val b = JslwAudioBuffer(2, n, rate)
        for (i in 0 until 400) { val v = (sin(2 * PI * 3000.0 * i / rate) * sin(PI * i / 400)).toFloat(); b.channel(0)[i + 100] = v; b.channel(1)[i + 100] = v }
        f.process(b)
        var best = 0; var bestC = -1e9
        for (lag in 0..100) { var c = 0.0; for (i in 0 until n - lag) c += b.channel(0)[i] * b.channel(1)[i + lag]; if (c > bestC) { bestC = c; best = lag } }
        assertEquals(58, best)
    }
}
