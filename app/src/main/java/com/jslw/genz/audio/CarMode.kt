/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.jslw.genz.R
import com.jslw.genz.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Car Mode 2 – finds the car and the path the music takes to it, and hands Audio+ a [CarDsp.Config]:
 *  - Android Auto (CarConnection projection, the Android Auto media client, or car UI mode) → path AA:
 *    uncompressed PCM, 48 kHz / 16-bit, rendered at 48 kHz by GEN-Z itself.
 *  - A Bluetooth car (device class Car Audio, or a car name you saved) → path BT: SBC.
 * The sound rules live in [CarDsp] (pure, unit-tested); this object is the Android side: detection, settings,
 * the route check log, road-noise speed (GPS, offline) and the listening-time reminder.
 */
object CarMode {
    /** androidx.car.app CarConnection, read directly (same provider and broadcast; no extra library, works on minSdk 19). */
    const val CAR_AUTHORITY = "androidx.car.app.connection"
    const val ACTION_CAR_CONNECTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
    private const val COLUMN_STATE = "CarConnectionState"
    private const val CONNECTION_TYPE_PROJECTION = 2

    @Volatile var path: CarDsp.Path? = null; private set
    /** The car's Bluetooth name (the key for its profile), or "Android Auto" when no car Bluetooth is connected. */
    @Volatile var carName: String = ""; private set
    @Volatile var projection = false; private set
    @Volatile private var bassFactor = 0.0
    @Volatile private var app: Context? = null

    /** Car Mode 2 processes the music now (on, a car is connected and Audio+ is on). */
    val inCar: Boolean get() = Prefs.carMode2 && path != null && AudioPlus.active

    fun init(ctx: Context) { app = ctx.applicationContext; migrate() }

    // ---------------------------------------------------------------- profile
    fun model(): String = carName.takeIf { it.isNotEmpty() }?.let { n -> Prefs.carModel(n).ifEmpty { CarProfile.guess(n) } } ?: CarDsp.OTHER

    fun setModel(m: String) {
        if (carName.isNotEmpty()) Prefs.setCarModel(carName, m)
        AudioPlus.bump()
    }

    fun label(m: String = model()) = when (m) { CarDsp.MAGNITE -> "Nissan Magnite"; CarDsp.COMET -> "MG Comet EV"; else -> "Other car" }

    fun bands(model: String): List<CarDsp.Band> = try {
        val a = JSONArray(Prefs.carBands(model).ifEmpty { return CarDsp.defaults(model) })
        val l = List(a.length()) { i -> a.getJSONObject(i).let { o -> CarDsp.Band(o.getString("t"), o.getDouble("hz"), o.getDouble("db"), o.getDouble("q")).safe() } }
        if (model == CarDsp.COMET && CarDsp.isOldCometDefault(l)) CarDsp.defaults(model) else l
    } catch (_: Exception) { CarDsp.defaults(model) }

    fun saveBands(model: String, list: List<CarDsp.Band>?) {
        Prefs.setCarBands(model, list?.let { l -> JSONArray().apply { l.forEach { b -> put(JSONObject().put("t", b.type).put("hz", b.hz).put("db", b.db).put("q", b.q)) } }.toString() } ?: "")
        AudioPlus.bump()
    }

    /** The settings snapshot a car build uses, or null when Car Mode 2 isn't processing. */
    fun config(): CarDsp.Config? {
        val p = path ?: return null
        if (!inCar) return null
        val m = model()
        return CarDsp.Config(p, m, bands(m), bassFactor, roadActive, Prefs.carDriverMode, Prefs.carDriverMs.toDouble())
    }

    fun renderRate(songRate: Int) = CarDsp.renderRate(if (inCar) path else null, songRate)

    /** Called with the music volume (dB below full) about once a second: the Magnite's low-volume bass follows it. */
    fun onVolume(volumeDb: Double) {
        val f = CarDsp.lowVolumeFactor(volumeDb)
        if (f != bassFactor) { bassFactor = f; if (inCar && model() == CarDsp.MAGNITE) AudioPlus.bump() }
    }

    /** Adds the MG Comet to the 1.9.23 car profiles once (the Magnite was there already). */
    private fun migrate() {
        if (Prefs.car2Migrated) return
        Prefs.car2Migrated = true
        try {
            val all = CarProfiles.all()
            if (all.none { p -> p.match.any { it.equals("comet", true) } }) {
                all += CarProfiles.Profile("MG Comet EV", mutableListOf("comet"), true, JSONObject()
                    .put("apOn", true).put("kind", AudioPlus.KIND_CAR).put("mood", "balanced").put("modesAuto", false)
                    .put("room", "off").put("intensity", 100).put("hqDetail", true).put("hqDynamics", true)
                    .put("hfOn", true).put("hfTruePeak", true).put("carModel", CarDsp.COMET))
                CarProfiles.save(all)
            }
        } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- detection
    /** Android Auto projection, asked the way androidx.car.app CarConnection does. */
    fun queryProjection(ctx: Context): Boolean = try {
        ctx.contentResolver.query(Uri.Builder().scheme("content").authority(CAR_AUTHORITY).build(), arrayOf(COLUMN_STATE), null, null, null)?.use { c ->
            val col = c.getColumnIndex(COLUMN_STATE)
            col >= 0 && c.moveToNext() && c.getInt(col) == CONNECTION_TYPE_PROJECTION
        } ?: false
    } catch (_: Exception) { false }

    /** The connected Bluetooth car: device class Car Audio first, then a name you saved as a car. */
    @SuppressLint("MissingPermission")
    fun bluetoothCar(ctx: Context): String? {
        try {
            BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.forEach { d ->
                val on = try { BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean } catch (_: Exception) { false }
                if (on && d.bluetoothClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO) d.name?.let { return it }
            }
        } catch (_: Exception) {}
        val names = CarProfiles.connectedNames(ctx)
        val profiles = try { CarProfiles.all() } catch (_: Exception) { emptyList() }
        return names.firstOrNull { n ->
            Prefs.carModel(n).isNotEmpty() || CarProfile.guess(n) != CarProfile.ANY ||
                profiles.any { p -> p.match.any { m -> m.isNotBlank() && n.contains(m, ignoreCase = true) } }
        }
    }

    /** Re-checks the car and the path; rebuilds the sound when anything changed. */
    fun evaluate(ctx: Context) {
        val proj = queryProjection(ctx)
        val aa = proj || CarProfiles.androidAuto(ctx)
        val btCar = bluetoothCar(ctx)
        // Bluetooth path only when the music plays on the car itself (not a soundbar or earphones next to it)
        val btOut = AudioPlus.bluetooth && AudioPlus.kind != AudioPlus.KIND_SOUNDBAR && AudioPlus.kind != AudioPlus.KIND_HEADPHONES &&
            (AudioPlus.kind == AudioPlus.KIND_CAR || (btCar != null && AudioPlus.outputName.equals(btCar, ignoreCase = true)))
        val bt = if (btOut) (btCar?.takeIf { AudioPlus.outputName.equals(it, true) } ?: AudioPlus.outputName) else btCar
        val p = when { aa -> CarDsp.Path.AA; btOut -> CarDsp.Path.BT; else -> null }
        val name = bt ?: if (aa) "Android Auto" else ""
        val was = path
        projection = proj
        if (p != path || name != carName) {
            path = p; carName = name
            AudioPlus.bump()
            if (p == CarDsp.Path.AA && was != CarDsp.Path.AA) logRoute(ctx, "Android Auto connected")
        }
        updateGps(ctx)
    }

    // ---------------------------------------------------------------- route check (for the engine)
    /** What the Audio+ track is routed to now (set by the engine). */
    @Volatile var routed: String = ""; private set
    private var loggedPlaying = false

    fun noteRouted(dev: AudioDeviceInfo?) {
        if (Build.VERSION.SDK_INT < 23) return
        routed = dev?.let { "${typeName(it.type)} (type ${it.type}) '${it.productName}'" } ?: "unknown"
        if (path == CarDsp.Path.AA && !loggedPlaying) { loggedPlaying = true; app?.let { logRoute(it, "playing on Android Auto") } }
        if (path != CarDsp.Path.AA) loggedPlaying = false
    }

    fun typeName(t: Int): String = when (t) {
        1 -> "BUILTIN_EARPIECE"; 2 -> "BUILTIN_SPEAKER"; 3 -> "WIRED_HEADSET"; 4 -> "WIRED_HEADPHONES"; 5 -> "LINE_ANALOG"
        6 -> "LINE_DIGITAL"; 7 -> "BLUETOOTH_SCO"; 8 -> "BLUETOOTH_A2DP"; 9 -> "HDMI"; 10 -> "HDMI_ARC"; 11 -> "USB_DEVICE"
        12 -> "USB_ACCESSORY"; 13 -> "DOCK"; 14 -> "FM"; 18 -> "TELEPHONY"; 19 -> "AUX_LINE"; 20 -> "IP"; 21 -> "BUS"
        22 -> "USB_HEADSET"; 23 -> "HEARING_AID"; 24 -> "BUILTIN_SPEAKER_SAFE"; 25 -> "REMOTE_SUBMIX"; 26 -> "BLE_HEADSET"
        27 -> "BLE_SPEAKER"; 29 -> "HDMI_EARC"; 30 -> "BLE_BROADCAST"; 31 -> "DOCK_ANALOG"; else -> "UNKNOWN"
    }

    fun report(ctx: Context): String {
        val sb = StringBuilder()
        sb.append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
        sb.append(" · ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        sb.append(" · path ").append(path?.name ?: "none").append(if (projection) " (CarConnection: projection)" else "")
        sb.append(" · car '").append(carName).append("'")
        if (routed.isNotEmpty()) sb.append(" · Audio+ routed to ").append(routed)
        if (Build.VERSION.SDK_INT >= 23) try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString { "${typeName(it.type)}(${it.type}) '${it.productName}'" + if (it.sampleRates.isNotEmpty()) " ${it.sampleRates.joinToString("/")} Hz" else "" }
            sb.append(" · outputs: ").append(outs)
        } catch (_: Exception) {}
        return sb.toString()
    }

    fun logRoute(ctx: Context, reason: String) {
        val lines = Prefs.carRouteLog.lines().filter { it.isNotBlank() }.takeLast(29) + "$reason – ${report(ctx)}"
        Prefs.carRouteLog = lines.joinToString("\n")
    }

    // ---------------------------------------------------------------- road noise (GPS speed, offline)
    @Volatile private var speedKmh = 0.0
    @Volatile private var speedAt = 0L
    private var gpsOn = false

    fun locationGranted(ctx: Context) =
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private val roadActive: Boolean get() = Prefs.carRoad && gpsOn

    /** Speed for the road lift; no fix for 15 s (tunnel, parking) counts as standing still. */
    fun speed(): Double = if (SystemClock.elapsedRealtime() - speedAt > 15_000) 0.0 else speedKmh

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) { if (l.hasSpeed()) { speedKmh = l.speed * 3.6; speedAt = SystemClock.elapsedRealtime() } }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    @SuppressLint("MissingPermission")
    fun updateGps(ctx: Context) {
        val want = Prefs.carRoad && Prefs.carMode2 && path != null && locationGranted(ctx)
        if (want == gpsOn) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            if (want) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps, Looper.getMainLooper())
            else lm.removeUpdates(gps)
            gpsOn = want
            AudioPlus.bump()
        } catch (_: Exception) { gpsOn = false }
    }

    // ---------------------------------------------------------------- listening-time reminder
    private var loudSec = 0
    private var quietSec = 0

    /** Once a second while the service runs: after 60 min above ~80 % volume, a gentle reminder. */
    private var gpsTick = 0

    fun listenTick(ctx: Context, playing: Boolean) {
        // road noise: start / stop GPS when the setting or the location permission changed
        if (++gpsTick % 5 == 0) updateGps(ctx)
        if (!Prefs.carListenReminder || !playing) return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val frac = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        if (frac >= 0.8f) { loudSec++; quietSec = 0 } else if (++quietSec >= 300) loudSec = 0
        if (loudSec >= 3600) { loudSec = 0; remind(ctx) }
    }

    private fun remind(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("genz_listening", "Listening time", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(7411, NotificationCompat.Builder(ctx, "genz_listening")
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle("An hour of loud music")
            .setContentText("You've listened above 80 % volume for an hour. A short break or a lower volume keeps your hearing safe.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("You've listened above 80 % volume for an hour. A short break or a lower volume keeps your hearing safe."))
            .setAutoCancel(true).build())
    }
}
