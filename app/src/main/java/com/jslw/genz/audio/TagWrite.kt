/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/**
 * Writes tags and cover art into FLAC and Ogg (Opus / Vorbis) files – the formats YouTube downloaders and lossless
 * rips use – alongside TagIO's MP3 writer. Other comments in the file (lyrics, loudness, YouTube description …)
 * are kept. The new file is built in the app's cache first and only then written over the original, so a failure
 * never leaves a half-written song.
 */
object TagWrite {
    val FORMATS = setOf("mp3", "flac", "ogg", "opus", "oga")

    class Fields(
        val title: String, val artist: String, val album: String, val albumArtist: String,
        val genre: String, val year: String, val track: String,
    ) {
        fun vorbis(): LinkedHashMap<String, String> = linkedMapOf(
            "TITLE" to title, "ARTIST" to artist, "ALBUM" to album, "ALBUMARTIST" to albumArtist,
            "GENRE" to genre, "DATE" to year, "TRACKNUMBER" to track,
        )
    }

    /** Writes into [uri] (format from [ext]). Throws SecurityException when Android needs the user's consent. */
    fun write(ctx: Context, uri: Uri, ext: String, f: Fields, newPicture: ByteArray?): Boolean = when (ext) {
        "mp3" -> TagIO.writeMp3(ctx, uri, f.title, f.artist, f.album, f.albumArtist, f.genre, f.year, f.track, newPicture)
        "flac" -> rewrite(ctx, uri) { src, out -> writeFlac(src, out, f, newPicture) }
        "ogg", "opus", "oga" -> rewrite(ctx, uri) { src, out -> writeOgg(src, out, f, newPicture) }
        else -> false
    }

    private fun rewrite(ctx: Context, uri: Uri, build: (AudioFile, OutputStream) -> Boolean): Boolean {
        val tmp = File(ctx.cacheDir, "tagwrite.tmp")
        val ok = AudioFile.open(ctx, uri)?.use { src -> tmp.outputStream().buffered().use { build(src, it) } } ?: false
        if (!ok) { tmp.delete(); return false }
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: run { tmp.delete(); return false }
        out.use { o -> tmp.inputStream().use { it.copyTo(o) } }
        tmp.delete()
        return true
    }

    // ------------------------------------------------------------------ shared: Vorbis comments + FLAC picture
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun rdLe32(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun mimeOf(img: ByteArray) = when {
        img.size > 3 && img[0] == 0x89.toByte() && img[1] == 'P'.code.toByte() -> "image/png"
        img.size > 2 && img[0] == 'G'.code.toByte() && img[1] == 'I'.code.toByte() -> "image/gif"
        img.size > 11 && img[8] == 'W'.code.toByte() && img[9] == 'E'.code.toByte() -> "image/webp"
        else -> "image/jpeg"
    }

    /** FLAC PICTURE block body (type 3 = front cover); also the base64 payload of METADATA_BLOCK_PICTURE. */
    private fun pictureBlock(img: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        val mime = mimeOf(img).toByteArray(Charsets.US_ASCII)
        o.write(be32(3)); o.write(be32(mime.size)); o.write(mime)
        o.write(be32(0))                      // description: empty
        var w = 0; var h = 0
        try {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(img, 0, img.size, opts); w = opts.outWidth.coerceAtLeast(0); h = opts.outHeight.coerceAtLeast(0)
        } catch (_: Throwable) {}
        o.write(be32(w)); o.write(be32(h)); o.write(be32(24)); o.write(be32(0))
        o.write(be32(img.size)); o.write(img)
        return o.toByteArray()
    }

    /** Parses a Vorbis comment body (vendor + list) starting at [p]; returns vendor and the comments in order. */
    private fun parseComments(b: ByteArray, start: Int): Pair<String, MutableList<String>>? {
        var p = start
        if (p + 4 > b.size) return null
        val vl = rdLe32(b, p); p += 4
        if (vl < 0 || p + vl > b.size) return null
        val vendor = String(b, p, vl, Charsets.UTF_8); p += vl
        if (p + 4 > b.size) return null
        val n = rdLe32(b, p); p += 4
        val list = ArrayList<String>()
        for (i in 0 until n) {
            if (p + 4 > b.size) break
            val l = rdLe32(b, p); p += 4
            if (l < 0 || p + l > b.size) break
            list += String(b, p, l, Charsets.UTF_8); p += l
        }
        return vendor to list
    }

    /** New comment list: our fields replace theirs (empty = removed); everything else is kept. */
    private fun mergeComments(old: List<String>, f: Fields, newPicture: ByteArray?, pictureInComments: Boolean): List<String> {
        val ours = f.vorbis()
        val replaced = ours.keys + if (newPicture != null && pictureInComments) setOf("METADATA_BLOCK_PICTURE", "COVERART") else emptySet()
        val out = old.filter { c -> val k = c.substringBefore('=').uppercase(); k !in replaced }.toMutableList()
        for ((k, v) in ours) if (v.isNotBlank()) out += "$k=$v"
        if (newPicture != null && pictureInComments)
            out += "METADATA_BLOCK_PICTURE=" + android.util.Base64.encodeToString(pictureBlock(newPicture), android.util.Base64.NO_WRAP)
        return out
    }

    private fun commentBody(vendor: String, list: List<String>): ByteArray {
        val o = ByteArrayOutputStream()
        val v = vendor.toByteArray(Charsets.UTF_8)
        o.write(le32(v.size)); o.write(v); o.write(le32(list.size))
        for (c in list) { val b = c.toByteArray(Charsets.UTF_8); o.write(le32(b.size)); o.write(b) }
        return o.toByteArray()
    }

    // ------------------------------------------------------------------ FLAC
    private fun writeFlac(src: AudioFile, out: OutputStream, f: Fields, newPicture: ByteArray?): Boolean {
        var pos = 0L
        if (src.ascii(0, 3) == "ID3") pos = 10L + run { val b = src.read(6, 4); ((b[0].toInt() and 0x7F) shl 21) or ((b[1].toInt() and 0x7F) shl 14) or ((b[2].toInt() and 0x7F) shl 7) or (b[3].toInt() and 0x7F) }
        if (src.ascii(pos, 4) != "fLaC") return false
        pos += 4
        val keep = ArrayList<Pair<Int, ByteArray>>()
        var vendor = "JSLW GEN-Z"; var comments: MutableList<String> = ArrayList()
        var last = false
        while (!last) {
            val h = src.read(pos, 4)
            if (h.size < 4) return false
            last = h[0].toInt() and 0x80 != 0
            val type = h[0].toInt() and 0x7F
            val len = ((h[1].toInt() and 0xFF) shl 16) or ((h[2].toInt() and 0xFF) shl 8) or (h[3].toInt() and 0xFF)
            val body = src.read(pos + 4, len)
            if (body.size < len) return false
            when (type) {
                4 -> parseComments(body, 0)?.let { (v, l) -> vendor = v; comments = l }
                1 -> {}                                        // padding: rebuilt below
                6 -> if (newPicture == null) keep += type to body // old cover kept unless replaced
                else -> keep += type to body
            }
            pos += 4 + len
        }
        if (keep.isEmpty() || keep[0].first != 0) return false // STREAMINFO must come first
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        blocks += keep[0]
        blocks += 4 to commentBody(vendor, mergeComments(comments, f, newPicture, pictureInComments = false))
        if (newPicture != null) blocks += 6 to pictureBlock(newPicture)
        blocks.addAll(keep.drop(1))
        blocks += 1 to ByteArray(4096)                        // padding for quick edits later
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        blocks.forEachIndexed { i, (t, b) ->
            if (b.size >= 1 shl 24) return false
            val lastFlag = if (i == blocks.size - 1) 0x80 else 0
            out.write(byteArrayOf((lastFlag or t).toByte(), (b.size ushr 16).toByte(), (b.size ushr 8).toByte(), b.size.toByte()))
            out.write(b)
        }
        copyRange(src, pos, src.size - pos, out)
        return true
    }

    // ------------------------------------------------------------------ Ogg (Opus / Vorbis)
    private val CRC = IntArray(256).also { t ->
        for (i in 0 until 256) {
            var r = i shl 24
            for (k in 0 until 8) r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1
            t[i] = r
        }
    }
    private fun oggCrc(page: ByteArray): Int {
        var c = 0
        for (b in page) c = (c shl 8) xor CRC[((c ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
        return c
    }

    private class Page(val headerType: Int, val granule: Long, val serial: Int, var seq: Int, val laces: ByteArray, val data: ByteArray)

    private fun readPage(src: AudioFile, pos: Long): Page? {
        val h = src.read(pos, 27)
        if (h.size < 27 || String(h, 0, 4, Charsets.ISO_8859_1) != "OggS") return null
        val n = h[26].toInt() and 0xFF
        val laces = src.read(pos + 27, n)
        var total = 0; for (l in laces) total += l.toInt() and 0xFF
        val data = src.read(pos + 27 + n, total)
        if (laces.size < n || data.size < total) return null
        var g = 0L; for (i in 0 until 8) g = g or ((h[6 + i].toLong() and 0xFF) shl (8 * i))
        return Page(h[5].toInt() and 0xFF, g, rdLe32(h, 14), rdLe32(h, 18), laces, data)
    }

    private fun pageBytes(p: Page): ByteArray {
        val o = ByteArrayOutputStream(27 + p.laces.size + p.data.size)
        o.write("OggS".toByteArray(Charsets.ISO_8859_1)); o.write(0); o.write(p.headerType)
        for (i in 0 until 8) o.write((p.granule ushr (8 * i)).toInt() and 0xFF)
        o.write(le32(p.serial)); o.write(le32(p.seq)); o.write(le32(0))
        o.write(p.laces.size); o.write(p.laces); o.write(p.data)
        val b = o.toByteArray()
        val crc = oggCrc(b)
        b[22] = crc.toByte(); b[23] = (crc ushr 8).toByte(); b[24] = (crc ushr 16).toByte(); b[25] = (crc ushr 24).toByte()
        return b
    }

    /** Pages for header packets (granule 0). The first packet sits alone on page 0 and the last one ends its
     *  page, as Opus (RFC 7845) and Vorbis require; a page holds at most 255 lacing values. */
    private fun headerPages(packets: List<ByteArray>, serial: Int, firstSeq: Int, bos: Boolean): List<Page> {
        val pages = ArrayList<Page>()
        var seq = firstSeq
        val laces = ArrayList<Byte>(); val data = ByteArrayOutputStream()
        var pageStartsMidPacket = false; var first = bos
        fun flush() {
            if (laces.isEmpty()) return
            val type = (if (pageStartsMidPacket) 1 else 0) or (if (first) 2 else 0)
            pages += Page(type, 0L, serial, seq++, laces.toByteArray(), data.toByteArray())
            laces.clear(); data.reset(); first = false
        }
        for ((pi, pkt) in packets.withIndex()) {
            var off = 0
            while (true) {
                if (laces.size == 255) { flush(); pageStartsMidPacket = off > 0 }
                if (laces.isEmpty() && off == 0) pageStartsMidPacket = false
                val n = minOf(255, pkt.size - off)
                laces += n.toByte(); data.write(pkt, off, n); off += n
                if (n < 255) break
            }
            if (pi == 0) flush()
        }
        flush()
        return pages
    }

    private fun writeOgg(src: AudioFile, out: OutputStream, f: Fields, newPicture: ByteArray?): Boolean {
        // 1) collect the header packets of the (single) logical stream
        var pos = 0L
        val packets = ArrayList<ByteArray>()
        val cur = ByteArrayOutputStream()
        var serial = 0
        var headerCount = 2
        var pageCount = 0
        while (packets.size < headerCount) {
            val p = readPage(src, pos) ?: return false
            if (pageCount == 0) serial = p.serial else if (p.serial != serial) return false   // multiplexed: not supported
            var off = 0
            for (l in p.laces) {
                val n = l.toInt() and 0xFF
                cur.write(p.data, off, n); off += n
                if (n < 255) {
                    packets += cur.toByteArray(); cur.reset()
                    if (packets.size == 1) headerCount = if (packets[0].size >= 7 && packets[0][0].toInt() == 1 &&
                        String(packets[0], 1, 6, Charsets.ISO_8859_1) == "vorbis") 3 else 2
                }
            }
            // the header packets must end exactly at a page boundary (they do in valid files)
            if (packets.size > headerCount || (packets.size == headerCount && off != p.data.size)) return false
            pos += 27 + p.laces.size + p.data.size
            pageCount++
        }
        val head = packets[0]
        val opus = head.size >= 8 && String(head, 0, 8, Charsets.ISO_8859_1) == "OpusHead"
        val tagsPkt = packets[1]
        val prefix = when {
            opus && tagsPkt.size >= 8 && String(tagsPkt, 0, 8, Charsets.ISO_8859_1) == "OpusTags" -> 8
            !opus && tagsPkt.size >= 7 && tagsPkt[0].toInt() == 3 && String(tagsPkt, 1, 6, Charsets.ISO_8859_1) == "vorbis" -> 7
            else -> return false
        }
        val (vendor, old) = parseComments(tagsPkt, prefix) ?: return false
        val newTags = ByteArrayOutputStream()
        newTags.write(tagsPkt, 0, prefix)
        newTags.write(commentBody(vendor, mergeComments(old, f, newPicture, pictureInComments = true)))
        if (!opus) newTags.write(1)                           // Vorbis comment header ends with a framing bit
        // 2) write the new header pages, then every following page with its sequence number moved on
        val hdr = headerPages(listOf(head, newTags.toByteArray()) + packets.drop(2), serial, 0, bos = true)
        for (p in hdr) out.write(pageBytes(p))
        val shift = hdr.size - pageCount
        while (pos < src.size) {
            val p = readPage(src, pos) ?: break
            pos += 27 + p.laces.size + p.data.size
            if (p.serial == serial) p.seq += shift
            out.write(pageBytes(p))
        }
        return true
    }

    private fun copyRange(src: AudioFile, start: Long, len: Long, out: OutputStream) {
        var p = start; val end = start + len
        while (p < end) {
            val n = minOf(1L shl 20, end - p).toInt()
            val b = src.read(p, n)
            if (b.isEmpty()) break
            out.write(b); p += b.size
        }
    }
}
