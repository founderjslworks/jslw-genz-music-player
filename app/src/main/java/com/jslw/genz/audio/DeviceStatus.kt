package com.jslw.genz.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * What the music is playing on: the Bluetooth device's name, its own battery (when it reports one),
 * the Bluetooth codec in use, and this phone's battery.
 *
 * Android does not give apps the signal strength (RSSI) of an already-connected Bluetooth audio device,
 * so the link is described by its codec and sample rate instead.
 */
object DeviceStatus {
    class Info(
        val name: String?, val soundbar: Boolean, val bluetooth: Boolean,
        val deviceBattery: Int?, val codec: String?, val phoneBattery: Int, val charging: Boolean,
        val needsPermission: Boolean,
        val link: Link? = null,
    )

    /** Everything the phone reports about the Bluetooth audio link. */
    class Link(
        val codec: String, val sampleRate: String?, val bits: String?, val channels: String?,
        val bitrate: String?, val quality: String?,
    )

    /** This phone's battery, in detail. */
    class Phone(
        val level: Int, val charging: Boolean, val source: String?, val tempC: Float?, val volts: Float?,
        val currentMa: Int?, val minutesToFull: Long?, val health: String?,
    )

    fun phoneDetails(ctx: Context): Phone {
        val i = try { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Throwable) { null }
        val (lvl, chg) = phoneBattery(ctx)
        val src = when (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) { 1 -> "Charger"; 2 -> "USB"; 4 -> "Wireless"; 8 -> "Dock"; else -> null }
        val t = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
        val v = i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }?.let { if (it > 1000) it / 1000f else it.toFloat() }
        val health = when (i?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) { 2 -> "Good"; 3 -> "Overheating"; 4 -> "Worn out"; 5 -> "Over-voltage"; 7 -> "Cold"; else -> null }
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val cur = try { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it != Int.MIN_VALUE && it != 0 } } catch (_: Throwable) { null }
            ?.let { ua -> kotlin.math.abs(if (kotlin.math.abs(ua) > 20_000) ua / 1000 else ua) }   // some phones report mA, most µA
        val full = if (chg && Build.VERSION.SDK_INT >= 28) try { bm?.computeChargeTimeRemaining()?.takeIf { it > 0 }?.let { it / 60_000 } } catch (_: Throwable) { null } else null
        return Phone(lvl, chg, if (chg) src else null, t, v, cur, full, health)
    }

    const val ACTION_BT_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private val main = Handler(Looper.getMainLooper())

    fun canReadBluetooth(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun phoneBattery(ctx: Context): Pair<Int, Boolean> {
        val i = try { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Throwable) { null }
            ?: return -1 to false
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        return (if (lvl < 0) -1 else lvl * 100 / scale) to charging
    }

    /** Reads everything; [done] runs on the main thread (null = not playing on Bluetooth / HDMI). */
    @SuppressLint("MissingPermission")
    fun read(ctx: Context, done: (Info?) -> Unit) {
        val app = ctx.applicationContext
        val out = SoundEngine.detect(app)
        val (pb, chg) = phoneBattery(app)
        val name = SoundEngine.deviceName(app)
        val bt = out == SoundEngine.Output.BLUETOOTH || (out == SoundEngine.Output.SOUNDBAR && name != null && !isHdmi(app))
        if (out != SoundEngine.Output.BLUETOOTH && out != SoundEngine.Output.SOUNDBAR) { done(null); return }
        val base = { batt: Int?, codec: String?, perm: Boolean ->
            Info(name, out == SoundEngine.Output.SOUNDBAR, bt, batt, codec, pb, chg, perm)
        }
        if (!bt) { done(base(null, null, false)); return }
        if (!canReadBluetooth(app)) { done(base(null, null, true)); return }
        val adapter = try { BluetoothAdapter.getDefaultAdapter() } catch (_: Throwable) { null }
        if (adapter == null) { done(base(null, null, false)); return }
        var finished = false
        val finish = { i: Info -> if (!finished) { finished = true; main.post { done(i) } } }
        main.postDelayed({ finish(base(null, null, false)) }, 1500)
        try {
            adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                @SuppressLint("MissingPermission")
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    val dev = try { proxy.connectedDevices.firstOrNull() } catch (_: Throwable) { null }
                    val batt = dev?.let { batteryOf(it) }
                    val link = dev?.let { linkOf(proxy, it) }
                    val codec = link?.let { l -> listOfNotNull(l.codec, l.sampleRate, l.bits).joinToString(" · ") }
                    try { adapter.closeProfileProxy(profile, proxy) } catch (_: Throwable) {}
                    finish(Info(name, out == SoundEngine.Output.SOUNDBAR, bt, batt, codec, pb, chg, false, link))
                }
                override fun onServiceDisconnected(profile: Int) {}
            }, BluetoothProfile.A2DP)
        } catch (_: Throwable) { finish(base(null, null, false)) }
    }

    private fun isHdmi(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 23) return false
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return false
        return try {
            am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == android.media.AudioDeviceInfo.TYPE_HDMI || it.type == android.media.AudioDeviceInfo.TYPE_HDMI_ARC
            } && am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).none { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        } catch (_: Throwable) { false }
    }

    /** Battery the device reports over Bluetooth (Android 8.1+), or null when it doesn't report one. */
    fun batteryOf(d: BluetoothDevice): Int? = try {
        (BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as Int).takeIf { it in 0..100 }
    } catch (_: Throwable) { null }

    private fun linkOf(proxy: BluetoothProfile, d: BluetoothDevice): Link? = try {
        val status = if (Build.VERSION.SDK_INT >= 28)
            proxy.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java).invoke(proxy, d)
        else proxy.javaClass.getMethod("getCodecStatus").invoke(proxy)
        val cfg = status?.javaClass?.getMethod("getCodecConfig")?.invoke(status)
        fun int(m: String) = try { cfg?.javaClass?.getMethod(m)?.invoke(cfg) as? Int } catch (_: Throwable) { null }
        fun long(m: String) = try { cfg?.javaClass?.getMethod(m)?.invoke(cfg) as? Long } catch (_: Throwable) { null }
        val type = int("getCodecType")
        val n = when (type) {
            0 -> "SBC"; 1 -> "AAC"; 2 -> "aptX"; 3 -> "aptX HD"; 4 -> "LDAC"; 5 -> "LC3"; 6 -> "Opus"
            else -> null
        }
        // BluetoothCodecConfig flags
        val rateFlag = int("getSampleRate")
        val r = when (rateFlag) { 0x1 -> "44.1 kHz"; 0x2 -> "48 kHz"; 0x4 -> "88.2 kHz"; 0x8 -> "96 kHz"; 0x10 -> "176.4 kHz"; 0x20 -> "192 kHz"; else -> null }
        val bits = when (int("getBitsPerSample")) { 0x1 -> "16-bit"; 0x2 -> "24-bit"; 0x4 -> "32-bit"; else -> null }
        val ch = when (int("getChannelMode")) { 0x1 -> "Mono"; 0x2 -> "Stereo"; else -> null }
        val ldac = long("getCodecSpecific1")
        val hi = rateFlag == 0x2 || rateFlag == 0x8
        val (rate, q) = when (type) {
            0 -> "≈ 328 kbps" to "Standard Bluetooth quality"
            1 -> "≈ 256–320 kbps" to "AAC – very good; the headset sets the exact rate"
            2 -> (if (hi) "384 kbps" else "352 kbps") to "aptX – CD-like"
            3 -> (if (hi) "576 kbps" else "529 kbps") to "aptX HD – high resolution"
            4 -> when (ldac?.toInt()) {
                1000 -> "990 kbps" to "LDAC · Quality priority"
                1001 -> "660 kbps" to "LDAC · Balanced"
                1002 -> "330 kbps" to "LDAC · Connection priority"
                else -> "330–990 kbps" to "LDAC · Adaptive"
            }
            5 -> "≈ 160–345 kbps" to "LC3 (LE Audio)"
            else -> null to null
        }
        n?.let { Link(it, r, bits, ch, rate, q) }
    } catch (_: Throwable) { null }
}
