package com.jslw.genz.audio

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Random-access reader over any content:// or file:// audio URI. For a JSLW secure song (.jslw) it reads the song
 * inside – decrypted in memory by the JSLW library, block by block – so every tag, cover, lyrics and YouTube reader in
 * GEN-Z works on protected songs too. Nothing plain is written anywhere.
 */
class AudioFile private constructor(private val src: Source) : Closeable {
    private interface Source : Closeable { val size: Long; fun readAt(pos: Long, dst: ByteArray, off: Int, len: Int): Int }

    private class FileSource(private val pfd: ParcelFileDescriptor) : Source {
        private val stream = FileInputStream(pfd.fileDescriptor)
        private val ch: FileChannel = stream.channel
        override val size: Long = try { ch.size() } catch (e: Exception) { pfd.statSize }
        override fun readAt(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
            val bb = ByteBuffer.wrap(dst, off, len); var p = pos; var total = 0
            while (bb.hasRemaining()) { val r = ch.read(bb, p); if (r <= 0) break; p += r; total += r }
            return total
        }
        override fun close() { try { stream.close() } catch (_: Exception) {}; try { pfd.close() } catch (_: Exception) {} }
    }

    private class JslwSource(private val r: com.jslw.media.format.JslwReader) : Source {
        override val size: Long get() = r.length
        override fun readAt(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
            var p = pos; var o = off; var left = len; var total = 0
            while (left > 0 && p < r.length) { val n = r.read(p, dst, o, left); if (n <= 0) break; p += n; o += n; left -= n; total += n }
            return total
        }
        override fun close() = try { r.close() } catch (_: Exception) {}
    }

    @androidx.annotation.RequiresApi(23)
    private class DataSource(private val ds: android.media.MediaDataSource) : Source {
        override val size: Long = try { ds.size } catch (_: Exception) { -1L }
        override fun readAt(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
            var p = pos; var o = off; var left = len; var total = 0
            while (left > 0) { val n = ds.readAt(p, dst, o, left); if (n <= 0) break; p += n; o += n; left -= n; total += n }
            return total
        }
        override fun close() = try { ds.close() } catch (_: Exception) {}
    }

    val size: Long get() = src.size

    fun read(pos: Long, len: Int): ByteArray {
        val avail = if (size > 0) (size - pos).coerceAtLeast(0L) else len.toLong()
        val n = minOf(len.toLong(), avail).toInt()
        val buf = ByteArray(n)
        val got = src.readAt(pos, buf, 0, n)
        return if (got == n) buf else buf.copyOf(got.coerceAtLeast(0))
    }

    /** Reads into [dst] from [pos]; returns bytes read (may be short at EOF). */
    fun readInto(pos: Long, dst: ByteArray, off: Int, len: Int): Int = src.readAt(pos, dst, off, len)

    fun ascii(pos: Long, len: Int): String = String(read(pos, len), Charsets.ISO_8859_1)

    fun beInt(pos: Long): Int = ByteBuffer.wrap(read(pos, 4)).order(ByteOrder.BIG_ENDIAN).int
    fun leInt(pos: Long): Int = ByteBuffer.wrap(read(pos, 4)).order(ByteOrder.LITTLE_ENDIAN).int
    fun beLong(pos: Long): Long = ByteBuffer.wrap(read(pos, 8)).order(ByteOrder.BIG_ENDIAN).long
    fun leLong(pos: Long): Long = ByteBuffer.wrap(read(pos, 8)).order(ByteOrder.LITTLE_ENDIAN).long
    fun beShort(pos: Long): Int = ByteBuffer.wrap(read(pos, 2)).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF
    fun leShort(pos: Long): Int = ByteBuffer.wrap(read(pos, 2)).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF

    override fun close() = src.close()

    companion object {
        fun open(ctx: Context, uri: Uri): AudioFile? = try {
            // a .jslw song is read from the inside; without a key it stays the sealed file (shown as locked)
            (if (com.jslw.genz.jslw.JslwLink.isJslw(uri) && android.os.Build.VERSION.SDK_INT >= 26)
                com.jslw.genz.jslw.JslwLink.openDataSource(ctx, uri)?.let { AudioFile(DataSource(it)) }
            else if (isJslw(ctx, uri)) try { AudioFile(JslwSource(com.jslw.media.format.android.JslwAndroid.open(ctx, uri))) } catch (_: Exception) { null }
            else null)
                ?: ctx.contentResolver.openFileDescriptor(uri, "r")?.let { AudioFile(FileSource(it)) }
        } catch (e: Exception) {
            null
        }

        private fun isJslw(ctx: Context, uri: Uri): Boolean =
            !com.jslw.genz.jslw.JslwLink.isJslw(uri) && (
                com.jslw.media.format.android.JslwAndroid.isJslw(uri.lastPathSegment) ||
                    com.jslw.genz.data.Library.songs.any { it.isJslw && it.uri == uri } ||
                    (try { ctx.contentResolver.getType(uri) } catch (_: Exception) { null }) == com.jslw.media.format.android.JslwAndroid.MIME
            )
    }
}
