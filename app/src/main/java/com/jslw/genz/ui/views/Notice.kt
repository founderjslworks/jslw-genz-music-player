/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui.views

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.imageview.ShapeableImageView
import com.jslw.genz.model.Song
import com.jslw.genz.skin.SkinManager
import com.jslw.genz.util.ArtLoader

/**
 * A small, polished confirmation card (cover · title · what happened · an animated tick) that slides up over the
 * current screen and leaves by itself. [post] from a screen that is closing: the next screen shows it.
 */
object Notice {
    private class Pending(val title: String, val detail: String, val song: Song?)
    private var pending: Pending? = null

    fun post(title: String, detail: String, song: Song? = null) { pending = Pending(title, detail, song) }

    /** Called by every screen when it comes to the front. */
    fun showPending(a: Activity) {
        val p = pending ?: return
        pending = null
        a.window.decorView.post { show(a, p.title, p.detail, p.song) }
    }

    fun show(a: Activity, title: String, detail: String, song: Song? = null) {
        val root = a.window.decorView as? ViewGroup ?: return
        val d = a.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val sk = SkinManager.current
        root.findViewWithTag<View>("jslw_notice")?.let { root.removeView(it) }

        val card = LinearLayout(a).apply {
            tag = "jslw_notice"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(10), px(10), px(16), px(10))
            background = GradientDrawable().apply {
                cornerRadius = px(22).toFloat()
                setColor(0xF2202024.toInt())
                setStroke(px(1), (sk.accent and 0x00FFFFFF) or 0x55000000)
            }
            elevation = 14 * d
        }
        if (song != null) {
            val art = ShapeableImageView(a).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                shapeAppearanceModel = shapeAppearanceModel.withCornerSize(px(12).toFloat())
            }
            ArtLoader.load(art, song, px(48))
            card.addView(art, LinearLayout.LayoutParams(px(48), px(48)).apply { marginEnd = px(12) })
        }
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(a).apply {
            text = title; textSize = 15f; setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.create(sk.typeface, android.graphics.Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(TextView(a).apply {
            text = detail; textSize = 12.5f; setTextColor(0xB3FFFFFF.toInt()); typeface = sk.typeface
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tick = TickView(a, sk.accent)
        card.addView(tick, LinearLayout.LayoutParams(px(34), px(34)).apply { marginStart = px(10) })

        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            leftMargin = px(18); rightMargin = px(18); bottomMargin = px(96)
        }
        card.alpha = 0f; card.translationY = px(40).toFloat(); card.scaleX = 0.96f; card.scaleY = 0.96f
        root.addView(card, lp)
        card.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(360)
            .setInterpolator(OvershootInterpolator(1.2f)).withEndAction { tick.draw() }.start()
        card.setOnClickListener { dismiss(card, root) }
        card.postDelayed({ dismiss(card, root) }, 2600)
    }

    private fun dismiss(card: View, root: ViewGroup) {
        if (card.parent == null) return
        card.animate().alpha(0f).translationY(card.height * 0.4f).setDuration(240).withEndAction { root.removeView(card) }.start()
    }

    /** A circle with a tick that draws itself. */
    private class TickView(ctx: Context, private val accent: Int) : View(ctx) {
        private var t = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val path = Path(); private val part = Path()
        fun draw() = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420; addUpdateListener { t = it.animatedValue as Float; invalidate() }; start()
        }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val r = minOf(w, h) / 2
            c.drawCircle(w / 2, h / 2, r * (0.6f + 0.4f * minOf(1f, t * 2)), fill)
            stroke.strokeWidth = r * 0.16f
            path.reset(); path.moveTo(w * 0.28f, h * 0.52f); path.lineTo(w * 0.44f, h * 0.67f); path.lineTo(w * 0.73f, h * 0.36f)
            val pm = PathMeasure(path, false)
            part.reset(); pm.getSegment(0f, pm.length * ((t - 0.3f) / 0.7f).coerceIn(0f, 1f), part, true)
            c.drawPath(part, stroke)
        }
    }
}
