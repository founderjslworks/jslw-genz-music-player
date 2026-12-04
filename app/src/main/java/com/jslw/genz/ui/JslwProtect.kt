/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.jslworks.jslw.android.JslwMedia
import com.jslworks.jslw.android.JslwProtector
import com.jslw.genz.audio.TagIO
import com.jslw.genz.data.Library
import com.jslw.genz.model.Song
import com.jslw.genz.util.toast
import java.io.File

/**
 * "Protect as .jslw" – the GEN-Z screens (confirmation, progress, removing originals). Sealing and checking are done by
 * the private JSLW Media Format library. Originals are kept unless the user ticks "Remove the originals"; then
 * Android's own delete prompt confirms it.
 */
object JslwProtect {
    const val REQUEST = 7302
    private const val FOLDER = "GEN-Z Secure"
    private val main = Handler(Looper.getMainLooper())
    private var pendingDelete: List<Song> = emptyList()

    fun confirm(a: Activity, all: List<Song>) {
        val songs = all.filter { !it.isJslw && it.id != 0L }
        if (songs.isEmpty()) { a.toast("Already protected"); return }
        if (!JslwMedia.canPlay) { a.toast("Protecting songs needs Android 6 or newer"); return }
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; val p = (22 * d).toInt(); setPadding(p, (8 * d).toInt(), p, 0) }
        val own = JslwMedia.ownLibraryOnly(a)
        box.addView(TextView(a).apply {
            textSize = 14f
            text = buildString {
                append("The song is sealed bit for bit – it sounds exactly the same – with its details and cover inside.\n\n")
                append("• It plays only in JSLW apps (GEN-Z, AIr video, Android Auto through GEN-Z). There is no export back to a normal file.\n")
                if (own) append("• AIr grab isn't installed, so GEN-Z uses its own key: these songs open only in GEN-Z on this phone.\n")
                append("• There's no key backup yet (recovery file / QR pairing come later). Resetting the phone or clearing GEN-Z's data makes protected songs unplayable.\n\n")
                append("Saved in Documents/$FOLDER.")
            }
        })
        val remove = CheckBox(a).apply {
            text = "Remove the originals after they're checked"; isChecked = false
            setPadding(paddingLeft, (10 * d).toInt(), paddingRight, paddingBottom)
        }
        box.addView(remove)
        MaterialAlertDialogBuilder(a)
            .setTitle(if (songs.size == 1) "Protect \"${songs[0].title}\" as .jslw?" else "Protect ${songs.size} songs as .jslw?")
            .setView(box)
            .setPositiveButton("Protect") { _, _ -> run(a, songs, remove.isChecked) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @android.annotation.SuppressLint("NewApi")   // the menu offers this only on Android 6+
    private fun run(a: Activity, songs: List<Song>, removeOriginals: Boolean) {
        val d = a.resources.displayMetrics.density
        val bar = LinearProgressIndicator(a).apply { max = songs.size; isIndeterminate = false }
        val label = TextView(a).apply { textSize = 13f; text = "Starting…" }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; val p = (22 * d).toInt(); setPadding(p, (12 * d).toInt(), p, (8 * d).toInt())
            addView(label); addView(bar)
        }
        val dlg = MaterialAlertDialogBuilder(a).setTitle("Protecting…").setView(box).setCancelable(false).show()
        val ctx = a.applicationContext
        Thread {
            val done = ArrayList<Song>(); val failed = ArrayList<String>()
            val keys = try { JslwMedia.writerKeys(ctx) } catch (e: Exception) { null }
            for ((i, s) in songs.withIndex()) {
                main.post { label.text = "${i + 1} of ${songs.size} · ${s.title}"; bar.progress = i }
                if (keys == null) { failed += s.title; continue }
                try { protect(ctx, s, keys); done += s } catch (e: Exception) { failed += s.title }
            }
            main.post {
                try { dlg.dismiss() } catch (_: Exception) {}
                Library.load(ctx)
                val msg = "${done.size} protected" + if (failed.isNotEmpty()) " · ${failed.size} couldn't be (${failed.take(2).joinToString()})" else ""
                com.jslw.genz.ui.views.Notice.show(a, "Protected as .jslw", msg, done.firstOrNull())
                if (removeOriginals && done.isNotEmpty()) removeOriginals(a, done)
            }
        }.start()
    }

    /** Seals one song with the JSLW Media Format library (it checks the new file against the original itself). */
    @android.annotation.SuppressLint("NewApi")
    private fun protect(ctx: Context, s: Song, keys: com.jslworks.grab.jslw.KeyProvider) {
        val meta = mapOf<String, Any?>(
            "container" to s.ext, "originalName" to s.path.substringAfterLast('/'), "bytes" to s.size,
            "createdBy" to "GEN-Z Music " + com.jslw.genz.BuildConfig.VERSION_NAME,
            "owner" to "Proprietary software of JSL WORKS PVT LTD · Made in India with ❤ · Partho Ghosh",
            "title" to s.title, "artist" to s.artist, "album" to s.album, "albumArtist" to s.albumArtist,
            "genre" to s.genre.ifBlank { null }, "year" to s.year.takeIf { it > 0 }, "trackNumber" to s.track.takeIf { it > 0 },
            "duration" to s.duration / 1000.0, "protectedAt" to System.currentTimeMillis(),
        )
        val cover: ByteArray? = try { TagIO.embeddedPicture(ctx, s.uri, s.ext) } catch (_: Exception) { null }
        JslwProtector.protect(ctx, s.uri, s.title.ifBlank { s.path.substringAfterLast('/').substringBeforeLast('.') }, FOLDER, meta, cover, keys)
    }

    // ------------------------------------------------------------------ removing the originals (opt-in)
    private fun removeOriginals(a: Activity, songs: List<Song>) {
        val media = songs.filter { it.id > 0 }
        if (Build.VERSION.SDK_INT >= 30 && media.isNotEmpty()) {
            pendingDelete = media
            val pi = MediaStore.createDeleteRequest(a.contentResolver, media.map { it.uri })
            try {
                @Suppress("DEPRECATION")
                a.startIntentSenderForResult(pi.intentSender, REQUEST, null, 0, 0, 0)
            } catch (_: Exception) { a.toast("Couldn't remove the originals") }
            return
        }
        if (Build.VERSION.SDK_INT == 29) { a.toast("Android 10: originals kept – delete them from the song menu if you wish"); return }
        val ctx = a.applicationContext
        Thread {
            var n = 0
            for (s in songs) try { if (File(s.path).delete()) { n++; ctx.contentResolver.delete(s.uri, null, null) } } catch (_: Exception) {}
            main.post { Library.load(ctx); a.toast("$n original${if (n == 1) "" else "s"} removed") }
        }.start()
    }

    /** Forwarded from [BaseActivity.onActivityResult] after Android's delete prompt. */
    fun onResult(a: Activity, requestCode: Int, resultCode: Int) {
        if (requestCode != REQUEST) return
        val n = pendingDelete.size; pendingDelete = emptyList()
        if (resultCode == Activity.RESULT_OK) { Library.load(a.applicationContext); a.toast("$n original${if (n == 1) "" else "s"} removed") }
        else a.toast("Originals kept")
    }
}
