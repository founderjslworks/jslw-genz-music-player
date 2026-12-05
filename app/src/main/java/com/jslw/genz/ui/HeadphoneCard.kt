/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.slider.Slider
import com.jslw.genz.R
import com.jslw.genz.audio.AudioPlus
import com.jslw.genz.audio.HeadphoneProfiles
import com.jslw.genz.audio.Headphones
import com.jslw.genz.skin.SkinManager
import com.jslw.genz.skin.SkinPainter
import com.jslworks.soundengine.dsp.EqBand
import com.jslworks.soundengine.dsp.ParametricEqualizer
import kotlin.math.log10
import kotlin.math.pow

/** Headphone card on the Sound screen: detected model + correction (with its curve), correction / ANC / 360° switches, trims. */
object HeadphoneCard {
    fun add(a: Activity, box: LinearLayout, text: (String, Float, Boolean) -> TextView, px: (Int) -> Int): () -> Unit {
        val sk = SkinManager.current
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(px(14), px(14), px(14), px(14))
        box.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(22).toFloat(); setColor(ColorUtils.setAlphaComponent(sk.text, 16)) }
        box.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(14) }

        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val art = ImageView(a)
        head.addView(art, LinearLayout.LayoutParams(px(84), px(48)).apply { marginEnd = px(12) })
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val title = text("", 16f, true); val sub = text("", 12.5f, false).apply { alpha = 0.75f }
        texts.addView(title); texts.addView(sub)
        head.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(CarModeCard.iconTitle(a, R.drawable.ic_headphones, "Headphones", text, px, 18f))
        box.addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })

        fun st() = Headphones.state()
        fun refreshHead() {
            val s = st(); val m = Headphones.match
            title.text = "Detected: " + (m?.label ?: Headphones.device.ifEmpty { "–" })
            sub.text = when {
                s == null -> "Pick the type below to get a correction"
                s.fitReplaces -> "Your Headphone Fit is used (SoundFit)"
                s.curve == null -> "No correction"
                else -> m!!.curveLabel + (if (s.anc) " · ANC on" else "") + (if (s.spatialOff) " · 360° on" else "")
            }
            val bands = HeadphoneProfiles.bands(s?.curve, s?.bassTrimDb ?: 0.0, s?.trebleTrimDb ?: 0.0)
            val eq = ParametricEqualizer(1, 48000)
            bands.forEachIndexed { i, b -> eq.setBand(i, EqBand(b.type, b.hz, b.db, b.q)) }
            val curve = FloatArray(48) { i -> eq.responseDb(20.0 * 10.0.pow(i / 47.0 * log10(1000.0))).toFloat() }
            art.setImageDrawable(FxArt(FxArt.Kind.Curve(curve), sk.accent, ColorUtils.setAlphaComponent(sk.accent, 110)))
        }

        fun switch(icon: Int, t: String, s: String, on: Boolean, change: (Boolean) -> Unit) = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(12), 0, 0)
            val sw = SwitchCompat(a).apply { isChecked = on; setOnCheckedChangeListener { _, v -> change(v); AudioPlus.bump(); refreshHead() } }
            addView(ImageView(a).apply { setImageResource(icon); setColorFilter(sk.accent) }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(12) })
            addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(text(t, 15f, true)); addView(text(s, 12.5f, false).apply { alpha = 0.7f }) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(sw); setOnClickListener { sw.toggle() }
        }
        val o = Headphones.settings()
        box.addView(switch(R.drawable.ic_eq_auto, "Headphone correction", "Less bass bloat, clearer voices", o.optBoolean("corr", Headphones.match?.curve != null)) { Headphones.put("corr", it) })
        box.addView(switch(R.drawable.ic_hearing, "ANC on", "Separate bass / treble trims for ANC on and off", o.optBoolean("anc", false)) { Headphones.put("anc", it) })
        box.addView(switch(R.drawable.ic_eq_surround, "Headset 360° on", "The headphone spatialises: our 3D, crossfeed, stage and room stay off", o.optBoolean("360", false)) { Headphones.put("360", it) })

        // trims for the current ANC state
        fun slider(label: String, key: String, from: Float, to: Float) {
            box.addView(text(label, 13f, false).apply { alpha = 0.8f; setPadding(0, px(10), 0, 0) })
            box.addView(Slider(a).apply {
                valueFrom = from; valueTo = to; stepSize = 0.5f
                val k = key + if (Headphones.settings().optBoolean("anc", false)) "1" else "0"
                value = Headphones.settings().optDouble(k, 0.0).toFloat().coerceIn(from, to)
                setLabelFormatter { "%+.1f dB".format(it) }
                addOnChangeListener { _, v, user -> if (user) { Headphones.put(key + if (Headphones.settings().optBoolean("anc", false)) "1" else "0", v.toDouble()); AudioPlus.bump(); refreshHead() } }
            })
        }
        slider("Bass trim", "bass", -3f, 2.5f)
        slider("Treble trim", "treble", -3f, 3f)

        // manual type (renamed or unknown headphones)
        box.addView(text("Type", 13f, false).apply { alpha = 0.8f; setPadding(0, px(10), 0, 0) })
        val types = ChipGroup(a).apply { isSingleSelection = true }
        val saved = o.optString("form", "")
        for ((k, n) in listOf("" to "Auto", "over" to "Over-ear", "in" to "In-ear / neckband", "none" to "No correction")) {
            val c = Chip(a); c.text = n; c.isCheckable = true; c.id = View.generateViewId()
            SkinPainter.styleChip(c); c.isChecked = saved == k
            c.setOnClickListener { Headphones.put("form", k); Headphones.evaluate(a); AudioPlus.bump(); refreshHead() }
            types.addView(c)
        }
        box.addView(types)
        refreshHead()
        return {
            box.visibility = if (AudioPlus.kind == AudioPlus.KIND_HEADPHONES && !AudioPlus.speaker) View.VISIBLE else View.GONE
            refreshHead()
        }
    }

}
