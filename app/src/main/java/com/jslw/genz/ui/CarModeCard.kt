/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.Manifest
import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.slider.Slider
import com.jslw.genz.audio.AudioPlus
import com.jslw.genz.audio.CarDsp
import com.jslw.genz.audio.CarMode
import com.jslw.genz.data.Prefs
import com.jslw.genz.skin.SkinPainter
import com.jslw.genz.util.Touch
import com.jslw.genz.util.toast

/** "Car Mode 2" on the Sound screen: status, car, tips, road noise, Driver focus, reminder and the route check. */
object CarModeCard {
    fun add(a: Activity, body: LinearLayout, label: (String) -> TextView, note: (String) -> TextView,
            text: (String, Float, Boolean) -> TextView, px: (Int) -> Int) {
        body.addView(label("Car Mode 2"))
        val status = note("")
        fun statusText() {
            status.text = when {
                !Prefs.carMode2 -> "Off – the car gets the same sound as before."
                CarMode.path == null -> "Switches on by itself with Android Auto or your car's Bluetooth."
                !AudioPlus.active -> "Car found (${CarMode.carName}) – switch on JSLW Audio+ to use Car Mode 2."
                CarMode.path == CarDsp.Path.AA -> "On now: Android Auto · 48 kHz · ${CarMode.label()} · ceiling −1.0 dBTP"
                else -> "On now: Bluetooth (SBC) · ${CarMode.label()} · ceiling −1.5 dBTP"
            }
        }
        body.addView(switch(a, "Car Mode 2", Prefs.carMode2) { on -> Prefs.carMode2 = on; AudioPlus.bump(); statusText() })
        statusText(); body.addView(status)
        body.addView(note("In the car GEN-Z keeps one processing stage: 3D, crossfeed, Sound Stage, Separation, Instruments and room are off, with headroom so the car's amplifier never pumps."))
        body.addView(note("Tip: set the car's sound to Natural / Off (Arkamys) and its Bass Boost Off."))
        body.addView(switch(a, "Keep Stage / Separation in the car", Prefs.carKeepStage) { on -> Prefs.carKeepStage = on; AudioPlus.bump() })
        body.addView(note("Off is recommended: the car adds its own spatial sound. Switch on to compare by ear – 3D, crossfeed and room stay off either way."))
        if (CarMode.path == CarDsp.Path.BT) body.addView(note("Tip: keep the phone volume at max and adjust on the car – many cars handle Bluetooth volume badly."))

        // ---- which car (for the car connected now)
        val cars = ChipGroup(a).apply { isSingleSelection = true; isSelectionRequired = true }
        for (m in listOf(CarDsp.MAGNITE, CarDsp.COMET, CarDsp.OTHER)) {
            val c = Chip(a); c.text = CarMode.label(m); c.isCheckable = true; c.id = android.view.View.generateViewId()
            SkinPainter.styleChip(c); Touch.spring(c)
            c.isChecked = CarMode.model() == m
            c.isEnabled = CarMode.carName.isNotEmpty()
            c.setOnClickListener { Touch.confirm(c); CarMode.setModel(m); statusText() }
            cars.addView(c)
        }
        body.addView(cars)
        body.addView(note(if (CarMode.carName.isEmpty()) "Connect to the car to choose its profile – it's remembered by the car's name."
            else "Profile for '${CarMode.carName}'. Starting values from JSLW research – edit them to taste."))
        body.addView(button(a, px, "Edit car EQ") { editBands(a, CarMode.model()) })

        // ---- Adjust to road noise
        body.addView(switch(a, "Adjust to road noise", Prefs.carRoad) { on ->
            Prefs.carRoad = on
            if (on && !CarMode.locationGranted(a))
                androidx.core.app.ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7420)
            CarMode.updateGps(a); AudioPlus.bump()
        })
        body.addView(note("Lifts bass (up to +4 dB) and presence (up to +2 dB) smoothly as you drive faster, from 30 km/h, full at 100 km/h. Uses GPS speed only – offline, nothing is stored or sent. Turn off the car's speed-dependent volume when this is on (never both)."))

        // ---- Driver focus
        body.addView(text("Driver focus", 15f, true).apply { setPadding(0, px(14), 0, 0) })
        val focus = ChipGroup(a).apply { isSingleSelection = true; isSelectionRequired = true }
        val slider = Slider(a).apply {
            valueFrom = CarDsp.DriverFocus.MIN_MS.toFloat(); valueTo = CarDsp.DriverFocus.MAX_MS.toFloat(); stepSize = 0.1f
            value = Prefs.carDriverMs.coerceIn(valueFrom, valueTo)
            setLabelFormatter { "%.1f ms".format(it) }
            addOnChangeListener { _, v, user -> if (user) { Prefs.carDriverMs = v; AudioPlus.bump() } }
        }
        fun sliderVis() { slider.visibility = if (Prefs.carDriverMode == CarDsp.DriverFocus.DELAY) android.view.View.VISIBLE else android.view.View.GONE }
        listOf(CarDsp.DriverFocus.OFF to "Off", CarDsp.DriverFocus.DELAY to "Delay right", CarDsp.DriverFocus.LEVEL to "Right −1.5 dB").forEach { (mode, name) ->
            val c = Chip(a); c.text = name; c.isCheckable = true; c.id = android.view.View.generateViewId()
            SkinPainter.styleChip(c); Touch.spring(c)
            c.isChecked = Prefs.carDriverMode == mode
            c.setOnClickListener { Touch.confirm(c); Prefs.carDriverMode = mode; AudioPlus.bump(); sliderVis() }
            focus.addView(c)
        }
        body.addView(focus); sliderVis(); body.addView(slider)
        body.addView(note("India is right-hand drive: the driver sits nearer the right speakers. Delaying the right channel (default 1.2 ms) or turning it down centres the sound for the driver – it's worse for the passenger."))

        // ---- Listening time
        body.addView(switch(a, "Listening-time reminder", Prefs.carListenReminder) { on -> Prefs.carListenReminder = on })
        body.addView(note("A gentle reminder after 60 minutes above about 80 % phone volume. In the car the car's own knob also sets the loudness."))

        // ---- Route check
        body.addView(button(a, px, "Route check (for the sound engine)") { routeCheck(a) })
    }

    private fun switch(a: Activity, title: String, on: Boolean, change: (Boolean) -> Unit) = SwitchCompat(a).apply {
        text = title; isChecked = on; tag = "skin_text"; textSize = 15f
        setOnCheckedChangeListener { _, v -> change(v) }
    }

    private fun button(a: Activity, px: (Int) -> Int, title: String, click: () -> Unit) =
        com.google.android.material.button.MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = title; isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) }
            setOnClickListener { click() }
        }

    /** Simple band editor: Hz, dB and Q per band; types stay as they are. */
    private fun editBands(a: Activity, model: String) {
        val bands = CarMode.bands(model)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 16, 48, 0) }
        val fields = bands.map { b ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(a).apply { text = when (b.type) { "highpass" -> "High-pass"; "lowpass" -> "Low-pass"; "lowshelf" -> "Low shelf"; "highshelf" -> "High shelf"; else -> "Peak" }; minWidth = 200 })
            fun num(v: Double, hint: String, signed: Boolean) = EditText(a).apply {
                setText(if (v == Math.rint(v)) v.toInt().toString() else "%.2f".format(java.util.Locale.US, v)); this.hint = hint
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or (if (signed) InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val hz = num(b.hz, "Hz", false); val db = num(b.db, "dB", true).apply { isEnabled = b.type != "highpass" && b.type != "lowpass" }; val q = num(b.q, "Q", false)
            row.addView(hz); row.addView(db); row.addView(q); box.addView(row)
            Triple(hz, db, q)
        }
        box.addView(TextView(a).apply { text = "Hz · dB · Q. Boosts are limited to +6 dB and never reach below 50 Hz."; alpha = 0.7f; setPadding(0, 16, 0, 0) })
        MaterialAlertDialogBuilder(a).setTitle("Car EQ · ${CarMode.label(model)}").setView(android.widget.ScrollView(a).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                val out = bands.mapIndexed { i, b ->
                    val (hz, db, q) = fields[i]
                    CarDsp.Band(b.type, hz.text.toString().toDoubleOrNull() ?: b.hz, db.text.toString().toDoubleOrNull() ?: b.db, q.text.toString().toDoubleOrNull() ?: b.q).safe()
                }
                CarMode.saveBands(model, out); a.toast("Saved")
            }
            .setNeutralButton("JSLW values") { _, _ -> CarMode.saveBands(model, null); a.toast("Back to the JSLW values") }
            .setNegativeButton("Cancel", null).show()
    }

    private fun routeCheck(a: Activity) {
        val log = Prefs.carRouteLog.ifBlank { "Nothing logged yet. Connect Android Auto and play a song – GEN-Z logs the route by itself, or tap Log now." }
        MaterialAlertDialogBuilder(a).setTitle("Route check")
            .setMessage(log)
            .setPositiveButton("Log now") { _, _ -> CarMode.logRoute(a, "manual"); routeCheck(a) }
            .setNeutralButton("Copy") { _, _ ->
                (a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("GEN-Z route check", Prefs.carRouteLog))
                a.toast("Copied – paste it into the engine chat")
            }
            .setNegativeButton("Close", null).show()
    }
}
