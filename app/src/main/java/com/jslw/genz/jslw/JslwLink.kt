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

    /**
     * Opens a seekable [android.media.MediaDataSource] backed by a retained [android.content.ContentProviderClient]
     * so Android/OEM background freezers cannot suspend AIr grab mid-song while GEN-Z streams from it.
     */
    @androidx.annotation.RequiresApi(26)
    fun openDataSource(ctx: Context, uri: Uri): android.media.MediaDataSource? {
        val client = ctx.contentResolver.acquireContentProviderClient(AUTHORITY) ?: return null
        val pfd = try {
            client.openFile(uri, "r")
        } catch (_: Throwable) {
            try { client.close() } catch (_: Throwable) {}
            return null
        } ?: run {
            try { client.close() } catch (_: Throwable) {}
            return null
        }
        val total = pfd.statSize
        if (total <= 0L) {
            try { pfd.close() } catch (_: Throwable) {}
            try { client.close() } catch (_: Throwable) {}
            return null
        }
        return object : android.media.MediaDataSource() {
            private var closed = false
            override fun getSize(): Long = total

            @Synchronized
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (closed || position < 0L || position >= total) return -1
                if (size == 0) return 0
                val want = minOf(size.toLong(), total - position).toInt()
                var done = 0
                while (done < want) {
                    val n = try {
                        android.system.Os.pread(pfd.fileDescriptor, buffer, offset + done, want - done, position + done)
                    } catch (e: Exception) {
                        if (done > 0) return done
                        throw java.io.IOException("AIr grab stream read failed at $position", e)
                    }
                    if (n <= 0) break
                    done += n
                }
                return if (done > 0) done else -1
            }

            @Synchronized
            override fun close() {
                if (closed) return
                closed = true
                try { pfd.close() } catch (_: Throwable) {}
                try { client.close() } catch (_: Throwable) {}
            }
        }
    }

    @androidx.annotation.RequiresApi(26)
    fun setSource(ex: android.media.MediaExtractor, ctx: Context, uri: Uri) {
        val ds = openDataSource(ctx, uri)
        if (ds != null) ex.setDataSource(ds) else ex.setDataSource(ctx, uri, null)
    }

    @androidx.annotation.RequiresApi(26)
    fun setSource(mp: android.media.MediaPlayer, ctx: Context, uri: Uri) {
        val ds = openDataSource(ctx, uri)
        if (ds != null) mp.setDataSource(ds) else mp.setDataSource(ctx, uri)
    }
}
