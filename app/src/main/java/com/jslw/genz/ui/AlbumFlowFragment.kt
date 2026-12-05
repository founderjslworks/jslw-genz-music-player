package com.jslw.genz.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.jslw.genz.R
import com.jslw.genz.data.Library
import com.jslw.genz.model.Album
import com.jslw.genz.playback.Player
import com.jslw.genz.skin.SkinManager
import com.jslw.genz.skin.SkinPainter
import com.jslw.genz.util.ArtLoader
import com.jslw.genz.util.formatTime
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * Album Flow – the classic album carousel:
 * 3D-tilted covers with mirror reflections, fling to browse, tap the centre cover to flip it
 * over and see (and play) its tracks.
 */
class AlbumFlowFragment : Fragment(), Refreshable {
    private lateinit var rv: RecyclerView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var flip: LinearLayout
    private lateinit var flipTracks: RecyclerView
    private lateinit var emptyView: TextView
    private var albums: List<Album> = emptyList()
    private var cover = 0
    private var centerPos = -1
    private var centerPosPrev = -1
    private var order = IntArray(0)
    private var dist = FloatArray(16)
    private val reflections = LruCache<Long, Bitmap>(24)
    private val tints = LruCache<Long, Int>(64)
    private var bgColor = 0
    private var bgAnim: android.animation.ValueAnimator? = null
    private var floatAnim: android.animation.ValueAnimator? = null
    private var floatTarget: View? = null
    private var lastDir = 1f
    private var entered = false
    private val light get() = com.jslw.genz.util.Perf.light
    private var vel = 0f                       // smoothed scroll speed, px per frame
    private var leanAnim: android.animation.ValueAnimator? = null
    private var shinePhase = -1f               // -1 = no shine sweep running
    private var shineAnim: android.animation.ValueAnimator? = null
    private val shinePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    // spotlight: covers darken with distance from the centre (11 cached filters, no per-frame allocation)
    private val dim = Array(11) { i ->
        val v = 255 - i * 11
        android.graphics.PorterDuffColorFilter(android.graphics.Color.rgb(v, v, v), android.graphics.PorterDuff.Mode.MULTIPLY)
    }
    private var flippedAlbum: Album? = null
    private val tracksAdapter = RowAdapter()

    private val backCb = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = flipClose()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val v = inflater.inflate(R.layout.fragment_album_flow, container, false)
        rv = v.findViewById(R.id.flowList)
        title = v.findViewById(R.id.flowTitle)
        artist = v.findViewById(R.id.flowArtist)
        flip = v.findViewById(R.id.flowFlip)
        flipTracks = v.findViewById(R.id.flipTracks)
        emptyView = v.findViewById(R.id.flowEmpty)
        SkinPainter.apply(v)
        // a black stage, like the original Cover Flow: only a soft light behind the centre cover
        v.setBackgroundColor(0xFF000000.toInt())
        title.setTextColor(0xFFFFFFFF.toInt()); artist.setTextColor(0xB3FFFFFF.toInt())
        flipTracks.layoutManager = LinearLayoutManager(requireContext())
        flipTracks.adapter = tracksAdapter
        v.findViewById<View>(R.id.flipClose).setOnClickListener { flipClose() }
        v.findViewById<View>(R.id.flipPlay).setOnClickListener {
            flippedAlbum?.let { a -> Player.play(requireContext(), a.songs, 0, a.title) }
        }
        rv.layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        LinearSnapHelper().attachToRecyclerView(rv)
        // smooth on 90–240 Hz screens: fixed-size items, more covers kept ready, no change animations
        rv.setHasFixedSize(true)
        rv.setItemViewCacheSize(if (com.jslw.genz.util.Smooth.highRefresh) 14 else 8)
        (rv.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        rv.setChildDrawingOrderCallback { count, i -> if (order.size == count) order[i] else i }
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                vel = vel * 0.75f + dx * 0.25f
                leanAnim?.cancel()
                transform()
            }
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) { stopFloat(); stopShine() }
                if (newState == RecyclerView.SCROLL_STATE_IDLE) settleLean()
                else if (newState == RecyclerView.SCROLL_STATE_IDLE && !light) {
                    (0 until rv.childCount).map { rv.getChildAt(it) }.firstOrNull { rv.getChildAdapterPosition(it) == centerPos }
                        ?.let { (rv.getChildViewHolder(it) as? CoverAdapter.VH)?.art?.let { a -> startFloat(a) } }
                }
            }
        })
        rv.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            // size changed (full screen on/off, split screen): rebuild the covers for the new space
            if ((r - l != or - ol || b - t != ob - ot) && or - ol > 0) rv.post { setup() } else transform()
        }
        rv.addItemDecoration(shineDecoration)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCb)
        addStyleButton(v as ViewGroup)
        fitLandscape(v)
        return v
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        rv.post { setup() }
    }

    private val landscape get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    override fun onPause() {
        (activity as? MainActivity)?.setFullScreen(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        (activity as? MainActivity)?.setScreenTitle("Album Flow")
        // landscape: full-screen Cover Flow, like turning a classic iPod sideways
        (activity as? MainActivity)?.setFullScreen(landscape)
        val st = FlowStyles.current()
        if (st != style) { style = st; if (::rv.isInitialized) transform() }
    }

    /** Landscape: slimmer caption and a centred, narrower slide bar, so the covers get the height. */
    // landscape full screen hides the mini player, so a small "now playing" pill sits beside the slide bar
    private var npPill: View? = null
    private var npArt: android.widget.ImageView? = null
    private var npText: TextView? = null
    private var npPlay: android.widget.ImageView? = null

    private fun addNowPlayingPill(root: ViewGroup) {
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val ctx = requireContext()
        val pill = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(px(6), px(6), px(6), px(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = px(28).toFloat(); setColor(0xCC1C1C1E.toInt()); setStroke(px(1), 0x22FFFFFF)
            }
            elevation = 6 * d
            setOnClickListener { (activity as? MainActivity)?.let { a -> a.startActivity(android.content.Intent(a, NowPlayingActivity::class.java)) } }
        }
        val art = com.google.android.material.imageview.ShapeableImageView(ctx).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = shapeAppearanceModel.withCornerSize(px(22).toFloat())
        }
        pill.addView(art, android.widget.LinearLayout.LayoutParams(px(44), px(44)))
        val text = TextView(ctx).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f; maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = SkinManager.current.typeface
            setPadding(px(10), 0, px(6), 0)
        }
        pill.addView(text, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val play = android.widget.ImageView(ctx).apply {
            setColorFilter(0xFFFFFFFF.toInt())
            setPadding(px(8), px(8), px(8), px(8))
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(SkinManager.current.accent) }
            setOnClickListener { com.jslw.genz.util.ControlFx.pop(this); Player.service?.toggle() }
        }
        pill.addView(play, android.widget.LinearLayout.LayoutParams(px(40), px(40)))
        // fits the space left of the centred slide bar
        val freeW = ((resources.displayMetrics.widthPixels - px(440)) / 2 - px(20)).coerceIn(px(150), px(230))
        root.addView(pill, android.widget.FrameLayout.LayoutParams(freeW, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM or android.view.Gravity.START).apply { leftMargin = px(14); bottomMargin = px(10) })
        npPill = pill; npArt = art; npText = text; npPlay = play
        updatePill()
    }

    private fun updatePill() {
        val pill = npPill ?: return
        val s = Player.current
        pill.visibility = if (s == null) View.GONE else View.VISIBLE
        if (s == null) return
        npText?.text = android.text.SpannableStringBuilder().apply {
            append(s.title, android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
            append("\n"); append(s.artist)
        }
        npArt?.let { com.jslw.genz.util.ArtLoader.load(it, s, (44 * resources.displayMetrics.density).toInt()) }
        npPlay?.setImageResource(if (Player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun fitLandscape(root: View) {
        if (resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) return
        (root as? ViewGroup)?.let { addNowPlayingPill(it) }
        val d = resources.displayMetrics.density
        root.findViewById<android.widget.TextView>(R.id.flowTitle)?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f)
        root.findViewById<android.widget.TextView>(R.id.flowArtist)?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        root.findViewById<View>(R.id.flowScrub)?.let { bar ->
            val lp = bar.layoutParams as android.widget.LinearLayout.LayoutParams
            lp.width = (440 * d).toInt().coerceAtMost(resources.displayMetrics.widthPixels - (32 * d).toInt())
            lp.gravity = android.view.Gravity.CENTER_HORIZONTAL
            lp.topMargin = (6 * d).toInt(); lp.bottomMargin = (8 * d).toInt()
            bar.layoutParams = lp
        }
    }

    private fun setup() {
        if (view == null) return
        // a refresh (a cover arrived online, the library was re-scanned) keeps the album you're looking at –
        // only the first setup jumps to the song that's playing
        val keep = if (albums.isNotEmpty()) albums.getOrNull(centerPos)?.id else null
        albums = Library.albums
        style = FlowStyles.current()
        emptyView.visibility = if (albums.isEmpty()) View.VISIBLE else View.GONE
        val h = rv.height
        val w = rv.width
        val refl = if (SkinManager.current.reflection) 1.37f else 1.05f
        // big covers: up to 74% of the width in portrait, height-limited in landscape / on tablets
        val portrait = h > w
        // landscape: let the reflection run under the caption so the covers can use the full height
        cover = min(h * (if (portrait) 0.92f / refl else 0.9f / minOf(refl, 1.12f)), w * (if (portrait) 0.74f else 0.36f)).toInt().coerceAtLeast(80)
        val pad = (w - cover) / 2
        // centre the covers (and their reflections) vertically instead of hugging the top
        val itemH = (cover * (if (SkinManager.current.reflection) 1.36f else 1f)).toInt()
        val top = ((h - itemH) / 2 + cover * 0.08f).toInt().coerceAtLeast(0)
        rv.setPadding(pad, top, pad, 0)
        rv.clipToPadding = false
        rv.adapter = CoverAdapter()
        flip.layoutParams = (flip.layoutParams as ViewGroup.MarginLayoutParams).apply {
            if (portrait) {
                width = (cover * 1.25f).toInt().coerceAtMost(w - 24)
                height = (cover * 1.15f).toInt().coerceAtMost(h)
            } else {
                // landscape: a wide panel so the track list stays readable
                width = maxOf((cover * 1.9f).toInt(), (w * 0.5f).toInt()).coerceAtMost(w - 48)
                height = ((view?.height ?: h) * 0.9f).toInt()
                bottomMargin = 0
            }
        }
        // scrubber (slide-to-unlock style)
        view?.findViewById<com.jslw.genz.ui.views.SlideToUnlockBar>(R.id.flowScrub)?.let { bar ->
            bar.visibility = if (albums.size > 1) View.VISIBLE else View.INVISIBLE
            bar.steps = albums.size.coerceAtLeast(1)
            bar.text = "slide to album"
            bar.typeface = SkinManager.current.typeface
            bar.tint = SkinManager.current.accent
            bar.onScrub = { pos -> (rv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(pos, 0) }
        }
        val start = keep?.let { id -> albums.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
            ?: Player.current?.let { s -> Library.albumOf(s)?.let { a -> albums.indexOf(a) } }?.takeIf { it >= 0 } ?: lastIndex
        if (albums.isNotEmpty()) {
            (rv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(start.coerceIn(0, albums.lastIndex), 0)
        }
        rv.post { transform(); if (!entered) { entered = true; enterAnimation() } }
    }

    /** Top-right button: choose how Album Flow lays out and moves the covers. */
    private fun addStyleButton(root: ViewGroup) {
        val d = resources.displayMetrics.density
        val sk = SkinManager.current
        val b = android.widget.ImageButton(requireContext()).apply {
            setImageResource(R.drawable.ic_palette)
            setColorFilter(sk.text)
            contentDescription = "Album Flow style"
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(sk.surface, 0xCC))
            }
            val p = (10 * d).toInt(); setPadding(p, p, p, p)
            setOnClickListener { chooseStyle() }
        }
        root.addView(b, android.widget.FrameLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt(), android.view.Gravity.TOP or android.view.Gravity.END)
            .apply { topMargin = (10 * d).toInt(); marginEnd = (12 * d).toInt() })
    }

    private fun chooseStyle() {
        val all = FlowStyles.CHOICES
        val cur = all.indexOfFirst { it.first == com.jslw.genz.data.Prefs.flowStyle }.coerceAtLeast(0)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle("Album Flow style")
            .setSingleChoiceItems(all.map { it.second }.toTypedArray(), cur) { dlg, w ->
                dlg.dismiss()
                switchStyle(all[w].first)
            }.show()
    }

    /** Covers glide from the old arrangement into the new one. */
    private fun switchStyle(choice: String) {
        com.jslw.genz.data.Prefs.flowStyle = choice
        val id = FlowStyles.current()
        if (id == style) return
        val n = rv.childCount
        val before = Array(n) { i -> FlowStyles.snapshot(rv.getChildAt(i)) }
        style = id
        transform()
        if (light) return
        val after = Array(n) { i -> FlowStyles.snapshot(rv.getChildAt(i)) }
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            interpolator = android.view.animation.OvershootInterpolator(1.05f)
            addUpdateListener { an ->
                val t = an.animatedValue as Float
                for (i in 0 until minOf(n, rv.childCount)) FlowStyles.blend(rv.getChildAt(i), before[i], after[i], t)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { transform() }
            })
            start()
        }
    }

    // ---------------------------------------------------------------- extra motion
    /** Opening: covers rise from the floor one after another, the centre one last with a little bounce. */
    private fun enterAnimation() {
        if (light) return
        val n = rv.childCount
        for (i in 0 until n) {
            val c = rv.getChildAt(i)
            val vh = rv.getChildViewHolder(c) as? CoverAdapter.VH ?: continue
            val d = abs(dist.getOrElse(i) { 0f })
            val delay = (60 + d * 70).toLong()
            for (t in listOf(vh.art, vh.refl)) {
                t.alpha = 0f; t.translationY = cover * 0.45f; t.scaleX = 0.86f; t.scaleY = 0.86f
                t.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(delay).setDuration(520)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
            }
        }
        title.alpha = 0f; title.translationY = 24 * resources.displayMetrics.density
        title.animate().alpha(1f).translationY(0f).setStartDelay(260).setDuration(420).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }

    /** The new centre cover pops forward, starts floating gently, and the backdrop takes on its colours. */
    private fun onNewCenter(pos: Int) {
        val c = (0 until rv.childCount).map { rv.getChildAt(it) }.firstOrNull { rv.getChildAdapterPosition(it) == pos } ?: return
        val vh = rv.getChildViewHolder(c) as? CoverAdapter.VH ?: return
        if (!light) {
            // the reflection wobbles like water as the cover settles
            vh.refl.scaleY = 0.82f; vh.refl.alpha = 0.55f
            vh.refl.pivotY = 0f
            vh.refl.animate().scaleY(1f).alpha(1f).setDuration(620).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
            vh.art.animate().cancel()
            vh.art.scaleX = 0.95f; vh.art.scaleY = 0.95f
            vh.art.animate().scaleX(1f).scaleY(1f).setDuration(360)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.4f)).start()
            startFloat(vh.art)
        }
        val a = albums.getOrNull(pos) ?: return
        tints.get(a.id)?.let { tintTo(it) } ?: run {
            val bmp = (vh.art.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
            // colour picking runs in the background so browsing never stutters
            androidx.palette.graphics.Palette.from(bmp).resizeBitmapArea(96 * 96).maximumColorCount(12).generate { p ->
                val c = p?.vibrantSwatch?.rgb ?: p?.dominantSwatch?.rgb ?: return@generate
                tints.put(a.id, c)
                if (centerPos == pos && view != null) tintTo(c)
            }
        }
    }

    /** Covers ease back upright when browsing stops. */
    private fun settleLean() {
        if (vel == 0f) return
        leanAnim?.cancel()
        leanAnim = android.animation.ValueAnimator.ofFloat(vel, 0f).apply {
            duration = 280
            interpolator = DecelerateInterpolator()
            addUpdateListener { vel = it.animatedValue as Float; transform() }
            start()
        }
    }

    /** A soft glint of light sweeps across the centre cover now and then. */
    private fun startShine() {
        if (light || shineAnim != null) return
        shineAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            // one sweep in the first quarter of every 4.4 s
            duration = 4400
            startDelay = 700
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.RESTART
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                val was = shinePhase
                shinePhase = if (t < 0.25f) { val x = t / 0.25f; x * x * (3 - 2 * x) } else -1f
                if (shinePhase >= 0f || was >= 0f) rv.invalidate()
            }
            start()
        }
    }

    private fun stopShine() {
        shineAnim?.cancel(); shineAnim = null
        shinePhase = -1f
        if (::rv.isInitialized) rv.invalidate()
    }

    private val shineDecoration = object : RecyclerView.ItemDecoration() {
        override fun onDrawOver(c: android.graphics.Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val p = shinePhase
            if (p < 0f || p >= 0.98f) return
            val child = (0 until parent.childCount).map { parent.getChildAt(it) }
                .firstOrNull { parent.getChildAdapterPosition(it) == centerPos } ?: return
            val sc = child.scaleX
            val w = cover * sc
            val left = child.left + child.translationX + (child.width - w) / 2f
            val top = child.top + child.translationY + ((child as? ViewGroup)?.getChildAt(0)?.translationY ?: 0f) + (cover / 2f) * (1f - sc)
            val band = w * 0.35f
            val x = left - band + (w + band * 2f) * p
            shinePaint.shader = android.graphics.LinearGradient(x - band, top, x + band, top + w * 0.6f,
                intArrayOf(0x00FFFFFF, 0x40FFFFFF, 0x00FFFFFF), null, android.graphics.Shader.TileMode.CLAMP)
            c.save()
            c.clipRect(left, top, left + w, top + w)
            c.drawRect(left, top, left + w, top + w, shinePaint)
            c.restore()
        }
    }

    /** A slow, barely-there float of the centre cover while you look at it. */
    private fun startFloat(v: View) {
        floatAnim?.cancel()
        floatTarget?.translationY = 0f
        floatTarget = v
        val amp = 4 * resources.displayMetrics.density
        val playingHere = albums.getOrNull(centerPos)?.songs?.any { it === Player.current } == true
        startShine()
        floatAnim = android.animation.ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
            duration = 3600
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val ph = it.animatedValue as Float
                v.translationY = (kotlin.math.sin(ph) * amp)
                // the album that's playing breathes gently, as if with the music
                if (playingHere && Player.service?.isPlaying == true) {
                    val b = 1f + 0.018f * (kotlin.math.sin(ph * 4f) + 1f) / 2f
                    v.scaleX = b; v.scaleY = b
                }
            }
            startDelay = 400
            start()
        }
    }

    private fun stopFloat() {
        floatAnim?.cancel(); floatAnim = null
        floatTarget?.animate()?.translationY(0f)?.scaleX(1f)?.scaleY(1f)?.setDuration(160)?.start()
        floatTarget = null
    }

    /** Backdrop glow in the centre album's colour, cross-fading as you browse. */
    private fun tintTo(color: Int) {
        val root = view ?: return
        // a small, soft light in the album's colour just behind the centre cover – the rest stays black
        val target = (color and 0x00FFFFFF) or 0x38000000
        val from = bgColor
        bgAnim?.cancel()
        val shape = (root.getTag(R.id.flowList) as? android.graphics.drawable.GradientDrawable)
            ?: android.graphics.drawable.GradientDrawable().apply {
                gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                root.setTag(R.id.flowList, this)
                rv.background = this
            }
        shape.gradientRadius = (cover * 0.85f).coerceAtLeast(1f)
        val cy = if (rv.height > 0) ((rv.paddingTop + cover * 0.5f) / rv.height).coerceIn(0.2f, 0.6f) else 0.4f
        shape.setGradientCenter(0.5f, cy)
        if (light) { bgColor = target; shape.colors = intArrayOf(target, 0x00000000); return }
        bgAnim = android.animation.ValueAnimator.ofObject(android.animation.ArgbEvaluator(), from, target).apply {
            duration = 520
            addUpdateListener {
                bgColor = it.animatedValue as Int
                shape.colors = intArrayOf(bgColor, 0x00000000)
            }
            start()
        }
    }

    /** The heart of the effect: tilt, scale, overlap and z-order covers by distance from centre. */
    private var style = "classic"

    private fun transform() {
        if (cover == 0) return
        val cx = rv.width / 2f
        val n = rv.childCount
        if (dist.size < n) dist = FloatArray(n + 8)
        val density = resources.displayMetrics.density
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in 0 until n) {
            val c = rv.getChildAt(i)
            val d = ((c.left + c.right) / 2f - cx) / cover
            dist[i] = d
            val ad = abs(d)
            val cl = d.coerceIn(-1f, 1f)
            val cam = 9000 * density
            if (c.cameraDistance != cam) c.cameraDistance = cam   // only when new: a property write each frame costs a redraw
            c.pivotX = c.width / 2f
            c.pivotY = cover / 2f
            // lean into the motion: the faster you browse, the more the covers tilt (Animation: velocity lean)
            val lean = if (light) 0f else (vel / density).coerceIn(-45f, 45f) * 0.28f
            // spotlight: side covers sink into shadow
            val vh = rv.getChildViewHolder(c) as? CoverAdapter.VH
            if (vh != null) {
                val k = if (light) 0 else (min(ad, 2.5f) / 2.5f * 10f).toInt().coerceIn(0, 10)
                if (vh.art.getTag(R.id.coverArt) != k) {
                    vh.art.setTag(R.id.coverArt, k)
                    vh.art.colorFilter = if (k == 0) null else dim[k]
                    vh.refl.colorFilter = if (k == 0) null else dim[k]
                }
            }
            FlowStyles.apply(style, c, d, cover.toFloat(), lean)
            if (ad < bestD) { bestD = ad; best = rv.getChildAdapterPosition(c) }
        }
        // draw farthest first, centre cover last (insertion sort: n is ~10, no allocation)
        if (order.size != n) order = IntArray(n)
        for (i in 0 until n) order[i] = i
        for (i in 1 until n) {
            val k = order[i]; var j = i - 1
            while (j >= 0 && abs(dist[order[j]]) < abs(dist[k])) { order[j + 1] = order[j]; j-- }
            order[j + 1] = k
        }
        rv.invalidate()
        if (best != centerPos && best >= 0) {
            centerPos = best
            lastIndex = best
            rv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            lastDir = if (best > centerPosPrev) 1f else -1f
            centerPosPrev = best
            showCaption(albums.getOrNull(best))
            onNewCenter(best)
            view?.findViewById<com.jslw.genz.ui.views.SlideToUnlockBar>(R.id.flowScrub)?.position = best
        }
    }

    private fun showCaption(a: Album?) {
        title.animate().cancel(); artist.animate().cancel()
        title.text = a?.title ?: ""
        artist.text = a?.let { listOf(it.artist, if (it.year > 0) it.year.toString() else null).filterNotNull().joinToString(" · ") } ?: ""
        title.alpha = 0.3f; artist.alpha = 0.3f
        if (!light) {
            val dx = 26 * resources.displayMetrics.density * lastDir
            title.translationX = dx; artist.translationX = dx * 1.4f
            title.animate().translationX(0f).setInterpolator(DecelerateInterpolator(2f)).setDuration(300)
            artist.animate().translationX(0f).setInterpolator(DecelerateInterpolator(2f)).setDuration(380)
        }
        title.animate().alpha(1f).setDuration(180).start()
        artist.animate().alpha(1f).setDuration(240).start()
    }

    private fun onCoverClick(v: View, pos: Int) {
        if (pos == centerPos) flipOpen(albums[pos], v)
        else rv.smoothScrollBy(((v.left + v.right) / 2f - rv.width / 2f).toInt(), 0, DecelerateInterpolator())
    }

    private fun flipOpen(a: Album, v: View) {
        flippedAlbum = a
        stopFloat(); stopShine()
        // lift: the cover comes forward a little as it turns over
        v.animate().rotationY(90f).scaleX(v.scaleX * 1.08f).scaleY(v.scaleY * 1.08f).setDuration(190).setInterpolator(AccelerateInterpolator()).withEndAction {
            v.visibility = View.INVISIBLE
            paintCard(tints.get(a.id))
            view?.findViewById<TextView>(R.id.flipTitle)?.text = a.title
            view?.findViewById<TextView>(R.id.flipArtist)?.text = "${a.artist} · ${a.songs.size} songs"
            tracksAdapter.rows = a.songs.mapIndexed { i, s ->
                Row(
                    title = (if (s.track > 0) "${s.track % 1000}. " else "") + s.title,
                    extra = formatTime(s.duration), song = s,
                    onClick = { Player.play(requireContext(), a.songs, i, a.title) },
                    onLong = { Sheets.songOptions(requireActivity() as androidx.appcompat.app.AppCompatActivity, s) },
                )
            }
            flip.visibility = View.VISIBLE
            flip.cameraDistance = 9000 * resources.displayMetrics.density
            flip.rotationY = -90f
            flip.scaleX = 1.08f; flip.scaleY = 1.08f
            flip.animate().rotationY(0f).scaleX(1f).scaleY(1f).setDuration(300)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
            backCb.isEnabled = true
        }.start()
    }

    /** The open album's card takes the cover's colour (deepened so white text always reads well). */
    private fun paintCard(c: Int?) {
        val base = c ?: 0xFF2A2A2E.toInt()
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(base, hsv)
        hsv[1] = minOf(hsv[1], 0.75f); hsv[2] = minOf(hsv[2], 0.32f).coerceAtLeast(0.16f)
        val top = android.graphics.Color.HSVToColor(hsv)
        hsv[2] = hsv[2] * 0.55f
        val bottom = android.graphics.Color.HSVToColor(hsv)
        val d = resources.displayMetrics.density
        flip.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)
        ).apply { cornerRadius = 22 * d; setStroke((1 * d).toInt(), 0x33FFFFFF) }
        view?.findViewById<TextView>(R.id.flipTitle)?.setTextColor(0xFFFFFFFF.toInt())
        view?.findViewById<TextView>(R.id.flipArtist)?.setTextColor(0xB3FFFFFF.toInt())
        (view?.findViewById<android.widget.ImageView>(R.id.flipClose))?.setColorFilter(0xFFFFFFFF.toInt())
        // divider under the header
        for (i in 0 until flip.childCount) flip.getChildAt(i).takeIf { it !is ViewGroup && it.layoutParams.height in 1..(2 * d).toInt() }
            ?.setBackgroundColor(0x26FFFFFF)
        tracksAdapter.onDark = true
        tracksAdapter.notifyDataSetChanged()
    }

    private fun flipClose() {
        backCb.isEnabled = false
        flip.animate().rotationY(90f).setDuration(170).setInterpolator(AccelerateInterpolator()).withEndAction {
            flip.visibility = View.GONE
            flip.rotationY = 0f
            for (i in 0 until rv.childCount) {
                val c = rv.getChildAt(i)
                if (c.visibility != View.VISIBLE) {
                    c.visibility = View.VISIBLE
                    c.rotationY = -90f
                    c.animate().rotationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).withEndAction { transform() }.start()
                }
            }
            flippedAlbum = null
        }.start()
    }

    override fun refresh() {
        if (view == null) return
        rv.post {
            if (view == null) return@post
            // same albums (a cover arrived): redraw the covers in place, no rebuild and no jump
            val now = Library.albums
            if (now.size == albums.size && now.indices.all { now[it].id == albums[it].id }) {
                albums = now
                if (rv.scrollState == RecyclerView.SCROLL_STATE_IDLE) rv.adapter?.notifyItemRangeChanged(0, albums.size)
                transform()
            } else setup()
        }
    }

    override fun onDestroyView() {
        floatAnim?.cancel(); bgAnim?.cancel(); shineAnim?.cancel(); leanAnim?.cancel(); shineAnim = null
        floatAnim = null; floatTarget = null; entered = false
        super.onDestroyView()
    }
    override fun playingChanged() { tracksAdapter.refreshPlaying(); updatePill() }

    inner class CoverAdapter : RecyclerView.Adapter<CoverAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val art: ImageView = v.findViewById(R.id.coverArt)
            val refl: ImageView = v.findViewById(R.id.coverReflection)
        }

        override fun getItemCount() = albums.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_cover, parent, false)
            v.layoutParams = RecyclerView.LayoutParams(cover, ViewGroup.LayoutParams.WRAP_CONTENT)
            v.findViewById<View>(R.id.coverArt).layoutParams = LinearLayout.LayoutParams(cover, cover)
            v.findViewById<View>(R.id.coverReflection).layoutParams = LinearLayout.LayoutParams(cover, (cover * 0.35f).toInt())
            return VH(v)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val a = albums[position]
            h.itemView.visibility = View.VISIBLE
            h.refl.setImageDrawable(null)
            val wantRefl = SkinManager.current.reflection
            h.refl.visibility = if (wantRefl) View.VISIBLE else View.GONE
            ArtLoader.load(h.art, a.artSong, cover, large = true) { bmp ->
                if (!wantRefl || bmp == null || h.bindingAdapterPosition != position) return@load
                val r = reflections.get(a.id) ?: ArtLoader.reflection(bmp).also { reflections.put(a.id, it) }
                h.refl.setImageBitmap(r)
            }
            h.itemView.setOnClickListener { v -> onCoverClick(v, h.bindingAdapterPosition) }
            // press: the cover sinks under the finger and springs back
            @Suppress("ClickableViewAccessibility")
            h.itemView.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> h.art.animate().scaleX(0.94f).scaleY(0.94f).setDuration(120).start()
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                        h.art.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(android.view.animation.OvershootInterpolator(2.6f)).start()
                }
                false
            }
        }
    }

    companion object {
        private var lastIndex = 0
    }
}
