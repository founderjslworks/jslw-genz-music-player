package com.jslw.genz.ui

import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jslw.genz.R
import com.jslw.genz.skin.Skin
import com.jslw.genz.skin.SkinManager
import com.jslw.genz.skin.SkinPainter
import com.jslw.genz.util.SystemBars

/** Applies the active theme file, edge-to-edge insets and the classic header to every screen. */
abstract class BaseActivity : AppCompatActivity() {

    @Deprecated("forwarded for system prompts started outside an ActivityResult contract")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        SongDelete.onResult(this, requestCode, resultCode)
        JslwProtect.onResult(this, requestCode, resultCode)
        OriginalsBackup.onResult(this, requestCode, resultCode)
        JslwManage.onResult(this, requestCode, resultCode)
    }

    protected val skin: Skin get() = SkinManager.current
    private var appliedSkin = ""

    protected open fun themeRes(): Int = if (skin.dark) R.style.Theme_GenZ_Dark else R.style.Theme_GenZ_Light

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(themeRes())
        super.onCreate(savedInstanceState)
        appliedSkin = skin.id + "#" + SkinManager.generation
        // fluid: highest panel refresh rate (90/120/144 Hz); vivid: wide colour gamut where the screen has it
        com.jslw.genz.util.Smooth.preferHighRefreshRate(this)
        fitWidth()
        if (Build.VERSION.SDK_INT >= 26 && resources.configuration.isScreenWideColorGamut) {
            window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
        }
    }

    override fun onResume() {
        super.onResume()
        // some phones reset the window's rate after split screen / PiP / a resolution change: ask again (cheap)
        com.jslw.genz.util.Smooth.preferHighRefreshRate(this)
        if (appliedSkin != SkinManager.current.id + "#" + SkinManager.generation) recreate()
        else com.jslw.genz.ui.views.Notice.showPending(this)
    }

    /**
     * Skins the layout and handles system bars. The header (if any) grows under the status bar so the
     * status bar takes the header's colour; the rest of the root is padded for the gesture-nav bar.
     */
    protected fun setupScreen(root: View, header: View? = root.findViewById(R.id.hdr) ?: root.findViewById(R.id.header)) {
        SkinPainter.apply(root)
        IndiaBadge.attach(root)
        if (Build.VERSION.SDK_INT >= 21) {
            SystemBars.setup(this, root, skin.header, skin.background)
            if (header != null) {
                val base = header.layoutParams.height
                ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                    val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    // the keyboard: lift the screen above it (edge-to-edge windows ignore adjustResize),
                    // so search boxes and fields stay visible – in landscape too
                    val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                    v.setPadding(b.left, 0, b.right, maxOf(b.bottom, ime))
                    header.setPadding(header.paddingLeft, b.top, header.paddingRight, header.paddingBottom)
                    if (base > 0) header.layoutParams = header.layoutParams.apply { height = base + b.top }
                    insets
                }
                ViewCompat.requestApplyInsets(root)
            }
        } else {
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(skin.background))
        }
    }

    /** Sets up the shared view_header: title, back arrow, optional action. */
    protected fun header(title: String, actionIcon: Int = 0, onAction: (() -> Unit)? = null) {
        findViewById<TextView>(R.id.hdrTitle)?.text = title
        findViewById<ImageButton>(R.id.hdrBack)?.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        val a = findViewById<ImageButton>(R.id.hdrAction) ?: return
        if (actionIcon != 0 && onAction != null) {
            com.jslw.genz.skin.Icons.set(a, actionIcon)
            a.visibility = View.VISIBLE
            a.setOnClickListener { onAction() }
        }
    }

    /** Every screen closes with the chosen transition (screens with their own exit override this afterwards). */
    override fun finish() {
        super.finish()
        if (this !is MainActivity) com.jslw.genz.util.Transitions.close(this)
    }

    fun reskin() = SkinPainter.apply(findViewById<ViewGroup>(android.R.id.content))

    // ---------------------------------------------------------------- portrait & landscape
    /** Screens with their own landscape layout (Now Playing, lock screen) opt out. */
    protected open val centreInLandscape = true

    /**
     * Wide screens (landscape, tablets): vertical lists and scroll pages get a centred column of at most 720 dp,
     * so text and cards aren't stretched edge to edge. The list still scrolls from the screen edges
     * (padding, clipToPadding = false); back in portrait the original padding returns.
     */
    private fun fitWidth() {
        if (!centreInLandscape) return
        val root = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
        root.post {
            val max = (720 * resources.displayMetrics.density).toInt()
            fun walk(v: android.view.View) {
                val vertical = v is android.widget.ScrollView || v is androidx.core.widget.NestedScrollView ||
                    (v is androidx.recyclerview.widget.RecyclerView && v.layoutManager.let {
                        it is androidx.recyclerview.widget.LinearLayoutManager && it !is androidx.recyclerview.widget.GridLayoutManager &&
                            it.orientation == androidx.recyclerview.widget.RecyclerView.VERTICAL })
                if (vertical) {
                    val orig = padding.getOrPut(v) { intArrayOf(v.paddingLeft, v.paddingRight) }
                    val side = if (v.width > max + orig[0] + orig[1]) (v.width - max) / 2 else 0
                    v.setPadding(maxOf(orig[0], side), v.paddingTop, maxOf(orig[1], side), v.paddingBottom)
                    (v as? android.view.ViewGroup)?.clipToPadding = false
                    return
                }
                if (v is android.view.ViewGroup) for (k in 0 until v.childCount) walk(v.getChildAt(k))
            }
            walk(root)
        }
    }

    private val padding = java.util.WeakHashMap<android.view.View, IntArray>()

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        fitWidth()
    }
}
