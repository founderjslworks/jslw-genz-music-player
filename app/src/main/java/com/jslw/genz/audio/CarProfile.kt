/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import com.jslw.genz.data.Prefs

/**
 * JSLW car tuning: a gentle correction curve per car cabin, added on top of Audio+ when the output is a car.
 * These are starting curves from each cabin's size, speakers and engine noise – not a measurement of your car –
 * so every value stays within ±2.5 dB.
 *
 *  • Nissan Magnite Turbo – compact SUV, door woofers + tweeters, 1.0 L turbo three-cylinder: engine/road drone
 *    sits around 100–250 Hz and masks low voices, so the drone band is eased and vocals/presence are lifted.
 *  • MG Comet EV – very small, quiet EV cabin: almost no engine masking, but the tiny cabin swells the
 *    60–160 Hz bass (cabin gain), so the low end is tamed and a touch of air keeps it open.
 */
object CarProfile {
    const val ANY = "any"; const val MAGNITE = "magnite"; const val COMET = "comet"
    val MODELS = listOf(ANY to "Any car", MAGNITE to "Nissan Magnite", COMET to "MG Comet")

    /** (type, Hz, dB, Q): 0 = low shelf, 1 = peak, 2 = high shelf. */
    private val BANDS = mapOf(
        MAGNITE to listOf(Triple(0, 60.0, -1.5) to 0.707, Triple(1, 180.0, -1.5) to 1.0, Triple(1, 3000.0, 1.5) to 0.8, Triple(2, 9000.0, 0.8) to 0.707),
        COMET to listOf(Triple(0, 70.0, -2.0) to 0.707, Triple(1, 130.0, -1.2) to 1.0, Triple(1, 2500.0, 0.8) to 0.8, Triple(2, 10000.0, 1.0) to 0.707),
    )

    /** The car model chosen (or recognised) for the current output. */
    fun model(): String = Prefs.carModel(AudioPlus.outputName).ifEmpty { guess(AudioPlus.outputName) }

    fun set(m: String) { Prefs.setCarModel(AudioPlus.outputName, m); AudioPlus.bump() }

    /** Recognises the head unit from its Bluetooth name. */
    fun guess(name: String): String = when {
        Regex("(?i)magnite|nissan").containsMatchIn(name) -> MAGNITE
        Regex("(?i)comet|\\bmg\\b|morris").containsMatchIn(name) -> COMET
        else -> ANY
    }

    fun label(m: String = model()) = MODELS.firstOrNull { it.first == m }?.second ?: "Any car"

    /** The cabin correction for the current car, or null (not a car / "Any car"). */
    fun equalizer(rate: Int): com.jslworks.soundengine.dsp.ParametricEqualizer? {
        if (AudioPlus.kind != AudioPlus.KIND_CAR || AudioPlus.speaker) return null
        val b = BANDS[model()] ?: return null
        return try {
            com.jslworks.soundengine.dsp.ParametricEqualizer(2, rate).apply {
                b.forEachIndexed { i, (t, q) ->
                    val type = when (t.first) { 0 -> com.jslworks.soundengine.dsp.BiquadType.LowShelf; 2 -> com.jslworks.soundengine.dsp.BiquadType.HighShelf; else -> com.jslworks.soundengine.dsp.BiquadType.Peaking }
                    setBand(i, com.jslworks.soundengine.dsp.EqBand(type, t.second, t.third, q))
                }
                setPreampDb(-0.5 * b.maxOf { it.first.third }.coerceAtLeast(0.0))
            }
        } catch (_: Throwable) { null }
    }
}
