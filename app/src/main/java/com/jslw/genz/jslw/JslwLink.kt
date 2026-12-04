// GEN-Z Music — Proprietary software of JSL WORKS PVT LTD · Made in India with ❤ · Partho Ghosh
package com.jslw.genz.jslw

import android.content.Context
import android.net.Uri
import android.os.Build

/**
 * AIr grab library link. AIr grab decrypts .jslw files in its own memory and serves the original media through a
 * seekable stream URI, so this app plays them like any media file — no engine, no keys, nothing written to disk.
 * Only JSL WORKS apps (same signing key) are allowed; Fun mode files are never listed. Needs AIr grab on the phone.
 */
object JslwLink {
    const val AUTHORITY = "airgrab.jslw.provider"
    private val BASE: Uri = Uri.parse("content://$AUTHORITY")

    data class Item(
        val name: String, val kind: String, val title: String, val artist: String, val album: String, val albumArtist: String,
        val year: Int, val track: Int, val durationMs: Long, val size: Long, val modified: Long, val container: String,
    ) {
        /** Playable URI (MediaPlayer, ExoPlayer, MediaExtractor, MediaMetadataRetriever). */
        val uri: Uri get() = BASE.buildUpon().appendPath("stream").appendPath(name).build()
    }

    fun isAvailable(ctx: Context) = Build.VERSION.SDK_INT >= 26 && ctx.packageManager.resolveContentProvider(AUTHORITY, 0) != null

    fun isJslw(uri: Uri) = uri.authority == AUTHORITY

    /** Library files of one kind: "audio" or "video". */
    fun list(ctx: Context, kind: String): List<Item> {
        if (!isAvailable(ctx)) return emptyList()
        return try {
            ctx.contentResolver.query(BASE.buildUpon().appendPath(kind).build(), null, null, null, null)?.use { c ->
                fun s(col: String) = c.getString(c.getColumnIndexOrThrow(col)) ?: ""
                fun l(col: String) = c.getLong(c.getColumnIndexOrThrow(col))
                buildList { while (c.moveToNext()) add(Item(s("name"), s("kind"), s("title"), s("artist"), s("album"), s("albumArtist"),
                    l("year").toInt(), l("track").toInt(), l("durationMs"), l("size"), l("modified"), s("container"))) }
            }.orEmpty()
        } catch (_: Exception) { emptyList() }
    }

    /** Cover image bytes stored inside the .jslw (in memory). */
    fun cover(ctx: Context, uri: Uri): ByteArray? = try {
        ctx.contentResolver.call(BASE, "cover", uri.lastPathSegment, null)?.getByteArray("jpeg")
    } catch (_: Exception) { null }
}
