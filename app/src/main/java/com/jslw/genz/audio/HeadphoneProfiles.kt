/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import com.jslworks.soundengine.dsp.BiquadType
import com.jslworks.soundengine.dsp.EqBand
import com.jslworks.soundengine.dsp.ParametricEqualizer
import kotlin.math.min

/**
 * Headphone profiles (research A-12 / A-13) – which headphone is playing, and the blind correction for it.
 * Pure Kotlin (no Android), unit-tested; the Android side is [Headphones].
 *
 * Detection order: Bluetooth device class (0x0418 headphones → over-ear, 0x0404 wearable headset → in-ear /
 * neckband) → exact model names → keywords last ("studio" alone is NOT over-ear: Beats Studio Buds are in-ear).
 * Wired → neutral (offer the Headphone Fit test).
 */
object HeadphoneProfiles {
    enum class Form { OVER_EAR, IN_EAR, WIRED, NONE }

    const val STUDIO_H1 = "STUDIO_H1"
    const val BULLETS_Z2_ANC = "BULLETS_Z2_ANC"
    const val WARM_U = "warm-u"
    const val V_SHAPE = "v-shape"

    const val CLASS_HEADPHONES = 0x0418
    const val CLASS_WEARABLE_HEADSET = 0x0404

    data class Match(val form: Form, val model: String?, val curve: String?) {
        val label: String get() = when (model) {
            STUDIO_H1 -> "realme TechLife Studio H1"; BULLETS_Z2_ANC -> "OnePlus Bullets Wireless Z2 ANC"
            else -> when (form) { Form.OVER_EAR -> "Over-ear headphones"; Form.IN_EAR -> "In-ear / neckband"; Form.WIRED -> "Wired headphones"; Form.NONE -> "Unknown" }
        }
        val curveLabel: String get() = when (curve) { WARM_U -> "Warm-U correction"; V_SHAPE -> "V-shape correction"; else -> "no correction" }
    }

    private val TRAILING = setOf("ble", "le", "aac", "ldac", "tws", "headset")

    /** lowercase, punctuation → spaces, trailing "ble / le / aac / ldac / tws / headset" dropped. */
    fun normalize(name: String): String {
        val t = name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim().split(' ').filter { it.isNotEmpty() }.toMutableList()
        while (t.size > 1 && t.last() in TRAILING) t.removeAt(t.size - 1)
        return t.joinToString(" ")
    }

    /** Exact model names after [normalize] (brand prefixes optional). */
    private val MODELS = mapOf(
        "realme techlife studio h1" to STUDIO_H1, "techlife studio h1" to STUDIO_H1, "realme studio h1" to STUDIO_H1, "studio h1" to STUDIO_H1,
        "oneplus bullets wireless z2 anc" to BULLETS_Z2_ANC, "bullets wireless z2 anc" to BULLETS_Z2_ANC,
        "oneplus bullets z2 anc" to BULLETS_Z2_ANC, "bullets z2 anc" to BULLETS_Z2_ANC,
    )
    private fun modelForm(m: String) = if (m == STUDIO_H1) Form.OVER_EAR else Form.IN_EAR

    /** Over-ear model families that would otherwise hit an in-ear word ("Rockerz 450" vs the "Rockerz 255" neckband). */
    private val OVER_FIRST = listOf("wh 1000", "rockerz 4", "rockerz 5", "rockerz 6", "studio h", "space one", "tune 7")
    /** In-ear / neckband words (a word starts with one of these). */
    private val IN_WORDS = listOf("bud", "earbud", "bullet", "enco", "neckband", "neck", "airdope", "earphone", "inear", "airpod", "pods",
        "rockerz", "tws", "wf1000", "nirvana")
    private val IN_PHRASES = listOf("in ear", "wf 1000")
    /** Over-ear words, last. */
    private val OVER_WORDS = listOf("headphone", "overear", "q20", "q30", "q35", "q45", "770nc", "wh1000", "xm4", "xm5")
    private val OVER_PHRASES = listOf("over ear")

    /**
     * [name] = Bluetooth name or AudioDeviceInfo product name; [btClass] = BluetoothClass device class (or null
     * without BLUETOOTH_CONNECT); [wired] = a 3.5 mm / USB headphone; [saved] = a choice remembered for this device.
     */
    fun match(name: String, btClass: Int? = null, wired: Boolean = false, saved: String? = null): Match {
        if (saved != null) return savedMatch(saved)
        val n = normalize(name)
        MODELS[n]?.let { return Match(modelForm(it), it, if (it == STUDIO_H1) WARM_U else V_SHAPE) }
        // a renamed device: the model name may still be inside it ("Partho's Studio H1")
        MODELS.entries.firstOrNull { (k, _) -> k.split(' ').size >= 2 && " $n ".contains(" $k ") }?.let { (_, m) ->
            return Match(modelForm(m), m, if (m == STUDIO_H1) WARM_U else V_SHAPE)
        }
        if (wired) return Match(Form.WIRED, null, null)
        when (btClass) {
            CLASS_HEADPHONES -> return Match(Form.OVER_EAR, null, WARM_U)
            CLASS_WEARABLE_HEADSET -> return Match(Form.IN_EAR, null, V_SHAPE)
        }
        // keywords last – "studio" alone means nothing (Beats Studio Buds are in-ear)
        val padded = " $n "
        val words = n.split(' ')
        if (OVER_FIRST.any { padded.contains(" $it") }) return Match(Form.OVER_EAR, null, WARM_U)
        if (words.any { w -> IN_WORDS.any { w.startsWith(it) } } || IN_PHRASES.any { padded.contains(" $it ") }) return Match(Form.IN_EAR, null, V_SHAPE)
        if (words.any { w -> OVER_WORDS.any { w.startsWith(it) } } || OVER_PHRASES.any { padded.contains(" $it ") }) return Match(Form.OVER_EAR, null, WARM_U)
        return Match(Form.NONE, null, null)
    }

    /** A form picked by the user for this device ("over", "in", "none"). */
    fun savedMatch(s: String) = when (s) {
        "over" -> Match(Form.OVER_EAR, null, WARM_U); "in" -> Match(Form.IN_EAR, null, V_SHAPE)
        STUDIO_H1 -> Match(Form.OVER_EAR, STUDIO_H1, WARM_U); BULLETS_Z2_ANC -> Match(Form.IN_EAR, BULLETS_Z2_ANC, V_SHAPE)
        else -> Match(Form.NONE, null, null)
    }

    data class Band(val type: BiquadType, val hz: Double, val db: Double, val q: Double)

    /** The blind correction (A-12, engineering review), plus the user's bass / treble trims. */
    fun bands(curve: String?, bassTrimDb: Double = 0.0, trebleTrimDb: Double = 0.0): List<Band> {
        val bt = bassTrimDb.coerceIn(-3.0, 2.5); val tt = trebleTrimDb.coerceIn(-3.0, 3.0)
        return when (curve) {
            WARM_U -> listOf(Band(BiquadType.LowShelf, 75.0, -1.5 + bt, 0.707), Band(BiquadType.Peaking, 150.0, -3.5, 0.9),
                Band(BiquadType.Peaking, 2200.0, 2.5, 0.8), Band(BiquadType.HighShelf, 8000.0, -1.0 + tt, 0.707))
            V_SHAPE -> listOf(Band(BiquadType.LowShelf, 65.0, -2.0 + bt, 0.707), Band(BiquadType.Peaking, 160.0, -4.0, 0.9),
                Band(BiquadType.Peaking, 2500.0, 2.5, 0.8), Band(BiquadType.Peaking, 5500.0, -1.5, 1.4)) +
                (if (tt != 0.0) listOf(Band(BiquadType.HighShelf, 8000.0, tt, 0.707)) else emptyList())
            else -> emptyList()
        }
    }

    /** Pre-amp: −3.5 dB, or −(largest boost) − 1 dB when the trims add more. */
    fun preampDb(bands: List<Band>): Double = min(-3.5, -(bands.maxOfOrNull { if (it.type == BiquadType.Peaking || it.type == BiquadType.LowShelf || it.type == BiquadType.HighShelf) it.db else 0.0 } ?: 0.0).coerceAtLeast(0.0) - 1.0)

    fun equalizer(rate: Int, bands: List<Band>): ParametricEqualizer? {
        if (bands.isEmpty()) return null
        val eq = ParametricEqualizer(2, rate)
        bands.forEachIndexed { i, b -> eq.setBand(i, EqBand(b.type, b.hz, b.db, b.q)) }
        eq.setPreampDb(preampDb(bands))
        return eq
    }

    /** Mood caps on a headphone that is already bass-heavy: (max low shelf dB, max bassBoost). */
    fun moodCaps(curve: String?): Pair<Double, Double>? = when (curve) { WARM_U -> 0.0 to 0.2; V_SHAPE -> 1.0 to 0.4; else -> null }

    // ---------------------------------------------------------------- Headphone Fit (SoundFit mode)
    /**
     * Headphone Fit gain law (A-12 review): a headphone error is linear, so it is corrected more fully than hearing.
     * Δ ≤ 10 dB → clamp(0.70·Δ, −5, +6); Δ > 10 dB → clamp(7 + 0.35·(Δ − 10), −5, +8).
     */
    fun fitGainDb(deltaDb: Double): Double =
        if (deltaDb <= 10.0) (0.70 * deltaDb).coerceIn(-5.0, 6.0) else (7.0 + 0.35 * (deltaDb - 10.0)).coerceIn(-5.0, 8.0)

    /** Below 250 Hz cut only (≥ −5 dB); at 250 Hz a boost of at most +3.5 dB (seal / pad leakage). */
    fun fitLimit(hz: Double, gainDb: Double): Double = when {
        hz < 249.0 -> min(gainDb, 0.0).coerceAtLeast(-5.0)
        hz < 251.0 -> min(gainDb, 3.5)
        else -> gainDb
    }

    /**
     * Correction per frequency for one ear: Δ = (T(f) − T(1 kHz)) − (N(f) − N(1 kHz)), N = normal threshold.
     * [normal] gives N(f) (the engine's SoundFit.normalThresholdDb).
     */
    fun fitCurve(freqs: DoubleArray, thresholds: DoubleArray, normal: (Double) -> Double): DoubleArray {
        val i1k = freqs.indices.minByOrNull { kotlin.math.abs(freqs[it] - 1000.0) } ?: return DoubleArray(freqs.size)
        val t1k = thresholds[i1k]; val n1k = normal(freqs[i1k])
        return DoubleArray(freqs.size) { i -> fitLimit(freqs[i], fitGainDb((thresholds[i] - t1k) - (normal(freqs[i]) - n1k))) }
    }

    /** Keeps left and right within 6 dB of each other (pulls both towards their mean). */
    fun limitAsymmetry(l: DoubleArray, r: DoubleArray, maxDb: Double = 6.0) {
        for (i in l.indices) {
            val d = l[i] - r[i]
            if (kotlin.math.abs(d) > maxDb) { val m = (l[i] + r[i]) / 2; l[i] = m + maxDb / 2 * kotlin.math.sign(d); r[i] = m - maxDb / 2 * kotlin.math.sign(d) }
        }
    }

    /** Test tones for Headphone Fit: the hearing-test tones, plus 125 Hz on over-ears (their bloat is 80–150 Hz). */
    fun fitFrequencies(base: DoubleArray, form: Form): DoubleArray =
        if (form == Form.OVER_EAR && base.none { it < 200.0 }) (doubleArrayOf(125.0) + base) else base
}
