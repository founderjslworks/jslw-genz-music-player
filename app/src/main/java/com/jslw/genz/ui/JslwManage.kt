/*
 * Copyright (c) 2026 JSL WORKS PVT LTD. All rights reserved.
 * Product of JSL WORKS PVT LTD — www.jslworks.in
 * Proprietary and Confidential. Unauthorized copying or distribution is strictly prohibited.
 */
package com.jslw.genz.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.jslw.genz.data.Library
import com.jslw.genz.data.Prefs
import com.jslw.genz.model.Song
import com.jslw.genz.util.toast
import com.jslw.media.format.android.JslwAndroid
import java.io.File
import java.security.MessageDigest

/**
 * Checking and tidying after "Protect as .jslw":
 *  - **Check** compares every original with its protected copy, byte for byte (SHA-256 of the original file and of the
 *    copy's decrypted stream), and counts the songs that aren't protected yet.
 *  - **Delete original files** removes only originals whose copy passed the check.
 *  - **Delete protected copies** removes the .jslw copies; the originals come back into the library.
 */
object JslwManage {
    const val REQUEST = 7305
    private val main = Handler(Looper.getMainLooper())
    private var pending: List<Song> = emptyList()
    private var pendingCopies = false

    class Result(val verified: Int, val differ: Int, val missing: Int, val remaining: Int)
    @Volatile var last: Result? = null; private set

    /** Original paths whose protected copy matched byte for byte at the last check. */
    private var verified: Set<String>
        get() = Prefs.jslwVerified
        set(v) { Prefs.jslwVerified = v }

    fun summary(): String {
        val r = last ?: return "Compares each original with its protected copy, and counts the songs left"
        return "${r.verified} identical" + (if (r.differ > 0) " · ${r.differ} differ" else "") +
            (if (r.missing > 0) " · ${r.missing} copies missing" else "") + " · ${r.remaining} not protected yet"
    }

    private fun copyOf(orig: Song, name: String): Song? = Library.songs.firstOrNull { it.isJslw && it.path.substringAfterLast('/') == name }

    // ------------------------------------------------------------------ check
    fun check(a: Activity, then: (() -> Unit)? = null) {
        val copies = Prefs.protectedCopies
        val originals = Library.protectedOriginals
        val remaining = Library.songs.count { !it.isProtectedJslw && !copies.containsKey(it.path) }
        if (originals.isEmpty()) {
            last = Result(0, 0, copies.size, remaining)
            dialog(a, last!!, emptyList()); return
        }
        val (dlg, bar, label) = progress(a, "Checking protected songs…", originals.size)
        val ctx = a.applicationContext
        Thread {
            val ok = HashSet<String>(); val bad = ArrayList<Song>(); var missing = 0
            for ((i, s) in originals.withIndex()) {
                main.post { label.text = "${i + 1} of ${originals.size} · ${s.title}"; bar.progress = i }
                val copy = copies[s.path]?.let { copyOf(s, it) }
                if (copy == null) { missing++; continue }
                if (same(ctx, s, copy)) ok += s.path else bad += s
            }
            verified = ok
            val r = Result(ok.size, bad.size, missing, remaining)
            last = r
            main.post { try { dlg.dismiss() } catch (_: Exception) {}; dialog(a, r, bad); then?.invoke() }
        }.start()
    }

    private fun same(ctx: Context, orig: Song, copy: Song): Boolean = try {
        val a = MessageDigest.getInstance("SHA-256"); val b = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        ctx.contentResolver.openInputStream(orig.uri)!!.use { i -> while (true) { val n = i.read(buf); if (n < 0) break; a.update(buf, 0, n) } }
        JslwAndroid.open(ctx, copy.uri).use { r ->
            var p = 0L
            while (p < r.length) { val n = r.read(p, buf, 0, buf.size); if (n <= 0) break; b.update(buf, 0, n); p += n }
        }
        a.digest().contentEquals(b.digest())
    } catch (_: Exception) { false }

    private fun dialog(a: Activity, r: Result, bad: List<Song>) {
        val msg = buildString {
            append("✓ ${r.verified} songs: the protected copy is identical to the original\n")
            if (r.differ > 0) append("✗ ${r.differ} copies don't match – they'll be made again\n")
            if (r.missing > 0) append("• ${r.missing} protected copies are missing\n")
            append("• ${r.remaining} songs are not protected yet")
        }
        val b = MaterialAlertDialogBuilder(a).setTitle("Protected songs check").setMessage(msg).setNegativeButton("Close", null)
        val redo = bad.map { it.path }.toSet()
        if (r.remaining > 0 || redo.isNotEmpty() || r.missing > 0) b.setPositiveButton("Protect the ${r.remaining + bad.size + r.missing} left") { _, _ ->
            // forget broken / missing copies so they are protected again
            Prefs.protectedCopies = Prefs.protectedCopies.filterKeys { it !in redo && it in Library.protectedOriginals.map { s -> s.path }.toSet() }
            Library.load(a.applicationContext)
            main.postDelayed({ JslwProtect.confirm(a, Library.songs.filter { !it.isProtectedJslw }) }, 1200)
        }
        b.show()
    }

    // ------------------------------------------------------------------ deleting
    /** Deletes only originals whose protected copy passed the check (checks first when needed). */
    fun deleteOriginals(a: Activity) {
        val ok = verified
        val songs = Library.protectedOriginals.filter { it.path in ok }
        if (songs.isEmpty()) { check(a) { if (verified.isNotEmpty()) deleteOriginals(a) }; return }
        MaterialAlertDialogBuilder(a).setTitle("Delete ${songs.size} original files?")
            .setMessage("Only originals whose protected copy is identical are deleted. This can't be undone.\n\n" +
                "Until the JSLW recovery file exists, clearing GEN-Z's data or resetting the phone would make the protected " +
                "copies unplayable. \"Move originals to backup\" is the safe choice.")
            .setPositiveButton("Delete originals") { _, _ -> remove(a, songs, copies = false) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Deletes the protected (.jslw) copies; the originals return to the library. */
    fun deleteCopies(a: Activity) {
        val songs = Library.songs.filter { it.isJslw }
        if (songs.isEmpty()) { a.toast("No protected copies"); return }
        val withOriginal = Library.protectedOriginals.mapNotNull { Prefs.protectedCopies[it.path] }.toSet()
        val withoutOriginal = songs.count { it.path.substringAfterLast('/') !in withOriginal }
        MaterialAlertDialogBuilder(a).setTitle("Delete ${songs.size} protected copies?")
            .setMessage("The .jslw copies are deleted and the originals show in your library again." +
                if (withoutOriginal > 0) "\n\n⚠ $withoutOriginal of them have no original on this phone any more – those songs would be gone." else "")
            .setPositiveButton("Delete copies") { _, _ -> remove(a, songs, copies = true) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun remove(a: Activity, songs: List<Song>, copies: Boolean) {
        val ctx = a.applicationContext
        Thread {
            val viaPrompt = ArrayList<Song>(); var done = 0
            for (s in songs) {
                val ok = try {
                    when {
                        DocumentsContract.isDocumentUri(ctx, s.uri) -> DocumentsContract.deleteDocument(ctx.contentResolver, s.uri)
                        Build.VERSION.SDK_INT < 29 -> File(s.path).delete().also { if (it) try { ctx.contentResolver.delete(s.uri, null, null) } catch (_: Exception) {} }
                        // GEN-Z may delete files it created itself (the protected copies) without asking
                        else -> try { ctx.contentResolver.delete(s.uri, null, null) > 0 } catch (_: SecurityException) { viaPrompt += s; false }
                    }
                } catch (_: Exception) { false }
                if (ok) { done++; forget(s, copies) }
            }
            main.post {
                if (viaPrompt.isNotEmpty() && Build.VERSION.SDK_INT >= 30) {
                    pending = viaPrompt; pendingCopies = copies
                    try {
                        val pi = MediaStore.createDeleteRequest(a.contentResolver, viaPrompt.map { it.uri })
                        @Suppress("DEPRECATION") a.startIntentSenderForResult(pi.intentSender, REQUEST, null, 0, 0, 0)
                    } catch (_: Exception) { a.toast("Couldn't delete ${viaPrompt.size} files") }
                } else if (viaPrompt.isNotEmpty()) a.toast("Android 10: ${viaPrompt.size} files must be deleted from the song menu")
                if (done > 0) a.toast("$done ${if (copies) "protected copies" else "original files"} deleted")
                Library.load(ctx)
            }
        }.start()
    }

    private fun forget(s: Song, copies: Boolean) {
        if (copies) {
            val name = s.path.substringAfterLast('/')
            Prefs.protectedCopies = Prefs.protectedCopies.filterValues { it != name }
        } else verified = verified - s.path
    }

    fun onResult(a: Activity, requestCode: Int, resultCode: Int) {
        if (requestCode != REQUEST) return
        val list = pending; pending = emptyList()
        if (resultCode == Activity.RESULT_OK) { list.forEach { forget(it, pendingCopies) }; a.toast("${list.size} files deleted") }
        else a.toast("Nothing deleted")
        Library.load(a.applicationContext)
    }

    private fun progress(a: Activity, title: String, max: Int): Triple<androidx.appcompat.app.AlertDialog, LinearProgressIndicator, TextView> {
        val d = a.resources.displayMetrics.density
        val bar = LinearProgressIndicator(a).apply { this.max = max }
        val label = TextView(a).apply { textSize = 13f }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; val p = (22 * d).toInt(); setPadding(p, (12 * d).toInt(), p, (8 * d).toInt())
            addView(label); addView(bar)
        }
        return Triple(MaterialAlertDialogBuilder(a).setTitle(title).setView(box).setCancelable(false).show(), bar, label)
    }
}
