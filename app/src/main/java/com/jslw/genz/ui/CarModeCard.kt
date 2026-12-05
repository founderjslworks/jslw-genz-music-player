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
import com.jslw.genz.R
import com.jslw.genz.data.Prefs
import com.jslw.genz.skin.SkinPainter
import com.jslw.genz.util.Touch
import com.jslw.genz.util.toast

/**
 * The car card on the Sound screen – shown only when the output is set to Car or a car / Android Auto is connected.
 * Top: a live graphic (phone → car, the path and the car's EQ curve). Then Car Mode 2, the car, one tip, and the
 * rarer options folded under "More car settings". Car profiles sit at the bottom of the same card.
 */
object CarModeCard {
    /** Builds the card into [box]; returns a function that shows or hides it. */
    fun add(a: Activity, box: LinearLayout, text: (String, Float, Boolean) -> TextView, px: (Int) -> Int): () -> Unit {
        val sk = com.jslw.genz.skin.SkinManager.current
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(px(14), px(14), px(14), px(14))
        box.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(22).toFloat(); setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(sk.text, 16)) }
        box.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(14) }

        // ---- header + graphic
        box.addView(iconTitle(a, R.drawable.ic_car, "Car", text, px, 18f))
        val hero = com.jslw.genz.ui.views.CarHeroView(a).apply { model = CarMode.model() }
        box.addView(hero, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })

        // ---- Car Mode 2
        val (modeRow, modeSub) = switchRow(a, R.drawable.ic_eq_auto, "Car Mode 2", "", Prefs.carMode2, text, px) { on -> Prefs.carMode2 = on; AudioPlus.bump(); hero.invalidate() }
        fun status() {
            modeSub.text = when {
                !Prefs.carMode2 -> "Off – the car gets the same sound as before"
                CarMode.path == null -> "Turns on by itself in the car"
                !AudioPlus.active -> "Switch on JSLW Audio+ to use it"
                else -> "On · one processing stage · car headroom"
            }
        }
        status(); box.addView(modeRow)

        // ---- which car
        val cars = ChipGroup(a).apply { isSingleSelection = true; isSelectionRequired = true; setPadding(0, px(6), 0, 0) }
        for (m in listOf(CarDsp.MAGNITE, CarDsp.COMET, CarDsp.OTHER)) {
            val c = Chip(a); c.text = CarMode.label(m); c.isCheckable = true; c.id = android.view.View.generateViewId()
            SkinPainter.styleChip(c); Touch.spring(c)
            c.setChipIconResource(R.drawable.ic_car); c.isChipIconVisible = true; c.chipIconSize = px(16).toFloat(); c.chipIconTint = c.textColors
            c.isChecked = CarMode.model() == m
            c.setOnClickListener {
                Touch.confirm(c)
                // remembered for this car (Car Mode 2) and for this output (the 1.9.23 tuning when Car Mode 2 is off)
                CarMode.setModel(m); com.jslw.genz.audio.CarProfile.set(m)
                hero.model = m; status()
            }
            cars.addView(c)
        }
        box.addView(cars)
        box.addView(caption(a, text, if (CarMode.carName.isEmpty()) "Pick your car – it's remembered by the car's name" else "For '${CarMode.carName}'", px))

        // ---- one tip
        box.addView(tip(a, text, px, if (CarMode.path == CarDsp.Path.BT) "Car sound Natural / Off (Arkamys), Bass Boost Off · phone volume at max, adjust on the car"
            else "Car sound Natural / Off (Arkamys), Bass Boost Off"))

        // ---- more car settings (folded)
        val more = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
        val chevron = android.widget.ImageView(a).apply { setImageResource(R.drawable.ic_expand_more); setColorFilter(sk.text) }
        val moreHead = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(12), 0, px(4))
            addView(text("More car settings", 15f, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(chevron, LinearLayout.LayoutParams(px(24), px(24)))
            setOnClickListener {
                val open = more.visibility != android.view.View.VISIBLE
                more.visibility = if (open) android.view.View.VISIBLE else android.view.View.GONE
                chevron.animate().rotation(if (open) 180f else 0f).setDuration(200).start()
            }
        }
        box.addView(divider(a, px)); box.addView(moreHead); box.addView(more)

        more.addView(switchRow(a, R.drawable.ic_eq_surround, "Keep Stage / Separation", "Compare by ear · off recommended", Prefs.carKeepStage, text, px) { on -> Prefs.carKeepStage = on; AudioPlus.bump() }.first)
        more.addView(switchRow(a, R.drawable.ic_speed_car, "Adjust to road noise", "More bass & presence with speed · GPS, offline", Prefs.carRoad, text, px) { on ->
            Prefs.carRoad = on
            if (on && !CarMode.locationGranted(a))
                androidx.core.app.ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7420)
            if (on) a.toast("Turn off the car's speed-dependent volume (never both)")
            CarMode.updateGps(a); AudioPlus.bump()
        }.first)

        // Driver focus
        more.addView(iconTitle(a, R.drawable.ic_steering, "Driver focus", text, px, 15f).apply { setPadding(0, px(12), 0, 0) })
        val focus = ChipGroup(a).apply { isSingleSelection = true; isSelectionRequired = true }
        val slider = Slider(a).apply {
            valueFrom = CarDsp.DriverFocus.MIN_MS.toFloat(); valueTo = CarDsp.DriverFocus.MAX_MS.toFloat(); stepSize = 0.1f
            value = Prefs.carDriverMs.coerceIn(valueFrom, valueTo)
            setLabelFormatter { "%.1f ms".format(it) }
            addOnChangeListener { _, v, user -> if (user) { Prefs.carDriverMs = v; AudioPlus.bump() } }
        }
        fun sliderVis() { slider.visibility = if (Prefs.carDriverMode == CarDsp.DriverFocus.DELAY || Prefs.carDriverMode == CarDsp.DriverFocus.BOTH) android.view.View.VISIBLE else android.view.View.GONE }
        listOf(CarDsp.DriverFocus.OFF to "Off", CarDsp.DriverFocus.DELAY to "Driver", CarDsp.DriverFocus.BOTH to "Driver + passenger", CarDsp.DriverFocus.LEVEL to "Right −1.5 dB").forEach { (mode, name) ->
            val c = Chip(a); c.text = name; c.isCheckable = true; c.id = android.view.View.generateViewId()
            SkinPainter.styleChip(c); Touch.spring(c)
            c.isChecked = Prefs.carDriverMode == mode
            c.setOnClickListener { Touch.confirm(c); Prefs.carDriverMode = mode; AudioPlus.bump(); sliderVis() }
            focus.addView(c)
        }
        more.addView(focus); sliderVis(); more.addView(slider)
        more.addView(caption(a, text, "Centres the sound for the driver (right-hand drive, above 110 Hz only) · \"Driver + passenger\" is a gentler middle", px))

        more.addView(switchRow(a, R.drawable.ic_hearing, "Listening-time reminder", "After 60 min above ~80 % volume", Prefs.carListenReminder, text, px) { on -> Prefs.carListenReminder = on }.first)

        val btns = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(8), 0, 0) }
        btns.addView(button(a, px, R.drawable.ic_equalizer, "Car EQ") { editBands(a, CarMode.model()) { hero.model = CarMode.model() } })
        btns.addView(button(a, px, R.drawable.ic_info, "Route check") { routeCheck(a) }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = px(8) })
        more.addView(btns)

        box.addView(divider(a, px))
        return {
            box.visibility = if (AudioPlus.kind == AudioPlus.KIND_CAR || CarMode.path != null) android.view.View.VISIBLE else android.view.View.GONE
            status(); hero.invalidate()
        }
    }

    fun iconTitle(a: Activity, icon: Int, title: String, text: (String, Float, Boolean) -> TextView, px: (Int) -> Int, size: Float) =
        LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(android.widget.ImageView(a).apply { setImageResource(icon); setColorFilter(com.jslw.genz.skin.SkinManager.current.accent) },
                LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(10) })
            addView(text(title, size, true))
        }

    private fun switchRow(a: Activity, icon: Int, title: String, sub: String, on: Boolean, text: (String, Float, Boolean) -> TextView,
                          px: (Int) -> Int, change: (Boolean) -> Unit): Pair<LinearLayout, TextView> {
        val subTv = text(sub, 12.5f, false).apply { alpha = 0.7f }
        val sw = SwitchCompat(a).apply { isChecked = on; setOnCheckedChangeListener { _, v -> change(v) } }
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(12), 0, 0)
            addView(android.widget.ImageView(a).apply { setImageResource(icon); setColorFilter(com.jslw.genz.skin.SkinManager.current.accent) },
                LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(12) })
            addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(text(title, 15f, true)); addView(subTv) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
        return row to subTv
    }

    private fun caption(a: Activity, text: (String, Float, Boolean) -> TextView, s: String, px: (Int) -> Int) =
        text(s, 12.5f, false).apply { alpha = 0.7f; setPadding(0, px(4), 0, 0) }

    private fun tip(a: Activity, text: (String, Float, Boolean) -> TextView, px: (Int) -> Int, s: String) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), px(8), px(10), px(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = px(12).toFloat(); setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(com.jslw.genz.skin.SkinManager.current.accent, 28))
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) }
        addView(android.widget.ImageView(a).apply { setImageResource(R.drawable.ic_info); setColorFilter(com.jslw.genz.skin.SkinManager.current.accent) },
            LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(8) })
        addView(text(s, 12.5f, false), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun divider(a: Activity, px: (Int) -> Int) = android.view.View(a).apply {
        setBackgroundColor(androidx.core.graphics.ColorUtils.setAlphaComponent(com.jslw.genz.skin.SkinManager.current.text, 30))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxOf(1, px(1) / 2)).apply { topMargin = px(12) }
    }

    private fun button(a: Activity, px: (Int) -> Int, icon: Int, title: String, click: () -> Unit) =
        com.google.android.material.button.MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = title; isAllCaps = false; setIconResource(icon); iconSize = px(18)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { click() }
        }

    /** Simple band editor: Hz, dB and Q per band; types stay as they are. */
    private fun editBands(a: Activity, model: String, saved: () -> Unit) {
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
                CarMode.saveBands(model, out); saved(); a.toast("Saved")
            }
            .setNeutralButton("JSLW values") { _, _ -> CarMode.saveBands(model, null); saved(); a.toast("Back to the JSLW values") }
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
