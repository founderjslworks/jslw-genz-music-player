/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.audio

import android.content.Context
import com.jslw.genz.data.Prefs
import com.jslw.genz.model.Song
import com.jslw.media.format.android.JslwAndroid
import java.util.concurrent.ConcurrentHashMap

/** The format of the song inside a JSLW secure song (mp3, opus, m4a …), so GEN-Z's tag readers pick the right parser. */
object JslwInner {
    private val cache = ConcurrentHashMap<String, String>()
    @Volatile var app: Context? = null

    fun ext(s: Song): String = cache.getOrPut(s.path) { find(s) }

    private fun find(s: Song): String {
        val name = s.path.substringAfterLast('/')
        Prefs.protectedCopies.entries.firstOrNull { it.value == name }?.key?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() }?.let { return it }
        val ctx = app ?: return "mp3"
        return try {
            JslwAndroid.open(ctx, s.uri).use { r ->
                r.meta["name"]?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() } ?: when (r.meta["mime"]?.lowercase()) {
                    "audio/ogg", "audio/opus" -> "opus"; "audio/flac", "audio/x-flac" -> "flac"
                    "audio/mp4", "audio/m4a", "audio/aac", "audio/x-m4a" -> "m4a"; "audio/wav", "audio/x-wav" -> "wav"
                    else -> "mp3"
                }
            }
        } catch (_: Exception) { "mp3" }
    }
}
