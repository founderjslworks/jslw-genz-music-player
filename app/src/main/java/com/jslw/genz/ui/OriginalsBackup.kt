/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.jslw.genz.data.Library
import com.jslw.genz.model.Song
import com.jslw.genz.util.toast
import java.io.File

/**
 * After "Protect as .jslw": moves the originals out of the way into one backup folder (Music/GEN-Z Originals) – out of
 * GEN-Z's library and (with .nomedia) other players – instead of deleting them. Each original is copied first and the
 * copy's size checked; only then is the original removed (Android asks once for files other apps own).
 */
object OriginalsBackup {
    const val FOLDER = "GEN-Z Originals"
    const val REQUEST = 7304
    private val main = Handler(Looper.getMainLooper())
    private var pending: List<Song> = emptyList()

    fun confirm(a: Activity) {
        val songs = Library.protectedOriginals
        if (songs.isEmpty()) { a.toast("No originals to move – protect songs first"); return }
        MaterialAlertDialogBuilder(a)
            .setTitle("Move ${songs.size} originals to backup?")
            .setMessage("Every song has its protected (.jslw) copy, which stays in your library.\n\n" +
                "The original files move to Music/$FOLDER – out of GEN-Z's library and other players. Nothing is deleted for good: " +
                "keep that folder until the JSLW recovery file exists, then delete it yourself when you're sure.\n\n" +
                "Android may ask once to allow moving files other apps saved.")
            .setPositiveButton("Move") { _, _ -> run(a, songs) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun run(a: Activity, songs: List<Song>) {
        val d = a.resources.displayMetrics.density
        val bar = LinearProgressIndicator(a).apply { max = songs.size }
        val label = TextView(a).apply { textSize = 13f }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; val p = (22 * d).toInt(); setPadding(p, (12 * d).toInt(), p, (8 * d).toInt())
            addView(label); addView(bar)
        }
        val dlg = MaterialAlertDialogBuilder(a).setTitle("Moving to backup…").setView(box).setCancelable(false).show()
        val ctx = a.applicationContext
        Thread {
            nomedia(ctx)
            val copied = ArrayList<Song>(); var failed = 0
            for ((i, s) in songs.withIndex()) {
                main.post { label.text = "${i + 1} of ${songs.size} · ${s.title}"; bar.progress = i }
                if (copy(ctx, s)) copied += s else failed++
            }
            // originals GEN-Z may remove directly (folders you added, older Android) go now; the rest need Android's prompt
            val viaPrompt = ArrayList<Song>(); var removed = 0
            for (s in copied) {
                val u = s.uri
                val ok = try {
                    when {
                        DocumentsContract.isDocumentUri(ctx, u) -> DocumentsContract.deleteDocument(ctx.contentResolver, u)
                        Build.VERSION.SDK_INT < 29 -> File(s.path).delete().also { if (it) ctx.contentResolver.delete(u, null, null) }
                        else -> { viaPrompt += s; false }
                    }
                } catch (_: Exception) { false }
                if (ok) removed++
            }
            main.post {
                try { dlg.dismiss() } catch (_: Exception) {}
                if (viaPrompt.isNotEmpty() && Build.VERSION.SDK_INT >= 30) {
                    pending = viaPrompt
                    try {
                        val pi = MediaStore.createDeleteRequest(a.contentResolver, viaPrompt.map { it.uri })
                        @Suppress("DEPRECATION") a.startIntentSenderForResult(pi.intentSender, REQUEST, null, 0, 0, 0)
                    } catch (_: Exception) { a.toast("Couldn't remove the originals – the backup copies are in Music/$FOLDER") }
                } else if (viaPrompt.isNotEmpty()) {
                    a.toast("Android 10: copied to Music/$FOLDER; delete the originals from the song menu if you wish")
                }
                Library.load(ctx)
                com.jslw.genz.ui.views.Notice.show(a, "Originals moved to backup",
                    "${copied.size} copied to Music/$FOLDER" + (if (failed > 0) " · $failed couldn't be" else ""), null)
            }
        }.start()
    }

    /** Copies the original into Music/GEN-Z Originals and checks the size. */
    private fun copy(ctx: Context, s: Song): Boolean = try {
        val name = s.path.substringAfterLast('/').ifBlank { s.title + "." + s.ext }
        val expected = s.size
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, s.mime.ifBlank { "audio/" + s.ext })
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: error("no target")
            val n = try {
                ctx.contentResolver.openInputStream(s.uri)!!.use { i -> ctx.contentResolver.openOutputStream(uri, "w")!!.use { o -> i.copyTo(o, 1 shl 16) } }
            } catch (e: Exception) { ctx.contentResolver.delete(uri, null, null); throw e }
            if (expected > 0 && n != expected) { ctx.contentResolver.delete(uri, null, null); false }
            else { ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); true }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), FOLDER).apply { mkdirs() }
            var f = File(dir, name); var k = 2
            while (f.exists()) f = File(dir, name.substringBeforeLast('.') + " ($k)." + name.substringAfterLast('.')).also { k++ }
            val n = ctx.contentResolver.openInputStream(s.uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
            if (expected > 0 && n != expected) { f.delete(); false } else true
        }
    } catch (_: Exception) { false }

    /** Keeps other players out of the backup folder (best effort; GEN-Z hides it itself). */
    private fun nomedia(ctx: Context) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, ".nomedia")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + FOLDER)
                }
                ctx.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v)
                    ?.let { u -> ctx.contentResolver.openOutputStream(u)?.close() }
            } else {
                @Suppress("DEPRECATION")
                File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), FOLDER).apply { mkdirs() }, ".nomedia").createNewFile()
            }
        } catch (_: Exception) {}
    }

    fun onResult(a: Activity, requestCode: Int, resultCode: Int) {
        if (requestCode != REQUEST) return
        val n = pending.size; pending = emptyList()
        Library.load(a.applicationContext)
        a.toast(if (resultCode == Activity.RESULT_OK) "$n originals moved to Music/$FOLDER"
            else "Originals kept where they were – the backup copies in Music/$FOLDER can be deleted")
    }
}
