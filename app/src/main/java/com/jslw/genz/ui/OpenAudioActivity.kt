package com.jslw.genz.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import com.jslw.genz.data.Library
import com.jslw.genz.data.MediaScanner
import com.jslw.genz.model.Song
import com.jslw.genz.playback.Player

/** "Open with GEN-Z" from a file manager: plays the file right away and shows Now Playing. */
class OpenAudioActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.jslw.genz.util.Smooth.preferHighRefreshRate(this)
        // songs handed over from AIR share (JSLW ecosystem) or shared to GEN-Z
        val streams = incoming()
        if (streams.isNotEmpty()) { receive(streams); return }
        val uri = intent?.data
        if (uri == null) { finish(); return }
        if (isTransit(uri)) { receive(listOf(uri)); return }
        val song = Library.songs.firstOrNull { it.uri == uri } ?: songFor(uri)
        Player.play(this, listOf(song), 0, "Opened file")
        startActivity(Intent(this, NowPlayingActivity::class.java))
        finish()
        overridePendingTransition(com.jslw.genz.R.anim.slide_up, com.jslw.genz.R.anim.stay)
    }

    @Suppress("DEPRECATION")
    private fun incoming(): List<Uri> = when (intent?.action) {
        Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }

    /** A protected song another JSLW app sent with the ecosystem transit key. */
    private fun isTransit(uri: Uri): Boolean = try {
        com.jslw.media.format.android.JslwAndroid.canPlay &&
            com.jslw.media.format.android.JslwAndroid.open(this, uri).use { com.jslw.media.format.android.JslwEcosystem.isTransit(it.libraryKeyId) }
    } catch (_: Throwable) { false }

    /** Re-locks received protected songs to this phone, adds them to the library and plays the first. */
    private fun receive(uris: List<Uri>) {
        android.widget.Toast.makeText(this, "Adding ${uris.size} song(s) to GEN-Z…", android.widget.Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            val added = ArrayList<Uri>(); var failed = 0
            for (u in uris) {
                try {
                    val title = try {
                        com.jslw.media.format.android.JslwAndroid.open(app, u).use { r -> r.meta["title"] ?: r.meta["name"]?.substringBeforeLast('.') }
                    } catch (_: Throwable) { null } ?: (u.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Song")
                    added += com.jslw.media.format.android.JslwProtector.importSong(app, u, title, "GEN-Z Secure")
                } catch (_: Throwable) { failed++ }
            }
            runOnUiThread {
                val msg = when {
                    added.isEmpty() -> "These songs couldn't be added (not GEN-Z songs, or Android 6+ needed)"
                    failed > 0 -> "${added.size} song(s) added to GEN-Z · $failed couldn't be"
                    else -> "${added.size} song(s) added to GEN-Z – protected on this phone"
                }
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                Library.load(this)
                added.firstOrNull()?.let { first ->
                    Player.play(this, listOf(songFor(first)), 0, "Received")
                    startActivity(Intent(this, NowPlayingActivity::class.java))
                }
                finish()
            }
        }.start()
    }

    private fun songFor(uri: Uri): Song {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Audio"
        var size = 0L
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    size = c.getLong(1)
                }
            }
        } catch (_: Exception) {}
        var ext = name.substringAfterLast('.', "").lowercase()
        // a .jslw file – recognised by its extension, its type or the JSLW library
        val jslw = ext == "jslw" || contentResolver.getType(uri) == com.jslw.media.format.android.JslwAndroid.MIME ||
            (ext !in Song.SCAN_EXT && com.jslw.media.format.android.JslwAndroid.sniff(this, uri))
        if (jslw) {
            ext = "jslw"; if (!name.endsWith(".jslw", true)) name = name.substringBeforeLast('.') + ".jslw"
            if (!com.jslw.media.format.android.JslwAndroid.canPlay) android.widget.Toast.makeText(this, "Playing .jslw files needs Android 6 or newer", android.widget.Toast.LENGTH_LONG).show()
        }
        if (ext.isEmpty()) ext = when (contentResolver.getType(uri)) {
            "audio/flac" -> "flac"; "audio/x-wav", "audio/wav" -> "wav"; "audio/aiff", "audio/x-aiff" -> "aiff"
            "audio/mp4" -> "m4a"; "audio/ogg" -> "ogg"; else -> "mp3"
        }
        var title = name.substringBeforeLast('.'); var artist = Song.UNKNOWN; var album = ""
        if (jslw) try {
            com.jslw.media.format.android.JslwAndroid.open(this, uri).use { rd ->
                com.jslw.media.format.android.JslwAndroid.meta(rd)?.let { m -> m.title?.let { title = it }; m.artist?.let { artist = it }; m.album?.let { album = it } }
            }
        } catch (e: Exception) { artist = "Locked · JSLW" }
        val dur = try {
            val r = android.media.MediaMetadataRetriever()
            if (jslw) com.jslw.media.format.android.JslwAndroid.setSource(r, this, uri) else r.setDataSource(this, uri)
            val d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            r.release(); d
        } catch (e: Exception) { 0L }
        return Song(
            id = -(MediaScanner.stableHash(uri.toString()) and Long.MAX_VALUE) - 1,
            title = title, artist = artist, album = album, albumId = 0,
            albumArtist = "", genre = "", year = 0, track = 0, duration = dur,
            path = "/opened/" + if (name.contains('.')) name else "$name.$ext", folder = "/opened",
            dateAdded = System.currentTimeMillis() / 1000, mime = contentResolver.getType(uri) ?: "audio/*", size = size, uri = uri,
        )
    }
}
