package com.jslw.genz.ui.views

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import com.jslw.genz.R
import com.jslw.genz.audio.DeviceStatus

/**
 * "Playing on" strip: the soundbar / Bluetooth device with its battery and link codec, plus this phone's
 * battery. Hidden when the music plays on the phone or wired headphones. Updates itself while attached.
 */
class DeviceStrip(context: Context, private var fg: Int, private var accent: Int) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private val icon = ImageView(context)
    private val title = TextView(context)
    // the figures wrap onto a second line instead of being cut off (e.g. "Pho…")
    private val stats = com.google.android.material.chip.ChipGroup(context).apply { chipSpacingHorizontal = 0; chipSpacingVertical = 0 }
    private var registered = false
    private val tick = Runnable { refresh() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        val p = (10 * d).toInt()
        setPadding(p, (8 * d).toInt(), p, (8 * d).toInt())
        icon.layoutParams = LayoutParams((34 * d).toInt(), (34 * d).toInt())
        val ip = (7 * d).toInt(); icon.setPadding(ip, ip, ip, ip)
        addView(icon)
        val col = LinearLayout(context).apply { orientation = VERTICAL; setPadding((10 * d).toInt(), 0, 0, 0) }
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        title.setTypeface(title.typeface, Typeface.BOLD)
        title.maxLines = 1; title.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(title)
        col.addView(stats)
        addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        paint()
    }

    /** One slim line (landscape): name and figures side by side. */
    var compact = false
        set(v) {
            field = v
            val p = ((if (v) 6 else 10) * d).toInt()
            setPadding((10 * d).toInt(), p, (10 * d).toInt(), p)
            val sz = ((if (v) 26 else 34) * d).toInt()
            icon.layoutParams = LayoutParams(sz, sz)
            val ip = ((if (v) 5 else 7) * d).toInt(); icon.setPadding(ip, ip, ip, ip)
            // one line: the name becomes the first item of the figures row
            title.visibility = if (v) GONE else VISIBLE
        }

    fun setColors(fg: Int, accent: Int) { this.fg = fg; this.accent = accent; paint(); refresh() }

    private fun paint() {
        background = GradientDrawable().apply {
            cornerRadius = 16 * d
            setColor(ColorUtils.setAlphaComponent(fg, 0x14))
            setStroke(d.toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(accent, 0x55))
        }
        icon.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
        icon.setColorFilter(if (ColorUtils.calculateLuminance(accent or 0xFF000000.toInt()) > 0.55) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        title.setTextColor(fg)
    }

    private fun stat(res: Int, text: String, warn: Boolean = false, glyph: android.graphics.drawable.Drawable? = null) {
        val tv = TextView(context)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        val c = if (warn) 0xFFFF6B6B.toInt() else ColorUtils.setAlphaComponent(fg, 0xCC)
        tv.setTextColor(c)
        tv.maxLines = 1
        (glyph ?: AppCompatResources.getDrawable(context, res)?.mutate()?.let { dr ->
            DrawableCompat.wrap(dr).also { DrawableCompat.setTint(it, if (warn) c else accent) }
        })?.let { w ->
            val s = (if (glyph != null) 17 else 13) * d
            w.setBounds(0, 0, s.toInt(), (if (glyph != null) 13 * d else s).toInt())
            tv.setCompoundDrawables(w, null, null, null)
            tv.compoundDrawablePadding = (4 * d).toInt()
        }
        tv.setPadding(0, (2 * d).toInt(), (12 * d).toInt(), 0)
        stats.addView(tv)
    }

    fun refresh() {
        removeCallbacks(tick)
        DeviceStatus.read(context) { info -> show(info) }
        postDelayed(tick, 15_000)
    }

    private fun show(i: DeviceStatus.Info?) {
        if (i == null) { if (visibility != GONE) animate().alpha(0f).setDuration(180).withEndAction { visibility = GONE }.start(); return }
        icon.setImageDrawable(AppCompatResources.getDrawable(context, when { i.soundbar -> R.drawable.ic_soundbar; i.name?.contains("speaker", true) == true || i.name?.contains("boombox", true) == true -> R.drawable.ic_speaker_small; else -> R.drawable.ic_headphones }))
        title.text = "Playing on " + (i.name ?: if (i.soundbar) "soundbar" else "Bluetooth")
        stats.removeAllViews()
        if (compact) stats.addView(TextView(context).apply {
            text = i.name ?: if (i.soundbar) "Soundbar" else "Bluetooth"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setTypeface(typeface, Typeface.BOLD); setTextColor(fg)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, (2 * d).toInt(), (12 * d).toInt(), 0)
        })
        val glyphTint = ColorUtils.setAlphaComponent(fg, 0xE6)
        when {
            i.deviceBattery != null -> stat(0, "${i.deviceBattery}%", i.deviceBattery <= 15, BatteryGlyph(i.deviceBattery, false, glyphTint))
            i.bluetooth && !i.needsPermission -> stat(0, "Not reported", glyph = BatteryGlyph(-1, false, glyphTint))
        }
        if (i.codec != null) stat(R.drawable.ic_bt_link, i.codec)
        else if (i.bluetooth && !i.needsPermission) stat(R.drawable.ic_bt_link, "Connected")
        if (i.phoneBattery >= 0) {
            val ph = DeviceStatus.phoneDetails(context)
            val eta = ph.minutesToFull?.let { m -> " · full in " + if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" } ?: ""
            stat(R.drawable.ic_phone_batt, "Phone ${i.phoneBattery}%" + (if (i.charging) " charging" else "") + eta,
                i.phoneBattery <= 15 && !i.charging, BatteryGlyph(i.phoneBattery, i.charging, glyphTint))
        }
        last = i
        if (i.needsPermission) {
            stat(R.drawable.ic_bt_link, "Tap to show battery")
            setOnClickListener {
                (context as? Activity)?.let { a ->
                    if (Build.VERSION.SDK_INT >= 31) a.requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 7410)
                }
            }
        } else setOnClickListener { last?.let { details(it) } }
        if (visibility != VISIBLE) {
            alpha = 0f; translationY = -8 * d; visibility = VISIBLE
            animate().alpha(1f).translationY(0f).setDuration(320).start()
        }
    }

    private var last: DeviceStatus.Info? = null

    /** Tap the strip: every figure the phone reports about the link and both batteries. */
    private fun details(i: DeviceStatus.Info) {
        val ph = DeviceStatus.phoneDetails(context)
        val rows = ArrayList<Pair<String, String>>()
        fun row(k: String, v: String?) { if (!v.isNullOrBlank()) rows += k to v }
        row("Device", i.name ?: if (i.soundbar) "Soundbar" else "Bluetooth")
        row("Device battery", i.deviceBattery?.let { "$it %" } ?: "Not reported by this device")
        i.link?.let { l ->
            row("Codec", l.codec); row("Quality", l.quality); row("Sample rate", l.sampleRate); row("Bit depth", l.bits)
            row("Channels", l.channels); row("Bitrate", l.bitrate)
        } ?: row("Codec", i.codec ?: "Not reported")
        row("Phone battery", "${ph.level} %" + if (ph.charging) " · charging" + (ph.source?.let { " ($it)" } ?: "") else "")
        row("Full in", ph.minutesToFull?.let { m -> if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" })
        row(if (ph.charging) "Charge current" else "Drain", ph.currentMa?.let { "$it mA" })
        row("Temperature", ph.tempC?.let { String.format(java.util.Locale.US, "%.1f °C", it) })
        row("Voltage", ph.volts?.let { String.format(java.util.Locale.US, "%.2f V", it) })
        row("Battery health", ph.health)
        val box = LinearLayout(context).apply { orientation = VERTICAL; val p = (20 * d).toInt(); setPadding(p, p, p, p) }
        box.addView(TextView(context).apply {
            text = "Playing on ${i.name ?: "Bluetooth"}"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * d).toInt())
        })
        for ((k, v) in rows) box.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL; setPadding(0, (7 * d).toInt(), 0, (7 * d).toInt())
            addView(TextView(context).apply { text = k; alpha = 0.65f; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(context).apply { text = v; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.END })
        })
        com.google.android.material.bottomsheet.BottomSheetDialog(context).apply { setContentView(android.widget.ScrollView(context).apply { addView(box) }); show() }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { removeCallbacks(tick); postDelayed(tick, 400) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!registered) {
            val f = IntentFilter().apply {
                addAction(DeviceStatus.ACTION_BT_BATTERY)
                addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
                addAction(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction("android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED")
            }
            try {
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
                else context.registerReceiver(receiver, f)
                registered = true
            } catch (_: Throwable) {}
        }
        refresh()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        if (registered) { try { context.unregisterReceiver(receiver) } catch (_: Throwable) {}; registered = false }
        super.onDetachedFromWindow()
    }

    // back from the Bluetooth permission prompt (or any dialog): read again
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && registered) refresh()
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        if (v == View.VISIBLE && registered) refresh()
    }
}
