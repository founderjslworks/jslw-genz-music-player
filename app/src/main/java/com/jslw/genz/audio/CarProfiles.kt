/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.jslw.genz.data.Prefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Car profiles: complete JSLW Audio+ setups that switch on by themselves when the phone connects to that car
 * (its Bluetooth name, and/or an Android Auto session), and give back the previous settings when it disconnects.
 * Profiles can be renamed, edited ("Save current settings into it") and created from the current settings.
 */
object CarProfiles {
    class Profile(var name: String, val match: MutableList<String>, var androidAuto: Boolean, var settings: JSONObject)

    /** The settings a profile carries (missing keys are left as they are). */
    private val KEYS = listOf("apOn", "kind", "mood", "modesAuto", "stage", "sep", "inst", "room", "intensity",
        "hqDetail", "hqDynamics", "hfOn", "hfLoudness", "hfTruePeak", "hfCrossfeed", "carModel")

    /** "Nissan Magnite" – Partho's tested setup for the Magnite Turbo (Dec 2026). */
    private fun magnite() = Profile("Nissan Magnite", mutableListOf("magnite", "nissan"), true, JSONObject()
        .put("apOn", true).put("kind", AudioPlus.KIND_CAR).put("mood", "happy").put("modesAuto", false)
        .put("room", "off").put("intensity", 100).put("hqDetail", true).put("hqDynamics", true)
        .put("hfOn", true).put("hfLoudness", true).put("hfTruePeak", true).put("carModel", CarProfile.MAGNITE))

    fun all(): MutableList<Profile> {
        val raw = Prefs.carProfiles
        if (raw.isBlank()) return mutableListOf(magnite()).also { save(it) }
        return try {
            val a = JSONArray(raw)
            MutableList(a.length()) { i ->
                val o = a.getJSONObject(i)
                val m = o.optJSONArray("match") ?: JSONArray()
                Profile(o.getString("name"), MutableList(m.length()) { m.getString(it) }, o.optBoolean("androidAuto", false),
                    o.optJSONObject("settings") ?: JSONObject())
            }
        } catch (_: Exception) { mutableListOf(magnite()) }
    }

    fun save(list: List<Profile>) {
        Prefs.carProfiles = JSONArray().apply {
            list.forEach { p -> put(JSONObject().put("name", p.name).put("match", JSONArray(p.match)).put("androidAuto", p.androidAuto).put("settings", p.settings)) }
        }.toString()
    }

    /** The current Audio+ settings, as a profile would store them. */
    fun capture(): JSONObject = JSONObject()
        .put("apOn", Prefs.apOn).put("kind", AudioPlus.kind).put("mood", Prefs.apMood).put("modesAuto", Prefs.apModesAuto)
        .put("stage", Prefs.apStage).put("sep", Prefs.apSep).put("inst", Prefs.apInst).put("room", Prefs.apRoom)
        .put("intensity", Prefs.apIntensity).put("hqDetail", Prefs.hqDetail).put("hqDynamics", Prefs.hqDynamics)
        .put("hfOn", Prefs.hfOn).put("hfLoudness", Prefs.hfLoudness).put("hfTruePeak", Prefs.hfTruePeak)
        .put("hfCrossfeed", Prefs.hfCrossfeed).put("carModel", CarProfile.model())

    private fun apply(o: JSONObject) {
        for (k in KEYS) if (o.has(k)) when (k) {
            "apOn" -> Prefs.apOn = o.getBoolean(k)
            "mood" -> Prefs.apMood = o.getString(k)
            "modesAuto" -> Prefs.apModesAuto = o.getBoolean(k)
            "stage" -> Prefs.apStage = o.getInt(k)
            "sep" -> Prefs.apSep = o.getInt(k)
            "inst" -> Prefs.apInst = o.getInt(k)
            "room" -> Prefs.apRoom = o.getString(k)
            "intensity" -> Prefs.apIntensity = o.getInt(k)
            "hqDetail" -> Prefs.hqDetail = o.getBoolean(k)
            "hqDynamics" -> Prefs.hqDynamics = o.getBoolean(k)
            "hfOn" -> Prefs.hfOn = o.getBoolean(k)
            "hfLoudness" -> Prefs.hfLoudness = o.getBoolean(k)
            "hfTruePeak" -> Prefs.hfTruePeak = o.getBoolean(k)
            "hfCrossfeed" -> Prefs.hfCrossfeed = o.getBoolean(k)
            "carModel" -> CarProfile.set(o.getString(k))
        }
        if (o.has("kind")) AudioPlus.setKind(o.getString("kind")) else AudioPlus.bump()
    }

    /** The profile in use right now (null = your own settings). */
    val active: String? get() = Prefs.carProfileActive.ifEmpty { null }

    /** Turns a profile on by hand ("Apply now"); it stays until the car disconnects or you choose another. */
    fun activate(p: Profile, auto: Boolean = false) {
        if (p.androidAuto && autoClient) Prefs.carLastAa = p.name
        if (active == null) Prefs.carProfileRestore = capture().toString()
        apply(p.settings)
        Prefs.carProfileActive = p.name
        Prefs.carProfileAuto = auto
        listener?.invoke(p.name)
    }

    /** Back to the settings you had before the profile switched on. */
    fun deactivate() {
        if (active == null) return
        try { apply(JSONObject(Prefs.carProfileRestore)) } catch (_: Exception) {}
        Prefs.carProfileActive = ""; Prefs.carProfileRestore = ""; Prefs.carProfileAuto = false
        listener?.invoke(null)
    }

    /** Called by the Sound screen to show what switched on (name, or null when your settings came back). */
    @Volatile var listener: ((String?) -> Unit)? = null

    // ---------------------------------------------------------------- automatic switching
    /** Names of the Bluetooth devices connected now (car head units connect for calls even with wireless Android Auto). */
    @Suppress("MissingPermission")
    fun connectedNames(ctx: Context): List<String> {
        val out = LinkedHashSet<String>()
        if (Build.VERSION.SDK_INT >= 23) try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }.mapNotNullTo(out) { it.productName?.toString()?.takeIf { n -> n.isNotBlank() && n != Build.MODEL } }
        } catch (_: Exception) {}
        try {
            BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.forEach { d ->
                val on = try { BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean } catch (_: Exception) { false }
                if (on) d.name?.let { out += it }
            }
        } catch (_: Exception) {}
        return out.toList()
    }

    /** True while the phone is in an Android Auto (car mode) session. */
    fun androidAuto(ctx: Context): Boolean = try {
        (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_CAR
    } catch (_: Exception) { false } || CarMode.queryProjection(ctx)
    // (the Android Auto app also browses music apps outside the car – its connection alone is not "in the car")

    /** Set while Android Auto is connected to GEN-Z's media session. */
    @Volatile var autoClient = false

    /** Picks the profile for the car connected now (Bluetooth name first, then Android Auto), or none. */
    fun pick(ctx: Context, list: List<Profile> = all()): Profile? {
        val names = connectedNames(ctx)
        list.firstOrNull { p -> names.any { n -> p.match.any { m -> m.isNotBlank() && n.contains(m, ignoreCase = true) } } }?.let { return it }
        if (androidAuto(ctx)) {
            val aa = list.filter { it.androidAuto }
            // several Android Auto profiles (Magnite, Comet): the one used last in Android Auto, else the first
            (aa.firstOrNull { it.name == Prefs.carLastAa } ?: aa.firstOrNull())?.let { return it }
        }
        return null
    }

    /** Re-checks the connection: switches a profile on, changes it, or gives your settings back. */
    fun evaluate(ctx: Context) {
        val p = pick(ctx)
        val cur = active
        when {
            p != null && p.name != cur -> { if (cur != null && Prefs.carProfileAuto) deactivate(); activate(p, auto = true) }
            p == null && cur != null && Prefs.carProfileAuto -> deactivate()
        }
    }
}
