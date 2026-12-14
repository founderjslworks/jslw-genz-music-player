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
     * Opens a seekable [android.media.MediaDataSource] streaming decrypted 128 KB chunks directly via
     * [android.content.ContentProviderClient.call] (no FUSE / ProxyFileDescriptor), keeping AIr grab active
     * and recovering automatically if the provider process restarts. Falls back to openFile if needed.
     */
    @androidx.annotation.RequiresApi(26)
    fun openDataSource(ctx: Context, uri: Uri): android.media.MediaDataSource? {
        val name = uri.lastPathSegment ?: return openFdDataSource(ctx, uri)
        var client = ctx.contentResolver.acquireUnstableContentProviderClient(AUTHORITY) ?: return null
        fun callStream(offset: Long, size: Int): android.os.Bundle? {
            return try {
                client.call("stream", name, android.os.Bundle().apply { putLong("offset", offset); putInt("size", size) })
            } catch (_: android.os.DeadObjectException) {
                try { client.close() } catch (_: Throwable) {}
                client = ctx.contentResolver.acquireUnstableContentProviderClient(AUTHORITY) ?: return null
                try { client.call("stream", name, android.os.Bundle().apply { putLong("offset", offset); putInt("size", size) }) } catch (_: Throwable) { null }
            } catch (_: Throwable) { null }
        }

        val first = callStream(0L, 131072) ?: run {
            try { client.close() } catch (_: Throwable) {}
            return openFdDataSource(ctx, uri)
        }
        val total = first.getLong("total", -1L)
        if (total <= 0L) {
            try { client.close() } catch (_: Throwable) {}
            return null
        }
        return object : android.media.MediaDataSource() {
            private var closed = false
            private var cachePos = 0L
            private var cacheData = first.getByteArray("data") ?: ByteArray(0)
            override fun getSize(): Long = total

            @Synchronized
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (closed || position < 0L || position >= total) return -1
                if (size == 0) return 0
                val want = minOf(size.toLong(), total - position).toInt()
                var done = 0
                while (done < want) {
                    val cur = position + done
                    if (cur < cachePos || cur >= cachePos + cacheData.size) {
                        val b = callStream(cur, 131072)
                            ?: throw java.io.IOException("AIr grab stream read failed at $cur")
                        val bytes = b.getByteArray("data") ?: ByteArray(0)
                        if (bytes.isEmpty()) break
                        cachePos = cur
                        cacheData = bytes
                    }
                    val offInCache = (cur - cachePos).toInt()
                    val n = minOf(want - done, cacheData.size - offInCache)
                    if (n <= 0) break
                    System.arraycopy(cacheData, offInCache, buffer, offset + done, n)
                    done += n
                }
                return if (done > 0) done else -1
            }

            @Synchronized
            override fun close() {
                if (closed) return
                closed = true
                cacheData = ByteArray(0)
                try { client.close() } catch (_: Throwable) {}
            }
        }
    }

    @androidx.annotation.RequiresApi(26)
    private fun openFdDataSource(ctx: Context, uri: Uri): android.media.MediaDataSource? {
        val client = ctx.contentResolver.acquireUnstableContentProviderClient(AUTHORITY) ?: return null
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
