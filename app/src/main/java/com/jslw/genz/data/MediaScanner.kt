package com.jslw.genz.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.jslw.genz.audio.AudioFile
import com.jslw.genz.audio.Formats
import com.jslw.genz.audio.TagIO
import com.jslw.genz.model.Song
import java.io.File

/** Reads the device's music: MediaStore (all Android versions) + optional extra folders for DSD/AIFF. */
object MediaScanner {

    fun queryMediaStore(ctx: Context): List<Song> {
        val out = ArrayList<Song>()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val proj = arrayListOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DISPLAY_NAME,
        )
        val modern = Build.VERSION.SDK_INT >= 30
        if (modern) {
            proj += "genre"
            proj += "album_artist"
        }
        if (Build.VERSION.SDK_INT >= 29) proj += "relative_path"

        val genres = if (modern) emptyMap() else legacyGenres(ctx)

        try {
            ctx.contentResolver.query(
                uri, proj.toTypedArray(),
                // every audio file except ringtones, notification and alarm sounds: songs from downloaders often aren't
                // flagged as "music" by Android (saved in Download, Documents or an app's folder) and were being missed
                "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE '%.opus' OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE '%.ogg' OR " +
                    "(${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND ${MediaStore.Audio.Media.IS_ALARM} = 0" +
                    (if (Build.VERSION.SDK_INT >= 31) " AND ${MediaStore.Audio.Media.IS_RECORDING} = 0" else "") + "))",
                null, null
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iTrack = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                val iYear = c.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
                val iData = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val iMime = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val iGenre = if (modern) c.getColumnIndex("genre") else -1
                val iAlbumArtist = if (modern) c.getColumnIndex("album_artist") else -1
                val iRel = c.getColumnIndex("relative_path")
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: ""
                    var path = c.getString(iData) ?: ""
                    if (path.isEmpty()) path = (if (iRel >= 0) c.getString(iRel) ?: "" else "") + name
                    val folder = path.substringBeforeLast('/', "")
                    out += Song(
                        id = id,
                        title = c.getString(iTitle)?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.'),
                        artist = clean(c.getString(iArtist)),
                        album = c.getString(iAlbum)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: folder.substringAfterLast('/'),
                        albumId = c.getLong(iAlbumId),
                        albumArtist = if (iAlbumArtist >= 0) c.getString(iAlbumArtist) ?: "" else "",
                        genre = if (iGenre >= 0) TagIO.cleanGenre(c.getString(iGenre) ?: "") else genres[id] ?: "",
                        year = c.getInt(iYear),
                        track = c.getInt(iTrack),
                        duration = c.getLong(iDur),
                        path = path,
                        folder = folder,
                        dateAdded = c.getLong(iAdded),
                        mime = c.getString(iMime) ?: "",
                        size = c.getLong(iSize),
                        uri = ContentUris.withAppendedId(uri, id),
                    )
                }
            }
        } catch (e: SecurityException) {
            // permission not granted yet
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return out
    }

    private fun clean(a: String?): String = if (a.isNullOrBlank() || a == "<unknown>") Song.UNKNOWN else a

    /** Before Android 11 genres live in a separate table. */
    private fun legacyGenres(ctx: Context): Map<Long, String> {
        val map = HashMap<Long, String>()
        try {
            ctx.contentResolver.query(
                MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME), null, null, null
            )?.use { g ->
                while (g.moveToNext()) {
                    val gid = g.getLong(0)
                    val name = TagIO.cleanGenre(g.getString(1) ?: continue)
                    ctx.contentResolver.query(
                        MediaStore.Audio.Genres.Members.getContentUri("external", gid),
                        arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null
                    )?.use { m ->
                        while (m.moveToNext()) map[m.getLong(0)] = name
                    }
                }
            }
        } catch (_: Exception) {}
        return map
    }

    // ---------------------------------------------------------------- Opus on older Android
    /**
     * Android 9 and older don't know the ".opus" extension: such files are indexed only as plain files, so they
     * never show up as music. Find them in MediaStore's file table and read them ourselves (Android 5+ decodes
     * Ogg Opus natively).
     */
    fun unindexedOpus(ctx: Context, known: List<Song>): List<Song> {
        if (Build.VERSION.SDK_INT < 21 || Build.VERSION.SDK_INT >= 30) return emptyList()
        val knownPaths = known.mapTo(HashSet()) { it.path.lowercase() }
        val files = MediaStore.Files.getContentUri("external")
        val found = ArrayList<Found>()
        try {
            ctx.contentResolver.query(
                files,
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.DATE_MODIFIED),
                "${MediaStore.Files.FileColumns.DATA} LIKE '%.opus' AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} != ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}",
                null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(1) ?: continue
                    if (path.lowercase() in knownPaths || !File(path).canRead()) continue
                    found += Found(ContentUris.withAppendedId(files, c.getLong(0)), path.substringAfterLast('/'), c.getLong(2),
                        path.substringBeforeLast('/', ""), c.getLong(3))
                }
            }
        } catch (_: Exception) {}
        return found.mapNotNull { x -> try { songFromFile(ctx, x) } catch (_: Exception) { null } }
    }

    /**
     * .jslw files: Android doesn't index them as music. GEN-Z sees the ones it protected itself (Android 10+ shows an
     * app its own files) and, up to Android 10, every .jslw on the phone. AIr grab's folder can be added as a music folder.
     */
    fun jslwFiles(ctx: Context, known: List<Song>): List<Song> {
        val knownNames = known.mapTo(HashSet()) { it.path.substringAfterLast('/').lowercase() + "|" + it.size }
        val files = MediaStore.Files.getContentUri("external")
        val found = ArrayList<Found>()
        try {
            val cols = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DISPLAY_NAME, MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                if (Build.VERSION.SDK_INT >= 29) MediaStore.Files.FileColumns.RELATIVE_PATH else MediaStore.Files.FileColumns.DATA)
            ctx.contentResolver.query(files, cols, "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE '%.jslw'", null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if ((name.lowercase() + "|" + c.getLong(2)) in knownNames) continue
                    val where = c.getString(4) ?: ""
                    val dir = if (Build.VERSION.SDK_INT >= 29) "/storage/emulated/0/" + where.trimEnd('/') else where.substringBeforeLast('/', "")
                    found += Found(ContentUris.withAppendedId(files, c.getLong(0)), name, c.getLong(2), dir, c.getLong(3))
                }
            }
        } catch (_: Exception) {}
        val out = found.mapNotNull { x -> try { songFromFile(ctx, x) } catch (_: Exception) { null } }
        JslwCache.save(ctx)
        return out
    }

    /**
     * Details of JSLW secure songs, kept between launches (keyed by file, size and date) – so the library opens at
     * once instead of decrypting every protected song on each start.
     */
    private object JslwCache {
        private var map: HashMap<String, Map<String, String>>? = null
        private var dirty = false
        private fun file(ctx: Context) = java.io.File(ctx.filesDir, "jslw_songs.json")
        @Synchronized fun get(ctx: Context, key: String): Map<String, String>? {
            if (map == null) map = try {
                val o = org.json.JSONObject(file(ctx).readText())
                HashMap<String, Map<String, String>>().apply {
                    for (k in o.keys()) { val e = o.getJSONObject(k); put(k, e.keys().asSequence().associateWith { e.getString(it) }) }
                }
            } catch (_: Exception) { HashMap() }
            return map!![key]
        }
        @Synchronized fun put(key: String, v: Map<String, String>) { map?.put(key, v); dirty = true }
        @Synchronized fun save(ctx: Context) {
            if (!dirty) return
            try {
                val o = org.json.JSONObject()
                map?.forEach { (k, v) -> o.put(k, org.json.JSONObject(v)) }
                file(ctx).writeText(o.toString()); dirty = false
            } catch (_: Exception) {}
        }
    }

    // ---------------------------------------------------------------- extra folders
    private class Found(val uri: Uri, val name: String, val size: Long, val dir: String, val modified: Long)

    /** Scans user-added folders for files Android doesn't index (DSD, AIFF) or that MediaStore missed. */
    fun scanExtraFolders(ctx: Context, known: List<Song>): List<Song> {
        val folders = Prefs.extraFolders
        if (folders.isEmpty()) return emptyList()
        val knownKeys = known.mapTo(HashSet()) { it.path.substringAfterLast('/') + "|" + it.size }
        val found = ArrayList<Found>()
        for (f in folders) {
            try {
                if (f.startsWith("content://")) {
                    if (Build.VERSION.SDK_INT >= 21) walkTree(ctx, Uri.parse(f), found)
                } else walkFiles(File(f), found, 0)
            } catch (_: Exception) {}
        }
        val out = ArrayList<Song>()
        for (x in found) {
            if ((x.name + "|" + x.size) in knownKeys) continue
            songFromFile(ctx, x)?.let { out += it }
        }
        return out
    }

    /** Songs from AIr grab's library (.jslw). AIr grab streams them (decrypted in its memory); tags come from the encrypted META chunk. */
    fun jslwSongs(ctx: Context): List<Song> = com.jslw.genz.jslw.JslwLink.list(ctx, "audio").map { x ->
        val key = x.uri.toString()
        val artist = x.artist.ifBlank { Song.UNKNOWN }
        val album = x.album.ifBlank { "AIr grab" }
        Song(
            id = -(stableHash(key) and Long.MAX_VALUE) - 1,
            title = x.title, artist = artist, album = album,
            albumId = -(stableHash("album:" + album.lowercase() + "|" + x.albumArtist.ifBlank { artist }.lowercase()) and Long.MAX_VALUE) - 1,
            albumArtist = x.albumArtist, genre = "", year = x.year, track = x.track, duration = x.durationMs,
            path = "AIr grab/" + x.name, folder = "AIr grab", dateAdded = x.modified / 1000,
            mime = if (x.container.isNotBlank()) "audio/${x.container}" else "audio/*", size = x.size, uri = x.uri,
        )
    }

    /** On KitKat, the default music folder is scanned when the user enables it. */
    fun defaultMusicDir(): String = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath

    private fun walkFiles(dir: File, out: MutableList<Found>, depth: Int) {
        if (depth > 8) return
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".")) walkFiles(f, out, depth + 1)
            } else if (f.extension.lowercase() in Song.SCAN_EXT) {
                out += Found(Uri.fromFile(f), f.name, f.length(), dir.absolutePath, f.lastModified() / 1000)
            }
        }
    }

    @androidx.annotation.RequiresApi(21)
    private fun walkTree(ctx: Context, tree: Uri, out: MutableList<Found>) {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val stack = ArrayDeque<Pair<String, String>>()
        stack.addLast(rootId to rootId.substringAfter(':', rootId))
        var guard = 0
        while (stack.isNotEmpty() && guard++ < 5000) {
            val (docId, dirName) = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            ctx.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ), null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (!name.startsWith(".")) stack.addLast(id to "$dirName/$name")
                    } else if (name.substringAfterLast('.', "").lowercase() in Song.SCAN_EXT) {
                        out += Found(
                            DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3),
                            dirName, c.getLong(4) / 1000
                        )
                    }
                }
            }
        }
    }

    private fun songFromFile(ctx: Context, x: Found): Song? {
        val ext = x.name.substringAfterLast('.', "").lowercase()
        if (ext == "jslw") return jslwSong(ctx, x)
        val f = AudioFile.open(ctx, x.uri) ?: return null
        return f.use {
            val duration: Long = when (ext) {
                "dsf" -> Formats.parseDsf(f).first?.durationMs ?: return null
                "dff" -> Formats.parseDff(f).first?.durationMs ?: return null
                "aif", "aiff", "aifc" -> Formats.parseAiff(f).first?.durationMs ?: return null
                "wav" -> Formats.parseWav(f)?.durationMs ?: 0L
                "jslw" -> jslwDuration(ctx, x.uri)
                else -> durationViaRetriever(ctx, x.uri)
            }
            val tags = if (ext == "jslw") jslwTags(ctx, x.uri)
            else if (ext == "opus" || ext == "ogg") retrieverTags(ctx, x.uri)
            else try { TagIO.basicTags(f, ext) } catch (e: Exception) { emptyMap() }
            val key = x.uri.toString()
            val folderName = x.dir.substringAfterLast('/')
            val album = tags["album"] ?: folderName
            val artist = tags["artist"] ?: Song.UNKNOWN
            Song(
                id = -(stableHash(key) and Long.MAX_VALUE) - 1,
                title = tags["title"] ?: x.name.substringBeforeLast('.'),
                artist = artist,
                album = album,
                albumId = -(stableHash("album:" + album.lowercase() + "|" + (tags["albumArtist"] ?: artist).lowercase()) and Long.MAX_VALUE) - 1,
                albumArtist = tags["albumArtist"] ?: "",
                genre = tags["genre"] ?: "",
                year = tags["year"]?.toIntOrNull() ?: 0,
                track = tags["track"]?.toIntOrNull() ?: 0,
                duration = duration,
                path = x.dir + "/" + x.name,
                folder = x.dir,
                dateAdded = x.modified,
                mime = if (ext == "jslw") com.jslw.media.format.android.JslwAndroid.MIME else "audio/$ext",
                size = x.size,
                uri = x.uri,
            )
        }
    }

    /** A JSLW secure song: one open for its details and length (from the cache after the first scan). */
    private fun jslwSong(ctx: Context, x: Found): Song {
        val ck = x.uri.toString() + "|" + x.size + "|" + x.modified
        val tags = JslwCache.get(ctx, ck) ?: run {
            val t = HashMap<String, String>()
            try {
                com.jslw.media.format.android.JslwAndroid.open(ctx, x.uri).use { r ->
                    val m = com.jslw.media.format.android.JslwAndroid.meta(r)
                    m?.title?.let { t["title"] = it }; m?.artist?.let { t["artist"] = it }; m?.album?.let { t["album"] = it }
                    m?.albumArtist?.let { t["albumArtist"] = it }; m?.genre?.let { t["genre"] = it }
                    m?.year?.takeIf { it > 0 }?.let { t["year"] = it.toString() }; m?.track?.takeIf { it > 0 }?.let { t["track"] = it.toString() }
                    m?.durationMs?.takeIf { it > 0 }?.let { t["durationMs"] = it.toString() }
                }
                if (t["durationMs"] == null) jslwDuration(ctx, x.uri).takeIf { it > 0 }?.let { t["durationMs"] = it.toString() }
                JslwCache.put(ck, t)   // only what decrypted fine is remembered; a locked song is asked again next time
            } catch (_: Exception) { t["artist"] = "Locked · JSLW"; t["album"] = "JSLW secure files" }
            t
        }
        val key = x.uri.toString()
        val folderName = x.dir.substringAfterLast('/')
        val album = tags["album"] ?: folderName
        val artist = tags["artist"] ?: Song.UNKNOWN
        return Song(
            id = -(stableHash(key) and Long.MAX_VALUE) - 1,
            title = tags["title"] ?: x.name.substringBeforeLast('.'),
            artist = artist, album = album,
            albumId = -(stableHash("album:" + album.lowercase() + "|" + (tags["albumArtist"] ?: artist).lowercase()) and Long.MAX_VALUE) - 1,
            albumArtist = tags["albumArtist"] ?: "", genre = tags["genre"] ?: "",
            year = tags["year"]?.toIntOrNull() ?: 0, track = tags["track"]?.toIntOrNull() ?: 0,
            duration = tags["durationMs"]?.toLongOrNull() ?: 0L,
            path = x.dir + "/" + x.name, folder = x.dir, dateAdded = x.modified,
            mime = com.jslw.media.format.android.JslwAndroid.MIME, size = x.size, uri = x.uri,
        )
    }

    private fun retrieverTags(ctx: Context, uri: Uri): Map<String, String> = try {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val out = HashMap<String, String>()
        fun put(k: String, key: Int) { r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { out[k] = it } }
        put("title", android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
        put("artist", android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
        put("album", android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM)
        put("albumArtist", android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
        put("genre", android.media.MediaMetadataRetriever.METADATA_KEY_GENRE)
        put("year", android.media.MediaMetadataRetriever.METADATA_KEY_YEAR)
        put("track", android.media.MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
        out["track"]?.let { out["track"] = it.substringBefore('/') }
        r.release()
        out
    } catch (e: Exception) { emptyMap() }

    /** .jslw details come from the JSLW library; while no key is available the song shows as locked. */
    private fun jslwTags(ctx: Context, uri: Uri): Map<String, String> = try {
        com.jslw.media.format.android.JslwAndroid.open(ctx, uri).use { r ->
            val m = com.jslw.media.format.android.JslwAndroid.meta(r)
            HashMap<String, String>().apply {
                m?.title?.let { put("title", it) }; m?.artist?.let { put("artist", it) }; m?.album?.let { put("album", it) }
                m?.albumArtist?.let { put("albumArtist", it) }; m?.genre?.let { put("genre", it) }
                m?.year?.takeIf { it > 0 }?.let { put("year", it.toString()) }; m?.track?.takeIf { it > 0 }?.let { put("track", it.toString()) }
            }
        }
    } catch (_: Exception) { mapOf("artist" to "Locked · JSLW", "album" to "JSLW secure files") }

    private fun jslwDuration(ctx: Context, uri: Uri): Long = try {
        val r = android.media.MediaMetadataRetriever()
        com.jslw.media.format.android.JslwAndroid.setSource(r, ctx, uri)
        val d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        r.release(); d
    } catch (_: Exception) { 0L }

    private fun durationViaRetriever(ctx: Context, uri: Uri): Long = try {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        r.release()
        d
    } catch (e: Exception) { 0L }

    /** 64-bit FNV-1a, stable across runs (unlike String.hashCode collisions). */
    fun stableHash(s: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (ch in s) {
            h = h xor ch.code.toLong()
            h *= 0x100000001b3L
        }
        return h
    }
}
