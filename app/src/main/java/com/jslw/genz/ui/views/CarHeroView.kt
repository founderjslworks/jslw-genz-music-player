/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.jslw.genz.R
import com.jslw.genz.audio.CarDsp
import com.jslw.genz.audio.CarMode
import com.jslw.genz.skin.SkinManager
import kotlin.math.log10
import kotlin.math.pow

/**
 * Car Mode 2 at a glance: phone → car with the path the music takes (Android Auto 48 kHz / Bluetooth SBC and the
 * ceiling), music dots flowing while a car is connected, and the selected car's EQ curve underneath.
 */
class CarHeroView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val sk = SkinManager.current
    private val accent = sk.accent
    private val ink = sk.text
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12.5f * d; typeface = Typeface.DEFAULT_BOLD }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f * d }
    private val curve = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * d; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zero = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1 * d; pathEffect = DashPathEffect(floatArrayOf(3 * d, 4 * d), 0f) }
    private val phone = ContextCompat.getDrawable(ctx, R.drawable.ic_out_phone)?.mutate()
    private val car = ContextCompat.getDrawable(ctx, R.drawable.ic_car)?.mutate()
    private val rect = RectF()
    private val path = Path()
    private val area = Path()
    private var resp = FloatArray(0)
    private var flow = 0f
    private var anim: ValueAnimator? = null

    /** The car whose curve is drawn. */
    var model: String = CarDsp.OTHER
        set(v) { field = v; resp = FloatArray(0); invalidate() }

    init {
        phone?.setTint(ink); car?.setTint(accent)
        minimumHeight = (150 * d).toInt()
        contentDescription = "Car Mode 2: path to the car and the car's EQ curve"
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (150 * d).toInt())

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // time-based: the dots move at the same speed at 60, 120 or 240 Hz
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { flow = it.animatedValue as Float; if (CarMode.path != null) invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }

    private fun responses(n: Int): FloatArray {
        if (resp.size == n) return resp
        val eq = CarDsp.cabinEq(48000, CarDsp.Config(CarDsp.Path.AA, model, CarMode.bands(model)))
        eq.setPreampDb(0.0)
        resp = FloatArray(n) { i -> eq.responseDb(20.0 * 1000.0.pow(i / (n - 1.0))).toFloat() }
        return resp
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val r = 18 * d
        rect.set(0f, 0f, w, h)
        bg.shader = LinearGradient(0f, 0f, w, h, ColorUtils.setAlphaComponent(accent, 46), ColorUtils.setAlphaComponent(accent, 10), Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, r, r, bg)

        // ---- phone → car
        val iy = 40 * d; val isz = (30 * d).toInt()
        val px = 22 * d; val cx = w - 22 * d - isz
        phone?.setBounds(px.toInt(), (iy - isz / 2).toInt(), px.toInt() + isz, (iy + isz / 2).toInt()); phone?.draw(c)
        car?.setBounds(cx.toInt(), (iy - isz / 2).toInt(), cx.toInt() + isz, (iy + isz / 2).toInt()); car?.draw(c)
        val x0 = px + isz + 10 * d; val x1 = cx - 10 * d
        val p = CarMode.path
        val on = p != null && CarMode.inCar
        line.color = ColorUtils.setAlphaComponent(if (on) accent else ink, if (on) 230 else 90)
        c.drawLine(x0, iy, x1, iy, line)
        if (p != null) {
            dot.color = accent
            for (k in 0 until 4) {
                val t = (flow + k / 4f) % 1f
                dot.alpha = (255 * (1 - kotlin.math.abs(t - 0.5f) * 1.6f)).toInt().coerceIn(40, 255)
                c.drawCircle(x0 + (x1 - x0) * t, iy, 3.2f * d, dot)
            }
        }
        label.color = ink
        val title = when (p) { CarDsp.Path.AA -> "Android Auto · 48 kHz"; CarDsp.Path.BT -> "Bluetooth · SBC"; else -> "Not connected" }
        c.drawText(title, (x0 + x1) / 2, iy - 10 * d, label)
        small.color = ColorUtils.setAlphaComponent(ink, 170); small.textAlign = Paint.Align.CENTER
        val sub = when {
            p == null -> "Switches on with Android Auto or the car's Bluetooth"
            !CarMode.inCar -> "Car Mode 2 is waiting (Audio+ off or Car Mode off)"
            else -> "ceiling ${if (p == CarDsp.Path.AA) "−1.0" else "−1.5"} dBTP · pre-amp −3 dB or more"
        }
        c.drawText(sub, (x0 + x1) / 2, iy + 18 * d, small)

        // ---- the car's EQ curve
        val top = 70 * d; val bot = h - 14 * d; val left = 16 * d; val right = w - 16 * d
        val n = 64
        val rs = responses(n)
        val range = 6f
        fun y(db: Float) = (top + bot) / 2 - db.coerceIn(-range, range) / range * (bot - top) / 2
        zero.color = ColorUtils.setAlphaComponent(ink, 70)
        c.drawLine(left, y(0f), right, y(0f), zero)
        path.reset(); area.reset()
        for (i in 0 until n) {
            val x = left + (right - left) * i / (n - 1)
            if (i == 0) { path.moveTo(x, y(rs[i])); area.moveTo(x, y(0f)); area.lineTo(x, y(rs[i])) } else { path.lineTo(x, y(rs[i])); area.lineTo(x, y(rs[i])) }
        }
        area.lineTo(right, y(0f)); area.close()
        fill.shader = LinearGradient(0f, top, 0f, bot, ColorUtils.setAlphaComponent(accent, 90), ColorUtils.setAlphaComponent(accent, 10), Shader.TileMode.CLAMP)
        c.drawPath(area, fill)
        curve.color = accent
        c.drawPath(path, curve)
        small.textAlign = Paint.Align.LEFT; small.color = ColorUtils.setAlphaComponent(ink, 150)
        c.drawText(CarMode.label(model) + " curve", left, top - 2 * d, small)
        for ((hz, s) in listOf(50.0 to "50", 500.0 to "500", 5000.0 to "5k")) {
            val x = left + (right - left) * (log10(hz / 20.0) / 3.0).toFloat()
            c.drawText(s, x - small.measureText(s) / 2, bot + 11 * d, small)
        }
    }
}
