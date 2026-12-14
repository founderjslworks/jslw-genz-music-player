/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jslw.genz.model.Song
import com.jslw.genz.util.toast
import java.io.File

/**
 * Sharing songs safely. Every file is first copied into GEN-Z's own share folder and handed out through its
 * FileProvider, so sharing never depends on a permission GEN-Z may have lost (a song opened from Downloads or a
 * file manager only lends GEN-Z read access for a while – sharing it later used to crash).
 * JSLW secure songs are sealed with this phone's key and play only in your own GEN-Z: share them as a normal
 * playable copy (the format inside), or as the protected .jslw.
 */
object ShareSongs {
    private val main = Handler(Looper.getMainLooper())

    /** [viaAirShare] = AIR share; otherwise the system share sheet. */
    fun share(a: Activity, all: List<Song>, viaAirShare: Boolean) {
        // AIr grab downloads stream from AIr grab and stay inside it: never shared from GEN-Z
        val songs = all.filter { !it.isAirGrab }
        if (songs.size < all.size) android.widget.Toast.makeText(a, "AIr grab songs can't be shared from GEN-Z", android.widget.Toast.LENGTH_SHORT).show()
        if (songs.isEmpty()) return
        if (songs.any { it.isJslw } && viaAirShare) {
            // JSLW ecosystem: through AIR share a protected song plays in GEN-Z on the other phone too
            MaterialAlertDialogBuilder(a).setTitle("Send protected songs")
                .setMessage("Protected: plays in GEN-Z Music on the other phone and stays protected there.\nPlayable copy: a normal song file for any player.")
                .setPositiveButton("Protected") { _, _ -> prepare(a, songs, false, true, transit = true) }
                .setNeutralButton("Playable copy") { _, _ -> prepare(a, songs, true, true) }
                .setNegativeButton("Cancel", null).show()
        } else if (songs.any { it.isJslw }) {
            MaterialAlertDialogBuilder(a).setTitle("Share protected songs")
                .setMessage("JSLW secure songs only play in GEN-Z on your own phone. Share a normal copy that plays anywhere, or the protected file?")
                .setPositiveButton("Playable copy") { _, _ -> prepare(a, songs, true, viaAirShare) }
                .setNeutralButton("Protected .jslw") { _, _ -> prepare(a, songs, false, viaAirShare) }
                .setNegativeButton("Cancel", null).show()
        } else prepare(a, songs, false, viaAirShare)
    }

    /** A checklist of the library (this song ticked) → share or send with AIR share. */
    fun pick(a: Activity, first: Song) {
        val all = com.jslw.genz.data.Library.songs.sortedBy { it.title.lowercase() }
        if (all.isEmpty()) return
        val names = all.map { it.title + " · " + it.artist }.toTypedArray()
        val checked = BooleanArray(all.size) { all[it].id == first.id }
        fun chosen() = all.filterIndexed { i, _ -> checked[i] }
        MaterialAlertDialogBuilder(a).setTitle("Share songs")
            .setMultiChoiceItems(names, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Share") { _, _ -> chosen().takeIf { it.isNotEmpty() }?.let { share(a, it, false) } }
            .setNeutralButton("AIR share") { _, _ -> chosen().takeIf { it.isNotEmpty() }?.let { share(a, it, true) } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun prepare(a: Activity, songs: List<Song>, decrypt: Boolean, viaAirShare: Boolean, transit: Boolean = false) {
        a.toast(if (songs.size == 1) "Preparing ${songs[0].title}…" else "Preparing ${songs.size} songs…")
        val app = a.applicationContext
        Thread {
            val dir = File(app.cacheDir, "shared/songs").apply { mkdirs() }
            // yesterday's shares are no longer needed
            dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L) it.delete() }
            val uris = ArrayList<Uri>(); var failed = 0
            for (s in songs) {
                try {
                    val name = fileName(app, s, decrypt)
                    val f = File(dir, name)
                    if (s.isJslw && transit) {
                        // sealed for the trip with the JSLW ecosystem key; GEN-Z on the other phone re-locks it to itself
                        com.jslw.media.format.android.JslwProtector.reseal(app, s.uri, f, com.jslw.media.format.android.JslwEcosystem.key)
                    } else if (s.isJslw && decrypt) {
                        com.jslw.media.format.android.JslwAndroid.open(app, s.uri).use { r ->
                            f.outputStream().use { o ->
                                val buf = ByteArray(1 shl 16); var p = 0L
                                while (p < r.length) { val n = r.read(p, buf, 0, buf.size); if (n <= 0) break; o.write(buf, 0, n); p += n }
                            }
                        }
                    } else {
                        (app.contentResolver.openInputStream(s.uri) ?: error("no access")).use { i -> f.outputStream().use { i.copyTo(it, 1 shl 16) } }
                    }
                    if (f.length() == 0L) { f.delete(); failed++; continue }
                    uris += androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", f)
                } catch (_: Throwable) { failed++ }
            }
            main.post {
                if (a.isFinishing) return@post
                if (failed > 0) a.toast(if (uris.isEmpty()) "GEN-Z can't read this file any more – open it again from its folder"
                    else "$failed song(s) couldn't be read and were left out")
                if (uris.isEmpty()) return@post
                val what = if (songs.size == 1) songs[0].title else "${songs.size} songs"
                val mime = if (songs.size == 1 && !(songs[0].isJslw && !decrypt)) mimeOf(songs[0], decrypt) else "audio/*"
                try {
                    if (viaAirShare) AirShare.sendUris(a, uris, mime, what)
                    else a.startActivity(android.content.Intent.createChooser(AirShare.intent(uris, mime), "Share $what"))
                } catch (_: Throwable) { a.toast("No app to share with") }
            }
        }.start()
    }

    private fun fileName(ctx: android.content.Context, s: Song, decrypt: Boolean): String {
        val base = s.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "song" }.take(80)
        val ext = when {
            s.isJslw && decrypt -> s.tagExt
            s.isJslw -> "jslw"
            else -> s.ext.ifEmpty { "mp3" }
        }
        return "$base.$ext"
    }

    private fun mimeOf(s: Song, decrypt: Boolean): String = if (s.isJslw && decrypt) when (s.tagExt) {
        "opus", "ogg" -> "audio/ogg"; "flac" -> "audio/flac"; "m4a", "aac" -> "audio/mp4"; "wav" -> "audio/wav"; else -> "audio/mpeg"
    } else s.mime.ifBlank { "audio/*" }
}
