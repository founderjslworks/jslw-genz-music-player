package com.jslw.genz.util

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.TransitionDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import com.jslw.genz.R
import com.jslw.genz.audio.TagIO
import com.jslw.genz.model.Song
import com.jslw.genz.skin.SkinManager
import com.jslw.genz.skin.SkinPainter
import java.io.File
import java.util.concurrent.Executors

/**
 * Album art loading with a memory cache. Order: user's custom cover → embedded/MediaStore art → our own
 * tag parser (DSD/AIFF/FLAC) → placeholder. Bitmaps are downsampled to the requested size.
 */
object ArtLoader {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.rowBytes * value.height
    }
    private val missing = HashSet<String>()
    private val exec = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    // songs without a real album get their own entry, so each can show its own (online) cover
    private fun key(song: Song, size: Int) =
        "${song.albumId}:${song.id.takeIf { it < 0 || OnlineArt.ownCover(song) || it in songCovers } ?: 0}:$size"

    /** Songs that have a cover of their own (covers/s<id>.jpg), so songs sharing an album id never swap pictures. */
    private val songCovers: MutableSet<Long> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())
    @Volatile private var primed = false
    private fun prime(ctx: Context) {
        if (primed) return
        primed = true
        File(ctx.filesDir, "covers").list()?.forEach { n ->
            if (n.startsWith("s") && n.endsWith(".jpg")) n.substring(1, n.length - 4).toLongOrNull()?.let { songCovers += it }
        }
    }
    private fun songCoverFile(ctx: Context, song: Song) = File(File(ctx.filesDir, "covers").apply { mkdirs() }, "s${song.id}.jpg")

    /** Saves a cover for this one song only and shows it everywhere. Pass null to remove it. */
    fun setSongCover(ctx: Context, song: Song, bytes: ByteArray?) {
        prime(ctx)
        val f = songCoverFile(ctx, song)
        if (bytes != null) { f.writeBytes(bytes); songCovers += song.id } else { f.delete(); songCovers -= song.id }
        invalidate(song.albumId)
    }

    /** Bumped whenever a downloaded cover arrives, so open screens can redraw. */
    @Volatile var version = 0; private set

    private fun onlineArrived(song: Song) {
        invalidate(song.albumId)
        version++
        com.jslw.genz.data.Library.notifyListeners()
        com.jslw.genz.playback.Player.dispatch()
    }

    fun customCoverFile(ctx: Context, albumId: Long) = File(File(ctx.filesDir, "covers").apply { mkdirs() }, "$albumId.jpg")

    /** The song's own cover when it has no real album (singles, "Unknown album"), otherwise its album's. */
    fun customCoverFile(ctx: Context, song: Song): File {
        prime(ctx)
        return if (song.id in songCovers || OnlineArt.ownCover(song)) songCoverFile(ctx, song)
        else customCoverFile(ctx, song.albumId)
    }

    /** Forget every decoded picture (e.g. the album-art source changed). */
    // Invalidation generations: a decode that started before an invalidate must not put the old picture back.
    private val gens = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    @Volatile private var allGen = 0
    private fun gen(song: Song) = allGen * 31 + (gens[song.albumId] ?: 0)

    fun clearMemory() { allGen++; cache.evictAll(); synchronized(missing) { missing.clear() }; version++ }

    fun invalidate(albumId: Long) {
        gens.merge(albumId, 1) { a, b -> a + b }
        val snapshot = cache.snapshot().keys.filter { it.startsWith("$albumId:") }
        snapshot.forEach { cache.remove(it) }
        synchronized(missing) { missing.removeAll { it.startsWith("$albumId:") } }
        version++   // open screens redraw the new picture straight away
    }

    /** Loads into an ImageView with a soft cross-fade. */
    fun load(iv: ImageView, song: Song?, sizePx: Int, large: Boolean = false, onLoaded: ((Bitmap?) -> Unit)? = null) {
        iv.setTag(R.id.tag_art, song?.id)
        prime(iv.context)
        if (song == null) { placeholder(iv, large); onLoaded?.invoke(null); return }
        val k = key(song, sizePx)
        cache.get(k)?.let { setBitmap(iv, it, false); onLoaded?.invoke(it); return }
        if (synchronized(missing) { k in missing }) { placeholder(iv, large); onLoaded?.invoke(null); return }
        placeholder(iv, large)
        val ctx = iv.context.applicationContext
        val g0 = gen(song)
        exec.execute {
            val bmp = loadSync(ctx, song, sizePx)
            main.post {
                if (iv.getTag(R.id.tag_art) != song.id) return@post
                // the cover changed while this was loading: load the new one instead
                if (gen(song) != g0) { load(iv, song, sizePx, large, onLoaded); return@post }
                if (bmp != null) setBitmap(iv, bmp, true) else placeholder(iv, large)
                onLoaded?.invoke(bmp)
            }
        }
    }

    private fun setBitmap(iv: ImageView, bmp: Bitmap, fade: Boolean) {
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.setBackgroundColor(0)
        androidx.core.widget.ImageViewCompat.setImageTintList(iv, null)
        if (fade) {
            val td = TransitionDrawable(arrayOf(ColorDrawable(0), BitmapDrawable(iv.resources, bmp)))
            td.isCrossFadeEnabled = true
            iv.setImageDrawable(td)
            td.startTransition(220)
        } else iv.setImageBitmap(bmp)
    }

    fun placeholder(iv: ImageView, large: Boolean) {
        val s = SkinManager.current
        iv.scaleType = ImageView.ScaleType.CENTER
        iv.setBackgroundColor(androidx.core.graphics.ColorUtils.compositeColors(SkinPainter.withAlpha(s.accent, 0x30), s.surface))
        iv.setImageResource(if (large) R.drawable.ic_note_large else R.drawable.ic_note)
        androidx.core.widget.ImageViewCompat.setImageTintList(iv, android.content.res.ColorStateList.valueOf(s.accent))
    }

    /** Synchronous load – call from a background thread. */
    fun loadSync(ctx: Context, song: Song, sizePx: Int): Bitmap? {
        prime(ctx)
        val k = key(song, sizePx)
        cache.get(k)?.let { return it }
        val g0 = gen(song)
        val bmp = try { decode(ctx, song, sizePx) } catch (e: Throwable) { null }
        if (gen(song) != g0) return loadSync(ctx, song, sizePx) // invalidated meanwhile – decode again
        if (bmp != null) cache.put(k, bmp) else synchronized(missing) { missing += k }
        return bmp
    }

    private fun decode(ctx: Context, song: Song, size: Int): Bitmap? {
        customCoverFile(ctx, song).takeIf { it.exists() }?.let { f ->
            return decodeBytes(f.readBytes(), size)
        }
        // high-quality cover downloaded earlier (Settings › Album art online)
        if (OnlineArt.enabled) OnlineArt.file(ctx, song).takeIf { it.exists() }?.let { f ->
            decodeBytes(f.readBytes(), size)?.let { return it }
        }
        if (OnlineArt.preferOnline) OnlineArt.request(ctx, song) { onlineArrived(song) }
        val local = decodeLocal(ctx, song, size)
        if (local == null && OnlineArt.enabled) OnlineArt.request(ctx, song) { onlineArrived(song) }
        return local
    }

    /** True when the song has a picture of its own (custom cover, embedded art or the phone's album art). */
    fun hasArt(ctx: Context, song: Song): Boolean =
        customCoverFile(ctx, song).exists() || (try { decodeLocal(ctx, song, 48) } catch (_: Throwable) { null }) != null

    private fun decodeLocal(ctx: Context, song: Song, size: Int): Bitmap? {
        if (song.isAirGrab)
            return com.jslw.genz.jslw.JslwLink.cover(ctx, song.uri)?.let { decodeBytes(it, size) }
        // .jslw: the cover comes from the JSLW library in memory and is never cached to disk
        if (song.isJslw) return (com.jslw.media.format.android.JslwAndroid.cover(ctx, song.uri)
            ?: TagIO.embeddedPicture(ctx, song.uri, song.tagExt))?.let { decodeBytes(it, size) }
        if (song.id > 0) {
            if (Build.VERSION.SDK_INT >= 29) {
                try { return ctx.contentResolver.loadThumbnail(song.uri, Size(size, size), null) } catch (_: Exception) {}
            } else {
                try {
                    val albumArt = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), song.albumId)
                    ctx.contentResolver.openInputStream(albumArt)?.use { return decodeBytes(it.readBytes(), size) }
                } catch (_: Exception) {}
            }
        }
        if (!song.needsPcmEngine) {
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(ctx, song.uri)
                val pic = r.embeddedPicture
                r.release()
                if (pic != null) return decodeBytes(pic, size)
            } catch (_: Exception) {}
        }
        return TagIO.embeddedPicture(ctx, song.uri, song.tagExt)?.let { decodeBytes(it, size) }
    }

    fun decodeBytes(b: ByteArray, size: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= size && o.outHeight / (sample * 2) >= size) sample *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Mirror image fading to transparent – the classic album-carousel reflection. */
    fun reflection(src: Bitmap, heightFraction: Float = 0.35f): Bitmap {
        val w = src.width
        val h = (src.height * heightFraction).toInt().coerceAtLeast(1)
        val m = Matrix().apply { preScale(1f, -1f) }
        val flipped = Bitmap.createBitmap(src, 0, src.height - h, w, h, m, false)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(flipped, 0f, 0f, null)
        val p = Paint()
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        if (flipped != src) flipped.recycle()
        return out
    }
}
