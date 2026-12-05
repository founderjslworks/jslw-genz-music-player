/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.media.AudioManager
import android.os.Build
import com.jslw.genz.data.Prefs
import com.jslworks.soundengine.dsp.ParametricEqualizer
import com.jslworks.soundengine.dsp.SoundPreset
import org.json.JSONObject

/**
 * The headphone playing now (research A-13) and the user's choices for it – the Android side of
 * [HeadphoneProfiles]. Zero-permission baseline: AudioDeviceInfo product name + type; with BLUETOOTH_CONNECT the
 * Bluetooth device class (0x0418 over-ear, 0x0404 in-ear / neckband) refines it. Choices are kept per device name
 * (GEN-Z's existing per-device memory), with separate bass / treble trims for ANC on and off.
 */
object Headphones {
    @Volatile var match: HeadphoneProfiles.Match? = null; private set
    @Volatile var device: String = ""; private set
    @Volatile var btClass: Int? = null; private set
    /** Android's own spatial audio (Spatializer) is on for this output. */
    @Volatile var spatializerOn = false; private set

    /** Re-detects the headphone (called on every route change from AudioPlus). */
    fun evaluate(ctx: Context) {
        if (AudioPlus.speaker || AudioPlus.hdmi) { match = null; device = ""; btClass = null; spatializerOn = false; return }
        val name = AudioPlus.outputName
        val cls = if (AudioPlus.bluetooth) bluetoothClass(name) else null
        val saved = settings(name).optString("form", "").ifEmpty { null }
        device = name; btClass = cls
        match = HeadphoneProfiles.match(name, cls, wired = !AudioPlus.bluetooth, saved = saved)
        spatializerOn = try {
            if (Build.VERSION.SDK_INT >= 32) (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).spatializer.let { it.isEnabled && it.isAvailable }
            else false
        } catch (_: Throwable) { false }
    }

    @SuppressLint("MissingPermission")
    private fun bluetoothClass(name: String): Int? = try {
        BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.firstOrNull { d ->
            val on = try { BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean } catch (_: Exception) { false }
            on && (d.name == name || (Build.VERSION.SDK_INT >= 30 && d.alias == name))
        }?.bluetoothClass?.deviceClass
    } catch (_: Throwable) { null }

    // ---------------------------------------------------------------- per-device choices
    private fun all(): JSONObject = try { JSONObject(Prefs.hpSettings) } catch (_: Exception) { JSONObject() }
    fun settings(dev: String = device): JSONObject = all().optJSONObject(dev) ?: JSONObject()
    fun put(key: String, value: Any, dev: String = device) {
        if (dev.isEmpty()) return
        val a = all(); val o = a.optJSONObject(dev) ?: JSONObject()
        a.put(dev, o.put(key, value)); Prefs.hpSettings = a.toString()
    }

    /** Picks the form by hand ("over", "in", "none", or a model id) for this device. */
    fun pickForm(ctx: Context, form: String) { put("form", form); evaluate(ctx); AudioPlus.bump() }

    class State(
        val match: HeadphoneProfiles.Match,
        val correction: Boolean,
        val anc: Boolean,
        val sp360: Boolean,
        val spatializer: Boolean,
        val bassTrimDb: Double,
        val trebleTrimDb: Double,
        /** A saved Headphone Fit for this headphone replaces the blind correction. */
        val fitReplaces: Boolean,
    ) {
        val curve: String? get() = if (correction) match.curve else null
        /** The headphone (360° mode) or Android does its own spatial sound: our 3D, crossfeed, stage and room stay off. */
        val spatialOff: Boolean get() = sp360 || spatializer

        /** Mood caps on an already bass-heavy headphone, and no widening / room when the headphone spatialises. */
        fun applyTo(p: SoundPreset): SoundPreset {
            val caps = if (fitReplaces) null else HeadphoneProfiles.moodCaps(curve)
            if (caps == null && !spatialOff) return p
            return SoundPreset(p.id, p.name, p.description,
                lowShelfDb = caps?.let { minOf(p.lowShelfDb, it.first) } ?: p.lowShelfDb, highShelfDb = p.highShelfDb,
                bassBoost = caps?.let { minOf(p.bassBoost, it.second) } ?: p.bassBoost,
                width = if (spatialOff) 1.0 else p.width, melody = p.melody,
                roomId = if (spatialOff) null else p.roomId, roomWet = if (spatialOff) 0.0 else p.roomWet)
        }

        fun equalizer(rate: Int): ParametricEqualizer? =
            HeadphoneProfiles.equalizer(rate, HeadphoneProfiles.bands(curve, bassTrimDb, trebleTrimDb))
    }

    /** The state Audio+ uses now – only while the output is a headphone. */
    fun state(): State? {
        val m = match ?: return null
        if (m.form == HeadphoneProfiles.Form.NONE || AudioPlus.speaker || AudioPlus.kind != AudioPlus.KIND_HEADPHONES) return null
        val o = settings()
        val anc = o.optBoolean("anc", false)
        val k = if (anc) "1" else "0"
        val fit = SoundFitStore.active()?.takeIf { it.mode == SoundFitStore.MODE_HEADPHONE } != null
        return State(m, o.optBoolean("corr", m.curve != null), anc, o.optBoolean("360", false), spatializerOn,
            o.optDouble("bass$k", 0.0), o.optDouble("treble$k", 0.0), fit)
    }

    /** [state] for the UI and the C++ core (crossfeed). */
    fun current(): State? = state()
}
