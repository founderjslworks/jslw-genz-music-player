/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui.views

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * A battery that shows the real charge: the fill follows [level] (0–100), turns amber below 30 % and red at 15 %,
 * and a bolt appears while charging. [level] < 0 draws an empty outline (not reported).
 */
class BatteryGlyph(private val level: Int, private val charging: Boolean, private val tint: Int) : Drawable() {
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = tint }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bolt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val boltEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xCC000000.toInt(); strokeJoin = Paint.Join.ROUND }
    private val r = RectF(); private val p = Path()

    override fun draw(c: Canvas) {
        val b = bounds; val w = b.width().toFloat(); val h = b.height().toFloat()
        val sw = w * 0.08f; outline.strokeWidth = sw
        // horizontal body with a small cap on the right
        r.set(b.left + sw / 2, b.top + h * 0.24f, b.left + w * 0.88f, b.bottom - h * 0.24f)
        c.drawRoundRect(r, h * 0.1f, h * 0.1f, outline)
        outline.style = Paint.Style.FILL
        c.drawRect(b.left + w * 0.9f, b.top + h * 0.40f, b.right.toFloat(), b.bottom - h * 0.40f, outline)
        outline.style = Paint.Style.STROKE
        if (level >= 0) {
            fill.color = when { charging -> 0xFF34C759.toInt(); level <= 15 -> 0xFFFF453A.toInt(); level < 30 -> 0xFFFFB020.toInt(); else -> tint }
            val inset = sw * 1.3f
            val inner = RectF(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset)
            inner.right = inner.left + (inner.width() * (level.coerceIn(0, 100) / 100f)).coerceAtLeast(sw * 0.6f)
            c.drawRoundRect(inner, h * 0.05f, h * 0.05f, fill)
        }
        if (charging) {
            val cx = (r.left + r.right) / 2; val cy = (r.top + r.bottom) / 2; val s = r.height() * 0.62f
            p.reset()
            p.moveTo(cx + s * 0.15f, cy - s); p.lineTo(cx - s * 0.45f, cy + s * 0.12f); p.lineTo(cx - s * 0.02f, cy + s * 0.12f)
            p.lineTo(cx - s * 0.15f, cy + s); p.lineTo(cx + s * 0.45f, cy - s * 0.12f); p.lineTo(cx + s * 0.02f, cy - s * 0.12f); p.close()
            boltEdge.strokeWidth = sw * 0.6f
            c.drawPath(p, boltEdge); c.drawPath(p, bolt)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
